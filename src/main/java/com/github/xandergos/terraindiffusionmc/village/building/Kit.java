package com.github.xandergos.terraindiffusionmc.village.building;

import net.minecraft.core.Direction;
import net.minecraft.world.level.EmptyBlockGetter;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.CrossCollisionBlock;
import net.minecraft.world.level.block.FenceBlock;
import net.minecraft.world.level.block.FenceGateBlock;
import net.minecraft.world.level.block.IronBarsBlock;
import net.minecraft.world.level.block.LeavesBlock;
import net.minecraft.world.level.block.StairBlock;
import net.minecraft.world.level.block.WallBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import net.minecraft.world.level.block.state.properties.Half;
import net.minecraft.world.level.block.state.properties.SlabType;
import net.minecraft.world.level.block.state.properties.WallSide;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.SplittableRandom;

/**
 * The drawing kit of the real building designs: buffers every block of one building in its local frame, so the
 * design can look at what it has drawn (never at the world, which would differ from chunk to chunk), computes fence,
 * pane and wall connections at the end (world generation does not update block shapes), and then writes everything
 * through the {@link BuildingCanvas}. All random choices come from the building's seed, in drawing order, so a design
 * stays a pure function of its {@link BuildingSite}.
 *
 * <p>Also holds the shared parts: timber-framed and masonry walls with proud posts, windows with shutters, doors,
 * slab roofs on any height field (gabled, hipped, gambrel, flat), chimneys, furniture and outdoor clutter.
 */
final class Kit {
    final BuildingSite s;
    final BuildingCanvas c;
    final Palette p;
    final SplittableRandom r;
    final Style st;
    /** Size of the part being drawn (the plot, or the part a {@link #view} looks at). */
    int w, d;
    /** Rows behind the building that may be drawn on (garden). */
    int garden;
    /** The blocks drawn, by row, z and x of the plot; null where nothing is. */
    private static final int LOW = 32, ROWS = 128;
    private final BlockState[] buf;
    private final int bw, bd;
    private int minRow = ROWS, maxRow = -1;
    /** Light-giving blocks drawn (lanterns, torches, campfires...), for statistics. */
    int lights;

    Kit(BuildingSite s, BuildingCanvas c) {
        this.s = s;
        this.c = c;
        this.p = s.palette();
        this.r = new SplittableRandom(s.seed() ^ 0x5DEECE66DL);
        this.w = s.width();
        this.d = s.depth();
        this.garden = s.garden();
        this.bw = w;
        this.bd = d + garden;
        this.buf = new BlockState[bw * bd * ROWS];
        this.roofBottom = new Columns(w, bd);
        this.roofTop = new Columns(w, bd);
        this.st = Style.of(p, r, s.type(), s.settlementSize());
    }

    // ================================================================================================= blocks

    private static final Map<String, BlockState> CACHE = new java.util.concurrent.ConcurrentHashMap<>();

    /** A block by vanilla name (air if unknown). */
    static BlockState B(String name) {
        return CACHE.computeIfAbsent(name, Palette::b);
    }

    static BlockState stair(BlockState s, Direction upslope, boolean top) {
        return s.trySetValue(BlockStateProperties.HORIZONTAL_FACING, upslope).trySetValue(BlockStateProperties.HALF, top ? Half.TOP : Half.BOTTOM);
    }

    static BlockState slab(BlockState s, SlabType t) {
        return s.trySetValue(BlockStateProperties.SLAB_TYPE, t);
    }

    static BlockState bottom(BlockState s) { return slab(s, SlabType.BOTTOM); }

    static BlockState top(BlockState s) { return slab(s, SlabType.TOP); }

    static BlockState axis(BlockState s, Direction.Axis a) {
        return s.trySetValue(BlockStateProperties.AXIS, a);
    }

    static BlockState facing(BlockState s, Direction f) {
        if (s.hasProperty(BlockStateProperties.HORIZONTAL_FACING) && f.getAxis().isHorizontal())
            return s.setValue(BlockStateProperties.HORIZONTAL_FACING, f);
        return s.trySetValue(BlockStateProperties.FACING, f);
    }

    /** An open trapdoor lying flat against the wall behind it ({@code out} = direction away from the wall). */
    static BlockState shutter(BlockState trapdoor, Direction out) {
        return trapdoor.trySetValue(BlockStateProperties.HORIZONTAL_FACING, out).trySetValue(BlockStateProperties.OPEN, true);
    }

    static boolean isShutter(BlockState b) { return b.getBlock() instanceof net.minecraft.world.level.block.TrapDoorBlock; }

    static BlockState hanging(BlockState lantern) {
        return lantern.trySetValue(BlockStateProperties.HANGING, true);
    }

    // ================================================================================================= buffer

    /** Origin and turn of the current view. */
    private int vx, vz;
    private Direction vf = Direction.NORTH;
    private net.minecraft.world.level.block.Rotation vr = net.minecraft.world.level.block.Rotation.NONE;

    /**
     * Draws {@code part} as if the rectangle at (x, z) of the plot, {@code w} wide along its front and {@code d} deep, were a
     * plot of its own whose front faces {@code front}: a stable round a yard is drawn with the same code as one at the street.
     */
    void view(int x, int z, int w, int d, Direction front, Runnable part) {
        int ow = this.w, od = this.d, og = garden, ox = vx, oz = vz;
        Direction of = vf;
        var or = vr;
        Columns rb = roofBottom, rt = roofTop;
        var dd = new ArrayList<>(doors);
        roofBottom = new Columns(w, d);
        roofTop = new Columns(w, d);
        doors.clear();
        this.w = w; this.d = d; garden = 0; vx = x; vz = z; vf = front;
        vr = switch (front) {
            case EAST -> net.minecraft.world.level.block.Rotation.CLOCKWISE_90;
            case SOUTH -> net.minecraft.world.level.block.Rotation.CLOCKWISE_180;
            case WEST -> net.minecraft.world.level.block.Rotation.COUNTERCLOCKWISE_90;
            default -> net.minecraft.world.level.block.Rotation.NONE;
        };
        part.run();
        this.w = ow; this.d = od; garden = og; vx = ox; vz = oz; vf = of; vr = or;
        roofBottom = rb;
        roofTop = rt;
        doors.clear(); doors.addAll(dd);
    }

    /** Plot coordinates of a cell of the current view. */
    int plotX(int x, int z) {
        return switch (vf) { case EAST -> vx + d - 1 - z; case SOUTH -> vx + w - 1 - x; case WEST -> vx + z; default -> vx + x; };
    }

    int plotZ(int x, int z) {
        return switch (vf) { case EAST -> vz + x; case SOUTH -> vz + d - 1 - z; case WEST -> vz + w - 1 - x; default -> vz + z; };
    }

    /** World position of a cell of the current view, and a direction of the view turned to the world. */
    int worldX(int x, int z) { return s.worldX(plotX(x, z), plotZ(x, z)); }

    int worldZ(int x, int z) { return s.worldZ(plotX(x, z), plotZ(x, z)); }

    Direction world(Direction d) { return d == null ? null : c.turn(vr.rotate(d)); }

    /** Natural ground (walking level) under a cell of the current view, relative to the floor. */
    int ground(int x, int z) { return s.terrain(plotX(x, z), plotZ(x, z)); }

    /** A door's or gate's outer walking cell (see {@link BuildingCatalogue#doors}); not from inside a view. */
    void doorAt(int x, int z, int kind) {
        if (vf == Direction.NORTH && vx == 0 && vz == 0) c.doorAt(x, z, kind);
    }

    private BlockState turned(BlockState b) { return vr == net.minecraft.world.level.block.Rotation.NONE ? b : b.rotate(vr); }

    /** Place in the buffer of a cell of the plot, -1 outside the plot: nothing is ever drawn there. */
    private int slot(int x, int y, int z) {
        y += LOW;
        return x < 0 || z < 0 || x >= bw || z >= bd || y < 0 || y >= ROWS ? -1 : (y * bd + z) * bw + x;
    }

    private int at0(int x, int y, int z) { return slot(plotX(x, z), y, plotZ(x, z)); }

    void set(int x, int y, int z, BlockState b) {
        if (b == null) return;
        int i = at0(x, y, z);
        if (i < 0) return;
        if (b.getBlock() instanceof LeavesBlock) b = b.trySetValue(BlockStateProperties.PERSISTENT, true);
        buf[i] = turned(b);
        minRow = Math.min(minRow, y + LOW);
        maxRow = Math.max(maxRow, y + LOW);
    }

    /** Sets only where nothing has been drawn yet. */
    boolean put(int x, int y, int z, BlockState b) {
        int i = at0(x, y, z);
        if (i < 0 || buf[i] != null) return false;
        set(x, y, z, b);
        return true;
    }

    /** What has been drawn there, as it stands in the plot's frame (not turned to a view). */
    BlockState at(int x, int y, int z) { return raw(plotX(x, z), y, plotZ(x, z)); }

    private static final BlockState AIR = Blocks.AIR.defaultBlockState();

    private BlockState raw(int x, int y, int z) {
        int i = slot(x, y, z);
        return i < 0 || buf[i] == null ? AIR : buf[i];
    }

    boolean free(int x, int y, int z) { return at(x, y, z).isAir(); }

    boolean drawn(int x, int y, int z) {
        int i = at0(x, y, z);
        return i >= 0 && buf[i] != null;
    }

    void fill(int x0, int y0, int z0, int x1, int y1, int z1, BlockState b) {
        for (int y = Math.min(y0, y1); y <= Math.max(y0, y1); y++)
            for (int z = Math.min(z0, z1); z <= Math.max(z0, z1); z++)
                for (int x = Math.min(x0, x1); x <= Math.max(x0, x1); x++) set(x, y, z, b);
    }

    void air(int x0, int y0, int z0, int x1, int y1, int z1) {
        fill(x0, y0, z0, x1, y1, z1, Blocks.AIR.defaultBlockState());
    }

    // ================================================================================================= randomness

    double rnd() { return r.nextDouble(); }

    boolean chance(double q) { return r.nextDouble() < q; }

    int ri(int lo, int hiIncl) { return hiIncl <= lo ? lo : lo + r.nextInt(hiIncl - lo + 1); }

    @SafeVarargs
    final <T> T pick(T... a) { return a[r.nextInt(a.length)]; }

    /** A per-position hash in [0, 1) independent of drawing order (weathering). */
    double h(int x, int y, int z) {
        long v = s.seed() * 0x9E3779B97F4A7C15L + x * 0x632BE59BD9B4E019L + y * 0x85157AF5L + z * 0xC2B2AE3D27D4EB4FL;
        v ^= v >>> 31; v *= 0xBF58476D1CE4E5B9L; v ^= v >>> 29;
        return (v >>> 11) * 0x1.0p-53;
    }

    // ================================================================================================= flush

    /** Computes connections and writes the buffer to the canvas. Call once, at the end of a design. */
    void flush() {
        int row = bw * bd, n = 0;
        int[] at = new int[256];
        BlockState[] to = new BlockState[256];
        for (int i = minRow * row; i < (maxRow + 1) * row; i++) {
            BlockState b = buf[i];
            if (b == null) continue;
            Block blk = b.getBlock();
            int x = i % bw, z = i / bw % bd, y = i / row - LOW;
            BlockState c = b;
            if (blk instanceof CrossCollisionBlock || blk instanceof WallBlock) c = connect(x, y, z, b);
            else if (blk instanceof StairBlock) c = b.setValue(StairBlock.SHAPE, stairShape(x, y, z, b));
            if (c == b) continue;
            if (n == at.length) { at = java.util.Arrays.copyOf(at, 2 * n); to = java.util.Arrays.copyOf(to, 2 * n); }
            at[n] = i;
            to[n++] = c;
        }
        for (int j = 0; j < n; j++) buf[at[j]] = to[j];
        for (int i = minRow * row; i < (maxRow + 1) * row; i++) {
            BlockState b = buf[i];
            if (b == null) continue;
            if (isLight(b)) lights++;
            c.set(i % bw, i / row - LOW, i / bw % bd, b);
        }
    }

    /** The vanilla stair-shape rule (corners) worked out on the buffer, so roofs come out with their final shapes. */
    private net.minecraft.world.level.block.state.properties.StairsShape stairShape(int x, int y, int z, BlockState b) {
        Direction f = b.getValue(StairBlock.FACING);
        Half half = b.getValue(StairBlock.HALF);
        BlockState front = raw(x + f.getStepX(), y, z + f.getStepZ());
        if (front.getBlock() instanceof StairBlock && front.getValue(StairBlock.HALF) == half) {
            Direction d1 = front.getValue(StairBlock.FACING);
            if (d1.getAxis() != f.getAxis() && canTakeShape(x, y, z, b, d1.getOpposite()))
                return d1 == f.getCounterClockWise() ? net.minecraft.world.level.block.state.properties.StairsShape.OUTER_LEFT
                        : net.minecraft.world.level.block.state.properties.StairsShape.OUTER_RIGHT;
        }
        BlockState back = raw(x - f.getStepX(), y, z - f.getStepZ());
        if (back.getBlock() instanceof StairBlock && back.getValue(StairBlock.HALF) == half) {
            Direction d2 = back.getValue(StairBlock.FACING);
            if (d2.getAxis() != f.getAxis() && canTakeShape(x, y, z, b, d2))
                return d2 == f.getCounterClockWise() ? net.minecraft.world.level.block.state.properties.StairsShape.INNER_LEFT
                        : net.minecraft.world.level.block.state.properties.StairsShape.INNER_RIGHT;
        }
        return net.minecraft.world.level.block.state.properties.StairsShape.STRAIGHT;
    }

    private boolean canTakeShape(int x, int y, int z, BlockState b, Direction face) {
        BlockState n = raw(x + face.getStepX(), y, z + face.getStepZ());
        return !(n.getBlock() instanceof StairBlock) || n.getValue(StairBlock.FACING) != b.getValue(StairBlock.FACING)
                || n.getValue(StairBlock.HALF) != b.getValue(StairBlock.HALF);
    }

    static boolean isLight(BlockState b) {
        return b.getLightEmission() > 0;
    }

    private BlockState connect(int x, int y, int z, BlockState b) {
        Block blk = b.getBlock();
        Direction[] dirs = {Direction.NORTH, Direction.EAST, Direction.SOUTH, Direction.WEST};
        if (blk instanceof WallBlock) {
            boolean[] con = new boolean[4];
            for (int i = 0; i < 4; i++) {
                Direction dd = dirs[i];
                BlockState n = raw(x + dd.getStepX(), y, z + dd.getStepZ());
                con[i] = n.getBlock() instanceof WallBlock || full(n) || n.getBlock() instanceof FenceGateBlock;
            }
            BlockState above = raw(x, y + 1, z);
            boolean straight = (con[0] && con[2] && !con[1] && !con[3]) || (con[1] && con[3] && !con[0] && !con[2]);
            boolean tall = !above.isAir() && !(above.getBlock() instanceof WallBlock);
            b = b.trySetValue(WallBlock.UP, !straight);
            WallSide side = tall ? WallSide.TALL : WallSide.LOW;
            b = b.trySetValue(WallBlock.NORTH, con[0] ? side : WallSide.NONE).trySetValue(WallBlock.EAST, con[1] ? side : WallSide.NONE)
                    .trySetValue(WallBlock.SOUTH, con[2] ? side : WallSide.NONE).trySetValue(WallBlock.WEST, con[3] ? side : WallSide.NONE);
            return b;
        }
        boolean fence = blk instanceof FenceBlock, pane = blk instanceof IronBarsBlock;
        for (int i = 0; i < 4; i++) {
            Direction dd = dirs[i];
            BlockState n = raw(x + dd.getStepX(), y, z + dd.getStepZ());
            Block nb = n.getBlock();
            boolean con;
            if (fence) con = nb instanceof FenceBlock && n.is(net.minecraft.tags.BlockTags.WOODEN_FENCES) == b.is(net.minecraft.tags.BlockTags.WOODEN_FENCES)
                    || nb instanceof FenceGateBlock || full(n);
            else if (pane) con = nb instanceof IronBarsBlock || nb instanceof WallBlock || full(n);
            else con = false;
            b = b.trySetValue(switch (i) { case 0 -> CrossCollisionBlock.NORTH; case 1 -> CrossCollisionBlock.EAST; case 2 -> CrossCollisionBlock.SOUTH; default -> CrossCollisionBlock.WEST; }, con);
        }
        return b;
    }

    static boolean full(BlockState n) {
        if (n.isAir()) return false;
        try {
            return n.isCollisionShapeFullBlock(EmptyBlockGetter.INSTANCE, BlockPos.ZERO);
        } catch (RuntimeException e) {
            return false;
        }
    }

    // ================================================================================================= villagers

    /** A bed (foot at x,y,z, head one step towards {@code headward}) with its villager. */
    void bed(int x, int y, int z, Direction headward) {
        BlockState bed = this.bed != null ? this.bed : st.bed;
        c.bed(plotX(x, z), y, plotZ(x, z), vr.rotate(headward), bed);
        BlockState foot = bed.trySetValue(BlockStateProperties.HORIZONTAL_FACING, headward)
                .trySetValue(BlockStateProperties.BED_PART, net.minecraft.world.level.block.state.properties.BedPart.FOOT);
        set(x, y, z, foot);
        set(x + headward.getStepX(), y, z + headward.getStepZ(),
                foot.trySetValue(BlockStateProperties.BED_PART, net.minecraft.world.level.block.state.properties.BedPart.HEAD));
        beds++;
    }

    int beds;
    int jobs;
    /** The household's bed colour. */
    BlockState bed;

    /** A job-site block; in a building without beds, a villager of that profession standing at (sx, y, sz). */
    void job(int x, int y, int z, BlockState state, String profession, int sx, int sz) {
        set(x, y, z, state);
        jobs++;
        if (s.type().beds(s.variant()) == 0) c.villager(plotX(sx, sz), y, plotZ(sx, sz), profession);
    }

    void animal(int x, int y, int z, String type) {
        c.animal(plotX(x, z), y, plotZ(x, z), type);
    }

    // ================================================================================================= walls

    /** The four walls of a rectangle on the wall plane, posts at corners and every {@code bay} blocks. */
    void walls(int x0, int z0, int x1, int z1, int y0, int y1, BlockState infill, BlockState post, int bay) {
        for (int y = y0; y <= y1; y++) {
            for (int x = x0; x <= x1; x++) {
                set(x, y, z0, isPost(x - x0, x1 - x0, bay) ? post : infill);
                set(x, y, z1, isPost(x - x0, x1 - x0, bay) ? post : infill);
            }
            for (int z = z0 + 1; z < z1; z++) {
                set(x0, y, z, isPost(z - z0, z1 - z0, bay) ? post : infill);
                set(x1, y, z, isPost(z - z0, z1 - z0, bay) ? post : infill);
            }
        }
    }

    /** Whether position i of a wall of length n+1 carries a post (corners and every bay, spread evenly). */
    static boolean isPost(int i, int n, int bay) {
        if (i == 0 || i == n) return true;
        if (bay <= 0 || n < bay + 2) return false;
        int k = Math.max(1, Math.round(n / (float) bay));
        for (int j = 1; j < k; j++) if (i == Math.round(j * n / (float) k)) return true;
        return false;
    }

    /** Horizontal beams along the top of a wall rectangle (wall plate / floor beam). */
    void beams(int x0, int z0, int x1, int z1, int y, BlockState log) {
        for (int x = x0 + 1; x < x1; x++) { set(x, y, z0, axis(log, Direction.Axis.X)); set(x, y, z1, axis(log, Direction.Axis.X)); }
        for (int z = z0 + 1; z < z1; z++) { set(x0, y, z, axis(log, Direction.Axis.Z)); set(x1, y, z, axis(log, Direction.Axis.Z)); }
    }

    /** Posts standing proud of the wall face (one block outside the wall plane) at the intermediate posts. */
    void proudPosts(int x0, int z0, int x1, int z1, int y0, int y1, BlockState post, int bay) {
        for (int x = x0 + 1; x < x1; x++)
            if (isPost(x - x0, x1 - x0, bay)) { fill(x, y0, z0 - 1, x, y1, z0 - 1, post); fill(x, y0, z1 + 1, x, y1, z1 + 1, post); }
        for (int z = z0 + 1; z < z1; z++)
            if (isPost(z - z0, z1 - z0, bay)) { fill(x0 - 1, y0, z, x0 - 1, y1, z, post); fill(x1 + 1, y0, z, x1 + 1, y1, z, post); }
    }

    /** Masonry weathering: mossy and cracked blocks, more at the base. */
    BlockState weathered(int x, int y, int z, BlockState base, int yBase) {
        double q = h(x, y, z), lowness = Math.max(0, 2 - (y - yBase)) * 0.12;
        if (q < 0.06 + lowness) return st.baseMossy;
        if (q > 0.94 - lowness * 0.3) return st.baseCracked;
        return base;
    }

    void masonryWalls(int x0, int z0, int x1, int z1, int y0, int y1, BlockState block, BlockState corner) {
        for (int y = y0; y <= y1; y++) {
            for (int x = x0; x <= x1; x++) {
                boolean cx = x == x0 || x == x1;
                set(x, y, z0, cx && corner != null ? corner : weathered(x, y, z0, block, y0));
                set(x, y, z1, cx && corner != null ? corner : weathered(x, y, z1, block, y0));
            }
            for (int z = z0 + 1; z < z1; z++) {
                set(x0, y, z, weathered(x0, y, z, block, y0));
                set(x1, y, z, weathered(x1, y, z, block, y0));
            }
        }
    }

    /** Fills the floor of a rectangle at y (planks, stone...). */
    void floor(int x0, int z0, int x1, int z1, int y, BlockState b) {
        fill(x0, y, z0, x1, y, z1, b);
    }

    // ================================================================================================= openings

    /** A door in a wall at (x, y, z), opening towards {@code out}; clears the cell outside. */
    void door(int x, int y, int z, Direction out, BlockState door) {
        BlockState dd = door.trySetValue(BlockStateProperties.HORIZONTAL_FACING, out);
        set(x, y, z, dd.trySetValue(BlockStateProperties.DOUBLE_BLOCK_HALF, DoubleBlockHalf.LOWER));
        set(x, y + 1, z, dd.trySetValue(BlockStateProperties.DOUBLE_BLOCK_HALF, DoubleBlockHalf.UPPER));
        doors.add(new int[]{x, y, z, out.get2DDataValue()});
        if (y == 0) c.doorAt(x + out.getStepX(), z + out.getStepZ(), out == Direction.NORTH ? BuildingCatalogue.DOOR_FRONT : BuildingCatalogue.DOOR_YARD);
    }

    final List<int[]> doors = new ArrayList<>();

    /** A window pane (1 or 2 high) in a wall at (x, y, z), shutters and a flower box on the outside. */
    void window(int x, int y, int z, Direction out, int height, boolean shutters, boolean flowers) {
        for (int i = 0; i < height; i++) set(x, y + i, z, st.window);
        Direction along = out.getClockWise();
        int ox = x + out.getStepX(), oz = z + out.getStepZ();
        if (shutters) {
            for (int sgn = -1; sgn <= 1; sgn += 2) {
                int sx = ox + along.getStepX() * sgn, sz = oz + along.getStepZ() * sgn;
                for (int i = 0; i < height; i++) if (free(sx, y + i, sz)) set(sx, y + i, sz, shutter(st.shutter, out));
            }
        }
        if (flowers && free(ox, y - 1, oz)) {
            if (y - 1 <= 0) set(ox, 0, oz, flowerPot());
            else set(ox, y - 1, oz, B(pick("azalea_leaves", "flowering_azalea_leaves", "flowering_azalea_leaves")));
        }
    }

    BlockState flowerPot() {
        return B(pick("potted_red_tulip", "potted_poppy", "potted_dandelion", "potted_azure_bluet", "potted_oxeye_daisy",
                "potted_cornflower", "potted_fern", "potted_allium", "potted_orange_tulip", "potted_lily_of_the_valley",
                p.arid() ? "potted_dead_bush" : "potted_blue_orchid", p.arid() ? "potted_cactus" : "potted_pink_tulip"));
    }

    // ================================================================================================= roofs

    /** Roof shapes for {@link #roof}. */
    static final int GABLE_X = 0, GABLE_Z = 1, HIP = 2, FLAT = 3, GAMBREL_X = 4, GAMBREL_Z = 5;

    /** Lowest roof unit (half blocks, absolute: 2 * y) under each roof column, or MAX where no roof. */
    Columns roofBottom, roofTop;

    /** Highest half block of the roof over a column (MIN where none), and a full block of turf laid on it. */
    int roofTopHalf(int x, int z) { return roofTop.get(x, z, Integer.MIN_VALUE); }

    void sod(int x, int z, int y) {
        roofBottom.put(x, z, 2 * y);
        roofTop.put(x, z, 2 * y + 2);
    }

    int roofTopY(int x, int z) {
        Integer t = roofTop.get(x, z);
        return t == null ? Integer.MIN_VALUE : (t - 1) >> 1;
    }

    int roofUnderY(int x, int z) {
        Integer b = roofBottom.get(x, z);
        return b == null ? Integer.MAX_VALUE : Math.floorDiv(b, 2) - ((b & 1) == 0 ? 1 : 0);
    }

    /**
     * A roof over the rectangle (x0..x1, z0..z1, overhang included), its eave slab at {@code baseY}. {@code pitch2}:
     * half blocks of rise per row, doubled (2 = one slab per row, 3 = 1.5, 4 = a full block per row). Covered with
     * slabs; a stair only where a column steps a whole block above its lower neighbour at the top of the slope.
     */
    void roof(int x0, int z0, int x1, int z1, int baseY, int shape, int pitch2, Mat m) {
        if (shape != FLAT && pitch2 >= 3) { stairRoof(x0, z0, x1, z1, baseY, shape, m); return; }
        slabRoof(x0, z0, x1, z1, baseY, shape, pitch2, m);
    }

    /**
     * A 45-degree roof of stairs (one row up per block), as built by hand: each row a line of stairs facing up the slope,
     * the hip corners turned by the stair shapes, a slab ridge cap over an odd middle row. Gambrels: stairs up to the
     * knee, then slabs at half a block per row. No full blocks.
     */
    private void stairRoof(int x0, int z0, int x1, int z1, int baseY, int shape, Mat m) {
        int nx = x1 - x0 + 1, nz = z1 - z0 + 1;
        boolean gambrel = shape == GAMBREL_X || shape == GAMBREL_Z;
        int halfAcross = shape == GAMBREL_X || shape == GABLE_X ? (nz - 1) / 2 : (nx - 1) / 2;
        int knee = gambrel ? Math.max(1, (halfAcross + 1) / 2) : Integer.MAX_VALUE;
        for (int i = 0; i < nx; i++)
            for (int j = 0; j < nz; j++) {
                int kx = Math.min(i, nx - 1 - i), kz = Math.min(j, nz - 1 - j);
                boolean alongZ;   // the slope rises along z (towards the middle in z)
                int k;
                switch (shape) {
                    case GABLE_X, GAMBREL_X -> { k = kz; alongZ = true; }
                    case GABLE_Z, GAMBREL_Z -> { k = kx; alongZ = false; }
                    default -> { k = Math.min(kx, kz); alongZ = kz <= kx; }
                }
                int n = alongZ ? nz : nx, c = alongZ ? j : i;
                Direction up = alongZ ? (2 * c < n - 1 ? Direction.SOUTH : Direction.NORTH) : (2 * c < n - 1 ? Direction.EAST : Direction.WEST);
                boolean peak = 2 * c == n - 1;   // the single middle row of an odd span: ridge cap
                int x = x0 + i, z = z0 + j;
                boolean ridge = peak;
                if (k <= knee) {
                    int y = baseY + k;
                    if (ridge) {
                        BlockState b = bottom(slabFor(m, x, y, z, true));
                        set(x, y, z, b);
                        roofBottom.put(x, z, 2 * y);
                        roofTop.put(x, z, 2 * y + 1);
                    } else {
                        set(x, y, z, stair(m.stair, up, false));
                        roofBottom.put(x, z, 2 * y);
                        roofTop.put(x, z, 2 * y + 2);
                    }
                } else {
                    int hu = 2 * (baseY + knee + 1) + (k - knee - 1);
                    int y = hu >> 1;
                    boolean hiHalf = (hu & 1) == 1;
                    set(x, y, z, hiHalf ? top(slabFor(m, x, y, z, ridge)) : bottom(slabFor(m, x, y, z, ridge)));
                    roofBottom.put(x, z, hu);
                    roofTop.put(x, z, hu + 1);
                }
            }
    }

    private void slabRoof(int x0, int z0, int x1, int z1, int baseY, int shape, int pitch2, Mat m) {
        int nx = x1 - x0 + 1, nz = z1 - z0 + 1;
        int[][] top = new int[nx][nz];
        for (int i = 0; i < nx; i++)
            for (int j = 0; j < nz; j++) {
                int kx = Math.min(i, nx - 1 - i), kz = Math.min(j, nz - 1 - j);
                int k = switch (shape) {
                    case GABLE_X, GAMBREL_X -> kz;
                    case GABLE_Z, GAMBREL_Z -> kx;
                    case HIP -> Math.min(kx, kz);
                    default -> 0;
                };
                int rise;
                if (shape == GAMBREL_X || shape == GAMBREL_Z) {
                    int half = shape == GAMBREL_X ? (nz - 1) / 2 : (nx - 1) / 2;
                    int knee = Math.max(1, (half + 1) / 2);
                    rise = k <= knee ? k * 3 : knee * 3 + (k - knee) * pitch2 / 2;   // steep lower slope, 1.5 blocks per row
                } else rise = (k * pitch2) / 2;
                top[i][j] = 2 * baseY + 1 + rise;
            }
        for (int i = 0; i < nx; i++)
            for (int j = 0; j < nz; j++) {
                int t = top[i][j], lowN = t - 1, hiN = t, upDir = -1;
                int[][] nb = {{0, -1}, {1, 0}, {0, 1}, {-1, 0}};
                for (int q = 0; q < 4; q++) {
                    int a = i + nb[q][0], b = j + nb[q][1];
                    int nt = a < 0 || b < 0 || a >= nx || b >= nz ? t - 1 : top[a][b];
                    lowN = Math.min(lowN, nt);
                    if (nt > hiN) { hiN = nt; upDir = q; }
                }
                int start = Math.min(t - 1, lowN);
                // keep every column face-attached to its lowest neighbour (apexes of hips and ridges)
                if (Math.floorDiv(start, 2) > Math.floorDiv(lowN - 1, 2)) start = 2 * Math.floorDiv(lowN - 1, 2) + 1;
                int x = x0 + i, z = z0 + j;
                roofBottom.put(x, z, start);
                roofTop.put(x, z, t);
                boolean ridge = upDir < 0 && shape != FLAT;
                for (int y = Math.floorDiv(start, 2); 2 * y < t; y++) {
                    boolean lo = 2 * y >= start, hi = 2 * y + 1 < t;
                    BlockState b;
                    if (lo && hi) {
                        boolean topmost = 2 * y + 2 >= t;
                        if (topmost && t - start >= 2 && upDir >= 0) {
                            Direction up = new Direction[]{Direction.NORTH, Direction.EAST, Direction.SOUTH, Direction.WEST}[upDir];
                            b = stair(m.stair, up, false);
                        } else b = topmost ? m.full : m.under;
                    } else if (lo) b = bottom(slabFor(m, x, y, z, ridge));
                    else if (hi) b = top(slabFor(m, x, y, z, ridge));
                    else continue;
                    set(x, y, z, b);
                }
            }
    }

    private BlockState slabFor(Mat m, int x, int y, int z, boolean ridge) {
        if (ridge && m.ridge != null) return m.ridge;
        double q = h(x, y * 7 + 3, z);
        return q < m.altShare ? m.alt : m.slab;
    }

    /** Roof materials. */
    record Mat(BlockState slab, BlockState alt, double altShare, BlockState full, BlockState under, BlockState stair, BlockState ridge) {
    }

    /**
     * Fills a wall line up to the roof above it (gables): every column of the rectangle's outline from {@code y0} up to
     * just under the roof, with a slab where the roof leaves half a block.
     */
    void gables(int x0, int z0, int x1, int z1, int y0, BlockState wall, BlockState wallSlab) {
        for (int x = x0; x <= x1; x++)
            for (int z = z0; z <= z1; z++) {
                if (x != x0 && x != x1 && z != z0 && z != z1) continue;
                Integer b = roofBottom.get(x, z);
                if (b == null) continue;
                int y = y0;
                for (; 2 * (y + 1) <= b; y++) set(x, y, z, wall);
                if ((b & 1) == 1 && 2 * y + 1 == b) set(x, y, z, bottom(wallSlab));
            }
    }

    /** A chimney at (x, z) from y0 up through the roof, capped (smoking campfire on some). */
    void chimney(int x, int z, int y0, BlockState stone, boolean smoke) {
        int top = Math.max(roofTopY(x, z), y0 + 2) + 1;
        for (int y = y0; y <= top; y++) set(x, y, z, weathered(x, y, z, stone, y0));
        if (smoke) set(x, top + 1, z, B("campfire").trySetValue(BlockStateProperties.SIGNAL_FIRE, false));
        else set(x, top + 1, z, bottom(st.chimneyCap));
    }

    // ================================================================================================= furniture

    /** Interior lantern: hanging on a chain from the roof or ceiling above (x, z), else standing on the floor. */
    void lamp(int x, int y, int z, int ceilingY) {
        if (ceilingY == Integer.MAX_VALUE || ceilingY - y > 8) { set(x, y, z, B("lantern")); return; }
        int ly = Math.max(y + 2, ceilingY - 1);
        for (int yy = ly + 1; yy < ceilingY; yy++) set(x, yy, z, st.chain);
        set(x, ly, z, hanging(B("lantern")));
    }

    /** A wall torch on the inside of a wall, facing away from it. */
    void torch(int x, int y, int z, Direction away) {
        set(x, y, z, B("wall_torch").trySetValue(BlockStateProperties.HORIZONTAL_FACING, away));
    }

    /** A small table (fence leg and pressure-plate top, or a slab on a fence) with chairs. */
    void table(int x, int y, int z, boolean chairs) {
        set(x, y, z, st.fence);
        set(x, y + 1, z, chance(0.5) ? st.plate : B(pick("flower_pot", "candle", "lantern")));
        if (at(x, y + 1, z).is(Blocks.CANDLE)) set(x, y + 1, z, B("lantern"));
        if (chairs) {
            for (Direction dd : new Direction[]{Direction.NORTH, Direction.SOUTH, Direction.EAST, Direction.WEST}) {
                int cx = x + dd.getStepX(), cz = z + dd.getStepZ();
                if (free(cx, y, cz) && chance(0.5)) set(cx, y, cz, stair(st.woodStair, dd, false));
            }
        }
    }

    BlockState clutter() {
        return switch (r.nextInt(14)) {
            case 0, 1 -> facing(B("barrel"), Direction.UP);
            case 2, 3 -> B("chest");
            case 4 -> B("crafting_table");
            case 5 -> B("bookshelf");
            case 6 -> B("decorated_pot");
            case 7 -> B("water_cauldron").trySetValue(BlockStateProperties.LEVEL_CAULDRON, 3);
            case 8 -> B("hay_block");
            case 9 -> B("furnace");
            case 10 -> B("composter").trySetValue(BlockStateProperties.LEVEL_COMPOSTER, ri(0, 6));
            case 11 -> B("chiseled_bookshelf");
            default -> facing(B("barrel"), Direction.UP);
        };
    }

    /**
     * Furnishes a room (inner rectangle, floor walking level y): beds along the walls, then wall-side furniture,
     * a rug and a table in rooms large enough, lights. Cells in {@code keep} (x,z pairs) stay clear (doorways,
     * stairs). Returns the number of beds placed.
     */
    int furnish(int x0, int z0, int x1, int z1, int y, int beds, List<int[]> keep, int ceilingY, boolean rug) {
        int nx = x1 - x0 + 1, nz = z1 - z0 + 1;
        boolean[][] used = new boolean[nx][nz];
        for (int[] k : keep) {
            int a = k[0] - x0, b = k[1] - z0;
            for (int da = -1; da <= 1; da++)
                for (int db = -1; db <= 1; db++)
                    if (Math.abs(da) + Math.abs(db) <= (k.length > 2 ? k[2] : 1) && a + da >= 0 && b + db >= 0 && a + da < nx && b + db < nz)
                        used[a + da][b + db] = true;
        }
        for (int a = 0; a < nx; a++) for (int b = 0; b < nz; b++) if (!free(x0 + a, y, z0 + b)) used[a][b] = true;
        // perimeter cells, clockwise from the back-left corner (back wall first: beds go to the back)
        List<int[]> per = new ArrayList<>();
        for (int a = 0; a < nx; a++) per.add(new int[]{a, nz - 1, 2});          // back: wall towards +z (south)
        for (int b = nz - 2; b >= 0; b--) per.add(new int[]{nx - 1, b, 1});     // right: wall towards +x (east)
        for (int a = nx - 2; a >= 0; a--) per.add(new int[]{a, 0, 0});          // front
        for (int b = 1; b < nz - 1; b++) per.add(new int[]{0, b, 3});           // left
        int placed = 0;
        // beds: two cells along a wall, head towards the wall's clockwise end
        for (int i = 0; i < per.size() && placed < beds; i++) {
            int[] a = per.get(i);
            if (a[2] == 0) continue;   // not under the front windows by the door
            Direction along = switch (a[2]) { case 2 -> Direction.EAST; case 1 -> Direction.NORTH; case 3 -> Direction.SOUTH; default -> Direction.WEST; };
            int bx = a[0] + along.getStepX(), bz = a[1] + along.getStepZ();
            if (bx < 0 || bz < 0 || bx >= nx || bz >= nz || used[a[0]][a[1]] || used[bx][bz]) {
                // perpendicular: head against the wall, foot into the room
                Direction in = switch (a[2]) { case 2 -> Direction.NORTH; case 1 -> Direction.WEST; case 3 -> Direction.EAST; default -> Direction.SOUTH; };
                int fx = a[0] + in.getStepX(), fz = a[1] + in.getStepZ();
                if (nx >= 3 && nz >= 3 && fx >= 0 && fz >= 0 && fx < nx && fz < nz && !used[a[0]][a[1]] && !used[fx][fz]) {
                    bed(x0 + fx, y, z0 + fz, in.getOpposite());
                    used[a[0]][a[1]] = used[fx][fz] = true;
                    placed++;
                    if (a[2] == 2 && a[0] + 1 < nx && !used[a[0] + 1][a[1]]) { set(x0 + a[0] + 1, y, z0 + a[1], facing(B("chest"), Direction.NORTH)); used[a[0] + 1][a[1]] = true; }
                }
                continue;
            }
            bed(x0 + a[0], y, z0 + a[1], along);
            used[a[0]][a[1]] = used[bx][bz] = true;
            placed++;
            i++;
        }
        // furniture along the walls
        boolean stove = false, lightDone = false;
        for (int[] a : per) {
            if (used[a[0]][a[1]]) continue;
            if (!chance(0.55)) continue;
            Direction in = switch (a[2]) { case 2 -> Direction.NORTH; case 1 -> Direction.WEST; case 3 -> Direction.EAST; default -> Direction.SOUTH; };
            BlockState item;
            if (!stove && chance(0.5)) { item = facing(B(p.cold() ? "furnace" : pick("furnace", "smoker")), in); stove = true; }
            else item = facing(clutter(), in);
            if (item.is(Blocks.CHEST)) item = facing(B("chest"), in);
            set(x0 + a[0], y, z0 + a[1], item);
            used[a[0]][a[1]] = true;
            if (!lightDone && (item.is(Blocks.BARREL) || item.is(Blocks.CRAFTING_TABLE) || item.is(Blocks.CHEST))) {
                set(x0 + a[0], y + 1, z0 + a[1], B("lantern"));
                lightDone = true;
            } else if (chance(0.25) && Kit.full(item)) set(x0 + a[0], y + 1, z0 + a[1], chance(0.5) ? flowerPot() : B("flower_pot"));
        }
        // table and rug in the middle of larger rooms
        int mx = x0 + nx / 2, mz = z0 + nz / 2;
        if (nx >= 4 && nz >= 3 && !used[nx / 2][nz / 2]) {
            if (rug) {
                BlockState carpet = B(pick("red_carpet", "brown_carpet", "green_carpet", "light_gray_carpet", "orange_carpet", "blue_carpet", "yellow_carpet"));
                for (int a = 1; a < nx - 1; a++) for (int b = 1; b < nz - 1; b++) if (!used[a][b] && free(x0 + a, y, z0 + b)) set(x0 + a, y, z0 + b, carpet);
            }
            if (nx >= 5 || nz >= 5) { table(mx, y, mz, true); used[nx / 2][nz / 2] = true; }
        }
        // light: a lantern on a chain from the roof, plus one on furniture where none yet
        lamp(mx, y, mz, ceilingY);
        return placed;
    }

    /** Clutter on the outside strip of a body (x0..x1, z0..z1 = wall plane): pots, barrels, firewood, benches. */
    void yardClutter(int x0, int z0, int x1, int z1, double density) {
        List<int[]> ring = new ArrayList<>();
        for (int x = x0; x <= x1; x++) { ring.add(new int[]{x, z0 - 1, 0}); ring.add(new int[]{x, z1 + 1, 2}); }
        for (int z = z0; z <= z1; z++) { ring.add(new int[]{x0 - 1, z, 3}); ring.add(new int[]{x1 + 1, z, 1}); }
        int wood = 0;
        for (int[] q : ring) {
            int x = q[0], z = q[1];
            if (x < 0 || z < 0 || x >= w || z >= d) continue;
            if (!free(x, 0, z) || nearDoor(x, z)) continue;
            if (!chance(density)) continue;
            Direction out = new Direction[]{Direction.NORTH, Direction.EAST, Direction.SOUTH, Direction.WEST}[q[2]];
            Direction along = out.getClockWise();
            double k = rnd();
            if (k < 0.22 && wood < 2) {   // firewood stack along the wall
                for (int i = 0; i < 3; i++) {
                    int fx = x + along.getStepX() * i, fz = z + along.getStepZ() * i;
                    if (fx < 0 || fz < 0 || fx >= w || fz >= d || !free(fx, 0, fz) || nearDoor(fx, fz)) break;
                    BlockState log = axis(st.firewood, along.getAxis());
                    set(fx, 0, fz, log);
                    if (i < 2 && free(fx, 1, fz) && chance(0.7)) set(fx, 1, fz, log);
                }
                wood++;
            } else if (k < 0.42) set(x, 0, z, flowerPot());
            else if (k < 0.55) { set(x, 0, z, facing(B("barrel"), Direction.UP)); if (chance(0.3) && free(x, 1, z)) set(x, 1, z, facing(B("barrel"), Direction.UP)); }
            else if (k < 0.63) set(x, 0, z, stair(st.woodStair, out.getOpposite(), false));   // bench, back to the wall
            else if (k < 0.70) set(x, 0, z, B("composter").trySetValue(BlockStateProperties.LEVEL_COMPOSTER, ri(1, 7)));
            else if (k < 0.76) set(x, 0, z, B("water_cauldron").trySetValue(BlockStateProperties.LEVEL_CAULDRON, ri(1, 3)));
            else if (k < 0.82) set(x, 0, z, B(p.arid() ? "decorated_pot" : pick("sweet_berry_bush", "fern", "large_fern", "decorated_pot")));
            else if (k < 0.88) set(x, 0, z, B("hay_block"));
            else if (k < 0.92) { set(x, 0, z, st.fence); set(x, 1, z, B("lantern")); }
        }
    }

    boolean nearDoor(int x, int z) {
        for (int[] dd : doors) {
            Direction out = Direction.from2DDataValue(dd[3]);
            int ox = dd[0] + out.getStepX(), oz = dd[2] + out.getStepZ();
            if (Math.abs(x - ox) + Math.abs(z - oz) <= 1 || Math.abs(x - ox - out.getStepX()) + Math.abs(z - oz - out.getStepZ()) <= 0) return true;
        }
        return false;
    }

    /** A laundry line between two fence posts along the back strip (z = zLine), wool "sheets" hanging below. */
    void laundry(int xa, int xb, int z) {
        if (xb - xa < 3) return;
        for (int x = xa; x <= xb; x++) if (!free(x, 0, z) || !free(x, 1, z) || !free(x, 2, z)) return;
        set(xa, 0, z, st.fence); set(xa, 1, z, st.fence); set(xa, 2, z, st.fence);
        set(xb, 0, z, st.fence); set(xb, 1, z, st.fence); set(xb, 2, z, st.fence);
        for (int x = xa + 1; x < xb; x++) {
            set(x, 2, z, st.fence);
            if (chance(0.6)) set(x, 1, z, B(pick("white_wool", "white_wool", "light_blue_wool", "light_gray_wool", "pink_wool", "yellow_wool")));
        }
    }

    // ================================================================================================= style

    /** The materials of one building, chosen per building from the settlement's region (so no two look the same). */
    static final class Style {
        BlockState post, beam, infill, infillUpper, infillSlab, base, baseMossy, baseCracked, baseStair, baseSlab, baseWall;
        BlockState floor, floorUpper, window, shutter, door, fence, gate, woodStair, woodSlab, plate, firewood, chain, bed;
        BlockState chimneyStone, chimneyCap;
        Mat roof;
        int pitch2;
        int shape;
        boolean flat, stoneGround, timberUpper;
        String region;

        static Style of(Palette p, SplittableRandom r, BuildingType t, int n) {
            Style s = new Style();
            String wood = p.wood();
            boolean hotDry = p.arid() && (p.stone().equals("mud_bricks") || p.stone().equals("sandstone"));
            boolean tropic = !p.arid() && (wood.equals("jungle") || wood.equals("mangrove"));
            s.region = hotDry ? "hot-dry" : p.cold() ? "cold" : tropic ? "tropic" : p.arid() ? "steppe" : "temperate";
            // ---- frame wood: the local wood, often a darker one for the posts (the reference houses)
            String postWood = switch (s.region) {
                case "cold" -> pickW(r, "spruce", "spruce", "dark_oak", wood);
                case "hot-dry" -> pickW(r, "acacia", "acacia", "jungle", "stripped_acacia");
                case "tropic" -> pickW(r, wood, wood, "bamboo", "jungle");
                default -> pickW(r, wood, wood, "dark_oak", "spruce", wood.equals("birch") ? "birch" : "dark_oak");
            };
            s.post = postWood.equals("bamboo") ? B("bamboo_block") : postWood.startsWith("stripped_") ? B(postWood + "_log") : B(logOf(postWood));
            s.beam = postWood.equals("bamboo") ? B("stripped_bamboo_block") : B("stripped_" + logOf(postWood.replace("stripped_", "")));
            if (s.beam.isAir()) s.beam = s.post;
            // ---- infill
            String plankWood = switch (s.region) {
                case "cold" -> pickW(r, "spruce", "spruce", wood, "dark_oak");
                case "tropic" -> pickW(r, wood, "bamboo", "jungle");
                case "hot-dry" -> pickW(r, "acacia", "jungle");
                default -> pickW(r, wood, wood, wood, "oak", "spruce", "birch");
            };
            BlockState planks = B(plankWood + "_planks");
            s.infillSlab = B(plankWood + "_slab");
            double q = r.nextDouble();
            switch (s.region) {
                case "hot-dry" -> {
                    String[] m = {"mud_bricks", "packed_mud", "smooth_sandstone", "sandstone", "terracotta", "white_terracotta", "mud_bricks"};
                    String pick = m[r.nextInt(m.length)];
                    if (p.stone().equals("sandstone") && r.nextDouble() < 0.5) pick = r.nextBoolean() ? "smooth_sandstone" : "cut_sandstone";
                    s.infill = B(pick);
                    s.infillSlab = B(switch (pick) { case "mud_bricks", "packed_mud" -> "mud_brick_slab"; case "terracotta", "white_terracotta" -> "granite_slab"; default -> "smooth_sandstone_slab"; });
                }
                case "steppe" -> s.infill = q < 0.4 ? B("cobblestone") : planks;
                default -> {
                    if (q < 0.16 && !s.region.equals("tropic")) { s.infill = B("calcite"); s.infillSlab = B("diorite_slab"); }   // daub
                    else if (q < 0.24 && s.region.equals("temperate")) s.infill = B("stripped_" + logOf(wood));
                    else s.infill = planks;
                }
            }
            s.infillUpper = r.nextDouble() < 0.3 && !s.region.equals("hot-dry") ? planks : s.infill;
            // ---- masonry
            String stone = p.stone();
            if (!hotDry && r.nextDouble() < 0.3) stone = stone.equals("cobblestone") ? "stone_bricks" : "cobblestone";
            s.base = B(stone);
            String stem = switch (stone) { case "stone_bricks" -> "stone_brick"; case "mud_bricks" -> "mud_brick"; case "tuff_bricks" -> "tuff_brick"; case "deepslate" -> "cobbled_deepslate"; default -> stone; };
            if (stone.equals("deepslate")) s.base = B("cobbled_deepslate");
            s.baseStair = B(stem + "_stairs");
            s.baseSlab = B(stem + "_slab");
            s.baseWall = B(stem + "_wall");
            if (s.baseWall.isAir()) s.baseWall = B("cobblestone_wall");
            s.baseMossy = switch (stone) { case "stone_bricks" -> B("mossy_stone_bricks"); case "cobblestone" -> B("mossy_cobblestone"); case "sandstone" -> B("smooth_sandstone"); case "mud_bricks" -> B("packed_mud"); default -> s.base; };
            s.baseCracked = switch (stone) { case "stone_bricks" -> B("cracked_stone_bricks"); case "cobblestone" -> B("stone"); case "sandstone" -> B("cut_sandstone"); case "mud_bricks" -> B("mud_bricks"); default -> B("cracked_deepslate_bricks"); };
            if (p.arid()) s.baseMossy = s.base;
            s.chimneyStone = r.nextDouble() < 0.25 && !hotDry ? B("bricks") : s.base;
            s.chimneyCap = s.chimneyStone.is(Blocks.BRICKS) ? B("brick_slab") : s.baseSlab;
            // ---- roof: slabs of the regional covering, a scatter of a second shade (uneven, weathered shingles)
            String[] covers = switch (s.region) {
                case "cold" -> new String[]{"spruce", "spruce", "dark_oak", "cobbled_deepslate", "deepslate_tile"};
                case "hot-dry" -> new String[]{"mud_brick", "granite", "smooth_sandstone", "acacia", "cut_red_sandstone"};
                case "tropic" -> new String[]{"bamboo_mosaic", "jungle", "bamboo_mosaic", "mangrove"};
                case "steppe" -> new String[]{"spruce", "oak", "cobblestone"};
                default -> new String[]{"oak", "oak", "spruce", "dark_oak", "dark_oak", "cobbled_deepslate"};
            };
            String cover = covers[r.nextInt(covers.length)];
            String alt = switch (cover) {
                case "oak" -> "spruce"; case "spruce" -> r.nextBoolean() ? "dark_oak" : "oak"; case "dark_oak" -> "spruce";
                case "cobbled_deepslate" -> "deepslate_tile"; case "deepslate_tile" -> "cobbled_deepslate";
                case "mud_brick" -> "granite"; case "granite" -> "mud_brick"; case "smooth_sandstone" -> "sandstone";
                case "bamboo_mosaic" -> "bamboo"; case "cobblestone" -> "mossy_cobblestone";
                default -> cover;
            };
            if (!p.arid() && cover.equals("cobbled_deepslate") && r.nextBoolean()) alt = "mossy_cobblestone";
            BlockState slab = B(cover + "_slab"), altSlab = B(alt + "_slab");
            if (altSlab.isAir()) altSlab = slab;
            BlockState full = B(fullOf(cover)), stairB = B(cover + "_stairs");
            BlockState ridge = r.nextDouble() < 0.35 ? (r.nextBoolean() ? B(p.cold() ? "cobbled_deepslate_slab" : "dark_oak_slab") : altSlab) : null;
            s.roof = new Mat(slab, altSlab, 0.06 + r.nextDouble() * 0.12, full, full, stairB, ridge);
            s.pitch2 = switch (s.region) {
                case "cold" -> r.nextDouble() < 0.5 ? 4 : 3;
                case "hot-dry" -> 2;
                case "tropic" -> r.nextDouble() < 0.5 ? 3 : 4;
                default -> r.nextDouble() < 0.45 ? 2 : 3;
            };
            s.flat = hotDry && r.nextDouble() < 0.45;
            s.shape = r.nextDouble() < (s.region.equals("tropic") ? 0.5 : 0.28) ? HIP : -1;
            // ---- the rest
            s.floor = r.nextDouble() < 0.7 ? planks : B(hotDry ? "packed_mud" : pickW(r, "spruce", "dark_oak", "oak") + "_planks");
            s.floorUpper = planks;
            s.window = r.nextDouble() < 0.15 && !hotDry ? B("light_gray_stained_glass_pane") : B("glass_pane");
            String tw = pickW(r, wood, postWood.replace("stripped_", "").replace("bamboo", "bamboo"), "spruce", "dark_oak");
            if (tw.equals("bamboo")) tw = "bamboo";
            s.shutter = B(tw + "_trapdoor");
            if (s.shutter.isAir()) s.shutter = B("spruce_trapdoor");
            String dw = r.nextDouble() < 0.2 ? "dark_oak" : r.nextDouble() < 0.3 ? "spruce" : wood;
            s.door = B(dw + "_door");
            String fw = postWood.replace("stripped_", "");
            s.fence = B(fw + "_fence");
            if (s.fence.isAir()) s.fence = B(wood + "_fence");
            s.gate = B(fw + "_fence_gate");
            if (s.gate.isAir()) s.gate = B(wood + "_fence_gate");
            s.woodStair = B(plankWood + "_stairs");
            s.woodSlab = B(plankWood + "_slab");
            s.plate = B(plankWood + "_pressure_plate");
            s.firewood = B(logOf(pickW(r, wood, "oak", "spruce", "birch")));
            s.chain = B("iron_chain").isAir() ? B("chain") : B("iron_chain");
            String[] bedCols = {"red", "white", "brown", "green", "blue", "yellow", "light_gray", "cyan", "orange"};
            s.bed = B(bedCols[r.nextInt(bedCols.length)] + "_bed");
            s.stoneGround = r.nextDouble() < 0.35;
            return s;
        }

        static String pickW(SplittableRandom r, String... a) {
            return a[r.nextInt(a.length)];
        }

        static String logOf(String wood) {
            return switch (wood) {
                case "crimson", "warped" -> wood + "_stem";
                case "bamboo" -> "bamboo_block";
                default -> wood + "_log";
            };
        }

        static String fullOf(String cover) {
            return switch (cover) {
                case "oak", "spruce", "dark_oak", "acacia", "jungle", "mangrove", "birch", "cherry" -> cover + "_planks";
                case "cobbled_deepslate" -> "cobbled_deepslate";
                case "deepslate_tile" -> "deepslate_tiles";
                case "mud_brick" -> "mud_bricks";
                case "smooth_sandstone" -> "smooth_sandstone";
                case "cut_red_sandstone" -> "cut_red_sandstone";
                case "bamboo_mosaic" -> "bamboo_mosaic";
                case "stone_brick" -> "stone_bricks";
                default -> cover;
            };
        }
    }
}
