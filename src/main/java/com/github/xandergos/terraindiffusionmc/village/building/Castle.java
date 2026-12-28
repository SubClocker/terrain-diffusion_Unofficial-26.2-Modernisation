package com.github.xandergos.terraindiffusionmc.village.building;

import com.github.xandergos.terraindiffusionmc.village.BlockSink;
import com.github.xandergos.terraindiffusionmc.village.Castles;
import com.github.xandergos.terraindiffusionmc.village.TownMap;
import com.github.xandergos.terraindiffusionmc.village.building.CastleLayout.Edge;
import com.github.xandergos.terraindiffusionmc.village.building.CastleLayout.Flight;
import com.github.xandergos.terraindiffusionmc.village.building.CastleLayout.Form;
import com.github.xandergos.terraindiffusionmc.village.building.CastleLayout.Gate;
import com.github.xandergos.terraindiffusionmc.village.building.CastleLayout.Head;
import com.github.xandergos.terraindiffusionmc.village.building.CastleLayout.House;
import com.github.xandergos.terraindiffusionmc.village.building.CastleLayout.Side;
import com.github.xandergos.terraindiffusionmc.village.building.CastleLayout.Tower;
import com.github.xandergos.terraindiffusionmc.village.building.CastleLayout.Use;
import com.github.xandergos.terraindiffusionmc.village.building.CastleLayout.Ward;
import com.github.xandergos.terraindiffusionmc.village.building.Frame.Box;
import com.github.xandergos.terraindiffusionmc.village.building.Frame.Face;
import com.github.xandergos.terraindiffusionmc.world.WorldCastles;
import net.minecraft.core.Direction;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static com.github.xandergos.terraindiffusionmc.village.building.Kit.B;
import static com.github.xandergos.terraindiffusionmc.village.building.Kit.bottom;
import static com.github.xandergos.terraindiffusionmc.village.building.Kit.facing;
import static com.github.xandergos.terraindiffusionmc.village.building.Kit.hanging;
import static com.github.xandergos.terraindiffusionmc.village.building.Kit.stair;
import static com.github.xandergos.terraindiffusionmc.village.building.Kit.top;

/**
 * Draws a castle as its {@link CastleLayout} has it at one stage: ground, walls, towers, gates, stairs, rooms, light.
 * The whole castle is drawn at once into one {@link Kit}, so that every part can look at the others; whoever keeps the
 * result hands it out chunk by chunk.
 */
public final class Castle {
    private static final BlockState AIR = Frame.AIR;

    private final CastleLayout l;
    private final int x0, z0;
    /** World level of row 0 of the drawing. */
    private final int base;

    /** Whether this is a castle of a world with the later walls ({@link WorldCastles}). */
    private final boolean later = WorldCastles.ended();

    private Castle(CastleLayout l, int x0, int z0) {
        this.l = l;
        this.x0 = x0;
        this.z0 = z0;
        this.base = l.s.y();
    }

    /** In how many forms a castle can be laid out on the same ground ({@link CastleLayout#form}). */
    public static final int FORMS = 5;

    /**
     * Lays a castle out on its ground (columns of the rectangle at (x0, z0), row by row) in one of {@link #FORMS} forms; null where nothing fits.
     * Where a yard would run out into a point it is laid out once more with a wall across, unless the world is older than that ({@link WorldCastles}).
     */
    public static Castle of(Castles.Site s, Palette pal, int x0, int z0, int w, int d, short[] ground, boolean[] wet, int form) {
        CastleLayout l = new CastleLayout(s, pal, x0, z0, w, d, ground, wet, form, 0);
        if (!l.plan()) return null;
        if (WorldCastles.ended() && l.pointed()) {
            CastleLayout best = null;
            for (int ends = 1; ends <= 2 && (best == null || best.most < l.most); ends++) {
                CastleLayout t = new CastleLayout(s, pal, x0, z0, w, d, ground, wet, form, ends);
                if (t.plan() && !t.pointed() && (best == null || t.most > best.most)) best = t;
            }
            if (best == null) return null;
            l = best;
        }
        return new Castle(l, x0, z0);
    }

    /** The largest stage there is room for. */
    public int most() { return l.most; }

    /** Whether a yard runs out into a point between two walls at any stage. */
    public boolean pointed() { return l.pointed(); }

    /** The way out of the outermost gate at a stage: {x, z, level, direction out (2D index), half width}, the first column before gate and ditch. */
    public int[] gate(int stage) {
        Ward q = outer(stage);
        Gate t = q.gate;
        int o = t.fore && ditched(q) ? MOAT + FORE + 2 : ditched(q) ? MOAT + 1 : 5;
        return new int[]{x0 + t.x + t.out.getStepX() * o, z0 + t.z + t.out.getStepZ() * o, t.y, t.out.get2DDataValue(), t.half};
    }

    private Ward outer(int stage) {
        Ward q = null;
        for (Ward o : l.wards) if (o.lives(stage)) q = o;
        return q;
    }

    /** Whether the castle at a stage uses a column of the world: walls, towers, yards, ditch. */
    public boolean takes(int stage, int wx, int wz) {
        int x = wx - x0, z = wz - z0;
        if (!l.has(x, z)) return false;
        for (Ward q : l.wards) if (q.lives(stage) && q.depth(x, z) > (q == outer(stage) && ditched(q) ? -MOAT - 1 : -3)) return true;
        for (Tower t : l.towers) if (t.lives(stage) && t.in(x, z, t.r + 2)) return true;
        return fore(outer(stage), x, z, 2);
    }

    /** Whether a column lies in the court before the gate of a ward, or {@code more} blocks round it. */
    private boolean fore(Ward q, int x, int z, int more) {
        Gate t = q.gate;
        return t.fore && ditched(q) && Math.abs(t.a(x, z)) <= FORE_HALF + more && t.o(x, z) >= MOAT && t.o(x, z) <= MOAT + FORE + more;
    }

    /** Whether a column of the world belongs to walls, towers or yards of a stage. */
    public boolean walled(int stage, int wx, int wz) {
        for (Ward q : l.wards) if (q.lives(stage) && q.depth(wx - x0, wz - z0) >= 0) return true;
        for (Tower t : l.towers) if (t.lives(stage) && t.in(wx - x0, wz - z0, t.r + 1)) return true;
        return fore(outer(stage), wx - x0, wz - z0, 0);
    }

    /** Whether a column of the world lies within the walls of a stage. */
    public boolean yard(int stage, int wx, int wz) {
        for (Ward q : l.wards) if (q.lives(stage) && q.depth(wx - x0, wz - z0) >= q.thick) return true;
        return false;
    }

    /** One line about what stands there, for tools. */
    public String about(int stage) {
        StringBuilder b = new StringBuilder("stage " + stage + "/" + l.most + ":");
        for (Ward q : l.wards) if (q.lives(stage)) b.append(" ward ").append(q.no).append(' ').append(q.edge).append(" area ").append(q.area).append(" sides ").append(q.sides.size()).append(" stairs ").append(q.flights.size()).append(" gate ").append(q.gate.kind).append(';');
        for (Tower t : l.towers) if (t.lives(stage)) b.append(t.great ? " KEEP " : " tower ").append(t.form).append(t.r).append(' ').append(t.head).append(" h").append(t.top - t.floor);
        b.append(';');
        for (House h : l.houses) if (h.lives(stage)) b.append(' ').append(h.use).append(' ').append(h.w).append('x').append(h.d);
        return b.toString();
    }

    /** How many guards or pillagers, townspeople and animals there are at most in a castle of a stage. */
    public static int[] beings(Castles.Holder holder, int stage) {
        boolean town = holder == Castles.Holder.TOWN;
        return new int[]{CastleGuards.guards(holder, stage), town ? CastleGuards.people(stage) : 0, town ? CastleGuards.animals(stage) : 0};
    }

    // ================================================================================================= one drawing

    /** A stone found in the same country that does not look the same. */
    private static Palette second(Palette p) {
        com.github.xandergos.terraindiffusionmc.pipeline.BiomeClassifier.Province r = p.rock();
        String stone = p.stone();
        switch (p.rubbleStem()) {
            case "cobblestone" -> r = com.github.xandergos.terraindiffusionmc.pipeline.BiomeClassifier.Province.GRANITE;
            case "mud_brick" -> { r = com.github.xandergos.terraindiffusionmc.pipeline.BiomeClassifier.Province.SANDSTONE; stone = "sandstone"; }
            case "sandstone", "red_sandstone" -> { r = com.github.xandergos.terraindiffusionmc.pipeline.BiomeClassifier.Province.ORDINARY; stone = p.arid() ? "mud_bricks" : "cobblestone"; }
            case "cobbled_deepslate" -> stone = "tuff_bricks";
            default -> { r = com.github.xandergos.terraindiffusionmc.pipeline.BiomeClassifier.Province.ORDINARY; stone = "cobblestone"; }
        }
        return new Palette(p.wood(), stone, p.arid() && !stone.equals("cobblestone"), p.cold(), p.wooded(), r, p.tradition(), p.wet(), p.south());
    }

    /** Outer edge of the ditch, blocks before the wall. */
    private static final int BERM = 3, MOAT = CastleLayout.MOAT, FORE = CastleLayout.FORE, FORE_HALF = CastleLayout.FORE_HALF;

    /** Whether the ward has a ditch: stone castles where one can come on level ground. */
    private boolean ditched(Ward q) { return q.edge == Edge.CURTAIN && q.no >= 1 && (l.roll(80) < 0.8 || l.water); }

    /** Draws the castle at a stage into the world. */
    public Report draw(int stage, BlockSink to) {
        boolean town = l.s.of().holder() == Castles.Holder.TOWN;
        Drawing d = new Drawing(stage, new Few(to, town ? CastleGuards.people(stage) : 0, town ? CastleGuards.animals(stage) : 0));
        d.all(to);
        return new Report(d.spots, d.deepest, d.dug, d.filled, d.lost, d.missed);
    }

    /** A cell people have to get to; of those with the same name one is enough. */
    public record Spot(String name, int x, int y, int z) {
    }

    /**
     * What the plan and a check want to know: cells to be reached, how far a wall's foot lies below the yard behind it at most, how many
     * parts nobody gets to any more because they are broken, and the names of those one should get to from the gate but does not.
     */
    public record Report(List<Spot> spots, int deepest, int[] dug, int[] filled, int lost, List<String> missed) {
    }

    /** Takes the blocks, but of those who live there only a number: none where no townspeople live. */
    private static final class Few implements BlockSink {
        private final BlockSink to;
        private int people, animals;

        Few(BlockSink to, int people, int animals) {
            this.to = to;
            this.people = people;
            this.animals = animals;
        }

        public boolean writable(int x, int z) { return to.writable(x, z); }

        public BlockState get(int x, int y, int z) { return to.get(x, y, z); }

        public void set(int x, int y, int z, BlockState s) { to.set(x, y, z, s); }

        public int surface(int x, int z) { return to.surface(x, z); }

        public int waterSurface(int x, int z) { return to.waterSurface(x, z); }

        public int minY() { return to.minY(); }

        public int maxY() { return to.maxY(); }

        public void spawnVillager(double x, double y, double z, String profession) { if (people-- > 0) to.spawnVillager(x, y, z, profession); }

        public void spawnAnimal(double x, double y, double z, String type) { if (animals-- > 0) to.spawnAnimal(x, y, z, type); }
    }

    private final class Drawing {
        final int stage;
        final short[] land;
        final Kit k;
        final Shell sh;
        final Frame f;
        final Look look;
        final Inside in;
        final Palette pal = l.pal;
        final List<Ward> wards = new ArrayList<>();
        final List<Tower> towers = new ArrayList<>();
        final boolean arid = pal.arid(), ruin = l.s.of().holder() == Castles.Holder.NOBODY, wild = l.s.of().holder() == Castles.Holder.PILLAGERS;
        final boolean bands;
        final String colour;
        final double age;
        final List<Spot> spots = new ArrayList<>();
        int deepest;
        /** The most the yard lies below and above the ground that was there, {blocks, x, z}. */
        final int[] dug = new int[3], filled = new int[3];

        private void spot(String name, int x, int y, int z) { spots.add(new Spot(name, x0 + x, y, z0 + z)); }

        /** Columns inside a wall of some ward at this stage. */
        final byte[] yard;
        /** Columns before doors and stairs, which rubble leaves free. */
        final boolean[] path;
        /** Parts of a broken castle that nobody gets to any more. */
        int lost;
        /** Parts one should get to on foot from the gate, but does not. */
        final List<String> missed = new ArrayList<>();
        private final BlockSink sink;

        Drawing(int stage, BlockSink to) {
            this.stage = stage;
            this.sink = to;
            this.land = l.g.clone();
            BuildingSite s = new BuildingSite(BuildingType.WATCHTOWER, 0, x0, z0, Direction.NORTH, base, l.seed, pal, 30, (char) 0, new short[0], 0, false, false, l.wealth, 2);   // it falls to ruin in its own way (decay)
            k = new Kit(s, new BuildingCanvas(s, to), l.w, l.d, land);
            sh = new Shell(k);
            f = sh.f;
            look = sh.l;
            in = new Inside(sh);
            for (Ward q : l.wards) if (q.lives(stage)) wards.add(q);
            for (Tower t : l.towers) if (t.lives(stage)) towers.add(t);
            bands = switch (pal.tradition()) { case COAST, INLAND, WET_HILLS -> l.roll(81) < 0.6; case STEPPE -> l.roll(81) < 0.3; default -> false; };
            colour = wild ? "black" : look.cloth.equals("light_gray") || look.cloth.equals("brown") ? "red" : look.cloth;
            age = ruin ? 1 : wild ? 0.9 : 0.75 - 0.2 * l.wealth;
            yard = new byte[l.w * l.d];
            path = new boolean[l.w * l.d];
        }

        void all(BlockSink to) {
            ground();
            for (Ward q : wards) edge(q);
            for (Tower t : towers) foot(t);
            for (Tower t : towers) if (!t.gate) tower(t);
            for (Ward q : wards) gate(q);
            for (Tower t : towers) if (t.gate) tower(t);
            for (Ward q : wards) for (Flight e : q.flights) flight(q, e);
            for (Ward q : wards) latrine(q);
            shelters();
            for (House h : l.houses) if (h.lives(stage)) house(h);
            if (ditched(wards.get(wards.size() - 1))) { court(wards.get(wards.size() - 1)); bridge(wards.get(wards.size() - 1)); }
            if (ruin || wild) decay();
            things();
            if (ruin || wild) climb();   // (what grows or stands there now may have shut a step)
            else ends();
            loose();
            if (!ruin) lights();
            missed();
            posts();
            k.flush();
            CastleGuards.place(l.s.of().holder(), stage, posts, to);
        }

        // ================================================================================================= decay

        // (asked by class and not by the game's tags: those are there only once a world is loaded, and tools and checks have to see the same castle)

        /** Blocks that rot, burn or are carried off first: boards and what is made of them. */
        private static boolean timber(BlockState b) {
            if (!b.ignitedByLava()) return false;
            net.minecraft.world.level.block.Block k = b.getBlock();
            return k instanceof net.minecraft.world.level.block.StairBlock || k instanceof net.minecraft.world.level.block.SlabBlock || k instanceof net.minecraft.world.level.block.FenceBlock || k instanceof net.minecraft.world.level.block.FenceGateBlock
                    || door(b) || k instanceof net.minecraft.world.level.block.TrapDoorBlock || net.minecraft.core.registries.BuiltInRegistries.BLOCK.getKey(k).getPath().endsWith("_planks");
        }

        private static boolean door(BlockState b) { return b.getBlock() instanceof net.minecraft.world.level.block.DoorBlock; }

        private static boolean stairs(BlockState b) { return b.getBlock() instanceof net.minecraft.world.level.block.StairBlock; }

        private static boolean slab(BlockState b) { return b.getBlock() instanceof net.minecraft.world.level.block.SlabBlock; }

        private static final java.util.Set<net.minecraft.world.level.block.Block> EARTH = java.util.Set.of(net.minecraft.world.level.block.Blocks.DIRT, net.minecraft.world.level.block.Blocks.COARSE_DIRT,
                net.minecraft.world.level.block.Blocks.GRASS_BLOCK, net.minecraft.world.level.block.Blocks.ROOTED_DIRT, net.minecraft.world.level.block.Blocks.PODZOL, net.minecraft.world.level.block.Blocks.MUD);

        /**
         * What war, frost and stone robbers have left: breaches in the walls with their rubble, towers fallen in on one side,
         * roofless houses. A band of pillagers has settled in one that is only half down and has closed the breach with logs.
         */
        private void decay() {
            int w = l.w, d = l.d;
            int[] cut = new int[w * d];
            Arrays.fill(cut, Integer.MAX_VALUE);
            int[] heap = new int[w * d];
            byte[] logs = new byte[w * d];   // height of the palisade
            boolean[] lane = new boolean[w * d], broken = new boolean[w * d];
            List<int[]> gates = new ArrayList<>(), flags = new ArrayList<>(), planks = new ArrayList<>();   // x, z, walking level, row of the wall
            for (Ward q : wards) {
                if (q.edge != Edge.CURTAIN) continue;
                // breaches: far from gate and towers, the first where the enemy came
                List<int[]> gaps = new ArrayList<>();
                int want = ruin ? 2 + l.pick(600 + q.no, 2) : q == wards.get(wards.size() - 1) ? 1 : 0;
                if (wild && want > 0) { int[] e = weak(q); if (e != null) gaps.add(e); }
                for (int i = 0; ruin && i < 60 && gaps.size() < want; i++) {
                    int st = l.pick(610 + 70 * q.no + i, q.stations), r = 5 + l.pick(611 + 70 * q.no + i, 5);
                    boolean ok = true;
                    for (int[] g : gaps) ok &= Math.min(Math.floorMod(st - g[0], q.stations), Math.floorMod(g[0] - st, q.stations)) > g[1] + r + 6;
                    int gs = q.station(q.gate.side, q.gate.x, q.gate.z);
                    ok &= Math.min(Math.floorMod(st - gs, q.stations), Math.floorMod(gs - st, q.stations)) > r + q.gate.wide() + 2;
                    for (Tower t : towers) if (t.ward == q) { int ts = q.station(t.x, t.z); ok &= Math.min(Math.floorMod(st - ts, q.stations), Math.floorMod(ts - st, q.stations)) > r; }
                    if (ok) gaps.add(new int[]{st, r});
                }
                int[] b = q.box(), level = new int[gaps.size()];   // of the yard behind each breach
                for (int i = 0; i < level.length; i++) for (Side e : q.sides) if (gaps.get(i)[0] >= e.first() && gaps.get(i)[0] < e.first() + e.n()) { int[] c = CastleLayout.at(q, e, gaps.get(i)[0], q.thick + 1); level[i] = ground(c[0], c[1]); }
                for (int z = b[1] - 12; z <= b[3] + 12; z++) for (int x = b[0] - 12; x <= b[2] + 12; x++) {
                    if (!l.has(x, z) || older(q, x, z)) continue;
                    boolean tower = false;   // those fall in a way of their own
                    for (Tower t : towers) tower |= t.in(x, z, t.r + 1);
                    if (tower) continue;
                    double p = q.depth(x, z);
                    if (p < -12 || p > q.thick + 5) continue;
                    int st = q.station(x, z), i = z * w + x, g = ground(x, z);
                    boolean wall = p >= -2 && p < q.thick + 1;
                    if (wall && !CastleLayout.gated(q.gate, x, z, 1)) {
                        double worn = Stonework.patch(x0 + x, 0, z0 + z, 6, 1, 91);   // the rows that have fallen by themselves
                        int gone = ruin ? (int) (5 * Math.max(0, worn - 0.25)) : worn > 0.75 ? 1 : 0;
                        cut[i] = Math.min(cut[i], q.walk[st] + 2 - gone);
                    }
                    if (CastleLayout.gated(q.gate, x, z, 1)) continue;
                    for (int j = 0; j < gaps.size(); j++) {
                        int[] e = gaps.get(j);
                        int off = Math.floorMod(st - e[0] + q.stations / 2, q.stations) - q.stations / 2;
                        double far = Math.abs(off) / (double) e[1], rough = Stonework.patch(x0 + x, 0, z0 + z, 2, 1, 93), out = p < 0 ? -p : Math.max(0, p - q.thick);
                        if (far > 1.05 || p < -6 && !(wild && Math.abs(off) < 2)) continue;
                        broken[i] = true;
                        if (wild && Math.abs(off) < 2) {   // the way over the stones, which fill the ditch there; the band uses it as well
                            lane[i] = true;
                            int bump = p > -6 && rough > 0.6 ? 1 : 0, up = p < 0 ? Math.max(0, Math.min(level[j] - (int) out, yard[i] == DITCH ? l.g[i] : 999) - g) : 0;
                            if (wall) cut[i] = Math.min(cut[i], Math.max(g, p >= 0 ? level[j] : g) + bump);
                            heap[i] = Math.max(up, wall ? 0 : bump);
                        } else {
                            if (wall) cut[i] = Math.min(cut[i], g + 1 + (int) (2 * rough + 11 * Math.pow(far, 2.2)));
                            int up = p < 0 ? (int) Math.max(0, level[j] - g - out) : 0;
                            int high = (int) Math.round((wall ? 1.6 : 3.4 - 0.7 * out) * (1.15 - far) * (0.55 + 0.9 * rough) + 0.7 * up * (1.15 - far));
                            heap[i] = Math.max(heap[i], high);
                        }
                        if (wild && p >= 1 && p < 2) { if (off == 0) gates.add(new int[]{x, z, out(q.side(x, z)).get2DDataValue()}); else logs[i] = (byte) (Math.abs(off) == 2 ? 6 : Stonework.hash(x0 + x, 1, z0 + z, 105) < 0.6 ? 4 : 3); }
                        if (wild && Math.abs(off) == 2 && p >= 1 && p < 2) flags.add(new int[]{x, z, out(q.side(x, z)).get2DDataValue()});
                        if (wild && e[1] > 5 && p >= 1 && p < q.thick && cut[i] <= q.walk[st]) planks.add(new int[]{x, z, q.walk[st], (int) p, off == 0 ? 1 : st});   // (no post of it stands in the wicket)
                    }
                }
            }
            Tower worst = null;   // of a band's towers one at least stands open to one side
            for (Tower t : towers) if (wild && !t.great && !t.gate && t.ward != null && (worst == null || CastleLayout.cos(Math.atan2(t.z - t.ward.az, t.x - t.ward.ax), l.neck) > CastleLayout.cos(Math.atan2(worst.z - worst.ward.az, worst.x - worst.ward.ax), l.neck))) worst = t;
            for (Tower t : towers) {
                int id = l.towers.indexOf(t);
                double lost = ruin ? 0.15 + 0.6 * l.roll(700 + id) : t == worst ? 0.55 : !t.great && !t.gate && l.roll(700 + id) < 0.4 ? 0.35 : 0;
                if (wild && t.great) { corner(t, cut, heap, worst == null); continue; }
                if (lost == 0) continue;
                if (wild) spots.removeIf(v -> v.name.startsWith("tower " + id + " ") && v.y > t.floor);   // its stair may be gone
                double a = t == worst ? Math.atan2(t.z - t.ward.az, t.x - t.ward.ax) + 0.8 * (l.roll(740 + id) - 0.5) : 2 * Math.PI * l.roll(740 + id);
                int foot = t.floor;
                for (int[] c : l.cells(t, 2)) {
                    int i = c[1] * w + c[0];
                    broken[i] = true;
                    double side = ((c[0] - t.x) * Math.cos(a) + (c[1] - t.z) * Math.sin(a)) / t.r;
                    int y = (int) (t.top + 2 - (t.top - foot) * lost * Math.max(0, 0.9 + 0.9 * side) - 2.5 * Stonework.patch(x0 + c[0], 0, z0 + c[1], 2, 1, 95));
                    cut[i] = Math.min(cut[i], t.in(c[0], c[1]) ? Math.max(foot + 1, y) : t.top - 2);   // beside it only what juts out from it
                    if (!t.in(c[0], c[1]) || t.inner(c[0], c[1])) heap[i] = Math.max(heap[i], side > 0.3 || t.inner(c[0], c[1]) ? (int) (3 * lost * Stonework.patch(x0 + c[0], 0, z0 + c[1], 2, 1, 97) + 0.3) : 0);
                }
            }
            List<House> bare = new ArrayList<>(), roofed = new ArrayList<>();
            for (House h : l.houses) if (h.lives(stage) && h.use != Use.WELL) (l.roll(780 + h.no) < (wild ? 0.5 : 0.35) ? bare : roofed).add(h);
            if (wild && bare.isEmpty() && roofed.size() > 1) bare.add(roofed.get(roofed.size() - 1));
            for (House h : bare) rafters(h);
            for (House h : l.houses) if (h.lives(stage) && h.use != Use.WELL) {
                if (wild || bare.contains(h)) continue;
                boolean burnt = l.roll(780 + h.no) < 0.85;
                for (int z = h.z - 2; z < h.z + h.sz() + 2; z++) for (int x = h.x - 2; x < h.x + h.sx() + 2; x++) {
                    int y = h.y + 1 + (int) (5 * Stonework.patch(x0 + x, 0, z0 + z, 3, 1, 99));
                    if (burnt && l.has(x, z) && !strong(x, z)) cut[z * w + x] = Math.min(cut[z * w + x], Math.min(y, h.y + 5));
                }
            }
            for (House h : l.houses) if (h.lives(stage)) for (int z = h.z; z < h.z + h.sz(); z++) for (int x = h.x; x < h.x + h.sx(); x++) for (int i = 1; i <= 2; i++) free(x + h.front.getStepX() * i, z + h.front.getStepZ() * i);
            for (int i = 0; i < heap.length; i++) if (path[i]) heap[i] = 0;
            int high = base + k.top() + 2;
            for (int z = 0; z < d; z++) for (int x = 0; x < w; x++) {
                int i = z * w + x, g = ground(x, z);
                if (cut[i] == Integer.MAX_VALUE && !ruin) continue;
                for (int y = high; y >= Math.min(g, l.ground(x, z)) - 1; y--) {
                    if (!k.drawn(x, y - base, z)) continue;
                    BlockState b = k.at(x, y - base, z);
                    if (b.isAir()) continue;
                    boolean soft = y >= g && (timber(b) && Stonework.patch(x0 + x, y >> 2, z0 + z, 3, 1, 101) < 0.8 || door(b) || b.hasBlockEntity() || b.getBlock() instanceof net.minecraft.world.level.block.BedBlock);
                    boolean leaf = broken[i] && door(b) && strong(x, z);   // no door is left in a broken tower
                    if (y >= Math.max(cut[i], g) || ruin && soft || leaf) set(x, y, z, AIR);
                }
                if (heap[i] > 0 && (yard[i] != DITCH || lane[i]) && !l.wet[i]) {
                    int y = g;
                    while (y < g + heap[i] && (free(x, y, z) || !Kit.full(at(x, y, z)))) { set(x, y, z, stone(x, y, z, y - 5, null)); y++; }
                    if (y > g && !lane[i] && free(x, y, z) && Stonework.hash(x0 + x, y, z0 + z, 103) < 0.5) set(x, y, z, bottom(stone(x, y, z, y - 5, null, false, Stonework.Form.SLAB)));
                }
                if (logs[i] > 0) {
                    int n = logs[i], y = low(x, z);
                    for (int v = y; v < g + n; v++) if (free(x, v, z) || v < g + heap[i] + 1) set(x, v, z, look.log);
                    if (free(x, g + n, z)) set(x, g + n, z, look.fence);
                }
            }
            for (int[] c : gates) {   // a wicket in the palisade
                int x = c[0], z = c[1], y = ground(x, z) + 3;
                while (y > ground(x, z) - 3 && free(x, y - 1, z)) y--;
                set(x, y, z, facing(B("dark_oak_fence_gate"), Direction.from2DDataValue(c[2])));
                set(x, y + 1, z, AIR);
                spot("wicket", x, y, z);
                set(x, y + 2, z, Frame.log(look.log, Direction.from2DDataValue(c[2]).getClockWise().getAxis()));
            }
            for (int[] c : flags) {
                Direction o = Direction.from2DDataValue(c[2]);
                int x = c[0] + o.getStepX(), z = c[1] + o.getStepZ(), y = ground(c[0], c[1]) + 7;
                while (y > ground(c[0], c[1]) && !at(c[0], y, c[1]).is(look.log.getBlock())) y--;
                if (y > ground(c[0], c[1]) && free(x, y, z) && free(x, y - 1, z)) set(x, y, z, facing(B("black_wall_banner"), o));
            }
            for (int[] c : planks) {   // a gangway of planks over the breach
                int x = c[0], z = c[1], y = c[2];
                if (c[3] == 1 && c[4] % 3 == 0) for (int v = low(x, z); v < y - 1; v++) if (free(x, v, z) || v >= ground(x, z)) set(x, v, z, look.log);
                set(x, y - 1, z, look.board);
                set(x, y, z, AIR);
                set(x, y + 1, z, AIR);
            }
            spots.removeIf(v -> { int x = v.x - x0, z = v.z - z0; return l.has(x, z) && v.y >= cut[z * l.w + x] && !Kit.full(at(x, v.y - 1, z)); });
            settle();
            climb();
            grow(ruin ? cut : null, broken, lane);
        }

        /** Everywhere one gets to on foot from the gate; null where that cannot be told. */
        private Reach reach() {
            int[] c = Castle.this.gate(stage);
            int low = Integer.MAX_VALUE;
            for (int i = 0; i < land.length; i++) low = Math.min(low, Math.min(land[i], l.g[i]));
            int y0 = Math.max(low, base - 40) - 3;
            Reach r = new Reach(this::at, y0, l.w, base + k.top() + 5 - y0, l.d);
            Gate t = outer(stage).gate;
            for (int i = 0; i < 6; i++) {   // on the way before it, which is not laid yet: from where the castle's own paving has its level
                int x = c[0] - x0 - i * t.out.getStepX(), z = c[1] - z0 - i * t.out.getStepZ();
                if (r.stands(x, c[2], z)) return r.from(x, c[2], z) ? r : null;
            }
            int x = t.x - 9 * t.out.getStepX(), z = t.z - 9 * t.out.getStepZ();
            return r.from(x, ground(x, z), z) ? r : null;
        }

        /**
         * A breach or a fallen tower cuts pieces of wall walk off from their stairs. A band sets ladders against the wall; what
         * nobody gets to after that, and in a ruin at once, is given up.
         */
        private void climb() {
            for (int turn = 0; turn < 9; turn++) {
                Reach r = reach();
                if (r == null) return;
                java.util.Set<String> got = new java.util.HashSet<>(), off = new java.util.TreeSet<>();
                for (Spot v : spots) if (r.has(v.x - x0, v.y, v.z - z0)) got.add(v.name);
                for (Spot v : spots) if (!got.contains(v.name)) off.add(v.name);
                if (off.isEmpty()) return;
                if (wild && turn < 8 && ladder(r, off)) continue;
                off.removeIf(v -> !v.startsWith("wall walk") && !v.startsWith("tower") && !v.startsWith("gate") && !v.startsWith("latrine"));
                if (wild) off.removeIf(v -> !v.startsWith("wall walk"));   // rooms a band holds have to be reached
                spots.removeIf(v -> off.contains(v.name));
                lost += off.size();
                return;
            }
        }

        /**
         * Where the wall of a later ward runs along an older one, a short end of it can lie between the older wall and a tower,
         * where no stair comes. It is built up to a plain thick wall instead of a walk that leads nowhere. Any other piece that no
         * stair leads to gets a ladder from the yard.
         */
        private void ends() {
            Reach r = null;
            boolean far = false;
            for (Ward q : wards) {
                if (q.edge != Edge.CURTAIN) continue;
                if (r == null && (r = reach()) == null) return;
                String name = "wall walk " + q.no + "/";
                java.util.Map<Long, Spot> left = new java.util.LinkedHashMap<>();
                for (Spot v : spots) if (v.name.startsWith(name) && !r.has(v.x - x0, v.y, v.z - z0)) left.put(cell(v.x - x0, v.z - z0), v);
                while (!left.isEmpty()) {
                    List<Spot> piece = new ArrayList<>();
                    java.util.ArrayDeque<Spot> next = new java.util.ArrayDeque<>();
                    next.add(left.remove(left.keySet().iterator().next()));
                    boolean by = false;
                    while (!next.isEmpty()) {
                        Spot v = next.poll();
                        piece.add(v);
                        for (int b = -2; b <= 2; b++) for (int a = -2; a <= 2; a++) {
                            int x = v.x - x0 + a, z = v.z - z0 + b;
                            by |= older(q, x, z);
                            Spot o = left.remove(cell(x, z));
                            if (o != null) next.add(o);
                        }
                    }
                    if (!by || piece.size() > 40) { far = true; continue; }
                    for (Spot v : piece) {
                        int x = v.x - x0, z = v.z - z0;
                        if (free(x, v.y, z)) set(x, v.y, z, stone(x, v.y, z, v.y - q.high, null));
                        if (free(x, v.y + 1, z)) set(x, v.y + 1, z, bottom(pal.dressedSlab()));
                    }
                    spots.removeAll(piece);
                }
            }
            for (int turn = 0; turn < 3 && far; turn++) {
                java.util.Set<String> got = new java.util.HashSet<>(), off = new java.util.TreeSet<>();
                if ((r = reach()) == null) return;
                for (Spot v : spots) if (r.has(v.x - x0, v.y, v.z - z0)) got.add(v.name);
                for (Spot v : spots) if (v.name.startsWith("wall walk") && !got.contains(v.name)) off.add(v.name);
                far = !off.isEmpty() && ladder(r, off);
            }
        }

        private static long cell(int x, int z) { return (long) x << 32 | z & 0xFFFFFFFFL; }

        /** Looks once more at the finished castle: what one does not get to is told to the plan, which then takes a smaller one. */
        private void missed() {
            Reach r = reach();
            if (r == null) { missed.add("the yard"); return; }
            java.util.Set<String> got = new java.util.HashSet<>(), off = new java.util.TreeSet<>();
            for (Spot v : spots) if (r.has(v.x - x0, v.y, v.z - z0)) got.add(v.name);
            for (Spot v : spots) if (!got.contains(v.name)) off.add(v.name);
            missed.addAll(off);
        }

        private boolean ladder(Reach r, java.util.Set<String> off) {
            int[] best = null;
            double least = 1e9;
            for (Spot v : spots) {
                if (!v.name.startsWith("wall walk") || !off.contains(v.name)) continue;
                int x = v.x - x0, z = v.z - z0;
                for (Direction o : Frame.SIDES) {
                    int cx = x + o.getStepX(), cz = z + o.getStepZ();
                    if (!l.has(cx, cz)) continue;
                    boolean yard = false;
                    for (Ward q : wards) yard |= !older(q, cx, cz) && q.depth(cx, cz) >= q.thick;
                    if (!yard) continue;
                    int y = v.y - 2;
                    while (y > v.y - 14 && free(cx, y - 1, cz)) y--;
                    if (!r.has(cx, y, cz)) continue;
                    boolean ok = v.y - y > 1 && free(x, v.y, z) && free(x, v.y + 1, z);
                    for (int h = y; h < v.y && ok; h++) ok = Kit.full(at(x, h, z)) && (free(cx, h, cz) || h == v.y - 1 && !Kit.full(at(cx, h, cz)));
                    double c = Stonework.hash(v.x, 1, v.z, 161) + (at(cx, v.y - 2, cz).isAir() ? 0 : 1);
                    if (ok && c < least) { least = c; best = new int[]{cx, cz, y, v.y, o.get2DDataValue()}; }
                }
            }
            if (best == null) return false;
            for (int y = best[2]; y < best[3]; y++) set(best[0], y, best[1], facing(B("ladder"), Direction.from2DDataValue(best[4])));
            for (int y = best[3]; y < best[3] + 2; y++) set(best[0], y, best[1], AIR);
            return true;
        }

        /** The weakest place of a wall where a breach finds room beside gate, stairs and towers, {station, half its length}; null where there is none. */
        private int[] weak(Ward q) {
            int n = q.stations, gs = q.station(q.gate.side, q.gate.x, q.gate.z);
            int[] best = null;
            double most = 0;
            for (int st = 0; st < n; st++) {
                int room = Math.min(Math.floorMod(st - gs, n), Math.floorMod(gs - st, n)) - q.gate.wide() - 2;
                for (Flight e : q.flights) for (int i = 0; i <= e.n() + 1; i++) { int o = e.s0() + e.dir() * i; room = Math.min(room, Math.min(Math.floorMod(st - o, n), Math.floorMod(o - st, n)) - 2); }
                for (Tower t : towers) if (t.ward == q || t.great) { int o = q.station(t.x, t.z); if (q.depth(t.x, t.z) < t.r + q.thick) room = Math.min(room, Math.min(Math.floorMod(st - o, n), Math.floorMod(o - st, n)) - t.r + (t.great ? 0 : 1)); }
                if (room < 2) continue;
                double dx = 0, dz = 0;
                for (Side e : q.sides) if (st >= e.first() && st < e.first() + e.n()) {
                    int[] c = CastleLayout.at(q, e, st, 1);
                    if (older(q, c[0], c[1])) room = 0;
                    dx = c[0] - q.ax;
                    dz = c[1] - q.az;
                    // one has to come out in the yard, not behind a house that leans on the wall or a tower at its corner
                    for (int i = -2; i <= 2 && room > 0; i++) for (int p = -1; p < q.thick + 4; p++) {
                        int[] in = CastleLayout.at(q, e, st + i, p + 0.3);
                        for (Tower t : towers) if (t.in(in[0], in[1], t.r + 1)) room = 0;
                        for (House h : l.houses) if (Math.abs(i) < 2 && p >= q.thick && h.lives(stage) && h.in(in[0], in[1], 0)) room = 0;
                    }
                }
                if (room < 2) continue;
                double v = Math.min(room, 7) + 2.5 * CastleLayout.cos(Math.atan2(dz, dx), l.neck) + 2 * Stonework.hash(st, 0, q.no, 611);
                if (best == null || v > most) { most = v; best = new int[]{st, Math.max(5, Math.min(7, room + 1))}; }
            }
            return best;
        }

        /**
         * The top of a band's great tower has come down on the side where its stair does not end, and the stones lie at its foot.
         * {@code far}: two storeys of it, where no other tower stands open.
         */
        private void corner(Tower t, int[] cut, int[] heap, boolean far) {
            double hx = 0, hz = 0;
            for (int[] c : l.cells(t, 0)) if (t.inner(c[0], c[1]) && !Kit.full(at(c[0], t.top - 1, c[1]))) { hx += c[0] - t.x; hz += c[1] - t.z; }
            double a = Math.hypot(hx, hz) < 1 ? 2 * Math.PI * l.roll(740) : Math.atan2(-hz, -hx) + 0.9 * (l.roll(741) - 0.5), deep = (far ? 9 : 5) + 3 * l.roll(742);
            for (int[] c : l.cells(t, 2)) {
                int i = c[1] * l.w + c[0];
                double side = ((c[0] - t.x) * Math.cos(a) + (c[1] - t.z) * Math.sin(a)) / t.r, rough = Stonework.patch(x0 + c[0], 0, z0 + c[1], 2, 1, 95);
                if (side < 0.2) continue;
                cut[i] = Math.min(cut[i], t.in(c[0], c[1]) ? Math.max(t.floor + 4, (int) Math.round(t.top + 2.5 - deep * (1.3 * side - 0.2) - 2 * rough)) : t.top - 2);
                if (!t.in(c[0], c[1]) && side > 0.5) heap[i] = Math.max(heap[i], (int) (1.4 + 2 * rough));
            }
        }

        /** A roof that has burnt or been stripped: every third row of its rafters stays with the ridge, charred. */
        private void rafters(House h) {
            int ax = h.x - 2, az = h.z - 2, w = h.sx() + 4, d = h.sz() + 4;
            int[] top = new int[w * d];
            int high = 0;
            for (int z = 0; z < d; z++) for (int x = 0; x < w; x++) {
                int px = ax + x, pz = az + z, y = h.y + 20;
                top[z * w + x] = -1;
                if (!l.has(px, pz) || strong(px, pz)) continue;
                boolean of = true;
                for (House o : l.houses) of &= o == h || !o.lives(stage) || !o.in(px, pz, 1);
                if (!of) continue;
                while (y > h.y + 2 && at(px, y, pz).isAir()) y--;
                BlockState b = at(px, y, pz);
                boolean roof = stairs(b) || slab(b) || b == look.tile.full().at(px, y - base, pz);
                if (y <= h.y + 2 || !roof) continue;
                top[z * w + x] = y;
                high = Math.max(high, y);
            }
            int along = 0, across = 0;   // the ridge runs where the tops stay level
            for (int z = 1; z < d; z++) for (int x = 1; x < w; x++) {
                int y = top[z * w + x], a = top[z * w + x - 1], b = top[(z - 1) * w + x];
                if (y < 0) continue;
                if (a >= 0) along += Math.abs(y - a);
                if (b >= 0) across += Math.abs(y - b);
            }
            boolean ridgeX = along <= across;
            for (int z = 0; z < d; z++) for (int x = 0; x < w; x++) {
                int y = top[z * w + x], px = ax + x, pz = az + z;
                if (y < 0) continue;
                BlockState b = at(px, y, pz);
                for (int v = y - 1; v > h.y + 2; v--) {   // what lies under the tiles
                    BlockState u = at(px, v, pz);
                    if (!(timber(u) || stairs(u) || slab(u) || u == look.tile.full().at(px, v - base, pz))) break;
                    set(px, v, pz, AIR);
                }
                boolean row = Math.floorMod((ridgeX ? x : z) - 1, 3) == 0 && Stonework.hash(x0 + px, 7, z0 + pz, 113) > 0.06;
                if (y == high && Stonework.patch(x0 + px, 0, z0 + pz, 3, 1, 115) < 0.7) b = Frame.log(B("stripped_dark_oak_log"), ridgeX ? Direction.Axis.X : Direction.Axis.Z);
                else if (!row) b = AIR;
                else if (stairs(b)) b = B("dark_oak_stairs").trySetValue(BlockStateProperties.HORIZONTAL_FACING, b.getValue(BlockStateProperties.HORIZONTAL_FACING)).trySetValue(BlockStateProperties.HALF, b.getValue(BlockStateProperties.HALF));
                else if (slab(b)) b = B("dark_oak_slab").trySetValue(BlockStateProperties.SLAB_TYPE, b.getValue(BlockStateProperties.SLAB_TYPE));
                else b = B("dark_oak_planks");
                set(px, y, pz, b);
            }
        }

        /** Whether a column belongs to a wall, a gate or a tower. */
        private boolean strong(int x, int z) {
            for (Tower t : towers) if (t.in(x, z, t.r + 1)) return true;
            for (Ward q : wards) if (!older(q, x, z) && (q.depth(x, z) < q.thick + 1 || CastleLayout.gated(q.gate, x, z, 1))) return true;
            return false;
        }

        /** Takes away what no longer hangs together with the ground. */
        private void settle() {
            int w = l.w, d = l.d, y0 = base - 28, h = k.top() + 32, n = w * d;
            boolean[] held = new boolean[n * h];
            int[] q = new int[n * h];
            int end = 0;
            for (int z = 0; z < d; z++) for (int x = 0; x < w; x++) {
                int y = Math.max(0, Math.min(l.ground(x, z), ground(x, z)) - 2 - y0), i = y * n + z * w + x;
                if (y < h) { held[i] = true; q[end++] = i; }
            }
            for (int head = 0; head < end; head++) {
                int c = q[head], x = c % w, z = c / w % d, y = c / n;
                for (int s = 0; s < 27; s++) {   // edges hold too: the steps of a stair past a loophole
                    int nx = x + s % 3 - 1, nz = z + s / 3 % 3 - 1, ny = y + s / 9 - 1;
                    if (Math.abs(nx - x) + Math.abs(nz - z) + Math.abs(ny - y) > 2) continue;
                    if (nx < 0 || nz < 0 || ny < 0 || nx >= w || nz >= d || ny >= h) continue;
                    int i = ny * n + nz * w + nx;
                    if (held[i] || at(nx, ny + y0, nz).isAir()) continue;
                    held[i] = true;
                    q[end++] = i;
                }
            }
            for (int y = 0; y < h; y++) for (int z = 0; z < d; z++) for (int x = 0; x < w; x++)
                if (!held[y * n + z * w + x] && k.drawn(x, y + y0 - base, z) && !k.at(x, y + y0 - base, z).isAir()) set(x, y + y0, z, AIR);
            for (int y = 1; y < h - 1; y++) for (int z = 0; z < d; z++) for (int x = 0; x < w; x++) {   // no half doors
                BlockState b = k.drawn(x, y + y0 - base, z) ? k.at(x, y + y0 - base, z) : AIR;
                if (!door(b)) continue;
                boolean low = b.getValue(BlockStateProperties.DOUBLE_BLOCK_HALF) == net.minecraft.world.level.block.state.properties.DoubleBlockHalf.LOWER;
                if (!door(at(x, y + y0 + (low ? 1 : -1), z)) || low && !Kit.full(at(x, y + y0 - 1, z))) { set(x, y + y0, z, AIR); if (low && door(at(x, y + y0 + 1, z))) set(x, y + y0 + 1, z, AIR); }
            }
        }

        /** What grows on a ruin, or on the {@code broken} parts of what a band holds: grass and bushes in the yard and on the tops of the walls, vines and moss down their sides. */
        private void grow(int[] cut, boolean[] broken, boolean[] lane) {
            boolean dry = pal.arid();
            int trees = 0;
            for (int z = 2; z < l.d - 2; z++) for (int x = 2; x < l.w - 2; x++) {
                int i = z * l.w + x;
                boolean in = yard[i] != 0 && yard[i] < DITCH;
                if (cut == null ? !broken[i] || lane[i] || path[i] : !in && cut[i] == Integer.MAX_VALUE) continue;   // where a band lives only what is broken is overgrown
                int y = base + k.top() + 1;
                while (y > ground(x, z) && free(x, y - 1, z)) y--;
                BlockState under = at(x, y - 1, z);
                if (!Kit.full(under) || !free(x, y, z)) continue;
                double u = Stonework.hash(x0 + x, y, z0 + z, 107), p = Stonework.patch(x0 + x, 0, z0 + z, 4, 1, 109);
                boolean earth = EARTH.contains(under.getBlock());
                if (dry) { if (earth && u < 0.05) set(x, y, z, B("dead_bush")); continue; }
                if (cut == null && yard[i] == 0 && trees < 3 && u < 0.12 && y <= ground(x, z) + 1 && young(x, y, z)) { trees++; continue; }
                if (earth) {
                    if (u < 0.3 * p + 0.05) set(x, y, z, B(u < 0.03 ? "fern" : "short_grass"));
                    else if (p > 0.8 && u > 0.8 && !path[i]) set(x, y, z, B(pal.wood().equals("bamboo") || pal.wood().equals("cherry") ? "oak_leaves" : pal.wood() + "_leaves").trySetValue(BlockStateProperties.PERSISTENT, true));
                } else if (p < 0.4 * pal.wet() && u < 0.6 && !path[i] && !step(x, y, z)) set(x, y, z, B("moss_carpet"));
                // vines from the top down the face
                if (!earth && u > 1 - 0.3 * pal.wet()) for (Direction o : Frame.SIDES) {
                    int vx = x + o.getStepX(), vz = z + o.getStepZ(), n = 1 + (int) (5 * p);
                    for (int v = y - 1; v > y - 1 - n && v >= ground(vx, vz) && free(vx, v, vz) && Kit.full(at(x, v, z)); v--)
                        set(vx, v, vz, B("vine").trySetValue(switch (o) { case NORTH -> BlockStateProperties.SOUTH; case SOUTH -> BlockStateProperties.NORTH; case EAST -> BlockStateProperties.WEST; default -> BlockStateProperties.EAST; }, true));
                }
            }
        }

        /** Whether one steps up here from a block lower: a carpet on it would make the step too high. */
        private boolean step(int x, int y, int z) {
            for (Direction o : Frame.SIDES) if (!Kit.full(at(x + o.getStepX(), y - 1, z + o.getStepZ())) && free(x + o.getStepX(), y, z + o.getStepZ())) return true;
            return false;
        }

        /** A young tree or bush of a few leaves that has taken root in the rubble; false where it has no room. */
        private boolean young(int x, int y, int z) {
            int h = 1 + (int) (2.6 * Stonework.hash(x0 + x, 5, z0 + z, 163));
            for (int b = -1; b <= 1; b++) for (int a = -1; a <= 1; a++) for (int v = h - 1; v <= h + 1; v++) if (!free(x + a, y + v, z + b) || path[(z + b) * l.w + x + a]) return false;
            for (int v = 0; v < h; v++) if (!free(x, y + v, z)) return false;
            String wood = pal.wood().equals("bamboo") || pal.wood().equals("cherry") || pal.wood().equals("spruce") && Stonework.hash(x0 + x, 6, z0 + z, 163) < 0.6 ? "birch" : pal.wood();
            BlockState leaf = B(wood + "_leaves").trySetValue(BlockStateProperties.PERSISTENT, true);
            set(x, y - 1, z, B("rooted_dirt"));
            for (int v = 0; v < h; v++) set(x, y + v, z, B(wood + "_log"));
            for (int b = -1; b <= 1; b++) for (int a = -1; a <= 1; a++) for (int v = h - 1; v <= h; v++)
                if ((a != 0 || b != 0 || v == h) && (a == 0 || b == 0 || v < h && Stonework.hash(x + a, v, z + b, 165) < 0.5)) set(x + a, y + v, z + b, leaf);
            set(x, y + h + 1, z, leaf);
            return true;
        }

        // ================================================================================================= posts

        private final List<CastleGuards.Post> posts = new ArrayList<>();

        private void post(CastleGuards.Where w, int x, int y, int z) {
            if (l.has(x, z) && free(x, y, z) && free(x, y + 1, z) && Kit.full(at(x, y - 1, z))) posts.add(new CastleGuards.Post(w, x0 + x, y, z0 + z));
        }

        /** Where guards stand, the most important posts first. */
        private void posts() {
            Ward q = wards.get(wards.size() - 1);
            Gate t = q.gate;
            Direction r = t.out.getClockWise();
            int in = q.edge == Edge.CURTAIN ? -8 : -3;
            yardPost(q, t.x + t.out.getStepX() * (in - 4), t.z + t.out.getStepZ() * (in - 4));
            for (int a : new int[]{1, -1}) post(CastleGuards.Where.GATE, t.x + r.getStepX() * a + t.out.getStepX() * in, ground(t.x + t.out.getStepX() * in, t.z + t.out.getStepZ() * in), t.z + r.getStepZ() * a + t.out.getStepZ() * in);
            for (Tower e : towers) if (e.great) post(CastleGuards.Where.TOWER, e.x + 1, e.top, e.z + 1);
            for (Ward o : wards) {
                if (o.edge != Edge.CURTAIN) continue;
                for (Flight e : o.flights) for (int i = 4; i < 30; i += 12) { int st = Math.floorMod(e.s0() + e.dir() * (e.n() + i), o.stations); Side s = null; for (Side c : o.sides) if (st >= c.first() && st < c.first() + c.n()) s = c; int[] c = CastleLayout.at(o, s, st, 1.6); if (deck(o, c[0], c[1], o.walk[st])) post(CastleGuards.Where.WALL, c[0], o.walk[st], c[1]); }
            }
            for (int i = 0; i < 6; i++) { Ward o = wards.get(i % wards.size()); int[] b = o.box(); yardPost(o, b[0] + 8 + l.pick(800 + i, Math.max(1, b[2] - b[0] - 16)), b[1] + 8 + l.pick(820 + i, Math.max(1, b[3] - b[1] - 16))); }
        }

        /** A post at the free place of a yard nearest to a column, with room for a golem. */
        private void yardPost(Ward q, int x, int z) {
            for (int r = 0; r < 9; r++) for (int b = -r; b <= r; b++) for (int a = -r; a <= r; a++) {
                if (Math.max(Math.abs(a), Math.abs(b)) != r) continue;
                int px = x + a, pz = z + b, y = ground(px, pz);
                if (!l.has(px, pz) || q.depth(px, pz) < q.thick + 2) continue;
                boolean ok = true;
                for (int j = -1; j <= 1; j++) for (int i = -1; i <= 1; i++) for (int v = 0; v < 3; v++) ok &= free(px + i, y + v, pz + j) || v == 0 && ground(px + i, pz + j) == y + 1;
                if (!ok) continue;
                post(CastleGuards.Where.YARD, px, y, pz);
                return;
            }
        }

        // ------------------------------------------------------------------------------------------------- blocks

        void set(int x, int y, int z, BlockState b) {
            k.set(x, y - base, z, b);
        }

        BlockState at(int x, int y, int z) {
            if (k.drawn(x, y - base, z)) return k.at(x, y - base, z);
            return y < ground(x, z) ? B("dirt") : AIR;
        }

        boolean free(int x, int y, int z) { return at(x, y, z).isAir(); }

        /** Whether nothing touches a block, not even with an edge: the slabs of a roof that runs aslant do no more than that. */
        private boolean alone(int x, int y, int z) {
            for (int b = -1; b <= 1; b++) for (int c = -1; c <= 1; c++) for (int a = -1; a <= 1; a++) {
                int n = Math.abs(a) + Math.abs(b) + Math.abs(c);
                if (n > 0 && n < 3 && !free(x + a, y + b, z + c)) return false;
            }
            return true;
        }

        /** Level of the ground as the castle has made it. */
        int ground(int x, int z) { return land[Math.max(0, Math.min(l.d - 1, z)) * l.w + Math.max(0, Math.min(l.w - 1, x))]; }

        /** The other stone of the country: what a part raised or mended later is built of. */
        private final Palette other = second(l.pal);
        /** The stone of the part just drawn, that of its later upper part, the row where that starts, and rows of squared stone. */
        private Palette own = l.pal, late = other;
        private int raised = Integer.MAX_VALUE;
        private int[] courses = {};
        private final int plinth = l.wealth == 0 ? 1 : 2 + l.pick(83, 3);

        private void phase(Palette own, int raised, int... courses) {
            this.own = own;
            this.late = own == other ? pal : other;
            this.raised = raised;
            this.courses = courses;
        }

        /** Masonry at a place; {@code foot}: level of the ground before it, {@code out}: the side it looks to. */
        BlockState stone(int x, int y, int z, int foot, Direction out, boolean squared, Stonework.Form form) {
            int above = Math.max(0, y - foot), wx = x0 + x, wz = z0 + z;
            double damp = Stonework.damp(pal, above, out, false, l.water && above < 4 ? above : 99) * (0.4 + 0.7 * age);
            if (above > 2 && Stonework.patch(wx, Math.floorDiv(y, 7), wz, 2, 1, 77) < 0.08) damp += 0.4 * pal.wet();   // where the rain runs down
            double wear = Stonework.wear(age, 0.25 * l.wealth, squared || above < 2);
            if (wild && !squared && form == Stonework.Form.FULL && above > 3 && Stonework.patch(wx, y, wz, 3, 3, 111) < 0.03) return look.board;
            Palette p = own;
            // a part raised later begins at an uneven row; a breach mended is a patch of the other stone
            if (y >= raised && y >= raised + (int) (2.4 * Stonework.patch(wx, 0, wz, 3, 1, 61))) p = late;
            else if (above > 1 && age > 0.4 && Stonework.patch(wx, y, wz, 5, 4, 63) < 0.05) p = late;
            if (!squared) {   // the foot is of large squared stones, more of them the lower
                for (int c : courses) squared |= y == c;
                squared |= above < plinth && Stonework.hash(wx >> 1, y, wz >> 1, 65) < 0.95 - 0.18 * above;
                if (squared) p = own;
            }
            boolean band = bands && !squared && !bare && above > 1 && Math.floorMod(y, 5) == 0;
            return Stonework.block(p, band ? Stonework.Use.BRICK : squared ? Stonework.Use.DRESSED : Stonework.Use.RUBBLE, form, wx, y, wz, squared && above < 2 ? above : 5, damp, wear);
        }

        BlockState stone(int x, int y, int z, int foot, Direction out) { return stone(x, y, z, foot, out, false, Stonework.Form.FULL); }

        Direction way(double dx, double dz) { return Math.abs(dx) > Math.abs(dz) ? dx > 0 ? Direction.EAST : Direction.WEST : dz > 0 ? Direction.SOUTH : Direction.NORTH; }

        Direction out(Side e) { return way(CastleLayout.N[e.k()][0], CastleLayout.N[e.k()][1]); }

        /** Lowest ground on and round a column, before anything was built. */
        int low(int x, int z) {
            int m = 999;
            for (int b = -1; b <= 1; b++) for (int a = -1; a <= 1; a++) m = Math.min(m, Math.min(l.ground(x + a, z + b), ground(x + a, z + b)));
            return m;
        }

        // ================================================================================================= ground

        /** Levels of yards and ditch, and what they are covered with. */
        void ground() {
            int w = l.w, d = l.d;
            float[] h = new float[w * d], lo = new float[w * d], hi = new float[w * d];
            for (int i = 0; i < h.length; i++) h[i] = l.g[i];
            for (Ward q : wards) { int[] b = q.box(); for (int z = b[1]; z <= b[3]; z++) for (int x = b[0]; x <= b[2]; x++) if (l.has(x, z) && q.in(x, z)) yard[z * w + x] = (byte) Math.max(yard[z * w + x], q.no + 1); }
            Ward front = wards.get(wards.size() - 1);
            for (int z = 0; z < d; z++) for (int x = 0; x < w; x++) if (fore(front, x, z, 0)) yard[z * w + x] = (byte) (front.no + 1);
            for (int r = 0; r < 4; r++) {
                float[] n = h.clone();
                for (int z = 1; z < d - 1; z++) for (int x = 1; x < w - 1; x++) {
                    int i = z * w + x;
                    if (yard[i] == 0) continue;
                    float s = 0;
                    int m = 0;
                    for (int b = -1; b <= 1; b++) for (int a = -1; a <= 1; a++) if (yard[i + b * w + a] != 0) { s += h[i + b * w + a]; m++; }
                    n[i] = s / m;
                }
                h = n;
            }
            Arrays.fill(lo, -999);
            Arrays.fill(hi, 999);
            for (House t : l.houses) if (t.lives(stage)) for (int z = t.z - 1; z <= t.z + t.sz(); z++) for (int x = t.x - 1; x <= t.x + t.sx(); x++) pin(lo, hi, x, z, t.y);
            for (Tower t : towers) if (!t.gate) for (int[] c : l.cells(t, 1)) if (yard[c[1] * w + c[0]] != 0 && (t.ward == null || t.ward.depth(c[0], c[1]) > t.ward.thick)) pin(lo, hi, c[0], c[1], t.floor);
            for (Ward q : wards) {
                Gate t = q.gate;
                Direction r = t.out.getClockWise();
                for (int o = q.edge == Edge.CURTAIN ? -8 : -2; o <= 4; o++) for (int a = -t.half - 1; a <= t.half + 1; a++) pin(lo, hi, t.x + r.getStepX() * a + t.out.getStepX() * o, t.z + r.getStepZ() * a + t.out.getStepZ() * o, t.y);
                for (Flight e : q.flights) for (int i = -2; i <= 0; i++) for (int p = 0; p < 3; p++) { int[] c = CastleLayout.at(q, e.side(), e.s0() + e.dir() * i, q.thick + 0.3 + p); pin(lo, hi, c[0], c[1], e.y()); }
            }
            for (House t : l.houses) if (t.lives(stage) && t.use != Use.WELL) {   // before a door the ground lies as high as the floor, whatever stands beside it
                Direction o = t.front;
                for (int z = t.z; z < t.z + t.sz(); z++) for (int x = t.x; x < t.x + t.sx(); x++) {
                    int px = x + o.getStepX(), pz = z + o.getStepZ();
                    if (t.in(px, pz, 0)) continue;
                    boolean other = false;
                    for (House v : l.houses) other |= v != t && v.lives(stage) && v.in(px, pz, 0);
                    if (!other) pin(lo, hi, px, pz, t.y);
                }
            }
            for (int z = 0; z < d; z++) for (int x = 0; x < w; x++) if (fore(front, x, z, 0)) pin(lo, hi, x, z, front.gate.y);
            // away from what is fixed the ground may rise and fall by half a block each step, by a whole one where there is no room for that
            float[] low = lo.clone(), high = hi.clone();
            slopes(lo, hi, 0.5f);
            slopes(low, high, 1);
            for (int i = 0; i < h.length; i++) if (yard[i] != 0) land[i] = (short) Math.round(lo[i] <= hi[i] ? Math.max(lo[i], Math.min(hi[i], h[i])) : low[i] <= high[i] ? Math.max(low[i], Math.min(high[i], (lo[i] + hi[i]) / 2)) : (lo[i] + hi[i]) / 2);
            for (Ward q : wards) {   // the way before the gate
                Gate t = q.gate;
                Direction r = t.out.getClockWise();
                for (int o = 0; o <= (fore(q, t.x + t.out.getStepX() * MOAT, t.z + t.out.getStepZ() * MOAT, 0) ? MOAT + FORE + 2 : 4); o++) for (int a = -t.half - 1; a <= t.half + 1; a++) { if (o > 4 && o < MOAT) continue; int x = t.x + r.getStepX() * a + t.out.getStepX() * o, z = t.z + r.getStepZ() * a + t.out.getStepZ() * o; if (l.has(x, z)) land[z * w + x] = (short) t.y; }
            }
            for (int z = 0; z < d; z++) for (int x = 0; x < w; x++) {
                int o = yard[z * w + x] == 0 ? 0 : land[z * w + x] - l.g[z * w + x], m = Math.abs(o);
                int[] to = o < 0 ? dug : filled;
                if (m > to[0]) { to[0] = m; to[1] = x0 + x; to[2] = z0 + z; }
            }
            Ward last = wards.get(wards.size() - 1);
            if (ditched(last)) ditch(last);
            around(last);
            cover();
        }

        /** Spreads the lowest and the highest level out from the columns where both are the same. */
        private void slopes(float[] lo, float[] hi, float by) {
            int w = l.w, d = l.d;
            for (int pass = 0; pass < 2; pass++) {
                for (int z = 1; z < d - 1; z++) for (int x = 1; x < w - 1; x++) { int i = z * w + x; if (lo[i] == hi[i]) continue; lo[i] = Math.max(lo[i], Math.max(lo[i - 1], lo[i - w]) - by); hi[i] = Math.min(hi[i], Math.min(hi[i - 1], hi[i - w]) + by); }
                for (int z = d - 2; z > 0; z--) for (int x = w - 2; x > 0; x--) { int i = z * w + x; if (lo[i] == hi[i]) continue; lo[i] = Math.max(lo[i], Math.max(lo[i + 1], lo[i + w]) - by); hi[i] = Math.min(hi[i], Math.min(hi[i + 1], hi[i + w]) + by); }
            }
        }

        private void pin(float[] lo, float[] hi, int x, int z, int y) {
            if (!l.has(x, z)) return;
            lo[z * l.w + x] = y;
            hi[z * l.w + x] = y;
        }

        /** Marks of {@link #yard} outside the walls. */
        private static final byte DITCH = 50, WAY = 51;

        /** A ditch before the sides that look to level ground; it runs out where the ground falls away by itself. */
        private void ditch(Ward q) {
            int[] b = q.box();
            boolean wetDitch = l.water;
            int rim = Integer.MAX_VALUE;
            List<int[]> all = new ArrayList<>();
            for (int z = b[1] - MOAT; z <= b[3] + MOAT; z++) for (int x = b[0] - MOAT; x <= b[2] + MOAT; x++) {
                if (!l.has(x, z) || yard[z * l.w + x] != 0) continue;
                double p = -q.depth(x, z);
                if (p <= BERM || p >= MOAT || l.wet[z * l.w + x]) continue;
                boolean bank = false;   // a dam stays between the ditch and open water
                for (int j = -3; j <= 3; j++) for (int i = -3; i <= 3; i++) bank |= l.has(x + i, z + j) && l.wet[(z + j) * l.w + x + i];
                if (bank) continue;
                Side e = q.side(x, z);
                double turn = Math.cos(CastleLayout.angle(e.k()) - l.neck);
                if (turn < (wetDitch ? -2 : 0.25)) continue;
                int foot = l.ground(x - (int) Math.round(p * CastleLayout.N[e.k()][0] / CastleLayout.len(e.k())), z - (int) Math.round(p * CastleLayout.N[e.k()][1] / CastleLayout.len(e.k())));
                if (l.ground(x, z) < foot - 3 - p * 0.35 || l.ground(x, z) > foot + 9) continue;
                boolean older = false;
                for (Tower t : towers) older |= t.in(x, z, t.r + 1);
                if (older) continue;
                rim = Math.min(rim, l.ground(x, z));
                int deep = (int) Math.min(4, 1.3 * Math.min(p - BERM + 0.6, MOAT - p + 0.4));
                all.add(new int[]{x, z, deep});
            }
            for (int[] c : all) {
                int i = c[1] * l.w + c[0];
                land[i] = (short) (wetDitch ? Math.min(l.g[i], rim - c[2]) : l.g[i] - c[2]);
                yard[i] = DITCH;
            }
            if (wetDitch) for (int[] c : all) for (int y = land[c[1] * l.w + c[0]]; y < rim - 1; y++) set(c[0], y, c[1], B("water"));
        }

        /** The rock of the country as it looks out of the ground. */
        private String rock(double u) {
            return switch (pal.rock()) {
                case LIMESTONE -> u < 0.6 ? "calcite" : "diorite";
                case SANDSTONE -> pal.stone().equals("red_sandstone") ? "red_sandstone" : "sandstone";
                case VOLCANIC -> u < 0.7 ? "tuff" : "smooth_basalt";
                case GRANITE -> u < 0.7 ? "granite" : "andesite";
                default -> u < 0.55 ? "stone" : u < 0.8 ? "andesite" : pal.wet() > 0.3 ? "mossy_cobblestone" : "cobblestone";
            };
        }

        /**
         * The ground before the walls: rock that looks out where it is steep, stones fallen from the wall and nettles at its foot,
         * the path of the watch along it, stumps of the trees that were cut so that nobody comes near unseen.
         */
        private void around(Ward last) {
            boolean soft = pal.rock() == com.github.xandergos.terraindiffusionmc.pipeline.BiomeClassifier.Province.SOFT_SEDIMENT;
            // outcrops, one at most in every square of eight blocks
            if (!soft) for (int j = 0; j < l.d / 8; j++) for (int i = 0; i < l.w / 8; i++) {
                double u = Stonework.hash(i, 1, j, 141);
                int cx = 8 * i + (int) (8 * Stonework.hash(i, 2, j, 141)), cz = 8 * j + (int) (8 * Stonework.hash(i, 3, j, 141));
                if (!l.has(cx - 5, cz - 5) || !l.has(cx + 5, cz + 5) || l.wet[cz * l.w + cx]) continue;
                double p = last.depth(cx, cz), steep = Math.max(Math.abs(l.ground(cx + 3, cz) - l.ground(cx - 3, cz)), Math.abs(l.ground(cx, cz + 3) - l.ground(cx, cz - 3))) / 6.0;
                if (p > -4 || p < -40 || u > 0.1 + 0.55 * Math.min(1.1, steep) * (1 + p / 60) || Math.abs(last.gate.a(cx, cz)) < 8 && last.gate.o(cx, cz) > 0) continue;
                double r = 1.2 + 2 * Stonework.hash(i, 4, j, 141);
                int cy = l.ground(cx, cz);
                for (int z = cz - 4; z <= cz + 4; z++) for (int x = cx - 4; x <= cx + 4; x++) {
                    int q = z * l.w + x, g = land[q];
                    if (yard[q] != 0 || l.wet[q] || last.depth(x, z) > -3) continue;
                    int to = g - 2, from = g;
                    for (int y = g - 2; y < g + 4; y++) {
                        double dx = x - cx, dy = (y - cy + 0.8) * 1.3, dz = z - cz, rough = 0.75 + 0.5 * Stonework.patch(x0 + x, y, z0 + z, 2, 2, 143);
                        if (dx * dx + dy * dy + dz * dz < r * r * rough * rough) { to = y; from = Math.min(from, y); }
                    }
                    if (to < g ? to < g - 1 : from > g + 1) continue;   // under the turf, or high over the slope below
                    for (int y = Math.min(from, g - 1); y <= to; y++) set(x, y, z, B(rock(Stonework.patch(x0 + x, y, z0 + z, 3, 2, 145))));
                }
            }
            for (int z = 2; z < l.d - 2; z++) for (int x = 2; x < l.w - 2; x++) {
                int i = z * l.w + x, g = land[i];
                if (yard[i] != 0 || l.wet[i] || k.drawn(x, g - 1 - base, z) || k.drawn(x, g - base, z)) continue;
                double p = -1e9;
                for (Ward q : wards) p = Math.max(p, q.depth(x, z));
                if (p > -0.5 || p < -26 || Math.abs(last.gate.a(x, z)) < 4 && last.gate.o(x, z) > 0) continue;
                double u = Stonework.hash(x0 + x, 0, z0 + z, 147), n = Stonework.patch(x0 + x, 0, z0 + z, 4, 1, 149), steep = Math.max(Math.abs(l.ground(x + 1, z) - l.ground(x - 1, z)), Math.abs(l.ground(x, z + 1) - l.ground(x, z - 1))) / 2.0;
                String top = null, on = null;
                if (p > -5 && p < -2.2 && n < 0.62 && steep < 0.8 && last.edge == Edge.CURTAIN) top = u < 0.55 ? "dirt_path" : u < 0.8 ? "coarse_dirt" : "gravel";   // the watch goes its round
                else if (p > -9 && u < (0.32 + p * 0.03) * (0.5 + n)) top = u < 0.04 ? rock(n) : u < 0.14 ? "gravel" : "coarse_dirt";
                else if (steep > 0.9 && n < 0.35 && !soft) top = u < 0.5 ? "gravel" : rock(u);
                if ("gravel".equals(top) && !Kit.full(at(x, g - 2, z))) top = "coarse_dirt";
                if (top != null && !(top.equals("dirt_path") && ground(x, z) != g)) set(x, g - 1, z, B(top));
                boolean earth = top == null || top.equals("coarse_dirt");
                if (!arid && earth && steep < 1.5) {
                    double nettles = p > -4 ? 0.3 * n : p > -12 ? 0.10 * n : 0.03;
                    double v = Stonework.hash(x0 + x, 3, z0 + z, 151);
                    if (v < nettles) on = v < 0.25 * nettles ? "fern" : v < 0.32 * nettles && p > -5 ? "bush" : "short_grass";
                    else if (pal.wooded() && p < -9 && Stonework.hash(x0 + x, 4, z0 + z, 153) < 0.006) { set(x, g, z, look.log); continue; }   // a stump
                } else if (arid && earth && Stonework.hash(x0 + x, 3, z0 + z, 151) < 0.02) { on = "dead_bush"; if (top == null) set(x, g - 1, z, B("coarse_dirt")); }
                else if (top != null && !top.equals("dirt_path") && u > 0.0 && u < 0.03 && p > -7) { set(x, g, z, bottom(stone(x, g, z, g, null, false, Stonework.Form.SLAB))); continue; }
                if (on != null && Kit.full(at(x, g - 1, z))) {
                    if (top == null) set(x, g - 1, z, B("grass_block"));
                    set(x, g, z, B(on));
                }
            }
        }

        /** Surface of yards, ditch and the made-up ground under them. */
        private void cover() {
            int w = l.w;
            for (int z = 1; z < l.d - 1; z++) for (int x = 1; x < w - 1; x++) {
                int i = z * w + x, y = land[i], g = l.g[i];
                if (yard[i] == 0 && y == g) continue;
                for (int v = Math.min(g - 1, y - 1); v < y; v++) set(x, v, z, v == y - 1 ? surface(x, z, i) : B(arid ? "packed_mud" : "coarse_dirt"));
                for (int v = y; v < Math.max(g, y) + 3; v++) if (!k.drawn(x, v - base, z)) set(x, v, z, AIR);
            }
        }

        /** What people have trodden or laid there: stones on the ways, bare earth in the open, grass along the edges. */
        private BlockState surface(int x, int z, int i) {
            int wx = x0 + x, wz = z0 + z;
            double h = Stonework.hash(wx, 0, wz, 41), p = Stonework.patch(wx, 0, wz, 5, 1, 43);
            if (yard[i] == DITCH) return B(l.water ? h < 0.5 ? "gravel" : "mud" : h < 0.25 ? "gravel" : h < 0.4 ? "coarse_dirt" : arid ? "packed_mud" : "grass_block");
            double way = 99, deep = 99;
            for (Ward q : wards) {
                Gate t = q.gate;
                int o = t.o(x, z), a = Math.abs(t.a(x, z));
                if (o <= 12 && o >= -11) way = Math.min(way, a - t.half + (o < -7 ? 0.7 * (-7 - o) : 0));
                double m = q.depth(x, z);
                if (m >= 0) deep = Math.min(deep, m - q.thick);
            }
            for (House t : l.houses) if (t.lives(stage)) {
                int fx = x - t.front.getStepX() * 2, fz = z - t.front.getStepZ() * 2;
                if (t.in(fx, fz, 0) && !t.in(x, z, 0)) way = Math.min(way, 0.6);
                if (t.use == Use.WELL) way = Math.min(way, Math.hypot(x - t.x - t.sx() / 2.0, z - t.z - t.sz() / 2.0) - 3.5);
            }
            if (ruin) way += 1.5;
            if (way < 1 + p) return h < 0.16 ? B("gravel") : h < 0.62 ? pal.rubble() : h < 0.74 ? pal.dressed() : B(arid ? "packed_mud" : h < 0.86 ? pal.wet() > 0.3 ? "mossy_cobblestone" : "cobblestone" : "coarse_dirt");
            double worn = 1.6 - 0.35 * Math.min(way, 6) + (deep < 2 ? -0.5 : 0) + 1.3 * (p - 0.5) - (ruin ? 1.2 : 0);
            if (arid) return B(h < 0.5 ? "packed_mud" : h < 0.8 ? "coarse_dirt" : pal.stone().contains("sand") ? "sandstone" : "gravel");
            return worn > 0.35 ? B(h < 0.45 ? "dirt_path" : h < 0.8 ? "coarse_dirt" : "gravel") : B(h < 0.12 ? "coarse_dirt" : h < 0.2 ? "podzol" : "grass_block");
        }

        // ================================================================================================= walls

        /** Rhythm of the battlements: blocks of a merlon and its gap. */
        private int[] rhythm() {
            return switch (pal.tradition()) { case DESERT, SAVANNA -> new int[]{1, 1}; case HIGHLAND, TROPICS -> new int[]{3, 1}; case COAST, STEPPE -> new int[]{2, 1}; default -> l.roll(82) < 0.5 ? new int[]{2, 2} : new int[]{2, 1}; };
        }

        /** No bands of brick just now: battlements. */
        private boolean bare;

        void battlement(int x, int y, int z, int foot, Direction out, int n) {
            int[] m = rhythm();
            if (n < 0) n += 1000 * (m[0] + m[1]);
            bare = true;
            set(x, y, z, stone(x, y, z, foot, out));
            if (Math.floorMod(n, m[0] + m[1]) >= m[0]) { set(x, y + 1, z, AIR); bare = false; return; }
            set(x, y + 1, z, stone(x, y + 1, z, foot, out));
            if (arid && Math.floorMod(n, 4) == 0) set(x, y + 2, z, bottom(stone(x, y + 2, z, foot, out, false, Stonework.Form.SLAB)));
            bare = false;
        }

        /** Whether an older ward still standing holds the column. */
        private boolean older(Ward q, int x, int z) {
            for (Ward o : wards) if (o != q && o.no < q.no && o.in(x, z)) return true;
            return false;
        }

        /** Number of a column of the front in the rhythm of the battlements; on slanting sides it follows the shifts. */
        private int beat(Ward q, Side e, int st, int x, int z) {
            int[] n = CastleLayout.N[e.k()];
            return (e.k() & 3) == 0 ? st - e.first() + 1 : Math.floorMod(q.c[e.k()] - n[0] * (x - q.ax) - n[1] * (z - q.az), CastleLayout.RUN);
        }

        /** Stations that carry a buttress, two or three blocks wide. */
        private boolean[] piers(Ward q) {
            boolean[] r = new boolean[q.stations];
            if (arid || l.roll(84 + q.no) < 0.35) return r;
            int gap = 9 + l.pick(86 + q.no, 4), wide = 2 + l.pick(88 + q.no, 2);
            for (Side e : q.sides) {
                if (e.n() < 13) continue;
                int n = Math.max(1, (e.n() - 4) / gap), off = (e.n() - (n - 1) * gap - wide) / 2;
                for (int i = 0; i < n; i++) for (int j = 0; j < wide; j++) r[Math.min(q.stations - 1, e.first() + off + i * gap + j)] = true;
            }
            return r;
        }

        private void walkSpots(Ward q) {
            int[] b = q.box();
            for (int z = b[1]; z <= b[3]; z++) for (int x = b[0]; x <= b[2]; x++) {
                double p = q.depth(x, z);
                if (p < 0 || p >= q.thick || older(q, x, z)) continue;
                int st = q.station(x, z), y = q.walk[st];
                if (p < 1) deepest = Math.max(deepest, y - q.high - low(x, z));
                else if (deck(q, x, z, y) && wide(q, x, z) && !gatedNear(q, x, z)) spot("wall walk " + q.no + "/" + st / 3, x, y, z);
            }
        }

        void edge(Ward q) {
            if (q.edge == Edge.CURTAIN) walkSpots(q);
            int[] b = q.box();
            Gate t = q.gate;
            boolean[] piers = q.edge == Edge.CURTAIN ? piers(q) : null;
            Palette body = q.no > 1 && l.roll(90 + q.no) < 0.4 ? other : pal;
            boolean higher = l.roll(92 + q.no) < 0.6;
            int over = 2 + l.pick(94 + q.no, 3);
            for (int z = b[1] - 3; z <= b[3] + 3; z++) for (int x = b[0] - 3; x <= b[2] + 3; x++) {
                if (!l.has(x, z)) continue;
                double p = q.depth(x, z);
                if (p < -2 || p >= q.thick + 1 || older(q, x, z)) continue;
                boolean way = Math.abs(t.a(x, z)) <= t.half && Math.abs(t.o(x, z)) < 8;
                if (q.edge != Edge.CURTAIN) { if (p >= 0 && p < 1 && !way) fence(q, x, z); continue; }
                Side e = q.side(x, z);
                int st = q.station(e, x, z), y1 = q.walk[st], g = ground(x, z);
                Direction o = out(e);
                phase(body, higher && Stonework.patch(st, 0, q.no, 15, 1, 67) < 0.5 ? y1 - over : Integer.MAX_VALUE, l.wealth > 0 ? y1 - 1 : -99);
                if (p < 0 && p >= -1.01 && piers[st] && !way && !gatedNear(q, x, z) && ground(x, z) > y1 - 13 && ground(x, z) < y1 - 5 && yard[z * l.w + x] != DITCH) {
                    for (int y = low(x, z) - 2; y < y1 - 2; y++) set(x, y, z, stone(x, y, z, l.ground(x, z), o, true, Stonework.Form.FULL));
                    set(x, y1 - 2, z, stair(stone(x, y1 - 2, z, 0, o, true, Stonework.Form.STAIRS), o.getOpposite(), false));
                    continue;
                }
                if (q.covered && !ruin) shelter(q, st, x, z, p, y1);
                if (p < 0) { if (!way) batter(x, z, -p, o, l.ground(x - o.getStepX() * (p < -1 ? 2 : 1), z - o.getStepZ() * (p < -1 ? 2 : 1))); continue; }
                if (p >= q.thick) { rail(q, e, st, x, z, y1, g, o); continue; }
                int foot = p < 1 ? l.ground(x + o.getStepX(), z + o.getStepZ()) : g;
                for (int y = low(x, z) - 2; y < y1; y++) set(x, y, z, stone(x, y, z, foot, p < 1 ? o : o.getOpposite()));
                for (int y = y1; y < y1 + 4; y++) set(x, y, z, AIR);
                int back = q.walk[Math.floorMod(st - 1, q.stations)], on = q.walk[Math.floorMod(st + 1, q.stations)];
                if (p < 1) { battlement(x, y1, z, foot, o, back != y1 || on != y1 ? 0 : beat(q, e, st, x, z)); continue; }   // where the wall steps, the battlements step with it and have no gap
                Direction up = e.alongX() ? e.sign() > 0 ? Direction.EAST : Direction.WEST : e.sign() > 0 ? Direction.SOUTH : Direction.NORTH;
                if (back < y1 || on < y1) set(x, y1 - 1, z, stair(stone(x, y1 - 1, z, foot, o, true, Stonework.Form.STAIRS), back < y1 ? up : up.getOpposite(), false));
                else set(x, y1 - 1, z, Stonework.hash(x0 + x, y1, z0 + z, 9) < 0.6 ? pal.dressed() : stone(x, y1 - 1, z, foot, null));
            }
        }

        /** A small box on corbels that juts out from the wall walk, open below: the latrine, as far from the gate as may be. */
        private void latrine(Ward q) {
            if (q.edge != Edge.CURTAIN) return;
            Side best = null;
            int at = 0;
            double far = 0;
            for (Side e : q.sides) {
                if ((e.k() & 3) != 0) continue;
                for (int st = e.first() + 3; st < e.first() + e.n() - 3; st++) {
                    boolean ok = true;
                    int y = q.walk[st];
                    for (int i = -3; i <= 3 && ok; i++) {
                        int[] c = CastleLayout.at(q, e, st + i, 0), v = CastleLayout.at(q, e, st + i, -2);
                        for (int p = 1; p < q.thick && Math.abs(i) < 2; p++) { int[] in = CastleLayout.at(q, e, st + i, p + 0.3); ok &= deck(q, in[0], in[1], y); }
                        ok &= q.walk[st + i] == y && !gatedNear(q, c[0], c[1]) && !gatedNear(q, v[0], v[1]) && l.has(v[0], v[1]) && ground(v[0], v[1]) < y - 5 && !older(q, v[0], v[1]);
                    }
                    if (!ok) continue;
                    int[] c = CastleLayout.at(q, e, st, 0);
                    double d = Math.hypot(c[0] - q.gate.x, c[1] - q.gate.z) + 3 * Stonework.hash(x0 + c[0], 5, z0 + c[1], 137);
                    if (d > far) { far = d; best = e; at = st; }
                }
            }
            if (best == null) return;
            Direction o = out(best);
            int y = q.walk[at];
            phase(pal, Integer.MAX_VALUE);
            int[] m = CastleLayout.at(q, best, at, 0);
            Face a = f.new Face(m[0] - o.getClockWise().getStepX(), m[1] - o.getClockWise().getStepZ(), 3, o);   // three cells wide, row 0 is the parapet
            for (int i = 0; i < 3; i++) for (int v = 1; v <= 2; v++) {
                int x = a.px(i, v), z = a.pz(i, v);
                if (i == 1 && v == 1) {
                    for (int w = low(x, z); w < y - 1; w++) if (yard[z * l.w + x] != DITCH && !free(x, w, z) && w >= l.ground(x, z)) set(x, w, z, AIR);
                    a.set(i, y - 1 - base, v, B(pal.wood().equals("bamboo") ? "jungle_trapdoor" : pal.wood() + "_trapdoor").trySetValue(BlockStateProperties.HALF, net.minecraft.world.level.block.state.properties.Half.TOP));
                    for (int w = y; w < y + 2; w++) set(x, w, z, AIR);
                } else {
                    a.set(i, y - 2 - base, v, stair(arid ? pal.rubbleStairs() : pal.dressedStairs(), Direction.SOUTH, true));
                    for (int w = y - 1; w < y + 2; w++) set(x, w, z, stone(x, w, z, y - 9, o));
                    if (i == 1) set(x, y + 1, z, AIR);
                }
                a.set(i, y + 2 - base, v, bottom(pal.dressedSlab()));
            }
            for (int w = y; w < y + 2; w++) a.set(1, w - base, 0, AIR);
            for (int i = 0; i < 3; i += 2) for (int w = y; w < y + 2; w++) set(a.px(i, 0), w, a.pz(i, 0), stone(a.px(i, 0), w, a.pz(i, 0), y - 9, o));
            for (int i = 0; i < 3; i++) a.set(i, y + 2 - base, 0, bottom(pal.dressedSlab()));
            for (int w = y - 2; w > y - 12; w--) {   // what runs down the wall below it
                int x = a.px(1, 0), z = a.pz(1, 0);
                if (free(x, w, z) || w < ground(a.px(1, 1), a.pz(1, 1)) - 1) break;
                if (Stonework.hash(x0 + x, w, z0 + z, 139) < 0.75) set(x, w, z, arid ? B("mud_bricks") : B(Stonework.hash(x0 + x, w, z0 + z, 141) < 0.5 ? "mossy_cobblestone" : "mossy_stone_bricks"));
            }
            spot("latrine " + q.no, a.px(1, 1), y, a.pz(1, 1));
        }

        /** The roof over a wall walk: it falls outwards over the battlements, on posts along the yard. */
        private void shelter(Ward q, int st, int x, int z, double p, int y1) {
            if (p < -1.01 || p < 0 && gatedNear(q, x, z) || q.gate.kind > 0 && CastleLayout.gated(q.gate, x, z, 0)) return;
            for (Tower t : towers) if (t.in(x, z)) return;
            boolean step = q.walk[Math.floorMod(st - 1, q.stations)] != y1 || q.walk[Math.floorMod(st + 1, q.stations)] != y1;
            int half = p < 0 ? 3 : p < 1 ? 4 : p < 2 && !step ? 5 : 6;
            roofed.add(new int[]{x, y1 + half / 2, z, half & 1, p >= q.thick ? st % 4 == 1 ? 2 : 1 : 0, y1});
        }

        private final List<int[]> roofed = new ArrayList<>();

        /** Sets the roofs of the wall walks once towers and gates stand. */
        private void shelters() {
            List<int[]> laid = new ArrayList<>();
            for (int[] c : roofed) {
                if (!free(c[0], c[1], c[2])) continue;
                boolean box = false;   // the latrine has a roof of its own, and the wall of a later ward runs into the gatehouse of an older one, not its roof
                for (Ward q : wards) box |= CastleLayout.gated(q.gate, c[0], c[2], 0);
                for (Spot v : spots) box |= v.name.startsWith("latrine") && Math.max(Math.abs(v.x - x0 - c[0]), Math.abs(v.z - z0 - c[2])) < 2 && c[1] < c[5] + 2;
                if (box) continue;
                BlockState b = look.tile.slab().at(c[0], c[1] - base, c[2]);
                set(c[0], c[1], c[2], c[3] == 1 ? top(b) : bottom(b));
                if (c[4] == 2) for (int y = c[5]; y < c[1]; y++) if (free(c[0], y, c[2])) set(c[0], y, c[2], look.fence);
                laid.add(c);
            }
            // (one slab alone may be left over between a wall and the round of a tower, touching nothing; older worlds keep it)
            if (later) for (int[] c : laid) if (alone(c[0], c[1], c[2])) set(c[0], c[1], c[2], AIR);
        }

        private boolean gatedNear(Ward q, int x, int z) {
            if (CastleLayout.gated(q.gate, x, z, 3)) return true;
            for (Tower t : towers) if (t.in(x, z, t.r + 2)) return true;
            return false;
        }

        /** Sloping foot of a wall, {@code far} blocks before it, where the ground does not fall away. */
        private void batter(int x, int z, double far, Direction out, int foot) {
            int g = l.ground(x, z);
            if (yard[z * l.w + x] == DITCH || land[z * l.w + x] != g || g < foot - 2 || l.wet[z * l.w + x]) return;
            int high = far <= 1 ? 2 : 0;
            for (int y = g - 2; y < g + high; y++) set(x, y, z, stone(x, y, z, g, out));
            set(x, g + high, z, stair(stone(x, g + high, z, g, out, false, Stonework.Form.STAIRS), out.getOpposite(), false));
        }

        /** The inner edge of the wall walk: boards on brackets with a rail. */
        private void rail(Ward q, Side e, int st, int x, int z, int y1, int g, Direction o) {
            if (g > y1 - 4) return;
            boolean wood = !arid;
            set(x, y1 - 1, z, top(wood ? look.boardSlab : pal.rubbleSlab()));
            if (st % 4 == 1) set(x, y1 - 2, z, stair(wood ? look.bracket : pal.rubbleStairs(), o, true));
            for (int y = y1; y < y1 + 3; y++) set(x, y, z, AIR);
            set(x, y1, z, wood ? look.fence : pal.rubbleWall());
        }

        /** Palisade or low wall of a yard. */
        private void fence(Ward q, int x, int z) {
            int g = ground(x, z), st = q.station(x, z), foot = low(x, z);
            if (q.edge == Edge.PALISADE) {
                int h = 3 + (Stonework.hash(x0 + x, 3, z0 + z, 5) < 0.4 ? 1 : 0);
                for (int y = foot - 2; y < g + h; y++) set(x, y, z, look.log);
                set(x, g + h, z, look.fence);
                return;
            }
            Direction o = out(q.side(x, z));
            boolean pier = st % 6 == 0;
            for (int y = foot - 2; y < g + 2; y++) set(x, y, z, stone(x, y, z, l.ground(x, z), o, pier, Stonework.Form.FULL));
            set(x, g + 2, z, pier ? stone(x, g + 2, z, foot, o, true, Stonework.Form.FULL) : bottom(Stonework.coping(pal, x0 + x, g + 2, z0 + z, Stonework.damp(pal, 1, null, false, 99), age)));
        }

        /** Stairs against the inner face of the wall. */
        void flight(Ward q, Flight e) {
            Side s = e.side();
            Direction up = s.alongX() ? s.sign() * e.dir() > 0 ? Direction.EAST : Direction.WEST : s.sign() * e.dir() > 0 ? Direction.SOUTH : Direction.NORTH, o = out(s);
            int[] b = q.box();
            for (int i = -3; i < 0; i++) for (int p = 0; p < 3; p++) { int[] c = CastleLayout.at(q, s, e.s0() + e.dir() * i, q.thick + 0.3 + p); free(c[0], c[1]); }
            for (int z = b[1]; z <= b[3]; z++) for (int x = b[0]; x <= b[2]; x++) {
                double p = q.depth(x, z);
                if (p < q.thick || p >= q.thick + 3 || q.side(x, z) != s) continue;
                int i = e.step(q.station(s, x, z)), y1 = q.walk[q.station(s, x, z)];
                if (i < 0) continue;
                boolean edge = p >= q.thick + 2;   // a low stone edge beside the steps
                int y = Math.min(y1, e.y() + i);   // walking level before the step
                if (edge) {
                    if (i < 2 || i > e.n()) continue;
                    if (y1 - y > 3) continue;
                    y = y1;
                    if (i > e.n()) continue;
                }
                if (edge) continue;
                free(x, z);
                int g = low(x, z);
                for (int v = g - 1; v < y; v++) set(x, v, z, stone(x, v, z, ground(x, z), o.getOpposite()));
                for (int v = y; v < y1 + 3; v++) if (i < e.n() || v >= y1) { if (v < y + 4 || i >= e.n()) set(x, v, z, AIR); }
                if (i < e.n()) set(x, y, z, stair(stone(x, y, z, g, o, true, Stonework.Form.STAIRS), up, false));
                else set(x, y1 - 1, z, pal.dressed());
                if (i > e.n() || i == e.n() && p >= q.thick + 1) set(x, y1, z, i == e.n() && p < q.thick + 1 ? AIR : arid ? pal.rubbleWall() : look.fence);
                if (i == e.n() + 1 && p < q.thick + 1) set(x, y1, z, arid ? pal.rubbleWall() : look.fence);
            }
        }

        // ================================================================================================= towers

        private int rad(Tower t, int y) { return t.taper && y > t.floor + (t.top - t.floor) * 0.55 ? t.r - 1 : t.r; }

        /** Batter round a tower. */
        void foot(Tower t) {
            for (int ring = 1; ring <= 2; ring++) for (int[] c : l.cells(t, ring)) {
                if (t.in(c[0], c[1], t.r + ring - 1) || !l.has(c[0], c[1]) || yard[c[1] * l.w + c[0]] != 0) continue;
                boolean way = false;
                for (Ward q : wards) way |= Math.abs(q.gate.a(c[0], c[1])) <= q.gate.half + 1 && Math.abs(q.gate.o(c[0], c[1])) < 12;
                if (!way) batter(c[0], c[1], ring, way(c[0] - t.x, c[1] - t.z), l.ground(t.x + (c[0] - t.x) * t.r / (t.r + ring), t.z + (c[1] - t.z) * t.r / (t.r + ring)));
            }
        }

        /** A door in a tower: the cell of its leaf, the cells through the wall, direction out, level. */
        private record Door(int x, int z, int n, Direction out, int y, boolean leaf) {
            int ix() { return x - out.getStepX(); }

            int iz() { return z - out.getStepZ(); }
        }

        /** Walking levels of the floors of a tower, the platform last. */
        private int[] levels(Tower t) {
            List<Integer> l = new ArrayList<>(List.of(t.floor));
            int last = t.floor;
            for (int to : t.walk > t.floor + 3 ? new int[]{t.walk, t.top} : new int[]{t.top}) {
                int n = Math.max(1, (int) Math.round((to - last) / 5.0)), from = last;
                for (int i = 1; i <= n; i++) l.add(last = from + (to - from) * i / n);
            }
            return l.stream().mapToInt(i -> i).toArray();
        }

        void tower(Tower t) {
            int[] lv = levels(t);
            int id = l.towers.indexOf(t);
            int[] rows = l.wealth == 0 || arid ? new int[0] : Arrays.stream(lv).skip(1).filter(y -> l.wealth > 1 || y == lv[lv.length - 1] || y == lv[1]).map(y -> y - 1).toArray();
            phase(t.ward != null && t.ward.no > 1 && l.roll(90 + t.ward.no) < 0.4 ? other : pal, l.roll(520 + id) < 0.45 && lv.length > 2 ? lv[lv.length - 2] + 1 : Integer.MAX_VALUE, rows);
            int[] foot = new int[]{Integer.MAX_VALUE};
            // solid first, then the rooms cut out
            for (int[] c : l.cells(t, 0)) {
                int x = c[0], z = c[1], g = low(x, z) - 2;
                foot[0] = Math.min(foot[0], g + 2);
                Direction o = way(x - t.x, z - t.z);
                boolean corner = t.form == Form.SQUARE && Math.abs(x - t.x) == t.r && Math.abs(z - t.z) == t.r;
                for (int y = g; y < t.top; y++) {
                    if (!t.in(x, z, rad(t, y))) { set(x, y, z, AIR); continue; }
                    boolean slim = corner || t.taper && t.form == Form.SQUARE && Math.abs(x - t.x) == rad(t, y) && Math.abs(z - t.z) == rad(t, y);
                    // corners bonded of long and short stones in turn
                    if (!slim && t.form == Form.SQUARE && (y & 1) == 0 && Math.abs(x - t.x) + Math.abs(z - t.z) == 2 * t.r - 1) slim = true;
                    set(x, y, z, stone(x, y, z, ground(x + o.getStepX(), z + o.getStepZ()), o, slim && !arid, Stonework.Form.FULL));
                }
                for (int y = t.top; y < t.top + 4; y++) set(x, y, z, AIR);
                if (t.inner(x, z)) for (int i = 0; i + 1 < lv.length; i++) {
                    for (int y = lv[i]; y < lv[i + 1] - 1; y++) set(x, y, z, AIR);
                    if (i > 0) set(x, lv[i] - 1, z, look.floorUp.at(x, lv[i] - 1 - base, z));
                    else set(x, lv[0] - 1, z, stone(x, lv[0] - 1, z, 0, null, true, Stonework.Form.FULL));
                }
                if (t.inner(x, z)) set(x, t.top - 1, z, pal.dressed());
            }
            List<Door> doors = new ArrayList<>();
            Door in = toYard(t);
            if (in != null) doors.add(in);
            if (t.walk > t.floor + 3) doors.addAll(toWalk(t));
            for (Door q : doors) cut(q);
            head(t, foot[0]);
            boolean[][] keep = new boolean[lv.length][];
            List<int[]> all = new ArrayList<>();
            for (int[] c : l.cells(t, 0)) if (t.inner(c[0], c[1])) all.add(c);
            Steps up = new Steps(all, t.x, t.z);
            up.climb(lv, doors);
            for (int i = 0; i + 1 < lv.length; i++) { slits(t, lv[i], i, lv.length, doors); room(t, lv, i, up, doors); }
            for (int i = 0; i < lv.length; i++) for (int[] c : all) spot("tower " + id + (i == lv.length - 1 ? " top" : " floor " + i), c[0], lv[i], c[1]);
            deepest = Math.max(deepest, t.floor - foot[0]);
        }

        private void cut(Door q) {
            for (int i = -2; i < q.n + 3; i++) for (int a = -1; a <= 1; a++) free(q.x + q.out.getStepX() * i + q.out.getStepZ() * a, q.z + q.out.getStepZ() * i + q.out.getStepX() * a);
            for (int i = 0; i < q.n; i++) {
                int x = q.x + q.out.getStepX() * i, z = q.z + q.out.getStepZ() * i;
                for (int y = 0; y < 2; y++) set(x, q.y + y, z, AIR);
                set(x, q.y - 1, z, pal.dressed());
                Direction a = q.out.getClockWise();
                if (i == q.n - 1) set(x, q.y + 2, z, pal.dressed());
                else if (q.n > 1) set(x, q.y + 2, z, pal.dressed());
            }
            if (q.leaf) f.door(f.new Face(q.x, q.z, 1, q.out), 0, q.y - base, look.door, false);
        }

        private void free(int x, int z) { if (l.has(x, z)) path[z * l.w + x] = true; }

        /** Door from a tower's lowest room to the yard. */
        private Door toYard(Tower t) {
            Door best = null;
            double least = 1e9;
            Ward q = t.ward != null ? t.ward : wards.get(0);
            for (Direction o : Frame.SIDES) for (int a = -(t.r - t.wall); a <= t.r - t.wall; a++) {
                Door c = through(t, o, a, t.floor);
                if (c == null || c.n > 5) continue;
                int x = c.x + o.getStepX() * c.n, z = c.z + o.getStepZ() * c.n;
                boolean open = false;
                for (Ward p : wards) open |= p.depth(x, z) > p.thick && !(p.no > 0 && Math.abs(p.gate.a(x, z)) > p.gate.half && CastleLayout.gated(p.gate, x, z, 0));
                if (!open || Math.abs(ground(x, z) - t.floor) > 1) continue;
                for (Ward p : wards) for (Flight e : p.flights) if (p.side(x, z) == e.side() && p.depth(x, z) < p.thick + 3 && e.step(p.station(x, z)) >= 0) open = false;
                for (House h : l.houses) if (h.lives(stage) && h.in(x, z, 0)) open = false;
                if (!open) continue;
                double v = 0.8 * Math.abs(a) + c.n - 0.1 * q.depth(x, z);
                if (t.gate) v -= 2 * -q.gate.o(x, z);
                if (v < least) { least = v; best = c; }
            }
            return best;
        }

        /** The straight way from the inside of a tower out through its wall at an offset from the middle. */
        private Door through(Tower t, Direction o, int a, int y) {
            Direction r = o.getClockWise();
            int x = t.x + r.getStepX() * a, z = t.z + r.getStepZ() * a, n = 0;
            if (!t.inner(x, z)) return null;
            while (t.inner(x, z)) { x += o.getStepX(); z += o.getStepZ(); }
            int sx = x, sz = z;
            while (t.in(x, z)) { x += o.getStepX(); z += o.getStepZ(); n++; }
            return new Door(sx, sz, n, o, y, true);
        }

        /** Whether one walks there at the level of the wall walk: on the wall, or in the room over a gate. */
        private boolean deck(Ward q, int x, int z, int y) {
            Gate t = q.gate;
            if (t.kind == 2 && Math.abs(t.a(x, z)) <= t.half && t.o(x, z) <= 1 && t.o(x, z) >= -3) return true;
            double p = q.depth(x, z);
            if (p < 1 || p >= q.thick || q.walk(x, z) != y) return false;
            for (Tower o : towers) if (o.in(x, z)) return false;
            for (Ward o : wards) if (o != q && o.gate.kind > 0 && CastleLayout.gated(o.gate, x, z, 0)) return false;   // the gatehouse of the older ward stands in it
            return !older(q, x, z);
        }

        /** Whether two people pass there: beside the wall of an older ward only a ledge may be left, where nobody goes. */
        private boolean wide(Ward q, int x, int z) {
            Direction o = out(q.side(x, z));
            for (int i = -1; i <= 1; i += 2) { int ax = x + i * o.getStepX(), az = z + i * o.getStepZ(); if (deck(q, ax, az, q.walk(ax, az))) return true; }
            return false;
        }

        private List<Door> toWalk(Tower t) {
            List<Door> l = new ArrayList<>();
            Ward q = t.ward;
            if (q == null || !wards.contains(q)) return l;
            Door[] best = new Door[2];
            double[] least = {1e9, 1e9};
            int mid = q.station(t.x, t.z), n = q.stations;
            for (Direction o : Frame.SIDES) for (int a = -(t.r - t.wall); a <= t.r - t.wall; a++) {
                Door c = through(t, o, a, t.walk);
                if (c == null || c.n > 6) continue;
                int x = c.x + o.getStepX() * c.n, z = c.z + o.getStepZ() * c.n;
                if (!deck(q, x, z, t.walk)) continue;
                int side = Math.floorMod(q.station(x, z) - mid, n) < n / 2 ? 0 : 1;
                double v = Math.abs(a) + 1.5 * c.n;
                if (v < least[side]) { least[side] = v; best[side] = c; }
            }
            for (Door c : best) if (c != null) l.add(c);
            return l;
        }

        /** Battlements, crown and roof of a tower. */
        private void head(Tower t, int foot) {
            int y = t.top, r = rad(t, y - 1);
            boolean crown = t.head == Head.CROWN || t.head == Head.CROWN_ROOFED, roof = t.head == Head.ROOFED || t.head == Head.CROWN_ROOFED;
            int e = crown ? r + 1 : r;
            List<int[]> ring = new ArrayList<>();
            for (int z = t.z - e; z <= t.z + e; z++) for (int x = t.x - e; x <= t.x + e; x++) {
                if (!t.in(x, z, e)) continue;
                Direction o = way(x - t.x, z - t.z);
                boolean rim = !t.in(x + 1, z, e) || !t.in(x - 1, z, e) || !t.in(x, z + 1, e) || !t.in(x, z - 1, e);
                if (crown && !t.in(x, z, r)) {
                    set(x, y - 2, z, stair(stone(x, y - 2, z, foot, o, true, Stonework.Form.STAIRS), o.getOpposite(), true));
                    set(x, y - 1, z, stone(x, y - 1, z, foot, o, true, Stonework.Form.FULL));
                } else if (!t.inner(x, z)) set(x, y - 1, z, pal.dressed());
                if (rim) ring.add(new int[]{x, z});
                else for (int v = y; v < y + 3; v++) set(x, v, z, AIR);
            }
            ring.sort((a, b) -> Double.compare(Math.atan2(a[1] - t.z, a[0] - t.x), Math.atan2(b[1] - t.z, b[0] - t.x)));
            for (int i = 0; i < ring.size(); i++) {
                int[] c = ring.get(i);
                int n = i;
                if (t.form == Form.SQUARE) {   // even on every side, the corners solid
                    int u = Math.abs(c[0] - t.x) == e ? Math.abs(c[1] - t.z) : Math.abs(c[0] - t.x), m = rhythm()[0] + rhythm()[1];
                    n = u == e ? 0 : (u + (rhythm()[0] - 1) / 2) % m;
                    if (u == 0) n = 0;
                }
                battlement(c[0], y, c[1], foot, way(c[0] - t.x, c[1] - t.z), n);
            }
            if (roof) {
                int q = e + 1;
                if (t.form == Form.SQUARE) f.roofs(look.tile, new Frame.Roof(t.x - q, t.z - q, t.x + q, t.z + q, y + 2 - base, look.pitch == 1 && pal.tradition() != Tradition.INLAND ? 1 : 2, 2, Frame.SIDES));
                else f.cone(t.x, t.z, q + 0.3, y + 2 - base, look.pitch == 1 ? 1.4 : 2.4, look.tile);
                k.set(t.x, y + 1 - base, t.z, AIR);
            } else if (!t.gate) flag(t);
        }

        /** The colours of the holder over a tower. */
        private void flag(Tower t) {
            if (ruin || !t.great && l.roll(500 + t.x) > 0.4) return;
            int y = t.top, h = t.great ? 6 : 5;
            int x = t.x, z = t.z;
            Castles.Watch w = l.s.watch();
            if (t.great && !wild && (w == Castles.Watch.HARBOUR || w == Castles.Watch.PASS || w == Castles.Watch.CROSSING && l.roll(501) < 0.5)) {   // a signal fire that is seen from far off
                set(x, y - 1, z, pal.dressed());
                set(x, y, z, B("hay_block"));
                set(x, y + 1, z, B("campfire").trySetValue(BlockStateProperties.SIGNAL_FIRE, true));
                return;
            }
            set(x, y - 1, z, look.log);
            for (int i = 0; i < h; i++) set(x, y + i, z, look.fence);
            Direction o = Direction.EAST;
            set(x + 1, y + h - 1, z, facing(B(colour + "_wall_banner"), o));
        }

        /** Arrow loops of a storey; high in the great tower, on the sides the enemy does not reach, paired windows for the holder's rooms. */
        private void slits(Tower t, int y, int no, int of, List<Door> doors) {
            boolean lord = t.great && no >= 2;
            int[] at = t.r >= 6 ? new int[]{-2, 2} : new int[]{0};
            for (Direction o : Frame.SIDES) {
                boolean fair = lord && Math.cos(Math.atan2(o.getStepZ(), o.getStepX()) - l.neck) < 0.6 && t.r - t.wall >= 2;
                for (int a : fair ? new int[]{-1, 1} : at) {
                    Door c = through(t, o, a, y);
                    if (c == null) continue;
                    int x = c.x + o.getStepX() * c.n, z = c.z + o.getStepZ() * c.n;
                    boolean blind = !free(x, y + 1, z) || !free(x, y + 2, z) || no == 0 && yard[z * l.w + x] != 0 && !t.great;
                    for (Door d : doors) {
                        if (Math.abs(d.y - y) > 3) continue;
                        if (d.out == o && Math.abs((d.x - c.x) + (d.z - c.z)) < 2) blind = true;
                        for (int i = 0; i < c.n; i++) for (int j = 0; j < d.n; j++)   // the two ways through the wall must not meet
                            if (Math.max(Math.abs(c.x + o.getStepX() * i - d.x - d.out.getStepX() * j), Math.abs(c.z + o.getStepZ() * i - d.z - d.out.getStepZ() * j)) < 2) blind = true;
                    }
                    if (blind || no == 0 && t.great) continue;
                    int m = 0;
                    for (int i = 0; i < c.n; i++) if (!free(c.x + o.getStepX() * i, y + 1, c.z + o.getStepZ() * i)) m = i;
                    for (int i = 0; i <= m; i++) {
                        int px = c.x + o.getStepX() * i, pz = c.z + o.getStepZ() * i;
                        BlockState b = i < m ? AIR : fair ? look.pane : B("iron_bars");
                        set(px, y + 1, pz, b);
                        set(px, y + 2, pz, b);
                        if (i < m || !fair) continue;
                        Direction r = o.getClockWise();   // round arches, a sill, a shaft between the two
                        set(px, y + 3, pz, pal.dressed());
                        set(px, y, pz, pal.dressed());
                        if (a < 0) for (int v = 0; v < 4; v++) set(px + r.getStepX(), y + v, pz + r.getStepZ(), pal.dressed());
                    }
                }
            }
        }

        /** Stairs that wind up along the inside of a tower's wall. */
        private final class Steps {
            final int[][] ring;
            /** Cells of a floor that stay open or belong to the stairs, by level. */
            final List<int[]> taken = new ArrayList<>(), kept = new ArrayList<>();

            Steps(List<int[]> cells, int cx, int cz) {
                List<int[]> r = new ArrayList<>();
                for (int[] c : cells) {
                    boolean edge = false;
                    for (int b = -1; b <= 1; b++) for (int a = -1; a <= 1; a++) { boolean is = false; for (int[] o : cells) is |= o[0] == c[0] + a && o[1] == c[1] + b; edge |= !is; }
                    if (edge) r.add(c);
                }
                r.sort((a, b) -> Double.compare(Math.atan2(a[1] - cz, a[0] - cx), Math.atan2(b[1] - cz, b[0] - cx)));
                ring = r.toArray(new int[0][]);
            }

            int[] cell(int i) { return ring[Math.floorMod(i, ring.length)]; }

            void climb(int[] lv, List<Door> doors) {
                int m = ring.length, start = 0, last = -1;
                for (int s = 0; s + 1 < lv.length; s++) {
                    int n = lv[s + 1] - lv[s], bi = 0, bd = 1;
                    double least = 1e9;
                    for (int dir = -1; dir <= 1; dir += 2) for (int i = 0; i < m; i++) {
                        double c = s == 0 ? 0.01 * i : 0.05 * Math.floorMod((i - start) * dir, m) + (dir == last ? 0 : 0.3);
                        for (int j = -1; j <= n; j++) {
                            int[] p = cell(i + dir * j);
                            for (Door d : doors) {
                                if (d.ix() != p[0] || d.iz() != p[1]) continue;
                                if (d.y == lv[s] && j >= 0 && j < 3 || d.y == lv[s + 1] && j >= n - 4 && j < n - 1) c += 1000;
                            }
                            for (int[] o : taken) if (o[0] == p[0] && o[1] == p[1] && o[2] == lv[s] && j >= -1 && j <= 3) c += 100;
                        }
                        for (int j = 1; j < n + 1; j++) { int[] p = cell(i + dir * j), q = cell(i + dir * (j - 1)); if (Math.abs(p[0] - q[0]) + Math.abs(p[1] - q[1]) != 1) c += 1000; }
                        if (c < least) { least = c; bi = i; bd = dir; }
                    }
                    for (int j = 0; j < n; j++) {
                        int[] p = cell(bi + bd * j), q = j == 0 ? cell(bi - bd) : cell(bi + bd * (j - 1));
                        int y = lv[s] + j;
                        if (j >= n - 4) set(p[0], lv[s + 1] - 1, p[1], AIR);
                        if (j < n - 1 && j >= n - 4) taken.add(new int[]{p[0], p[1], lv[s + 1]});
                        set(p[0], y, p[1], stair(stone(p[0], y, p[1], 0, null, true, Stonework.Form.STAIRS), way(p[0] - q[0], p[1] - q[1]), false));
                        if (j < 4) taken.add(new int[]{p[0], p[1], lv[s]});
                        if (j == n - 1) kept.add(new int[]{p[0], p[1], lv[s + 1]});
                    }
                    int[] a = cell(bi - bd), b = cell(bi + bd * n);
                    kept.add(new int[]{a[0], a[1], lv[s]});
                    kept.add(new int[]{b[0], b[1], lv[s + 1]});
                    start = bi + bd * (n + 1);
                    last = bd;
                }
            }

            /** Tells a room what of its floor the stairs need. */
            void mark(Room r, int y) {
                for (int[] c : kept) if (c[2] == y) r.keep(c[0], c[1]);
                for (int[] c : taken) if (c[2] == y) r.take(c[0], c[1]);
            }
        }

        /** What stands in a tower's rooms: stores below, a guard room by the wall walk, the holder's rooms in the great tower. */
        private void room(Tower t, int[] lv, int i, Steps up, List<Door> doors) {
            int q = t.r - t.wall, y = lv[i] - base;
            Room r = new Room(k, new Box(t.x - q, t.z - q, t.x + q, t.z + q), y, lv[i + 1] - 1 - base);
            for (int x = t.x - q; x <= t.x + q; x++) for (int z = t.z - q; z <= t.z + q; z++) if (!t.inner(x, z)) r.take(x, z);
            for (Door c : doors) if (c.y == lv[i]) r.keep(c.ix(), c.iz());
            up.mark(r, lv[i]);
            if (ruin) return;
            k.apart(3000 + 40 * l.towers.indexOf(t) + i, () -> {
                if (i == 0) { r.anywhere(Inside.barrel()); r.anywhere(Inside.barrel()); r.anywhere(B("chest")); if (t.great) { r.anywhere(B("decorated_pot")); r.anywhere(Inside.barrel()); } }
                else if (t.great && i == 1) { in.table(r); r.anywhere(B("chest")); r.anywhere(Inside.barrel()); }
                else if (t.great && i == lv.length - 2 && lv.length > 3) { r.beds(1); r.anywhere(B("chest")); r.anywhere(B("bookshelf")); }
                else { r.anywhere(Inside.barrel()); r.anywhere(B("fletching_table")); if (k.chance(0.5)) in.table(r); }
                r.lamp();
            });
        }

        // ================================================================================================= gates

        void gate(Ward q) {
            Gate t = q.gate;
            Direction r = t.out.getClockWise();
            int h = t.half, y = t.y;
            phase(q.no > 1 && l.roll(90 + q.no) < 0.4 ? other : pal, Integer.MAX_VALUE, q.edge == Edge.CURTAIN && l.wealth > 0 ? new int[]{q.walk[q.station(t.side, t.x, t.z)] - 1, q.walk[q.station(t.side, t.x, t.z)] + 4} : new int[0]);
            Face a = f.new Face(t.x - r.getStepX() * h, t.z - r.getStepZ() * h, 2 * h + 1, t.out);   // cells of the way: i across, o outwards
            if (t.kind == 3) {
                for (int i : new int[]{-1, 2 * h + 1}) {
                    int x = a.px(i, 0), z = a.pz(i, 0);
                    for (int v = low(x, z) - 1; v < y + 4; v++) set(x, v, z, q.edge == Edge.PALISADE ? look.log : stone(x, v, z, y, t.out, true, Stonework.Form.FULL));
                    if (q.edge != Edge.PALISADE) set(x, y + 4, z, bottom(pal.dressedSlab()));
                    else a.set(i, y + 4 - base, 0, look.fence);
                    a.set(i, y + 2 - base, 1, facing(B(colour + "_wall_banner"), Direction.NORTH));
                }
                for (int i = 0; i <= 2 * h; i++) {
                    if (q.edge == Edge.PALISADE) a.set(i, y + 3 - base, 0, Frame.log(look.log, Direction.Axis.X));
                    a.set(i, y - base, 0, facing(look.gate, Direction.NORTH).trySetValue(BlockStateProperties.OPEN, true));
                    for (int v = y + 1; v < y + 3; v++) a.set(i, v - base, 0, AIR);
                }
                return;
            }
            int w1 = q.walk[q.station(t.side, t.x, t.z)], front = t.kind == 0 ? 0 : t.kind == 1 ? 3 : 2, back = t.kind == 0 ? -q.thick : t.kind == 1 ? -5 : -4, side = t.kind == 0 ? 0 : t.kind == 1 ? 3 : 1;
            int high = t.kind == 0 ? 4 : 5;
            // body
            if (t.kind != 0) for (int i = -side; i <= 2 * h + side; i++) for (int o = back; o <= front; o++) {
                int x = a.px(i, o), z = a.pz(i, o);
                boolean edge = i == -side || i == 2 * h + side, corner = edge && (o == back || o == front);
                Direction to = edge ? i < 0 ? r.getOpposite() : r : o == back ? t.out.getOpposite() : t.out;
                for (int v = low(x, z) - 2; v < w1 + 5; v++) set(x, v, z, stone(x, v, z, y, to, corner && t.kind == 1, Stonework.Form.FULL));
                for (int v = w1 + 5; v < w1 + 9; v++) set(x, v, z, AIR);
            }
            // the way through, with a pointed or round head, portcullis and leaves
            for (int o = back; o <= front; o++) for (int i = 0; i <= 2 * h; i++) {
                for (int v = 0; v < high; v++) a.set(i, y + v - base, o, AIR);
                a.set(i, y - 1 - base, o, Stonework.hash(x0 + a.px(i, o), 1, z0 + a.pz(i, o), 7) < 0.7 ? pal.rubble() : pal.dressed());
                if (o == front || o == back) { set(a.px(i, o), y + high, a.pz(i, o), pal.dressed()); }
            }
            BlockState arch = arid ? pal.rubbleStairs() : pal.dressedStairs();
            for (int o = back; o <= front; o++) {
                a.set(0, y + high - 1 - base, o, stair(arch, Direction.WEST, true));
                a.set(2 * h, y + high - 1 - base, o, stair(arch, Direction.EAST, true));
            }
            for (int o : new int[]{front, back}) for (int i : new int[]{-1, 2 * h + 1}) for (int v = 0; v < high; v++) set(a.px(i, o), y + v, a.pz(i, o), pal.dressed());
            int bars = front - 1;
            for (int i = 1; i < 2 * h; i++) a.set(i, y + high - 1 - base, bars, B("iron_bars"));
            BlockState leaf = B(pal.wood().equals("bamboo") ? "jungle_trapdoor" : "dark_oak_trapdoor").trySetValue(BlockStateProperties.OPEN, true);
            for (int n = 1; n <= 2; n++) for (int v = 0; v < high - 1; v++) {
                a.set(0, y + v - base, bars - n, leaf.trySetValue(BlockStateProperties.HORIZONTAL_FACING, Direction.EAST));
                a.set(2 * h, y + v - base, bars - n, leaf.trySetValue(BlockStateProperties.HORIZONTAL_FACING, Direction.WEST));
            }
            a.set(h, y + high - 1 - base, (front + back) / 2 - (t.kind == 0 ? 0 : 1), hanging(B("lantern")));
            if (t.kind == 0) {   // a box on corbels over the arch
                for (int i = 1; i < 2 * h; i++) {
                    a.set(i, w1 - 2 - base, 1, stair(arch, Direction.SOUTH, true));
                    int x = a.px(i, 1), z = a.pz(i, 1);
                    set(x, w1 - 1, z, pal.dressed());
                    set(x, w1, z, stone(x, w1, z, y, t.out));
                    set(x, w1 + 1, z, i == h ? AIR : stone(x, w1 + 1, z, y, t.out));
                    set(a.px(i, 0), w1, a.pz(i, 0), AIR);
                    set(a.px(i, 0), w1 + 1, a.pz(i, 0), AIR);
                }
                return;
            }
            // the room over the way
            int in0 = t.kind == 1 ? -2 : 0, in1 = t.kind == 1 ? 2 * h + 2 : 2 * h, o0 = back + 1, o1 = front - 1;
            List<int[]> cells = new ArrayList<>();
            for (int i = in0; i <= in1; i++) for (int o = o0; o <= o1; o++) {
                for (int v = w1; v < w1 + 4; v++) a.set(i, v - base, o, AIR);
                a.set(i, w1 - 1 - base, o, look.board);
                set(a.px(i, o), w1 + 4, a.pz(i, o), pal.dressed());
                cells.add(new int[]{a.px(i, o), a.pz(i, o)});
            }
            for (int i : new int[]{in0 + 1, h, in1 - 1}) for (int v = 1; v < 3; v++) a.set(i, w1 + v - base, front, B("iron_bars"));
            a.set(h, w1 + 1 - base, back, look.pane);
            a.set(h, w1 + 2 - base, back, look.pane);
            Box b = new Box(Math.min(a.px(in0, o0), a.px(in1, o1)), Math.min(a.pz(in0, o0), a.pz(in1, o1)), Math.max(a.px(in0, o0), a.px(in1, o1)), Math.max(a.pz(in0, o0), a.pz(in1, o1)));
            List<Door> doors = new ArrayList<>();
            if (t.kind == 1) for (int s : new int[]{-1, 1}) {
                Direction o = s < 0 ? r.getOpposite() : r;
                int i = s < 0 ? -side : 2 * h + side;
                for (int n : new int[]{-1, 0, -2, 1}) {
                    int x = a.px(i, n) + o.getStepX(), z = a.pz(i, n) + o.getStepZ();
                    if (!deck(q, x, z, w1) && !(free(x, w1, z) && free(x, w1 + 1, z) && Kit.full(at(x, w1 - 1, z)))) continue;   // the wall walk, or the way out of a tower beside it
                    Door c = new Door(a.px(i, n), a.pz(i, n), 1, o, w1, true);
                    cut(c);
                    doors.add(c);
                    break;
                }
            }
            int[] lv = {w1, w1 + 5};
            Steps up = new Steps(cells, (b.x0() + b.x1()) / 2, (b.z0() + b.z1()) / 2);
            if (t.kind == 1) up.climb(lv, doors);
            Room m = new Room(k, b, w1 - base, w1 + 4 - base);
            for (Door c : doors) m.keep(c.ix(), c.iz());
            if (t.kind == 2) for (int s : new int[]{in0, in1}) for (int o = o0; o <= o1; o++) m.keep(a.px(s, o), a.pz(s, o));
            up.mark(m, w1);
            if (!ruin) k.apart(2900 + q.no, () -> { m.anywhere(B("chest")); m.anywhere(Inside.barrel()); in.table(m); m.lamp(); });
            for (int[] c : cells) { spot("gate room " + q.no, c[0], w1, c[1]); if (t.kind == 1) spot("gate top " + q.no, c[0], w1 + 5, c[1]); }
            k.mark(BuildingCatalogue.PLACE_GUARD, t.x, w1 - base, t.z);
            // battlements over it
            for (int i = -side; i <= 2 * h + side; i++) for (int o = back; o <= front; o++) {
                boolean end = i == -side || i == 2 * h + side;
                if (o != back && o != front && (!end || t.kind == 2)) continue;
                int u = end ? o - back : Math.abs(i - h);
                battlement(a.px(i, o), w1 + 5, a.pz(i, o), y, o == back ? t.out.getOpposite() : o == front ? t.out : end && i < 0 ? r.getOpposite() : r, end && (o == back || o == front) ? 0 : u);
            }
            for (int i : new int[]{-1, 2 * h + 1}) if (!ruin) a.set(i, y + 3 - base, front + 1, facing(B(colour + "_wall_banner"), Direction.NORTH));
        }

        /** The deck over the ditch before a gate. */
        private void bridge(Ward q) {
            Gate t = q.gate;
            Direction r = t.out.getClockWise();
            int h = t.half;
            Face a = f.new Face(t.x - r.getStepX() * h, t.z - r.getStepZ() * h, 2 * h + 1, t.out);
            int from = t.kind == 0 ? 1 : t.kind == 1 ? 4 : 3;
            for (int o = from; o <= MOAT + 1; o++) for (int i = -1; i <= 2 * h + 1; i++) {
                int x = a.px(i, o), z = a.pz(i, o);
                if (!l.has(x, z)) continue;
                boolean over = yard[z * l.w + x] == DITCH, edge = i < 0 || i > 2 * h;
                for (int v = t.y; v < Math.max(l.ground(x, z), t.y) + 4; v++) set(x, v, z, AIR);
                if (over) {
                    set(x, t.y - 1, z, edge ? Frame.log(pal.log(), t.out.getAxis()) : pal.planks());   // (bare wood, whatever the houses are painted)
                    if (edge) set(x, t.y, z, pal.fence());
                    if (edge && (o - from) % 3 == 1) for (int v = ground(x, z) - 1; v < t.y - 1; v++) set(x, v, z, stone(x, v, z, ground(x, z), r));
                } else if (!edge) for (int v = Math.min(ground(x, z), t.y) - 2; v < t.y; v++) set(x, v, z, v == t.y - 1 ? pal.rubble() : B("coarse_dirt"));
            }
        }

        /** A court of its own beyond the ditch: low walls with a fire step, an arch, and the way through it to the bridge. */
        private void court(Ward q) {
            Gate t = q.gate;
            if (!fore(q, t.x + t.out.getStepX() * MOAT, t.z + t.out.getStepZ() * MOAT, 0)) return;
            Direction r = t.out.getClockWise();
            int y = t.y, F = FORE_HALF, far = MOAT + FORE, h = t.half;
            phase(l.roll(83) < 0.5 ? other : pal, Integer.MAX_VALUE);
            Face a = f.new Face(t.x - r.getStepX() * F, t.z - r.getStepZ() * F, 2 * F + 1, t.out);
            for (int i = 0; i <= 2 * F; i++) for (int o = MOAT; o <= far; o++) {
                int x = a.px(i, o), z = a.pz(i, o), side = F - Math.abs(i - F), front = far - o, deep = Math.min(side, front);
                for (int v = y; v < y + 7; v++) set(x, v, z, AIR);
                if (deep > 1) continue;
                boolean arch = Math.abs(i - F) <= h && front <= 1;
                Direction to = front < side ? t.out : i < F ? r.getOpposite() : r;
                for (int v = low(x, z) - 2; v < y + 4; v++) set(x, v, z, stone(x, v, z, deep == 0 ? Math.min(y, l.ground(x, z)) : y, to, side == 0 && front == 0, Stonework.Form.FULL));
                if (arch) {
                    for (int v = y; v < y + 3; v++) set(x, v, z, AIR);
                    set(x, y - 1, z, pal.rubble());
                    if (Math.abs(i - F) == h) a.set(i, y + 2 - base, o, stair(arid ? pal.rubbleStairs() : pal.dressedStairs(), i < F ? Direction.WEST : Direction.EAST, true));
                }
                if (deep == 0) battlement(x, y + 4, z, y, to, front == 0 ? Math.abs(i - F) : o - MOAT);
                else if (!arch) set(x, y + 3, z, pal.dressed());
                if (deep == 1) spot("court before the gate", x, y + 4, z);
            }
            for (int n = 0; n < 4; n++) {   // steps up to it along one side
                int x = a.px(2, MOAT + 2 + n), z = a.pz(2, MOAT + 2 + n);
                for (int v = y; v < y + n; v++) set(x, v, z, stone(x, v, z, y, r));
                a.set(2, y + n - base, MOAT + 2 + n, stair(stone(x, y + n, z, y, r, true, Stonework.Form.STAIRS), Direction.NORTH, false));
            }
            for (int i : new int[]{F - h - 1, F + h + 1}) if (!ruin) a.set(i, y + 2 - base, far + 1, facing(B(colour + "_wall_banner"), Direction.NORTH));
        }

        // ================================================================================================= buildings

        void house(House h) {
            phase(pal, Integer.MAX_VALUE);
            if (h.use != Use.WELL) for (int z = h.z + 1; z < h.z + h.sz() - 1; z++) for (int x = h.x + 1; x < h.x + h.sx() - 1; x++) spot("house " + h.no + " " + h.use, x, h.y, z);
            if (h.type != null) {
                short[] g = new short[h.w * h.d];
                BuildingSite s = new BuildingSite(h.type, h.variant, x0 + h.x, z0 + h.z, h.front, h.y, Kit.mix(l.seed, 77 + h.no), pal, 30, (char) 0, g, 0, false, false, l.wealth, ruin ? 0 : wild ? 1 : 2);
                for (int j = 0; j < h.d; j++) for (int i = 0; i < h.w; i++) g[j * h.w + i] = (short) ground(s.worldX(i, j) - x0, s.worldZ(i, j) - z0);
                BuildingCatalogue.place(s, new Onto());
                return;
            }
            for (int z = h.z; z < h.z + h.sz(); z++) for (int x = h.x; x < h.x + h.sx(); x++) {
                for (int y = low(x, z) - 1; y < h.y; y++) set(x, y, z, stone(x, y, z, h.y - 1, null));
                for (int y = h.y; y < h.y + 12; y++) set(x, y, z, AIR);
            }
            k.view(h.x, h.z, h.w, h.d, h.front, () -> k.lift(h.y - base, () -> {
                k.stage(4000 + h.no);
                switch (h.use) {
                    case HALL -> hall(h);
                    case QUARTERS -> k.own(h.no, () -> Quarters.range(k, Quarters.Use.BARRACKS, 2 * ((h.w - 5) / 4), h.d > 7 ? 0 : 1, false, false, false));
                    case STABLE -> k.own(h.no, () -> Quarters.range(k, Quarters.Use.STABLE, 0, 1, false, false, false));
                    case ARMOURY -> k.own(h.no, () -> Quarters.range(k, Quarters.Use.ARMOURY, 0, 1, false, false, false));
                    case GUARDROOM -> k.own(h.no, () -> Quarters.range(k, Quarters.Use.GUARDROOM, h.w > 6 ? 2 : 0, 1, false, false, false));
                    case KITCHEN -> kitchen(h);
                    case LODGING -> lodging(h);
                    default -> store(h);
                }
            }));
        }

        private Look.Wall wall() { return look.single == Look.Wall.LIME || look.single == Look.Wall.MUD ? look.single : Look.Wall.STONE; }

        /** The great hall: open hearth or fireplace, long tables, the holder's seat at the end. */
        private void hall(House h) {
            Box b = new Box(0, 0, h.w - 1, h.d - 1);
            int high = 5, c = h.w / 2;
            sh.simple(b, high, wall(), false, true, 1);
            Face a = f.face(b, Direction.NORTH);
            tall(a, 1, c - 3);
            tall(a, c + 2, h.w - 2);
            tall(f.face(b, Direction.SOUTH), 2, h.w - 3);
            tall(f.face(b, Direction.EAST), 1, h.d - 2);
            sh.clear(a, c - 1, c, 0, 2);
            f.doubleDoor(a, c - 1, 0, look.door);
            Room r = in.room(new Box(1, 1, h.w - 2, h.d - 2), 0, high + 1);
            int mz = h.d / 2;
            in.hearth(r, 1, mz, Direction.WEST, high + 1);
            for (int z = mz - 1; z <= mz + 1; z++) if (r.fits(h.w - 2, z)) r.put(h.w - 2, z, stair(look.boardStair, Direction.EAST, false));
            for (int z = mz - 1; z <= mz + 1; z++) r.put(h.w - 4, z, look.board);
            for (int x = 4; x <= h.w - 7; x++) if (Math.abs(x - c) > 1 || h.d > 8) {
                int z = h.d - 3;
                if (r.put(x, z, look.fence)) r.on(x, z, look.plate);
                r.put(x, z + 1, stair(look.boardStair, Direction.SOUTH, false));
            }
            for (int z : new int[]{2, h.d - 3}) if (k.free(h.w - 2, 3, z)) k.set(h.w - 2, 3, z, facing(B(colour + "_wall_banner"), Direction.WEST));
            for (int x = 3; x < h.w - 2; x += 5) r.lamp(x, mz);
        }

        /** Tall windows in pairs, a stone post between the two; what is behind them can afford glass, for the walls keep the enemy off. */
        private void tall(Face a, int from, int to) {
            int n = (to - from + 3) / 5;
            if (n < 1) return;
            int i = from + (to - from + 1 - (5 * n - 2)) / 2;
            for (int j = 0; j < n; j++, i += 5) for (int s = 0; s <= 2; s += 2) for (int y = 1; y <= 3; y++)
                a.set(i + s, y, 0, arid && y == 1 ? pal.dressed() : l.wealth == 2 && y == 3 ? B(colour + "_stained_glass_pane") : look.pane);
        }

        private void kitchen(House h) {
            Box b = new Box(0, 0, h.w - 1, h.d - 1);
            sh.simple(b, 4, wall(), true, true, 1);
            Face a = f.face(b, Direction.NORTH);
            int c = h.w / 2;
            sh.clear(a, c, c, 0, 2);
            sh.door(a, c, false);
            Room r = in.room(new Box(1, 1, h.w - 2, h.d - 2), 0, 5);
            in.hearth(r, 1, h.d / 2, Direction.WEST, 5);
            r.job(h.w - 2, h.d - 2, facing(B("smoker"), Direction.WEST), "butcher");
            r.anywhere(B("water_cauldron").trySetValue(BlockStateProperties.LEVEL_CAULDRON, 3));
            r.anywhere(Inside.barrel());
            r.anywhere(Inside.barrel());
            in.table(r);
            in.lamps(r);
        }

        private void lodging(House h) {
            Box b = new Box(0, 0, h.w - 1, h.d - 1);
            sh.simple(b, 4, wall(), true, true, 1);
            Face a = f.face(b, Direction.NORTH);
            int c = h.w / 2;
            sh.clear(a, c, c, 0, 2);
            sh.door(a, c, false);
            Room r = in.room(new Box(1, 1, h.w - 2, h.d - 2), 0, 5);
            in.hearth(r, h.w - 2, h.d / 2, Direction.EAST, 5);
            in.chamber(r, 2);
        }

        private void store(House h) {
            Box b = new Box(0, 0, h.w - 1, h.d - 1);
            sh.simple(b, 4, wall(), false, true, 1);
            Face a = f.face(b, Direction.NORTH);
            int c = h.w / 2;
            sh.door(a, c, false);
            Room r = in.room(new Box(1, 1, h.w - 2, h.d - 2), 0, 5);
            for (int i = 0; i < h.w; i++) r.against(k.chance(0.6) ? Direction.SOUTH : k.chance(0.5) ? Direction.EAST : Direction.WEST, k.chance(0.75) ? Inside.barrel() : B(k.pick("hay_block", "chest", "decorated_pot")));
            in.lamps(r);
        }

        /** Yard cells that carry something, belong to a way, or have to stay open before doors and stairs. */
        private boolean[] busy;

        private void keep(int x, int z, int m) { for (int b = -m; b <= m; b++) for (int a = -m; a <= m; a++) if (l.has(x + a, z + b)) busy[(z + b) * l.w + x + a] = true; }

        /** What else stands about in the yards: wood, hay, tools, stones for the next piece of wall, a garden, a tree. */
        private void things() {
            busy = new boolean[l.w * l.d];
            for (int z = 0; z < l.d; z++) for (int x = 0; x < l.w; x++) {
                int i = z * l.w + x, y = land[i];
                boolean in = false;
                for (Ward q : wards) { double p = q.depth(x, z); if (p >= 0 && p < q.thick) { in = false; break; } in |= p >= q.thick; }
                busy[i] = !in || yard[i] >= DITCH || !Kit.full(at(x, y - 1, z));
                for (int v = 0; v < 3; v++) busy[i] |= !free(x, y + v, z);
            }
            for (Ward q : wards) {
                Gate t = q.gate;
                for (int z = 0; z < l.d; z++) for (int x = 0; x < l.w; x++) if (Math.abs(t.a(x, z)) <= t.half && t.o(x, z) >= -13 && t.o(x, z) <= 13) busy[z * l.w + x] = true;
                for (Flight e : q.flights) for (int i = -3; i <= 1; i++) for (int p = 0; p < 3; p++) { int[] c = CastleLayout.at(q, e.side(), e.s0() + e.dir() * i, q.thick + 0.3 + p); if (l.has(c[0], c[1])) busy[c[1] * l.w + c[0]] = true; }
            }
            for (int z = 2; z < l.d - 2; z++) for (int x = 2; x < l.w - 2; x++) {   // before doors
                BlockState b = at(x, ground(x, z), z);
                for (int v = -1; v <= 1; v++) if (door(at(x, ground(x, z) + v, z))) { keep(x, z, 2); break; }
            }
            if (ruin) return;
            Yard y = new Yard(sh);
            boolean rich = l.wealth == 2;
            House kitchen = find(Use.KITCHEN), stable = find(Use.STABLE), men = find(Use.QUARTERS), smith = find(Use.SMITHY), hall = find(Use.HALL), shed = find(Use.SHED);
            int s = 5000;
            if (wild) {   // the band's own things first, so that a small yard has them
                s = 5100;
                fire(s++);
                tent(s++);
                shed(s++);
                if (stage > 1) { tent(s++); fire(s++); }
                camp(s++, stage < 2 ? 2 : 3);
                s = 5000;
            }
            pile(kitchen != null ? kitchen : hall, 4, 1, s++, (x, g, z, o, i, j) -> {
                boolean end = i == 0 || i == 3;
                set(x, g, z, Frame.log(look.log, o.getAxis()));
                set(x, g + 1, z, end ? look.fence : Frame.log(look.log, o.getAxis()));
                set(x, g + 2, z, bottom(look.boardSlab));
            });
            pile(stable != null ? stable : shed, 3, 2, s++, (x, g, z, o, i, j) -> { set(x, g, z, Frame.log(B("hay_block"), i == 1 ? Direction.Axis.X : Direction.Axis.Z)); if (j == 0 && i < 2) set(x, g + 1, z, B("hay_block")); });
            pile(hall, 2, 1, s++, (x, g, z, o, i, j) -> { set(x, g, z, Inside.barrel()); if (i == 0) set(x, g + 1, z, facing(B("barrel"), o)); });
            pile(stable, 2, 1, s++, (x, g, z, o, i, j) -> set(x, g, z, B("water_cauldron").trySetValue(BlockStateProperties.LEVEL_CAULDRON, 3)));
            if (stage > 0) pile(men, 1, 1, s++, (x, g, z, o, i, j) -> { set(x, g, z, B("hay_block")); set(x, g + 1, z, facing(B("target"), o)); });
            if (stage > 0) pile(men, 1, 1, s++, (x, g, z, o, i, j) -> { set(x, g, z, B("hay_block")); set(x, g + 1, z, facing(B("target"), o)); });
            if (stage > 0) pile(null, 3, 2, s++, (x, g, z, o, i, j) -> {   // stones laid ready
                double h = Stonework.hash(x0 + x, 0, z0 + z, 121);
                set(x, g, z, h < 0.75 ? pal.dressed() : pal.rubble());
                if (j == 0 && h < 0.6) set(x, g + 1, z, h < 0.3 ? pal.dressed() : bottom(pal.dressedSlab()));
            });
            pile(smith, 2, 1, s++, (x, g, z, o, i, j) -> { set(x, g, z, B(i == 0 ? "coal_block" : "barrel")); });
            pile(null, 2, 2, s++, (x, g, z, o, i, j) -> { double h = Stonework.hash(x0 + x, 0, z0 + z, 123); set(x, g, z, h < 0.6 ? Inside.barrel() : B("composter")); if (h < 0.25) set(x, g + 1, z, Inside.barrel()); });
            if (!wild && !arid) garden(kitchen != null ? kitchen : hall, s++);
            if (wild) cage(s++);
            for (int i = 0; i < (wild ? 1 : stage); i++) {
                int[] c = open(s++, 2, null);
                if (c == null) continue;
                int g = ground(c[0], c[1]);
                k.lift(g - base, () -> y.tree(c[0], c[1]));
                keep(c[0], c[1], 1);
            }
            if (stage > 1 && !wild) { int[] c = open(s++, 1, null); if (c != null) for (int i = 0; i < 3; i++) k.animal(c[0] - 1 + i, ground(c[0] - 1 + i, c[1]) - base, c[1], "chicken"); }
        }

        private House find(Use u) { for (House h : l.houses) if (h.use == u && h.lives(stage)) return h; return null; }

        private interface Lay { void at(int x, int g, int z, Direction out, int i, int j); }

        /** Sets a heap of {@code n} by {@code deep} blocks with its back to a wall, near a building or anywhere, where the way past it stays open. */
        private void pile(House near, int n, int deep, int salt, Lay lay) {
            if (near == null && salt % 2 == 0 && stage == 0) return;
            int[] best = null;
            double least = 1e9;
            Direction bo = null;
            for (Direction o : Frame.SIDES) {
                Direction r = o.getClockWise();
                for (int z = 2; z < l.d - 2; z++) for (int x = 2; x < l.w - 2; x++) {
                    if (busy[z * l.w + x]) continue;
                    double c = 3 * Stonework.hash(x, salt, z, 131) + (near == null ? 0 : 0.5 * Math.hypot(x - near.x - near.sx() / 2.0, z - near.z - near.sz() / 2.0));
                    if (c >= least) continue;
                    int g = ground(x, z);
                    boolean ok = true;
                    for (int i = -1; i <= n && ok; i++) for (int j = -1; j <= deep + 1 && ok; j++) {
                        int px = x + r.getStepX() * i + o.getStepX() * j, pz = z + r.getStepZ() * i + o.getStepZ() * j;
                        if (!l.has(px, pz)) { ok = false; break; }
                        boolean own = i >= 0 && i < n;
                        if (j < 0) { if (own) ok = Kit.full(at(px, g, pz)) && Kit.full(at(px, g + 1, pz)); }
                        else if (j < deep) { if (own) ok = !busy[pz * l.w + px] && ground(px, pz) == g; }
                        else ok = !busy[pz * l.w + px] && Math.abs(ground(px, pz) - g) < 2;   // two rows free before it
                    }
                    if (!ok) continue;
                    least = c;
                    best = new int[]{x, z};
                    bo = o;
                }
            }
            if (best == null) return;
            Direction r = bo.getClockWise();
            int g = ground(best[0], best[1]);
            for (int i = 0; i < n; i++) for (int j = 0; j < deep; j++) {
                int px = best[0] + r.getStepX() * i + bo.getStepX() * j, pz = best[1] + r.getStepZ() * i + bo.getStepZ() * j;
                lay.at(px, g, pz, bo, i, j);
                busy[pz * l.w + px] = true;
            }
        }

        /** An open place of the yard with {@code m} free cells round it on one level. */
        private int[] open(int salt, int m, House near) {
            int[] best = null;
            double least = 1e9;
            for (int z = 4; z < l.d - 4; z++) for (int x = 4; x < l.w - 4; x++) {
                if (busy[z * l.w + x]) continue;
                double c = 6 * Stonework.hash(x, salt, z, 133) + (near == null ? 0 : 0.6 * Math.hypot(x - near.x - near.sx() / 2.0, z - near.z - near.sz() / 2.0));
                if (c >= least) continue;
                boolean ok = true;
                for (int b = -m; b <= m && ok; b++) for (int a = -m; a <= m && ok; a++) ok = !busy[(z + b) * l.w + x + a] && ground(x + a, z + b) == ground(x, z);
                if (ok) { least = c; best = new int[]{x, z}; }
            }
            return best;
        }

        /** A bed of the kitchen garden behind a low fence, water in its middle. */
        private void garden(House near, int salt) {
            int[] c = open(salt, 3, near);
            if (c == null) return;
            int g = ground(c[0], c[1]);
            String[] crops = {"carrots", "beetroots", "potatoes", "wheat"};
            int first = l.pick(salt, 4);
            for (int b = -2; b <= 2; b++) for (int a = -2; a <= 2; a++) {
                int x = c[0] + a, z = c[1] + b;
                busy[z * l.w + x] = true;
                if (Math.abs(a) == 2 || Math.abs(b) == 2) { set(x, g, z, a == 0 && b == 2 ? facing(look.gate, Direction.SOUTH) : look.fence); set(x, g - 1, z, B("coarse_dirt")); continue; }
                if (a == 0 && b == 0) { set(x, g - 1, z, B("water")); set(x, g - 2, z, B("dirt")); continue; }
                set(x, g - 1, z, B("farmland").trySetValue(BlockStateProperties.MOISTURE, 7));
                String crop = crops[(first + b + 1) & 3];
                set(x, g, z, B(crop).trySetValue(crop.equals("beetroots") ? BlockStateProperties.AGE_3 : BlockStateProperties.AGE_7, 1 + (int) (2.9 * Stonework.hash(x0 + x, 2, z0 + z, 135))));
            }
        }

        /** The band's fire with logs to sit on. */
        private void fire(int salt) {
            int[] c = open(salt, 2, null);
            if (c == null) return;
            fire(c, ground(c[0], c[1]));
        }

        /** Straw under the fire makes its smoke rise high: one sees from afar that somebody is there. */
        private void fire(int[] c, int g) {
            set(c[0], g - 1, c[1], B("hay_block"));
            set(c[0], g, c[1], B("campfire").trySetValue(BlockStateProperties.LIT, true).trySetValue(BlockStateProperties.SIGNAL_FIRE, true));
            set(c[0] + 2, g, c[1], Frame.log(look.log, Direction.Axis.Z));
            set(c[0] - 1, g, c[1] + 2, Frame.log(look.log, Direction.Axis.X));
            keep(c[0], c[1], 2);
        }

        /** A lean-to of poles and rough boards against a wall, with bedding under it. */
        private void shed(int salt) {
            String[] cloth = {"brown_carpet", "gray_carpet", "red_carpet"};
            BlockState slab = B("dark_oak_slab"), pole = B("dark_oak_fence");
            pile(null, 5, 3, salt, (x, g, z, o, i, j) -> {
                boolean post = j == 2 && (i == 0 || i == 4);
                if (post) for (int v = 0; v < 2; v++) set(x, g + v, z, pole);
                set(x, g + 2, z, j == 0 ? top(slab) : post ? B("dark_oak_planks") : Stonework.hash(x0 + x, 0, z0 + z, 157) < 0.25 ? B("brown_wool") : bottom(slab));
                if (j < 2 && (i == 1 || i == 3)) set(x, g, z, j == 0 ? B("hay_block") : B(cloth[(salt + i) % 3]));
                if (i == 4 && j == 0) set(x, g, z, Inside.barrel());
            });
        }

        /** A tent of coarse cloth, a man's length long. */
        private void tent(int salt) {
            int[] c = open(salt, 3, null);
            boolean big = c != null;
            if (!big) c = open(salt, 2, null);
            if (c == null) return;
            tent(c, ground(c[0], c[1]), big ? 2 : 1, salt);
        }

        private void tent(int[] c, int g, int r, int salt) {
            boolean turn = l.roll(salt) < 0.5;
            BlockState cloth = B(l.roll(salt + 1) < 0.5 ? "light_gray_wool" : "brown_wool"), old = B(l.roll(salt + 1) < 0.5 ? "gray_wool" : "white_wool");
            for (int b = -r; b <= r; b++) for (int a = -r; a <= r; a++) {
                int x = c[0] + (turn ? b : a), z = c[1] + (turn ? a : b), y = g + r - Math.abs(a);
                set(x, y, z, Stonework.hash(x0 + x, y, z0 + z, 159) < 0.2 ? old : cloth);
                if (b == -r) for (int v = g; v < y; v++) set(x, v, z, cloth);   // closed at the back
                else if (a == 0 && b < r) set(x, g, z, B(b == 1 - r ? "white_carpet" : "red_carpet"));
            }
            keep(c[0], c[1], r);
            busy[(c[1] + (turn ? 0 : r + 1)) * l.w + c[0] + (turn ? r + 1 : 0)] = true;
        }

        /** Tents of the band that find no room within the walls, round a fire on the slope before the gate, their floors cut into it. */
        private void camp(int salt, int n) {
            Gate t = wards.get(wards.size() - 1).gate;
            int[] fire = null;
            for (int i = 0; i <= n; i++) {
                int[] best = null;
                double least = 1e9;
                for (int z = 4; z < l.d - 4; z++) for (int x = 4; x < l.w - 4; x++) {
                    double far = Math.hypot(x - t.x, z - t.z);
                    if (t.o(x, z) < 6 || Math.abs(t.a(x, z)) < 5 || far > 34) continue;
                    double c = 0.12 * far + 2.5 * Stonework.hash(x, salt + i, z, 167) + (fire == null ? 0 : 0.35 * Math.max(0, Math.hypot(x - fire[0], z - fire[1]) - 6));
                    if (c >= least) continue;
                    int lo = 9999, hi = -9999;
                    boolean ok = true;
                    for (int b = -3; b <= 3 && ok; b++) for (int a = -3; a <= 3 && ok; a++) {
                        int j = (z + b) * l.w + x + a;
                        ok = yard[j] == 0 && !l.wet[j] && !camped[j] && sink.writable(x0 + x + a, z0 + z + b);
                        for (Ward q : wards) ok &= q.depth(x + a, z + b) < -4;
                        lo = Math.min(lo, land[j]);
                        hi = Math.max(hi, land[j]);
                    }
                    c += 1.5 * (hi - lo);
                    if (!ok || hi - lo > 4 || c >= least) continue;
                    least = c;
                    best = new int[]{x, z};
                }
                if (best == null) return;
                int g = ground(best[0], best[1]);
                for (int b = -3; b <= 3; b++) for (int a = -3; a <= 3; a++) {
                    int x = best[0] + a, z = best[1] + b, j = z * l.w + x;
                    camped[j] = true;
                    if (Math.max(Math.abs(a), Math.abs(b)) == 3) continue;
                    for (int y = Math.min(land[j], g) - 1; y < g; y++) set(x, y, z, y == g - 1 ? B(Stonework.hash(x0 + x, 1, z0 + z, 169) < 0.5 ? "coarse_dirt" : arid ? "packed_mud" : "dirt_path") : B("dirt"));
                    for (int y = g; y < Math.max(land[j], g) + 3; y++) set(x, y, z, AIR);
                    land[j] = (short) g;
                }
                if (fire == null) { fire = best; fire(best, g); }
                else tent(best, g, 2, salt + 7 * i);
            }
        }

        /** Places outside the walls that are taken. */
        private final boolean[] camped = new boolean[l.w * l.d];

        /** A cage of dark timber for prisoners, empty but for straw. */
        private void cage(int salt) {
            int[] c = open(salt, 3, null);
            if (c == null) return;
            int g = ground(c[0], c[1]);
            for (int b = -2; b <= 2; b++) for (int a = -2; a <= 2; a++) {
                boolean post = Math.abs(a) == 2 && Math.abs(b) == 2, rim = Math.abs(a) == 2 || Math.abs(b) == 2;
                for (int y = 0; y < 3; y++) if (post) set(c[0] + a, g + y, c[1] + b, B("dark_oak_log")); else if (rim && !(b == 2 && a == 0 && y < 2)) set(c[0] + a, g + y, c[1] + b, y == 2 ? B("dark_oak_planks") : B("dark_oak_fence"));
                set(c[0] + a, g + 3, c[1] + b, bottom(B("dark_oak_slab")));
                if (!rim && Stonework.hash(a, salt, b, 137) < 0.3) set(c[0] + a, g, c[1] + b, B("hay_block"));
            }
            keep(c[0], c[1], 3);
        }

        /** The castle as a place other designs are drawn onto. */
        private final class Onto implements BlockSink {
            public boolean writable(int x, int z) { return l.has(x - x0, z - z0); }

            public BlockState get(int x, int y, int z) { return at(x - x0, y, z - z0); }

            public void set(int x, int y, int z, BlockState s) { Drawing.this.set(x - x0, y, z - z0, s); }

            public int surface(int x, int z) { return ground(x - x0, z - z0); }

            public int waterSurface(int x, int z) { return Integer.MIN_VALUE; }

            public int minY() { return base - 30; }

            public int maxY() { return base + 90; }

            public void spawnVillager(double x, double y, double z, String profession) { k.c.villager((int) Math.floor(x) - x0, (int) Math.floor(y) - base, (int) Math.floor(z) - z0, profession); }

            public void spawnAnimal(double x, double y, double z, String type) { k.c.animal((int) Math.floor(x) - x0, (int) Math.floor(y) - base, (int) Math.floor(z) - z0, x - Math.floor(x) - 0.5, z - Math.floor(z) - 0.5, type); }
        }

        // ================================================================================================= light

        /** Takes away lamps and torches that nothing holds any more: they would fall when the blocks are set, and nobody would have put another light there. */
        private void loose() {
            for (int y = base + k.top() + 1; y > base - 28; y--) for (int z = 0; z < l.d; z++) for (int x = 0; x < l.w; x++) {
                if (!k.drawn(x, y - base, z)) continue;
                BlockState b = k.at(x, y - base, z);
                if (!Kit.isLight(b)) continue;
                if (b.getBlock() instanceof net.minecraft.world.level.block.LanternBlock) {
                    if (!b.getValue(BlockStateProperties.HANGING) || holds(at(x, y + 1, z), Direction.DOWN) || slab(at(x, y + 1, z)) || at(x, y + 1, z).isAir() && holds(at(x, y + 2, z), Direction.DOWN)) continue;
                    set(x, y, z, holds(at(x, y - 1, z), Direction.UP) ? b.setValue(BlockStateProperties.HANGING, false) : AIR);
                } else if (k.unheld(x, y - base, z)) set(x, y, z, AIR);
            }
        }

        /** Whether a lamp holds on to that side of a block (as {@link Kit#flush} sees it). */
        private static boolean holds(BlockState b, Direction side) {
            return !(b.getBlock() instanceof net.minecraft.world.level.block.FenceGateBlock) && b.isFaceSturdy(net.minecraft.world.level.EmptyBlockGetter.INSTANCE, net.minecraft.core.BlockPos.ZERO, side, net.minecraft.world.level.block.SupportType.CENTER);
        }

        /** Puts torches where it would be dark enough for monsters: on floors, walks and yards inside the walls. */
        private void lights() {
            int w = l.w, d = l.d, y0 = Integer.MAX_VALUE, y1 = base + k.top() + 2;
            for (int i = 0; i < land.length; i++) if (yard[i] != 0 && yard[i] < DITCH) y0 = Math.min(y0, land[i]);
            y0 -= 3;
            int h = y1 - y0, n = w * d;
            byte[] light = new byte[n * h], clear = new byte[n * h];   // clear: 0 stone, 1 air, 2 something light passes
            int[] queue = new int[n * h];
            int tail = 0;
            for (int y = 0; y < h; y++) for (int z = 0; z < d; z++) for (int x = 0; x < w; x++) {
                int i = y * n + z * w + x;
                BlockState b = at(x, y + y0, z);
                clear[i] = (byte) (b.isAir() ? 1 : Kit.full(b) && b.canOcclude() ? 0 : 2);
                if (Kit.isLight(b)) { light[i] = (byte) b.getLightEmission(); queue[tail++] = i; }
            }
            flood(light, clear, queue, tail, w, d, h);
            int[] seen = new int[n * h], back = new int[4000];
            int turn = 0;
            for (int pass = 0; pass < 2; pass++) for (int y = 2; y < h - 2; y++) for (int z = 2; z < d - 2; z++) for (int x = 2; x < w - 2; x++) {
                int i = y * n + z * w + x;
                byte in = yard[z * w + x];
                if (light[i] > 0 || clear[i] == 0 || clear[i + n] == 0 || clear[i - n] != 0 || y + y0 < ground(x, z)) continue;
                if (in == 0 || in >= DITCH) { boolean tower = false; for (Tower t : towers) tower |= t.in(x, z, t.r + 1); if (!tower) continue; }
                turn++;
                int j = -1, head = 0, end = 0;   // the nearest place at head height with a wall behind it, as light goes
                back[end++] = i;
                seen[i] = turn;
                while (head < end && j < 0) {
                    int c = back[head++], cx = c % w, cz = c / w % d, cy = c / n;
                    if (cy > 2 && clear[c] == 1 && clear[c - n] == 1 && clear[c - 2 * n] == 0) for (Direction o : Frame.SIDES) {
                        int p = c + o.getStepX() + o.getStepZ() * w, py = cy + y0;
                        if (j >= 0 || clear[p] != 0 || k.at(cx + o.getStepX(), py - base, cz + o.getStepZ()).isAir()) continue;
                        set(cx, py, cz, facing(B("wall_torch"), o.getOpposite()));
                        j = c;
                    }
                    if (end > back.length - 8 || Math.abs(cx - x) + Math.abs(cy - y) + Math.abs(cz - z) > (pass == 0 ? 6 : 9)) continue;
                    for (int s : new int[]{1, -1, w, -w, n, -n}) { int p = c + s; if (p >= 0 && p < clear.length && clear[p] != 0 && seen[p] != turn) { seen[p] = turn; back[end++] = p; } }
                }
                if (j < 0) {   // no wall near: a post, in the yard only
                    if (pass == 0 && y + y0 == ground(x, z) && clear[i] == 1 && clear[i + n] == 1 && clear[i + 1] == 1 && clear[i - 1] == 1 && clear[i + w] == 1 && clear[i - w] == 1) {
                        set(x, y + y0, z, look.fence);
                        set(x, y + 1 + y0, z, B("lantern"));
                        j = i + n;
                    } else if (pass == 1 && clear[i] == 1 && clear[i + n] == 1) {   // on the top of a broken wall or tower: a torch between the stones
                        set(x, y + y0, z, B("torch"));
                        j = i;
                    } else continue;
                }
                light[j] = 14;
                queue[0] = j;
                flood(light, clear, queue, 1, w, d, h);
            }
        }

        private static void flood(byte[] light, byte[] clear, int[] q, int tail, int w, int d, int h) {
            int n = w * d, cap = q.length, head = 0, count = tail;
            tail %= cap;
            while (count > 0) {
                int i = q[head];
                head = (head + 1) % cap;
                count--;
                int v = light[i] - 1;
                if (v <= 0) continue;
                int x = i % w, z = i / w % d, y = i / n;
                for (int s = 0; s < 6; s++) {
                    int j = switch (s) { case 0 -> x > 0 ? i - 1 : -1; case 1 -> x < w - 1 ? i + 1 : -1; case 2 -> z > 0 ? i - w : -1; case 3 -> z < d - 1 ? i + w : -1; case 4 -> y > 0 ? i - n : -1; default -> y < h - 1 ? i + n : -1; };
                    if (j < 0 || clear[j] == 0 || light[j] >= v || count >= cap) continue;
                    light[j] = (byte) v;
                    q[tail] = j;
                    tail = (tail + 1) % cap;
                    count++;
                }
            }
        }
    }

    /** Whether a column of the world is walls or towers of a stage; the open doors of its gates are not. */
    public boolean stone(int stage, int wx, int wz) {
        int x = wx - x0, z = wz - z0;
        for (Tower t : l.towers) if (t.lives(stage) && t.in(x, z)) return true;
        for (Ward q : l.wards) if (q.lives(stage) && !(Math.abs(q.gate.a(x, z)) <= q.gate.half && Math.abs(q.gate.o(x, z)) <= q.thick + 1)) {
            double d = q.depth(x, z);
            if (d >= 0 && d < q.thick) return true;
        }
        return false;
    }

    /** Whether a column of the world is in the ditch of a stage. */
    public boolean ditch(int stage, int wx, int wz) {
        Ward q = outer(stage);
        double d = q.depth(wx - x0, wz - z0);
        return ditched(q) && d < -BERM && d > -MOAT;
    }

    /** Whether a column of the world is on the deck that leads from the outer gate over the ditch of a stage. */
    public boolean deck(int stage, int wx, int wz) {
        Gate t = outer(stage).gate;
        double o = t.o(wx - x0, wz - z0);
        return ditched(outer(stage)) && Math.abs(t.a(wx - x0, wz - z0)) <= t.half && o > 0 && o <= MOAT + 1;
    }

    /** What stands in its yards at a stage, and its oldest tower, for maps. */
    public List<TownMap.Building> buildings(int stage) {
        List<TownMap.Building> all = new ArrayList<>();
        for (House h : l.houses) if (h.lives(stage)) all.add(new TownMap.Building(h.use.name(), x0 + h.x, z0 + h.z, h.sx(), h.sz(), h.front.get2DDataValue()));
        for (Tower t : l.towers) if (t.great && t.lives(stage)) {
            int r = Math.max(1, (int) Math.round(t.form == CastleLayout.Form.SQUARE ? t.r : t.r * 0.68));
            Direction front = t.ward == null || t.ward.gate == null ? Direction.SOUTH : t.ward.gate.out;
            all.add(new TownMap.Building("KEEP", x0 + t.x - r, z0 + t.z - r, 2 * r + 1, 2 * r + 1, front.get2DDataValue()));
        }
        return all;
    }
}
