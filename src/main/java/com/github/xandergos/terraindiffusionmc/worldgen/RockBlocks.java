package com.github.xandergos.terraindiffusionmc.worldgen;

import com.github.xandergos.terraindiffusionmc.worldgen.rock.RockKind;
import com.github.xandergos.terraindiffusionmc.worldgen.rock.RockTone;
import net.minecraft.core.Direction;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.RotatedPillarBlock;
import net.minecraft.world.level.block.state.BlockState;

/**
 * The block for a rock with a history. The beds of one series are related in nature: grey seas, red deserts, buff coasts. So each
 * family ({@link RockTone}) has its own few blocks, neighbours in brightness, and colours change where the climate or the sea did.
 */
final class RockBlocks {
    private RockBlocks() {
    }

    private static final BlockState STONE = s(Blocks.STONE), ANDESITE = s(Blocks.ANDESITE), DIORITE = s(Blocks.DIORITE), GRANITE = s(Blocks.GRANITE), TUFF = s(Blocks.TUFF),
            CALCITE = s(Blocks.CALCITE), DEEPSLATE = up(Blocks.DEEPSLATE), BASALT = up(Blocks.BASALT), SMOOTH_BASALT = s(Blocks.SMOOTH_BASALT), PACKED_MUD = s(Blocks.PACKED_MUD),
            SANDSTONE = s(Blocks.SANDSTONE), SMOOTH_SANDSTONE = s(Blocks.SMOOTH_SANDSTONE), RED_SANDSTONE = s(Blocks.RED_SANDSTONE), SMOOTH_RED_SANDSTONE = s(Blocks.SMOOTH_RED_SANDSTONE),
            TERRACOTTA = s(Blocks.TERRACOTTA), RED_T = s(Blocks.DYED_TERRACOTTA.red()), WHITE_T = s(Blocks.DYED_TERRACOTTA.white()), LIGHT_GRAY_T = s(Blocks.DYED_TERRACOTTA.lightGray()),
            CYAN_T = s(Blocks.DYED_TERRACOTTA.cyan());

    private static BlockState s(Block b) {
        return b.defaultBlockState();
    }

    private static BlockState up(Block b) {
        return b.defaultBlockState().setValue(RotatedPillarBlock.AXIS, Direction.Axis.Y);
    }

    /** Main and second block of a kind in a family; the second takes some of the sets of beds, or patches where there are no beds. */
    private record Pair(BlockState main, BlockState second) {
    }

    private static final Pair[][] OF = new Pair[RockTone.values().length][RockKind.values().length];
    /** The block of the rare seam that stands out in a bed, by family. */
    private static final BlockState[] SEAM = {WHITE_T, LIGHT_GRAY_T, CALCITE};

    static {
        for (RockTone t : RockTone.values()) for (RockKind k : RockKind.values()) OF[t.ordinal()][k.ordinal()] = pair(t, k);
    }

    private static Pair p(BlockState a, BlockState b) {
        return new Pair(a, b);
    }

    private static Pair pair(RockTone t, RockKind k) {
        boolean red = t == RockTone.RED, buff = t == RockTone.BUFF;
        return switch (k) {
            case LIMESTONE -> red ? p(PACKED_MUD, GRANITE) : buff ? p(WHITE_T, SANDSTONE) : p(ANDESITE, STONE);
            case DOLOMITE -> red ? p(LIGHT_GRAY_T, PACKED_MUD) : buff ? p(SANDSTONE, WHITE_T) : p(STONE, ANDESITE);
            case CHALK -> p(CALCITE, CALCITE);
            case MARL -> red ? p(LIGHT_GRAY_T, TERRACOTTA) : buff ? p(WHITE_T, SANDSTONE) : p(ANDESITE, TUFF);
            case GYPSUM, SALT -> p(WHITE_T, WHITE_T);
            case SANDSTONE -> red ? p(RED_SANDSTONE, SMOOTH_RED_SANDSTONE) : buff ? p(SANDSTONE, SMOOTH_SANDSTONE) : p(ANDESITE, STONE);
            case ARKOSE -> red ? p(GRANITE, TERRACOTTA) : buff ? p(SANDSTONE, WHITE_T) : p(ANDESITE, GRANITE);
            case CONGLOMERATE -> red ? p(GRANITE, PACKED_MUD) : buff ? p(WHITE_T, SANDSTONE) : p(LIGHT_GRAY_T, PACKED_MUD);
            case RED_BEDS -> red ? p(TERRACOTTA, RED_T) : buff ? p(PACKED_MUD, GRANITE) : p(PACKED_MUD, LIGHT_GRAY_T);
            case SILTSTONE -> red ? p(PACKED_MUD, TERRACOTTA) : buff ? p(WHITE_T, SANDSTONE) : p(STONE, LIGHT_GRAY_T);
            case SHALE -> red ? p(TERRACOTTA, LIGHT_GRAY_T) : buff ? p(ANDESITE, STONE) : p(CYAN_T, TUFF);
            case COAL_MEASURES -> red ? p(LIGHT_GRAY_T, TERRACOTTA) : buff ? p(ANDESITE, STONE) : p(CYAN_T, DEEPSLATE);
            case MUDSTONE -> red ? p(TERRACOTTA, PACKED_MUD) : buff ? p(STONE, LIGHT_GRAY_T) : p(TUFF, LIGHT_GRAY_T);
            case CLAY -> p(LIGHT_GRAY_T, PACKED_MUD);
            case BASALT -> p(BASALT, SMOOTH_BASALT);
            case ANDESITE -> p(ANDESITE, TUFF);
            case RHYOLITE -> p(GRANITE, STONE);
            case TUFF -> p(TUFF, TUFF);
            case VOLCANIC_BRECCIA -> p(TUFF, DEEPSLATE);
            case GRANITE -> p(GRANITE, ANDESITE);
            case GRANODIORITE -> p(ANDESITE, GRANITE);
            case DIORITE -> p(ANDESITE, TUFF);
            case GABBRO -> p(DEEPSLATE, SMOOTH_BASALT);
            case DOLERITE -> p(SMOOTH_BASALT, BASALT);
            case KIMBERLITE -> p(TUFF, CYAN_T);
            case SLATE -> p(CYAN_T, DEEPSLATE);
            case SCHIST -> p(TUFF, STONE);
            case GNEISS -> p(ANDESITE, STONE);
            case QUARTZITE -> red ? p(GRANITE, ANDESITE) : buff ? p(WHITE_T, SMOOTH_SANDSTONE) : p(ANDESITE, STONE);
            case MARBLE -> p(CALCITE, WHITE_T);
            case HORNFELS -> p(CYAN_T, TUFF);
            case FAULT_ROCK -> p(PACKED_MUD, TUFF);
        };
    }

    private static final Pair[] GNEISS = {p(ANDESITE, STONE), p(STONE, TUFF), p(ANDESITE, GRANITE), p(GRANITE, STONE)};

    /** Sets of beds (m) and patches (m), at least so many blocks. */
    private static final double SETS = 11, PATCH = 30;

    /**
     * @param above metres above the base of the layer, NaN in rock without layers
     * @param x     metres of the middle of the block, as y and z
     * @param step  metres per block
     */
    static BlockState of(RockKind kind, int layer, RockTone tone, float above, double x, double y, double z, double step) {
        Pair p = OF[tone.ordinal()][kind.ordinal()];
        if (Float.isNaN(above) || !kind.layered) {
            double s = Math.max(PATCH, 5 * step), a = noise(x / s, y / s, z / s, layer * 31L + 1);
            boolean light = kind == RockKind.GRANITE || kind == RockKind.GRANODIORITE || kind == RockKind.DIORITE;
            if (light) {
                // veins, one block thick: where a second noise changes its sign, and only in some parts of the body
                double v = noise(x / (3 * s), y / (3 * s), z / (3 * s), layer * 31L + 2);
                if (Math.abs(v) < 0.055 * step / s * 5 && noise(x / (4 * s), y / (4 * s), z / (4 * s), layer * 31L + 3) > 0.1
                        // (no upright vein goes on for more than eight blocks)
                        && Math.floorMod((long) Math.floor(y / step + 7 * noise(x / (2 * s), layer, z / (2 * s), 4)), 9) != 0) return DIORITE;
                if (kind != RockKind.GRANITE && a < -0.42) return STONE;
            }
            return a > 0.16 ? p.second : p.main;
        }
        double sets = Math.max(SETS, 2 * step);
        // one bed in sixteen holds one seam that stands out (no flow of a young volcano does)
        long h = mix(layer * 0x9E3779B97F4A7C15L);
        // (every band of gneiss has its own mixture)
        if (kind == RockKind.GNEISS) p = GNEISS[(int) (h >>> 20 & 3)];
        if ((h & 15) == 0 && layer < 0x08000000) {
            double at = 8 + (h >>> 8 & 63) * 0.5;
            if (above >= at && above < at + Math.max(3, step)) return SEAM[tone.ordinal()];
        }
        // (some beds are nearly of one block, others half and half)
        long set = (long) Math.floor(above / sets + 0.35 * noise(x / 260, layer, z / 260, 7));
        return (mix(h + set * 0xC2B2AE3D27D4EB4FL) >>> 40) / (double) (1 << 24) < 0.1 + 0.04 * (h >>> 32 & 15) ? p.second : p.main;
    }

    private static long mix(long h) {
        h = (h ^ h >>> 30) * 0xBF58476D1CE4E5B9L;
        h = (h ^ h >>> 27) * 0x94D049BB133111EBL;
        return h ^ h >>> 31;
    }

    /** -1..1, smooth over a cell of 1. */
    static double noise(double x, double y, double z, long salt) {
        double fx = Math.floor(x), fy = Math.floor(y), fz = Math.floor(z), u = x - fx, v = y - fy, w = z - fz, sum = 0;
        long a = (long) fx, b = (long) fy, c = (long) fz;
        u = u * u * (3 - 2 * u);
        v = v * v * (3 - 2 * v);
        w = w * w * (3 - 2 * w);
        for (int e = 0; e < 8; e++) {
            long h = mix((a + (e & 1)) * 0x9E3779B97F4A7C15L ^ (b + (e >> 1 & 1)) * 0xC2B2AE3D27D4EB4FL ^ (c + (e >> 2)) * 0x165667B19E3779F9L ^ salt * 0xD6E8FEB86659FD93L);
            sum += ((e & 1) == 0 ? 1 - u : u) * ((e & 2) == 0 ? 1 - v : v) * ((e & 4) == 0 ? 1 - w : w) * (2 * ((h >>> 40) / (double) (1 << 24)) - 1);
        }
        return sum;
    }
}
