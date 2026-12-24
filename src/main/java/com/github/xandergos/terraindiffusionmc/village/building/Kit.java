package com.github.xandergos.terraindiffusionmc.village.building;

import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.level.EmptyBlockGetter;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.BellBlock;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.CarpetBlock;
import net.minecraft.world.level.block.CrossCollisionBlock;
import net.minecraft.world.level.block.FaceAttachedHorizontalDirectionalBlock;
import net.minecraft.world.level.block.FenceBlock;
import net.minecraft.world.level.block.FenceGateBlock;
import net.minecraft.world.level.block.IronBarsBlock;
import net.minecraft.world.level.block.LadderBlock;
import net.minecraft.world.level.block.LanternBlock;
import net.minecraft.world.level.block.LeavesBlock;
import net.minecraft.world.level.block.StairBlock;
import net.minecraft.world.level.block.TripWireHookBlock;
import net.minecraft.world.level.block.WallBannerBlock;
import net.minecraft.world.level.block.WallBlock;
import net.minecraft.world.level.block.WallHangingSignBlock;
import net.minecraft.world.level.block.WallSignBlock;
import net.minecraft.world.level.block.WallTorchBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BellAttachType;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import net.minecraft.world.level.block.state.properties.Half;
import net.minecraft.world.level.block.state.properties.SlabType;
import net.minecraft.world.level.block.state.properties.WallSide;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.SplittableRandom;

/**
 * The drawing kit of the building designs: buffers every block of one building in its local frame, so the design can look at
 * what it has drawn (never at the world, which would differ from chunk to chunk), computes fence, pane, wall and stair shapes
 * at the end (world generation does not update block shapes), and then writes everything through the {@link BuildingCanvas}.
 * All random choices come from the building's seed, so a design stays a pure function of its {@link BuildingSite}.
 */
final class Kit {
    final BuildingSite s;
    final BuildingCanvas c;
    final Palette p;
    /** The dice of the part being designed (see {@link #stage}). */
    SplittableRandom r;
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

    /** Cells last drawn by furnishing with dice of its own, at {@link #index}; kept only where a check looks at them. */
    java.util.BitSet loose;
    private boolean furnishing;
    /** What is still to be done when the design is complete (see {@link Upkeep}). */
    Runnable last;
    /** Row of the boards over the uppermost rooms, where a loft lies above them. */
    final Columns loft;
    /** Chimneys, {x, z} of the plot, and the lowest row where a ruin has lost something of its walls and roof. */
    final List<int[]> stacks = new ArrayList<>();
    int fallen = Integer.MAX_VALUE;

    Kit(BuildingSite s, BuildingCanvas c) { this(s, c, s.width(), s.depth(), null); }

    /** Walking levels of the ground in the world, row by row, where the drawing is larger than the site's type (a castle); else null. */
    private final short[] land;

    /** A drawing of any size; the site gives its corner, floor and materials. */
    Kit(BuildingSite s, BuildingCanvas c, int w, int d, short[] land) {
        this.s = s;
        this.land = land;
        this.c = c;
        if (c.traced) { c.kit = this; loose = new java.util.BitSet(); }
        this.p = s.palette();
        stage(0);
        this.w = w;
        this.d = d;
        this.garden = s.garden();
        this.bw = w;
        this.bd = d + garden;
        this.buf = new BlockState[bw * bd * ROWS];
        this.roofBottom = new Columns(w, bd);
        this.roofTop = new Columns(w, bd);
        this.loft = new Columns(w, bd);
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

    /** Rows the drawing is lifted by (see {@link #lift}). */
    int vy;

    /** Draws a part with its rows counted from {@code dy}: a shed that stands on its own ground. */
    void lift(int dy, Runnable part) {
        vy += dy;
        part.run();
        vy -= dy;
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
    int ground(int x, int z) {
        int px = plotX(x, z), pz = plotZ(x, z);
        return (land == null ? s.terrain(px, pz) : land[Math.max(0, Math.min(bd - 1, pz)) * bw + Math.max(0, Math.min(bw - 1, px))] - s.groundY()) - vy;
    }

    /** A door's or gate's outer walking cell (see {@link BuildingCatalogue#doors}); not from inside a view. */
    void doorAt(int x, int z, int kind) {
        if (vf == Direction.NORTH && vx == 0 && vz == 0 && vy == 0) c.doorAt(x, z, kind);
    }

    /** Marks a place with a use (see {@link BuildingCatalogue#places}). */
    void mark(int kind, int x, int y, int z) { c.places.add(new int[]{plotX(x, z), y + vy, plotZ(x, z), kind}); }

    private BlockState turned(BlockState b) { return vr == net.minecraft.world.level.block.Rotation.NONE ? b : b.rotate(vr); }

    /** Place in the buffer of a cell of the plot, -1 outside the plot: nothing is ever drawn there. */
    private int slot(int x, int y, int z) {
        y += LOW;
        return x < 0 || z < 0 || x >= bw || z >= bd || y < 0 || y >= ROWS ? -1 : (y * bd + z) * bw + x;
    }

    private int at0(int x, int y, int z) { return slot(plotX(x, z), y + vy, plotZ(x, z)); }

    void set(int x, int y, int z, BlockState b) {
        if (b == null) return;
        int i = at0(x, y, z);
        if (i < 0) return;
        if (b.getBlock() instanceof LeavesBlock) b = b.trySetValue(BlockStateProperties.PERSISTENT, true);
        buf[i] = turned(b);
        if (loose != null) loose.set(i, furnishing);
        minRow = Math.min(minRow, y + vy + LOW);
        maxRow = Math.max(maxRow, y + vy + LOW);
    }

    /** Place of a cell in {@link #loose}; the cell must lie on the plot. */
    int index(int x, int y, int z) { return at0(x, y, z); }

    /** One above the highest row drawn. */
    int top() { return maxRow - LOW + 1 - vy; }

    /** Sets only where nothing has been drawn yet. */
    boolean put(int x, int y, int z, BlockState b) {
        int i = at0(x, y, z);
        if (i < 0 || buf[i] != null) return false;
        set(x, y, z, b);
        return true;
    }

    /** What has been drawn there, as it stands in the plot's frame (not turned to a view). */
    BlockState at(int x, int y, int z) { return raw(plotX(x, z), y + vy, plotZ(x, z)); }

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

    /**
     * Starts a part of the design with dice of its own, so that what one part rolls never shifts another: a house keeps its walls,
     * doors and stairs whatever wealth or repair changes in its fittings.
     */
    void stage(int n) { r = new SplittableRandom(mix(s.seed() ^ salt ^ 0x5DEECE66DL, n)); }

    private long salt;

    /** Draws a part with all dice, those of {@link #roll} too, of its own: several of the same design stand on one plot. */
    void own(int n, Runnable part) {
        long keep = salt;
        salt = mix(n, 0x5A17L);
        part.run();
        salt = keep;
    }

    /** Furnishes with dice of its own (part {@code n}); the dice of the design go on afterwards as if nothing had been rolled. */
    void apart(int n, Runnable part) {
        SplittableRandom keep = r;
        stage(n);
        furnishing = true;
        part.run();
        furnishing = false;
        r = keep;
    }

    static long mix(long a, long b) {
        long v = a + (b + 1) * 0x9E3779B97F4A7C15L;
        v = (v ^ v >>> 30) * 0xBF58476D1CE4E5B9L;
        v = (v ^ v >>> 27) * 0x94D049BB133111EBL;
        return v ^ v >>> 31;
    }

    /** A number in [0, 1) that belongs to one named choice of this building, whatever else is rolled. */
    double roll(int choice) { return (mix(s.seed() ^ salt ^ 0x3C6EF372FE94F82BL, choice) >>> 11) * 0x1.0p-53; }

    /** Like {@link #roll}, but every view of the plot has dice of its own: two sheds of one design differ. */
    double rollHere(int choice) { return roll(choice + 1000 * (vx + 64 * vz)); }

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
        if (last != null) last.run();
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
            if (b == null || b.isSolidRender()) continue;
            if (b.getBlock() instanceof LanternBlock) hold(i, row); else if (b.getBlock() instanceof BellBlock) ring(i, row); else if (falls(b, i, row) || i / row > LOW && isShutter(b) && lone(b, i)) buf[i] = AIR;
        }
        for (int i = minRow * row; i < (maxRow + 1) * row; i++) {
            BlockState b = buf[i];
            if (b == null) continue;
            if (isLight(b)) lights++;
            if (b.getBlock() instanceof WallHangingSignBlock) c.sign(i % bw, i / row - LOW, i / bw % bd, b, Signs.words(s, workAt(i % bw, i / row - LOW, i / bw % bd)));
            else c.set(i % bw, i / row - LOW, i / bw % bd, b);
        }
        beasts.forEach(this::settle);
    }

    /** Who works nearest to a place; null in a house without a work place. */
    private String workAt(int x, int y, int z) {
        Work best = null;
        double least = 1e9;
        for (Work w : works) {
            double d = Math.abs(w.x - x) + 3 * Math.abs(w.y - y) + Math.abs(w.z - z);
            if (d < least) { least = d; best = w; }
        }
        return best == null ? null : best.who;
    }

    private record Work(int x, int y, int z, String who) { }

    private final List<Work> works = new ArrayList<>();

    /** A lantern that nothing carries gets a full block in place of a slab, a chain where something is one block higher, or a foot; else it goes. */
    private void hold(int i, int row) {
        BlockState b = buf[i];
        if (i < row || i + 2 * row >= buf.length) return;
        if (!b.getValue(BlockStateProperties.HANGING)) {
            BlockState down = buf[i - row];   // nothing drawn below: the ground
            if (down != null && !down.isAir() && !carries(down, Direction.UP) && down.hasProperty(BlockStateProperties.SLAB_TYPE)) buf[i - row] = down.setValue(BlockStateProperties.SLAB_TYPE, SlabType.DOUBLE);
            return;
        }
        BlockState up = buf[i + row] == null ? AIR : buf[i + row];
        if (carries(up, Direction.DOWN)) return;
        if (up.hasProperty(BlockStateProperties.SLAB_TYPE)) buf[i + row] = up.setValue(BlockStateProperties.SLAB_TYPE, SlabType.DOUBLE);
        else if (up.isAir() && buf[i + 2 * row] != null && carries(buf[i + 2 * row], Direction.DOWN)) {
            buf[i + row] = B("iron_chain");
            maxRow = Math.max(maxRow, i / row + 1);
        } else if (buf[i - row] != null && carries(buf[i - row], Direction.UP)) buf[i] = b.setValue(BlockStateProperties.HANGING, false);
        else buf[i] = AIR;
    }

    /** A bell under a ceiling holds on to it like a lantern; where there is none it stands on the floor, or goes. */
    private void ring(int i, int row) {
        BlockState b = buf[i];
        BellAttachType how = b.getValue(BlockStateProperties.BELL_ATTACHMENT);
        if (how == BellAttachType.SINGLE_WALL || how == BellAttachType.DOUBLE_WALL) { if (loose(b.getValue(BlockStateProperties.HORIZONTAL_FACING), b, i, row)) buf[i] = AIR; return; }
        if (how != BellAttachType.CEILING || i < row || i + 2 * row >= buf.length) return;
        BlockState up = buf[i + row] == null ? AIR : buf[i + row];
        if (carries(up, Direction.DOWN)) return;
        if (up.hasProperty(BlockStateProperties.SLAB_TYPE)) buf[i + row] = up.setValue(BlockStateProperties.SLAB_TYPE, SlabType.DOUBLE);
        else if (up.isAir() && buf[i + 2 * row] != null && carries(buf[i + 2 * row], Direction.DOWN)) {
            buf[i + row] = B("iron_chain");
            maxRow = Math.max(maxRow, i / row + 1);
        } else if (!up.isAir() && (buf[i - row] == null || buf[i - row].isAir())) {   // under a stair of the roof: a piece of chain, and the bell below it
            buf[i] = B("iron_chain");
            buf[i - row] = b;
            minRow = Math.min(minRow, i / row - 1);
        } else if (buf[i - row] != null && carries(buf[i - row], Direction.UP)) buf[i] = b.setValue(BlockStateProperties.BELL_ATTACHMENT, BellAttachType.FLOOR);
        else buf[i] = AIR;
    }

    /** The same rule for a cell while drawing goes on (see {@link #falls}). */
    boolean unheld(int x, int y, int z) {
        int i = index(x, y, z), row = bw * bd;
        BlockState b = i < row || i + row >= buf.length ? null : buf[i];
        return b != null && !b.isSolidRender() && falls(b, i, row);
    }

    /** Whether something fixed to a wall, a floor or a ceiling has nothing to be fixed to: the game drops it as soon as a block beside it changes. */
    private boolean falls(BlockState b, int i, int row) {
        Block k = b.getBlock();
        Direction on;   // where its hold is
        if (k instanceof CarpetBlock) on = Direction.DOWN;
        else if (k instanceof LadderBlock || k instanceof WallTorchBlock || k instanceof WallBannerBlock || k instanceof WallSignBlock || k instanceof TripWireHookBlock)
            on = b.getValue(BlockStateProperties.HORIZONTAL_FACING).getOpposite();
        else if (k instanceof FaceAttachedHorizontalDirectionalBlock) on = switch (b.getValue(BlockStateProperties.ATTACH_FACE)) {
            case FLOOR -> Direction.DOWN;
            case CEILING -> Direction.UP;
            default -> b.getValue(BlockStateProperties.HORIZONTAL_FACING).getOpposite();
        };
        else return false;
        return loose(on, b, i, row);
    }

    /**
     * Whether an open leaf hangs on a wall that has no window beside it any more: a room wall, a post or a chimney took its place. A leaf
     * that goes on down to the floor belongs to a gate thrown back against the wall.
     */
    private boolean lone(BlockState b, int i) {
        if (!b.getValue(BlockStateProperties.OPEN)) return false;
        for (int at = i, row = bw * bd; buf[at] == b; at -= row) if (at / row == LOW) return false;
        Direction o = b.getValue(BlockStateProperties.HORIZONTAL_FACING), a = o.getClockWise();
        int x = i % bw - o.getStepX(), z = i / bw % bd - o.getStepZ(), y = i / (bw * bd) - LOW;
        return raw(x, y, z).isSolidRender() && raw(x + a.getStepX(), y, z + a.getStepZ()).isSolidRender() && raw(x - a.getStepX(), y, z - a.getStepZ()).isSolidRender();
    }

    /** Whether the block on that side does not hold it. */
    private boolean loose(Direction on, BlockState b, int i, int row) {
        Block k = b.getBlock();
        int x = i % bw + on.getStepX(), y = i / row - LOW + on.getStepY(), z = i / bw % bd + on.getStepZ();
        BlockState at = x < 0 || z < 0 || x >= bw || z >= bd ? null : buf[i + on.getStepX() + bw * on.getStepZ() + row * on.getStepY()];
        if (at == null) return y >= ground(x, z);   // nothing drawn there: the open air, or the ground
        if (k instanceof CarpetBlock) return at.isAir();
        if (k instanceof WallBannerBlock || k instanceof WallSignBlock) return !at.isSolid();
        return !at.isFaceSturdy(EmptyBlockGetter.INSTANCE, BlockPos.ZERO, on.getOpposite());
    }

    /** Whether a lantern holds on to that side of a block. */
    private static boolean carries(BlockState b, Direction side) {
        return !(side == Direction.DOWN && b.getBlock() instanceof FenceGateBlock) && b.isFaceSturdy(EmptyBlockGetter.INSTANCE, BlockPos.ZERO, side, net.minecraft.world.level.block.SupportType.CENTER);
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
            boolean tall = !above.isAir();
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
            else if (pane) con = nb instanceof IronBarsBlock || nb instanceof WallBlock || full(n) && !(n.is(Blocks.GLASS) && b.is(Blocks.IRON_BARS));   // a railing stands off the glass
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
        BlockState bed = this.bed != null ? this.bed : B("red_bed");
        c.bed(plotX(x, z), vy + y, plotZ(x, z), vr.rotate(headward), bed, !vacant);
        BlockState foot = bed.trySetValue(BlockStateProperties.HORIZONTAL_FACING, headward)
                .trySetValue(BlockStateProperties.BED_PART, net.minecraft.world.level.block.state.properties.BedPart.FOOT);
        set(x, y, z, foot);
        set(x + headward.getStepX(), y, z + headward.getStepZ(),
                foot.trySetValue(BlockStateProperties.BED_PART, net.minecraft.world.level.block.state.properties.BedPart.HEAD));
        beds++;
    }

    int beds;
    int jobs;
    /** Nobody lives here any more. */
    boolean vacant;
    /** The household's bed colour. */
    BlockState bed;

    /** A job-site block; in a building without beds, a villager of that profession standing at (sx, y, sz). */
    void job(int x, int y, int z, BlockState state, String profession, int sx, int sz) {
        set(x, y, z, state);
        jobs++;
        works.add(new Work(plotX(x, z), y + vy, plotZ(x, z), profession));
        if (s.type().beds(s.variant()) == 0 && !vacant) c.villager(plotX(sx, sz), vy + y, plotZ(sx, sz), profession);
    }

    /** An animal in a cell, or as near to its middle as its body has room when all is drawn (see {@link #settle}). */
    void animal(int x, int y, int z, String type) {
        if (!vacant) beasts.add(new Beast(plotX(x, z), vy + y, plotZ(x, z), type));
    }

    private record Beast(int x, int y, int z, String type) { }

    private final List<Beast> beasts = new ArrayList<>();
    /** The bodies of those that stand already. */
    private final List<AABB> bodies = new ArrayList<>();
    /** Steps from the cell of an animal in which it may stand instead. */
    private static final int STEPS = 3;
    /** Offsets from the middle of a cell in tenths of a block, the nearest first. */
    private static final int[][] OFFSETS = new int[17 * 17][];

    static {
        for (int i = 0; i < OFFSETS.length; i++) OFFSETS[i] = new int[]{i % 17 - 8, i / 17 - 8};
        java.util.Arrays.sort(OFFSETS, java.util.Comparator.comparingInt(o -> o[0] * o[0] + o[1] * o[1]));
    }

    private static EntityType<?> kind(String type) { return BuiltInRegistries.ENTITY_TYPE.getValue(Identifier.withDefaultNamespace(type)); }

    /** Whether an animal is wider than a block: a horse, a donkey, a mule. */
    static boolean wide(String type) { return kind(type).getWidth() > 1; }

    /**
     * Sets an animal where its body touches nothing: a horse is 1.4 blocks wide and stands in the wall if it stands in the
     * middle of the cell beside it. A creature that begins inside a wall walks on into it and suffocates there. It is moved by
     * less than half its width, so that its body still covers the middle of its cell and no fence can lie between; if that
     * is not enough, the same is tried a few steps on, never through a fence, a gate or a wall. Where a horse has no
     * room at all there is a smaller animal.
     */
    private void settle(Beast b) {
        c.stands.add(new int[]{b.x, b.y, b.z});
        if (b.type.endsWith("boat") || b.type.endsWith("raft")) { c.animal(b.x, b.y, b.z, 0, 0, b.type); return; }   // afloat
        if (stand(b, b.type)) return;
        if (wide(b.type)) {
            c.narrowed++;
            if (stand(b, p.arid() ? "goat" : "cow")) return;
        }
        c.leftOut++;
    }

    private boolean stand(Beast b, String type) {
        EntityType<?> t = kind(type);
        double half = t.getWidth() / 2;
        List<int[]> cells = new ArrayList<>();
        cells.add(new int[]{b.x, b.z, 0});
        for (int n = 0; n < cells.size(); n++) {
            int[] q = cells.get(n);
            for (int[] o : OFFSETS) {
                if (Math.max(Math.abs(o[0]), Math.abs(o[1])) >= half * 10) continue;
                double dx = o[0] / 10.0, dz = o[1] / 10.0, x = q[0] + 0.5 + dx, z = q[1] + 0.5 + dz;
                if (!room(x, b.y, z, half, t.getHeight())) continue;
                bodies.add(new AABB(x - half, b.y, z - half, x + half, b.y + t.getHeight(), z + half));
                c.animal(q[0], b.y, q[1], dx, dz, type);
                return true;
            }
            if (q[2] < STEPS) for (Direction o : Frame.SIDES) {
                int x = q[0] + o.getStepX(), z = q[1] + o.getStepZ();
                if (cells.stream().noneMatch(e -> e[0] == x && e[1] == z) && clear(new AABB(x + 0.4, b.y, z + 0.4, x + 0.6, b.y + 1, z + 0.6))) cells.add(new int[]{x, z, q[2] + 1});
            }
        }
        return false;
    }

    /** Whether a body has room there with a finger's breadth around it: in the plot, on something, in nothing and in no horse. */
    private boolean room(double x, int y, double z, double half, double high) {
        double r = half + 0.01;
        AABB body = new AABB(x - r, y, z - r, x + r, y + high, z + r);
        if (body.minX < 0 || body.minZ < 0 || body.maxX > bw || body.maxZ > bd) return false;
        for (AABB o : bodies) if ((half > 0.5 || o.getXsize() > 1) && o.intersects(body)) return false;
        int under = slot((int) Math.floor(x), y - 1, (int) Math.floor(z));
        return (under < 0 || buf[under] == null || !shape(buf[under]).isEmpty()) && clear(body);
    }

    private boolean clear(AABB box) {
        for (int y = (int) Math.floor(box.minY) - 1; y < box.maxY; y++)   // (a fence reaches half a block over its cell)
            for (int x = (int) Math.floor(box.minX); x < box.maxX; x++) for (int z = (int) Math.floor(box.minZ); z < box.maxZ; z++) {
                BlockState b = raw(x, y, z);
                if (b.isAir()) continue;
                if (full(b)) { if (y >= box.minY - 1e-9) return false; else continue; }
                for (AABB s : shape(b).toAabbs()) if (s.move(x, y, z).intersects(box)) return false;
            }
        return true;
    }

    private static VoxelShape shape(BlockState b) {
        try {
            return b.getCollisionShape(EmptyBlockGetter.INSTANCE, BlockPos.ZERO);
        } catch (RuntimeException e) {
            return Shapes.block();
        }
    }

    /**
     * An animal in a stall between partitions, its head to the wall {@code a}: in column {@code i}, beside the hay in column
     * {@code hay}. Where a stall is two rows deep a horse needs all of it: the hay then lies in a manger in the partition.
     *
     * @param deep rows from the wall to the gate, the gate's own included
     */
    void stall(Frame.Face a, int i, int hay, int deep, String type) {
        if (wide(type) && deep == 3 && a.at(hay, 0, -1).is(Blocks.HAY_BLOCK)) {
            BlockState h = a.at(hay, 0, -1);
            a.set(hay, 0, -1, AIR);
            for (int q : new int[]{2 * i - hay, 2 * hay - i}) if (a.at(q, 1, -1).getBlock() instanceof FenceBlock) { a.set(q, 0, -1, h); break; }
        }
        animal(a.px(i, -1), 0, a.pz(i, -1), type);
        mark(BuildingCatalogue.PLACE_STALL, a.px(i, -1), 0, a.pz(i, -1));
    }

    /** A living fruit tree at a place; false where trees are made of blocks. */
    boolean tree(int x, int y, int z, Tradition of) {
        return c.tree(plotX(x, z), y + vy, plotZ(x, z), of, s.seed());
    }

    // ================================================================================================= doors, roofs over columns

    /** Doors hung so far: {x, y, z, direction out}. */
    final List<int[]> doors = new ArrayList<>();

    /** Beside a door, or in line with it a step farther out: who comes out would run into what stands there (in the corner between two wings). */
    boolean before(int x, int z) {
        for (int[] d : doors) if (d[1] == 0 && (x == d[0] || z == d[2]) && Math.abs(x - d[0]) + Math.abs(z - d[2]) == 2) return true;
        return nearDoor(x, z);
    }

    /** A cell on the ground beside a door. */
    boolean nearDoor(int x, int z) {
        for (int[] d : doors) if (d[1] == 0 && Math.abs(x - d[0]) + Math.abs(z - d[2]) < 2) return true;
        return false;
    }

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

    BlockState flowerPot() {
        return B(pick("potted_red_tulip", "potted_poppy", "potted_dandelion", "potted_azure_bluet", "potted_oxeye_daisy",
                "potted_cornflower", "potted_fern", "potted_allium", "potted_orange_tulip", "potted_lily_of_the_valley",
                p.arid() ? "potted_dead_bush" : "potted_blue_orchid", p.arid() ? "potted_cactus" : "potted_pink_tulip"));
    }
}
