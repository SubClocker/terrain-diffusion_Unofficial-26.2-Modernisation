package com.github.xandergos.terraindiffusionmc.village.building;

import com.github.xandergos.terraindiffusionmc.village.BlockSink;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;

import java.util.EnumMap;
import java.util.Map;

/**
 * The design of every {@link BuildingType}. Each type starts with the {@link PlaceholderDesigns placeholder} (simple
 * timber-and-stone boxes with the right footprint, door to the street, beds and job-site blocks); real designs replace
 * them with {@link #register}, e.g. from a static initialiser of the class that holds them, called from
 * {@link #registerDefaults()}.
 */
public final class BuildingCatalogue {
    private static final Map<BuildingType, BuildingDesign> DESIGNS = new EnumMap<>(BuildingType.class);

    static {
        for (BuildingType t : BuildingType.values()) DESIGNS.put(t, PlaceholderDesigns.INSTANCE);
        registerDefaults();
    }

    private BuildingCatalogue() {
    }

    /** Hook for the real designs: register them here so they load with the catalogue. */
    private static void registerDefaults() {
        Dwellings.register();
        Churches.register();
        Works.register();
        Traditions.register();
    }

    /** Replaces the design of a type. */
    public static synchronized void register(BuildingType type, BuildingDesign design) {
        DESIGNS.put(type, design);
    }

    public static BuildingDesign design(BuildingType type) {
        return DESIGNS.get(type);
    }

    /** Draws one building (the parts in the chunk being generated). Returns the beds drawn. */
    public static int build(BuildingSite site, BlockSink sink) {
        BuildingCanvas canvas = new BuildingCanvas(site, sink);
        design(site.type()).build(site, canvas);
        return canvas.beds();
    }

    /**
     * Prepares the ground and draws one building: foundation from the terrain up to the floor and air above, over the
     * levelled part of the plot; the garden rows keep their natural ground, which the design works on.
     */
    public static int place(BuildingSite site, BlockSink sink) {
        prepare(site, sink);
        return build(site, sink);
    }

    /** Levels the building's part of the plot (see {@link #place}). */
    public static void prepare(BuildingSite b, BlockSink sink) {
        int gy = b.groundY(), w = b.width(), d = b.depth();
        BlockState air = Blocks.AIR.defaultBlockState(), dirt = Blocks.DIRT.defaultBlockState();
        int clear = b.type().height + d / 2 + 4;
        for (int lz = 0; lz < d; lz++)
            for (int lx = 0; lx < w; lx++) {
                int x = b.worldX(lx, lz), z = b.worldZ(lx, lz);
                if (!sink.writable(x, z)) continue;
                int s = sink.surface(x, z);
                boolean apron = lz < b.type().frontWall;   // under the eaves: the street's paving stays
                for (int y = Math.min(s, gy) - 2; y < gy; y++) {
                    if (apron && y == gy - 1 && !sink.get(x, y, z).isAir() && s >= gy) continue;
                    if (y >= s - 1 || y >= gy - 1) sink.set(x, y, z, apron && y >= gy - 1 ? dirt : Stonework.block(b.palette(), Stonework.Use.RUBBLE, Stonework.Form.FULL, x, y, z));
                }
                for (int y = gy; y < Math.max(gy + clear, s + 4); y++) if (!sink.get(x, y, z).isAir()) sink.set(x, y, z, air);
            }
    }

    /** Door kinds of {@link #doors}. */
    public static final int DOOR_FRONT = 0, DOOR_YARD = 1, DOOR_CART = 2;

    /**
     * The walking cells just outside a building's doors and cart openings, {@code {lx, lz, kind}} at {@code ly = 0}, for
     * the paths that lead to them. Draws the design into nothing, so call it once per building and keep the answer.
     */
    public static int[][] doors(BuildingSite site) {
        BuildingCanvas canvas = new BuildingCanvas(site, NOTHING);
        design(site.type()).build(site, canvas);
        return canvas.doors.toArray(new int[0][]);
    }

    /** A world without columns: every block falls into it. */
    private static final BlockSink NOTHING = new BlockSink() {
        public boolean writable(int x, int z) { return false; }
        public BlockState get(int x, int y, int z) { return Blocks.AIR.defaultBlockState(); }
        public void set(int x, int y, int z, BlockState state) { }
        public int surface(int x, int z) { return 0; }
        public int waterSurface(int x, int z) { return Integer.MIN_VALUE; }
        public int minY() { return 0; }
        public int maxY() { return 0; }
        public void spawnVillager(double x, double y, double z, String profession) { }
    };
}
