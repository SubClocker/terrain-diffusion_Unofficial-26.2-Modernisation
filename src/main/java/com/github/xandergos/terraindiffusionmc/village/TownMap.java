package com.github.xandergos.terraindiffusionmc.village;

import com.github.xandergos.terraindiffusionmc.village.building.BuildingSite;
import com.github.xandergos.terraindiffusionmc.village.building.BuildingType;
import org.slf4j.LoggerFactory;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;
import java.util.regex.Pattern;
import java.util.zip.DeflaterOutputStream;
import java.util.zip.InflaterInputStream;

/**
 * The map of one settlement, for the explorer and maps in the game: its ground (streets, squares, quays, bridges, gardens),
 * its buildings and the land it works, in a few kilobytes. It is taken from the plan when the settlement is planned
 * ({@link #note}) and kept with the world, one small file for each, because plans are forgotten soon and never made for a
 * map. A settlement that has grown is planned anew, and its map with it: the higher {@link #version} counts.
 *
 * <p>Monasteries and castles have such maps too ({@link MonasteryPlan#map}, {@link CastlePlan#map}), under their {@link Sights} id.
 *
 * @param version  {@link SettlementBook.Place#version} of the settlement it shows
 * @param x        its middle; everything is in the settlement's own frame ({@link SettlementPlan})
 * @param ground   what each column is, the built-up part only ({@link Ground})
 * @param land     what the land round it is used for, by cells of {@value #CELL} blocks: 1 + the {@link Land.Use}, 0 for none
 */
public record TownMap(long id, int version, int x, int z, Raster ground, Raster land, List<Building> buildings) {
    /** What a column of the built-up part is. The order is part of the files ({@link #FORMAT}). */
    public enum Ground { NONE, STREET, SQUARE, YARD, GARDEN, QUAY, BRIDGE, JETTY, WALL, DITCH }

    /** Names of the values of {@link #land}, the first for no use at all. */
    public static List<String> landUses() {
        List<String> l = new ArrayList<>(List.of("NONE"));
        for (Land.Use u : Land.Use.values()) l.add(u.name());
        return l;
    }

    /** What a building is for, as maps colour it. */
    public enum Use { HOME, WORKSHOP, FARM, CHURCH, PUBLIC, GUARD, SMALL }

    /** A building without its garden: its corner, size, and the side its front is on (0 south, 1 west, 2 north, 3 east). */
    public record Building(String type, int x, int z, int sizeX, int sizeZ, int front) {
        /** What it is in plain words. */
        public String label() {
            String s = switch (type) {
                case "SHOP_HOUSE" -> "House with a shop";
                case "HOUSE_TALL" -> "Large house";
                case "WASH_HOUSE" -> "Wash-house";
                case "WOODCUTTER_YARD" -> "Woodcutter's yard";
                case "COOP" -> "Hen coop";
                case "MINE_ADIT", "MINE_SHAFT" -> "Mine";
                case "SMELTER" -> "Smelting house";
                case "FISH_RACKS" -> "Racks for drying fish";
                case "ROCK_LIGHT" -> "Light on a rock";
                case "HOTEL" -> "Large inn";
                case "TENEMENT" -> "House of flats";
                case "PASSAGE_HOUSE" -> "House over a lane";
                case "CLOISTER" -> "Monks' house";
                case "PRESS_HOUSE" -> "Wine and oil press";
                case "BEE_HOUSE" -> "Beehives";
                case "GUARDROOM" -> "Guard room";
                default -> null;
            };
            return s != null ? s : type.isEmpty() ? "Building" : type.charAt(0) + type.substring(1).toLowerCase(Locale.ROOT).replace('_', ' ');
        }

        private BuildingType known() {
            for (BuildingType t : BuildingType.values()) if (t.name().equals(type)) return t;
            return null;
        }

        /** Null for a type this version of the mod does not have. */
        public Use use() {
            Use u = TownMap.use(type);
            return u == null && known() != null ? Use.WORKSHOP : u;
        }

        /** Whether it is one of the {@link SettlementBook.Place#buildings} of the place: wells, stalls and sheds are not. */
        public boolean counts() {
            BuildingType t = known();
            return t == null || t.counts();
        }

        /** The symbol maps give the houses people look for, or null: church, hall, market, inn, watch, light. */
        public String mark() {
            return switch (type) {
                case "WAYSIDE_CHAPEL", "CHAPEL", "CHURCH", "TOWN_CHURCH", "MINSTER", "HILL_CHAPEL" -> "church";
                case "VILLAGE_HALL", "TOWN_HALL", "HALL" -> "hall";
                case "MARKET_HALL" -> "market";
                case "TAVERN", "INN", "HOTEL" -> "inn";
                case "TOLL_HOUSE", "GATEHOUSE", "WATCHTOWER", "BARRACKS", "ARMY_CAMP", "ABBEY_GATE", "ARMOURY", "GUARDROOM", "KEEP" -> "watch";
                case "LIGHTHOUSE", "HARBOUR_LIGHT", "ROCK_LIGHT", "BEACON" -> "light";
                default -> null;
            };
        }
    }

    /** Null for a type nobody has sorted in here yet. By name, as the files have it. */
    static Use use(String type) {
        return switch (type) {
            case "COTTAGE", "HOUSE", "ROW_HOUSE", "HOUSE_TALL", "COURTYARD_HOUSE", "TOWER_HOUSE", "HUT", "CORNER_HOUSE", "TENEMENT", "PASSAGE_HOUSE", "CLOISTER", "HERMITAGE",
                 "QUARTERS", "LODGING" -> Use.HOME;
            case "FARMHOUSE", "CROFT", "GRANARY", "ROOT_CELLAR", "BARN", "HAY_BARN", "STABLE", "COOP", "DOVECOTE" -> Use.FARM;
            case "WAYSIDE_CHAPEL", "CHAPEL", "CHURCH", "TOWN_CHURCH", "MINSTER", "HILL_CHAPEL", "BURIAL_GROUND", "OLD_CHURCH" -> Use.CHURCH;
            case "VILLAGE_HALL", "TOWN_HALL", "MARKET_HALL", "TAVERN", "INN", "HOTEL", "HALL" -> Use.PUBLIC;
            case "SHOP_HOUSE", "SMITHY", "BAKEHOUSE", "SMOKEHOUSE", "WASH_HOUSE", "TANNERY", "WOODCUTTER_YARD", "KILN", "BOAT_SHED", "WATERMILL", "WINDMILL",
                 "MINE_ADIT", "MINE_SHAFT", "SMELTER", "QUARRY", "BRICKWORKS", "POTTERY", "CHARCOAL_BURNERS", "SAWMILL", "PEAT_CUTTING", "SALT_PANS",
                 "FISH_RACKS", "NET_SHED", "WAREHOUSE", "PRESS_HOUSE", "BEE_HOUSE", "KITCHEN", "STORE" -> Use.WORKSHOP;
            case "TOLL_HOUSE", "GATEHOUSE", "WATCHTOWER", "BARRACKS", "ARMY_CAMP", "LIGHTHOUSE", "HARBOUR_LIGHT", "ROCK_LIGHT", "BEACON", "ABBEY_GATE", "ARMOURY",
                 "GUARDROOM", "KEEP" -> Use.GUARD;
            case "SHED", "CART_SHED", "MARKET_STALL", "WELL", "LANDING" -> Use.SMALL;
            default -> null;
        };
    }

    /** Bytes of a rectangle, row by row from its north-west corner (blocks), kept in runs: value, length (low 7 bits first, 128 for more to come). */
    public record Raster(int x, int z, int w, int h, byte[] runs) {
        static Raster of(int x, int z, int w, int h, byte[] cells) {
            ByteArrayOutputStream b = new ByteArrayOutputStream();
            for (int i = 0; i < cells.length; ) {
                int e = i + 1;
                while (e < cells.length && cells[e] == cells[i]) e++;
                b.write(cells[i]);
                int n = e - i;
                for (; n > 127; n >>>= 7) b.write(n & 127 | 128);
                b.write(n);
                i = e;
            }
            return new Raster(x, z, w, h, b.toByteArray());
        }

        public byte[] cells() {
            byte[] c = new byte[w * h];
            for (int i = 0, at = 0; i < runs.length; ) {
                byte v = runs[i++];
                int n = 0;
                for (int s = 0; ; s += 7) {
                    n |= (runs[i] & 127) << s;
                    if (runs[i++] >= 0) break;
                }
                Arrays.fill(c, at, at += n, v);
            }
            return c;
        }

        @Override
        public boolean equals(Object o) {
            return o instanceof Raster r && x == r.x && z == r.z && w == r.w && h == r.h && Arrays.equals(runs, r.runs);
        }

        @Override
        public int hashCode() {
            return Arrays.hashCode(runs);
        }
    }

    /** Side (blocks) of a cell of {@link #land}. */
    public static final int CELL = 4;
    /** Counted up when the files or {@link Ground} change: older ones are left out, and written anew with the next plan. */
    private static final byte FORMAT = 1;

    // ------------------------------------------------------------------ from the plan

    static byte ground(byte kind) {
        return (byte) (switch (kind) {
            case Layout.STREET, Layout.KERB -> Ground.STREET;
            case Layout.SQUARE -> Ground.SQUARE;
            case Layout.PLOT, Layout.YARD, Layout.THING -> Ground.YARD;
            case Layout.GARDEN -> Ground.GARDEN;
            case Layout.QUAY, Layout.QUAY_EDGE -> Ground.QUAY;
            case Layout.BRIDGE -> Ground.BRIDGE;
            case Layout.JETTY -> Ground.JETTY;
            case Layout.WALL, Layout.FENCE -> Ground.WALL;
            default -> Ground.NONE;
        }).ordinal();
    }

    /** The map of a settlement that stands; null for one that does not. */
    static TownMap of(SettlementPlan p) {
        if (p.rejected) return null;
        List<Building> l = buildings(p.buildings);
        byte[] g = new byte[p.gw * p.gh];
        for (int i = 0; i < g.length; i++) g[i] = ground(p.kind[i]);
        int r = (int) Math.ceil(Land.bound(Math.max(p.placedBuildings, p.targetBuildings)) / CELL), n = 2 * r + 1, x0 = (Math.floorDiv(p.centreX, CELL) - r) * CELL, z0 = (Math.floorDiv(p.centreZ, CELL) - r) * CELL;
        byte[] u = new byte[n * n];
        for (int i = 0; i < u.length; i++) {
            Land.Use use = p.land.at(x0 + i % n * CELL, z0 + i / n * CELL);
            u[i] = use == null ? 0 : (byte) (1 + use.ordinal());
        }
        return new TownMap(p.settlement.id(), p.entries + 1, p.centreX, p.centreZ, cut(p.gx0, p.gz0, p.gw, g, 1), cut(x0, z0, n, u, CELL), List.copyOf(l));
    }

    static List<Building> buildings(List<BuildingSite> sites) {
        List<Building> l = new ArrayList<>();
        for (BuildingSite b : sites) {
            int ax = b.worldX(0, 0), az = b.worldZ(0, 0), bx = b.worldX(b.width() - 1, b.depth() - 1), bz = b.worldZ(b.width() - 1, b.depth() - 1);
            l.add(new Building(b.type().name(), Math.min(ax, bx), Math.min(az, bz), Math.abs(ax - bx) + 1, Math.abs(az - bz) + 1, b.facing().get2DDataValue()));
        }
        return l;
    }

    /** What the columns of a rectangle at (x, z) are, {@code w} to a row, {@code cell} blocks to a side, without the empty rows and columns round them. */
    static Raster cut(int x, int z, int w, byte[] c, int cell) {
        int a0 = w, a1 = -1, b0 = Integer.MAX_VALUE, b1 = -1;
        for (int i = 0; i < c.length; i++) if (c[i] != 0) {
            a0 = Math.min(a0, i % w);
            a1 = Math.max(a1, i % w);
            b0 = Math.min(b0, i / w);
            b1 = i / w;
        }
        if (a1 < 0) return new Raster(x, z, 0, 0, new byte[0]);
        int n = a1 - a0 + 1, m = b1 - b0 + 1;
        byte[] o = new byte[n * m];
        for (int b = 0; b < m; b++) System.arraycopy(c, (b0 + b) * w + a0, o, b * n, n);
        return Raster.of(x + a0 * cell, z + b0 * cell, n, m, o);
    }

    // ------------------------------------------------------------------ its file

    private static void write(DataOutputStream out, Raster r) throws IOException {
        out.writeInt(r.x);
        out.writeInt(r.z);
        out.writeShort(r.w);
        out.writeShort(r.h);
        out.writeInt(r.runs.length);
        out.write(r.runs);
    }

    private static Raster raster(DataInputStream in) throws IOException {
        int x = in.readInt(), z = in.readInt(), w = in.readUnsignedShort(), h = in.readUnsignedShort(), n = in.readInt();
        if (n < 0 || n > 1 << 22) throw new IOException("damaged");
        byte[] b = in.readNBytes(n);
        Raster r = new Raster(x, z, w, h, b);
        if (b.length != n) throw new IOException("too short");
        r.cells();   // (runs that do not fit are found out here, not by whoever draws it)
        return r;
    }

    byte[] bytes() throws IOException {
        ByteArrayOutputStream b = new ByteArrayOutputStream(4096);
        b.write(FORMAT);
        new DataOutputStream(b).writeInt(version);
        try (DataOutputStream out = new DataOutputStream(new DeflaterOutputStream(b))) {
            out.writeLong(id);
            out.writeInt(x);
            out.writeInt(z);
            write(out, ground);
            write(out, land);
            Map<String, Integer> types = new LinkedHashMap<>();
            for (Building q : buildings) types.putIfAbsent(q.type, types.size());
            out.writeByte(types.size());
            for (String t : types.keySet()) out.writeUTF(t);
            out.writeShort(buildings.size());
            for (Building q : buildings) {
                out.writeByte(types.get(q.type));
                out.writeShort(q.x - x);
                out.writeShort(q.z - z);
                out.writeByte(q.sizeX);
                out.writeByte(q.sizeZ);
                out.writeByte(q.front);
            }
        }
        return b.toByteArray();
    }

    /** Null when it is of another {@link #FORMAT}. */
    static TownMap of(byte[] b) throws IOException {
        if (b.length < 5) throw new IOException("too short");
        if (b[0] != FORMAT) return null;
        int version = version(b);
        try (DataInputStream in = new DataInputStream(new InflaterInputStream(new ByteArrayInputStream(b, 5, b.length - 5)))) {
            long id = in.readLong();
            int x = in.readInt(), z = in.readInt();
            Raster ground = raster(in), land = raster(in);
            String[] types = new String[in.readUnsignedByte()];
            for (int i = 0; i < types.length; i++) types[i] = in.readUTF();
            List<Building> l = new ArrayList<>();
            for (int n = in.readUnsignedShort(); n > 0; n--)
                l.add(new Building(types[in.readUnsignedByte()], x + in.readShort(), z + in.readShort(), in.readUnsignedByte(), in.readUnsignedByte(), in.readUnsignedByte()));
            if (in.read() >= 0) throw new IOException("too long");   // (the checksum is behind the end)
            return new TownMap(id, version, x, z, ground, land, List.copyOf(l));
        } catch (RuntimeException e) {
            throw new IOException("damaged", e);
        }
    }

    private static int version(byte[] b) {
        return b.length < 5 || b[0] != FORMAT ? 0 : (b[1] & 255) << 24 | (b[2] & 255) << 16 | (b[3] & 255) << 8 | b[4] & 255;
    }

    /** The files written beside those they are to replace. */
    private static final Pattern FRESH = Pattern.compile("[0-9a-f]{1,16}\\.dat\\.new");
    private static volatile Path dir;
    private static ExecutorService saver;
    /** Said once. */
    private static final Set<Long> DAMAGED = ConcurrentHashMap.newKeySet();

    /** Keeps the maps in {@code folder} from now on; null: nowhere. What is still to be written is, before it returns. */
    public static synchronized void open(Path folder) {
        dir = null;
        DAMAGED.clear();
        if (saver != null) {
            saver.shutdown();
            try {
                if (!saver.awaitTermination(20, TimeUnit.SECONDS)) saver.shutdownNow();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            saver = null;
        }
        if (folder == null) return;
        SettlementStore.tidy(folder, FRESH);
        saver = Executors.newSingleThreadExecutor(r -> {
            Thread t = new Thread(r, "settlement-maps");
            t.setDaemon(true);
            t.setPriority(Thread.MIN_PRIORITY);
            return t;
        });
        dir = folder;
    }

    private static Path file(Path d, long id) {
        return d.resolve(Long.toHexString(id) + ".dat");
    }

    /** The folder the maps are kept in, or null. */
    static Path folder() {
        return dir;
    }

    /** A settlement is planned ({@link #note(String, Supplier, Path)}). */
    static void note(SettlementPlan p, Path d) {
        if (!p.rejected) note(p.name, () -> of(p), d);
    }

    /**
     * Something is planned: its map is written by a thread of its own, or at once when the world has been closed in the
     * meantime. {@code d}: the {@link #folder} before the planning began. From any thread.
     */
    static void note(String name, Supplier<TownMap> map, Path d) {
        if (d == null) return;
        Runnable keep = () -> {
            try {
                keep(d, map.get());
            } catch (IOException | RuntimeException e) {
                LoggerFactory.getLogger(TownMap.class).warn("The map of {} could not be kept", name, e);
            }
        };
        synchronized (TownMap.class) {
            if (d.equals(dir)) {
                saver.execute(keep);
                return;
            }
        }
        if (Files.isDirectory(d)) keep.run();   // (a closed world may have been deleted)
    }

    /** Writes a map unless the one there is newer or the same. */
    static void keep(Path d, TownMap m) throws IOException {
        Path f = file(d, m.id);
        byte[] b = m.bytes(), old;
        try {
            old = Files.readAllBytes(f);
        } catch (NoSuchFileException e) {
            old = new byte[0];
        }
        if (Arrays.equals(old, b) || version(old) > m.version && whole(old)) return;
        Files.createDirectories(d);
        Path t = f.resolveSibling(f.getFileName() + ".new");
        Files.write(t, b);
        Files.move(t, f, StandardCopyOption.REPLACE_EXISTING);
    }

    private static boolean whole(byte[] b) {
        try {
            return of(b) != null;
        } catch (IOException e) {
            return false;
        }
    }

    /** The version of the map there is, 0 for none; reads only the head of its file. From any thread. */
    public static int version(long id) {
        Path d = dir;
        if (d == null) return 0;
        try (java.io.InputStream in = Files.newInputStream(file(d, id))) {
            return version(in.readNBytes(5));
        } catch (IOException e) {
            return 0;
        }
    }

    /** The map of a settlement as last planned, or null: none is known. Reads a small file, and never has anything planned. From any thread. */
    public static TownMap of(long id) {
        Path d = dir;
        if (d == null) return null;
        try {
            TownMap m = of(Files.readAllBytes(file(d, id)));
            return m == null || m.id != id ? null : m;
        } catch (NoSuchFileException e) {
            return null;
        } catch (IOException e) {
            if (DAMAGED.add(id)) LoggerFactory.getLogger(TownMap.class).warn("The map of a settlement is damaged and is written anew when it is planned again: {} ({})", file(d, id), e.toString());
            return null;
        }
    }
}
