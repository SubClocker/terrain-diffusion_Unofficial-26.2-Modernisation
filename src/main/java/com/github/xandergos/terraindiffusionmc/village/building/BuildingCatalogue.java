package com.github.xandergos.terraindiffusionmc.village.building;

import com.github.xandergos.terraindiffusionmc.village.BlockSink;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;

import java.util.EnumMap;
import java.util.Map;

/**
 * The design of every {@link BuildingType}, by the {@link Tradition} of the place ({@link Traditions}).
 */
public final class BuildingCatalogue {
    private static final Map<BuildingType, BuildingDesign> DESIGNS = new EnumMap<>(BuildingType.class);

    static {
        Traditions.register();
        for (BuildingType t : BuildingType.values()) if (!DESIGNS.containsKey(t)) throw new IllegalStateException("no design for " + t);
    }

    private BuildingCatalogue() {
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
        if (b.type().ownGround()) return;
        int gy = b.groundY(), w = b.width(), d = b.depth();
        BlockState air = Blocks.AIR.defaultBlockState(), dirt = Blocks.DIRT.defaultBlockState();
        int clear = b.type().height + d / 2 + 4 + 4 * Math.max(0, b.floors() - 2);
        for (int lz = 0; lz < d; lz++)
            for (int lx = 0; lx < w; lx++) {
                int x = b.worldX(lx, lz), z = b.worldZ(lx, lz);
                if (!sink.writable(x, z)) continue;
                int s = sink.surface(x, z);
                boolean apron = lz < b.type().frontWall;   // under the eaves: the street's paving stays, or the ground's own cover on a new level
                BlockState cover = apron ? sink.get(x, s - 1, z) : dirt;
                if (!cover.isSolidRender()) cover = dirt;
                for (int y = Math.min(s, gy) - 2; y < gy; y++) {
                    if (apron && y == gy - 1 && s == gy) continue;
                    if (y >= s - 1 || y >= gy - 1) sink.set(x, y, z, apron && y >= gy - 1 ? cover : Stonework.block(b.palette(), Stonework.Use.RUBBLE, Stonework.Form.FULL, x, y, z));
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

    /** Kinds of {@link #places}: a fire that heats a room, the household's firewood, where a guard stands, the chest with the arms, a horse's stand, the light of a lighthouse, the ledger of a town hall, a free grave of a burial ground (the cell of its stone), where a large tree belongs (beside the plot). */
    public static final int PLACE_HEARTH = 0, PLACE_WOOD = 1, PLACE_GUARD = 2, PLACE_ARMS = 3, PLACE_STALL = 4, PLACE_LIGHT = 5, PLACE_LEDGER = 6, PLACE_GRAVE = 7, PLACE_TREE = 8;

    /**
     * The places in and at a building that have a use, {@code {lx, ly, lz, kind}} in its own frame; the hearth and the arms are the
     * block itself, the others the cell somebody stands in. Like {@link #doors} this draws the design once.
     */
    public static int[][] places(BuildingSite site) {
        BuildingCanvas canvas = new BuildingCanvas(site, NOTHING);
        design(site.type()).build(site, canvas);
        return canvas.places.toArray(new int[0][]);
    }

    /** A world without columns: every block falls into it. */
    static final BlockSink NOTHING = new BlockSink() {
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
