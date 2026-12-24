package com.github.xandergos.terraindiffusionmc.client.smooth;

import com.github.xandergos.terraindiffusionmc.smooth.LevelCells;
import com.github.xandergos.terraindiffusionmc.smooth.SmoothCells;
import com.github.xandergos.terraindiffusionmc.smooth.SmoothRules;
import com.github.xandergos.terraindiffusionmc.smooth.SurfaceSection;
import com.github.xandergos.terraindiffusionmc.smooth.SurfaceShape;
import net.minecraft.client.renderer.block.BlockAndTintGetter;
import net.minecraft.core.BlockPos;
import net.minecraft.tags.FluidTags;
import net.minecraft.util.LightCoordsUtil;
import net.minecraft.world.level.block.SnowLayerBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.PalettedContainerRO;
import org.jspecify.annotations.Nullable;

import java.lang.ref.WeakReference;
import java.util.Arrays;

/**
 * The smooth surface of the chunk section that this thread is building: worked out at its first block
 * that needs it, thrown away with the next section. Coordinates are the world's.
 */
final class SmoothSections implements SmoothCells {
    private static final ThreadLocal<SmoothSections> OF_THREAD = ThreadLocal.withInitial(SmoothSections::new);
    private static final int CORNERS = 17, VALUES = SurfaceShape.VALUES;
    /** How many corners outside the section are kept. */
    private static final int BESIDE = 509;
    /** Blocks to each side of the section that a corner next to it asks for, and all along a side. */
    private static final int AROUND = 5, CELLS = 16 + 2 * AROUND;

    private final SurfaceSection surface = new SurfaceSection();
    @SuppressWarnings("unchecked")
    private final PalettedContainerRO<BlockState>[] states = new PalettedContainerRO[27];
    private WeakReference<SectionSource> source = new WeakReference<>(null);
    private int filled;
    private int build;
    private int ox, oy, oz;
    private int corners;
    /** The surface of the leaves; made when a leaf block asks, below 0 until then. */
    private final SurfaceSection leaves = new SurfaceSection();
    private int leafCorners;
    private int water, lower;
    /** Whether plants and snow may reach into the section from ground just below it. */
    private boolean near;
    /** The light at corners, packed as the game does; -1 where it was not asked for yet. */
    private final int[] light = new int[CORNERS * CORNERS * CORNERS];
    private boolean lit;
    /** What {@link #at} answered in and around the section, below 0 where it was not asked yet, and of which build. */
    private final short[] cells = new short[CELLS * CELLS * CELLS];
    private int cellsOf;
    /** Corners outside the section that were asked for: of which build, where, whether on the surface, and their values. */
    private final int[] besideOf = new int[BESIDE], beside = new int[BESIDE * VALUES];
    private final long[] besideAt = new long[BESIDE];
    private final boolean[] besideOn = new boolean[BESIDE];
    private final BlockPos.MutableBlockPos scratch = new BlockPos.MutableBlockPos();
    private final int[] asked = new int[VALUES];

    /** The surface of the section being built; null if this is no such view of the world, or if no ground there is anything but flat. */
    static @Nullable SmoothSections of(BlockAndTintGetter level) {
        SmoothSections t = find(level);
        return t == null || t.corners == 0 && !t.near ? null : t;
    }

    /** The same for the surface of the leaves. */
    static @Nullable SmoothSections ofLeaves(BlockAndTintGetter level) {
        SmoothSections t = find(level);
        return t == null || !t.leafy() ? null : t;
    }

    /** Whether full blocks lie on all six sides of a block of the section being built: nothing of it can be seen. */
    static boolean buried(BlockAndTintGetter level, BlockPos pos) {
        SmoothSections t = find(level);
        return t != null && t.surface.open(pos.getX() - t.ox, pos.getY() - t.oy, pos.getZ() - t.oz) == 0 && !t.anyLower();
    }

    /** Whether blocks full of snow lie in or near the section being built: the game takes what is beside them for hidden. */
    static boolean deepSnow(BlockAndTintGetter level) {
        SmoothSections t = find(level);
        return t != null && t.surface.deep();
    }

    private static @Nullable SmoothSections find(BlockAndTintGetter level) {
        if (!(level instanceof SectionSource s)) {
            return null;
        }
        SmoothSections t = OF_THREAD.get();
        if (!t.source.refersTo(s) || t.filled != s.terrainDiffusion$filled()) {
            t.start(s);
        }
        return t;
    }

    private void start(SectionSource s) {
        source = new WeakReference<>(s);
        filled = s.terrainDiffusion$filled();
        build++;
        ox = s.terrainDiffusion$sectionX() << 4;
        oy = s.terrainDiffusion$sectionY() << 4;
        oz = s.terrainDiffusion$sectionZ() << 4;
        surface.clear();
        for (int dy = -1; dy <= 1; dy++) {
            for (int dz = -1; dz <= 1; dz++) {
                for (int dx = -1; dx <= 1; dx++) {
                    PalettedContainerRO<BlockState> c = s.terrainDiffusion$states(dx, dy, dz);
                    states[index(dx, dy, dz)] = c;
                    if (c != null) {
                        LevelCells.copy(surface, c, 0, dx << 4, dy << 4, dz << 4);
                    }
                }
            }
        }
        corners = surface.solve();
        near = corners == 0 && surface.near();
        leafCorners = -1;
        lit = false;
        water = lower = -1;
    }

    /** Another number for every section that is built. */
    int build() {
        return build;
    }

    private boolean leafy() {
        if (leafCorners < 0) {
            leaves.clear();
            for (int i = 0; i < 27; i++) {
                if (states[i] != null) {
                    LevelCells.copy(leaves, states[i], 0, (i % 3 - 1) << 4, (i / 9 - 1) << 4, (i / 3 % 3 - 1) << 4, true);
                }
            }
            leafCorners = leaves.solve(true);
        }
        return leafCorners > 0;
    }

    private static int index(int dx, int dy, int dz) {
        return ((dy + 1) * 3 + dz + 1) * 3 + dx + 1;
    }

    /** The block at a place in this section or the ones around it; null for air or further away. */
    @Nullable BlockState state(int x, int y, int z) {
        int dx = x - ox >> 4, dy = y - oy >> 4, dz = z - oz >> 4;
        if (dx < -1 || dy < -1 || dz < -1 || dx > 1 || dy > 1 || dz > 1) {
            return null;
        }
        PalettedContainerRO<BlockState> c = states[index(dx, dy, dz)];
        return c == null ? null : c.get(x & 15, y & 15, z & 15);
    }

    /** Whether the block belongs to the ground, or is as full as it. */
    boolean solid(int x, int y, int z) {
        return (at(x, y, z) & SOLID) != 0;
    }

    @Override
    public int at(int x, int y, int z) {
        int rx = x - ox + AROUND, ry = y - oy + AROUND, rz = z - oz + AROUND;
        if ((rx | ry | rz) < 0 || rx >= CELLS || ry >= CELLS || rz >= CELLS) {
            return find(x, y, z);
        }
        if (cellsOf != build) {
            cellsOf = build;
            Arrays.fill(cells, (short) -1);
        }
        int i = (ry * CELLS + rz) * CELLS + rx;
        if (cells[i] < 0) {
            cells[i] = (short) find(x, y, z);
        }
        return cells[i];
    }

    private int find(int x, int y, int z) {
        BlockState s = state(x, y, z);
        return s == null ? 0 : SmoothRules.bits(s);
    }

    /** The values of a corner of the grid, as {@link SurfaceShape#corner} gives them; false for one off the surface. */
    boolean corner(int x, int y, int z, int[] out) {
        int rx = x - ox, ry = y - oy, rz = z - oz;
        if (rx >= 0 && ry >= 0 && rz >= 0 && rx < CORNERS && ry < CORNERS && rz < CORNERS) {
            int at = surface.find(rx, ry, rz);
            if (at < 0) {
                return false;
            }
            System.arraycopy(surface.data(), at, out, 0, SurfaceShape.VALUES);
            return true;
        }
        // beside this section: of plants that reach in from the ground of the next, and of grass at the edge. The same ones are asked for again and again
        int i = Math.floorMod((x * 31 + y) * 31 + z, BESIDE), at = i * VALUES;
        long key = BlockPos.asLong(x, y, z);
        if (besideOf[i] != build || besideAt[i] != key) {
            besideOf[i] = build;
            besideAt[i] = key;
            besideOn[i] = SurfaceShape.onSurface(this, x, y, z, SOLID);
            if (besideOn[i]) {
                SurfaceShape.corner(this, x, y, z, SOLID, out);
                System.arraycopy(out, 0, beside, at, VALUES);
            }
        } else if (besideOn[i]) {
            System.arraycopy(beside, at, out, 0, VALUES);
        }
        return besideOn[i];
    }

    /** Whether a corner of the ground lies elsewhere than on the grid. */
    boolean moved(int x, int y, int z) {
        return corner(x, y, z, asked) && (asked[0] | asked[1] | asked[2]) != 0;
    }

    /** Whether snow slopes on a block where it is uneven: on natural ground, not on what somebody built. */
    boolean slopes(int x, int y, int z) {
        return (at(x, y, z) & GROUND) != 0 && !SurfaceShape.built(this, x, y, z);
    }

    /** The layers of snow that begin with this block: a full block of it may carry more. */
    private int layers(int x, int y, int z) {
        BlockState s = state(x, y, z);
        int n = s != null && s.getBlock() instanceof SnowLayerBlock ? s.getValue(SnowLayerBlock.LAYERS) : 0;
        return n < 8 || (s = state(x, y + 1, z)) == null || !(s.getBlock() instanceof SnowLayerBlock) ? n : 8 + s.getValue(SnowLayerBlock.LAYERS);
    }

    /** How high the snow is drawn at a corner on top of the ground: the mean of the blocks around it that have ground below. */
    float snow(int x, int y, int z) {
        int sum = 0, n = 0;
        for (int i = 0; i < 4; i++) {
            int cx = x - (i & 1), cz = z - (i >> 1);
            if ((at(cx, y, cz) & SOLID) == 0 && (at(cx, y - 1, cz) & SOLID) != 0) {
                sum += layers(cx, y, cz);
                n++;
            }
        }
        return n == 0 ? 0 : sum / (8f * n);
    }

    /** The values of a corner of this section on the surface of the leaves; false for one off it. */
    boolean leafCorner(int x, int y, int z, int[] out) {
        int at = leaves.find(x - ox, y - oy, z - oz);
        if (at < 0) {
            return false;
        }
        System.arraycopy(leaves.data(), at, out, 0, SurfaceShape.VALUES);
        return true;
    }

    /** The light at a corner, from the open blocks around it. */
    int light(BlockAndTintGetter level, int x, int y, int z) {
        int rx = x - ox, ry = y - oy, rz = z - oz;
        if (rx < 0 || ry < 0 || rz < 0 || rx >= CORNERS || ry >= CORNERS || rz >= CORNERS) {
            return find(level, x, y, z);
        }
        if (!lit) {
            Arrays.fill(light, -1);
            lit = true;
        }
        int i = (ry * CORNERS + rz) * CORNERS + rx;
        if (light[i] == -1) {
            light[i] = find(level, x, y, z);
        }
        return light[i];
    }

    private int find(BlockAndTintGetter level, int x, int y, int z) {
        int block = 0, sky = 0, n = 0;
        for (int i = 0; i < 8; i++) {
            scratch.set(x - (i & 1), y - (i >> 1 & 1), z - (i >> 2));
            BlockState s = level.getBlockState(scratch);
            if (s.isSolidRender()) {
                continue;
            }
            int l = LightCoordsUtil.getLightCoords(LightCoordsUtil.BrightnessGetter.DEFAULT, level, s, scratch);
            block += LightCoordsUtil.smoothBlock(l);
            sky += LightCoordsUtil.smoothSky(l);
            n++;
        }
        return n == 0 ? 0 : LightCoordsUtil.smoothPack(Math.round((float) block / n), Math.round((float) sky / n));
    }

    /** Whether the block is water's surface: water with none above it. */
    boolean waterTop(int x, int y, int z) {
        BlockState s = state(x, y, z);
        if (s == null || !s.getFluidState().is(FluidTags.WATER)) {
            return false;
        }
        BlockState over = state(x, y + 1, z);
        return over == null || !over.getFluidState().is(FluidTags.WATER);
    }

    /** How high the game draws the water's surface at a corner of the grid, in the blocks above y; 0 if none of the four blocks around holds water. */
    float waterHeight(int x, int y, int z) {
        float sum = 0;
        int n = 0;
        for (int i = 0; i < 4; i++) {
            int cx = x - (i & 1), cz = z - (i >> 1);
            BlockState c = state(cx, y, cz);
            if (c == null || !c.getFluidState().is(FluidTags.WATER)) {
                continue;
            }
            if (!waterTop(cx, y, cz)) {
                return 1;
            }
            float h = c.getFluidState().getOwnHeight();
            // as the game weighs them: full ones count most
            int w = h >= 0.8f ? 10 : 1;
            sum += h * w;
            n += w;
        }
        return n == 0 ? 0 : sum / n;
    }

    /** Whether there is any ground here that ends a little below its cube, as a trodden path: beside it a sliver of the next block shows. */
    private boolean anyLower() {
        if (lower < 0) {
            lower = 0;
            for (PalettedContainerRO<BlockState> c : states) {
                if (c != null && c.maybeHas(s -> (SmoothRules.bits(s) & (SOLID | SOFT)) == SOLID && !s.isSolidRender())) {
                    lower = 1;
                    break;
                }
            }
        }
        return lower == 1;
    }

    /** Whether there is any water in this section or beside it. */
    boolean anyWater() {
        if (water < 0) {
            water = 0;
            for (int dz = -1; dz <= 1; dz++) {
                for (int dx = -1; dx <= 1; dx++) {
                    PalettedContainerRO<BlockState> c = states[index(dx, 0, dz)];
                    if (c != null && c.maybeHas(s -> s.getFluidState().is(FluidTags.WATER))) {
                        water = 1;
                    }
                }
            }
        }
        return water == 1;
    }
}
