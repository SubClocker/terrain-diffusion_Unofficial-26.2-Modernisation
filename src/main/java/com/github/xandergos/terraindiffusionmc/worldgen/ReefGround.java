package com.github.xandergos.terraindiffusionmc.worldgen;

import com.github.xandergos.terraindiffusionmc.pipeline.CoastStep;
import com.github.xandergos.terraindiffusionmc.world.HeightConverter;
import com.github.xandergos.terraindiffusionmc.world.WorldScaleManager;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.SeaPickleBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.material.Fluids;

/**
 * What an atoll's reef is made of under water ({@code pipeline.Reefs}, zones {@link CoastStep#REEF_FRONT} and up). Coral lies in patches of one kind,
 * some metres across and never less than a few blocks. From the open sea inwards: robust kinds on the front, fewer the deeper, with sand and
 * rubble in the grooves; dead rock on the crest, where the waves break, with few living patches; on the flat a dense belt, then small round colonies and
 * an almost bare floor of sand and rubble, as far as {@code pipeline.Atoll} says how much of it lives; branching kinds behind it in still water; sand on the
 * lagoon's floor, and heads of massive coral rising from it. The flat follows the traverses of Emery, Tracey and Ladd (1954), who also found that the small round colonies are mostly
 * blue coral. The rest, and which of the game's five corals stands for what, is general knowledge without a source.
 */
public final class ReefGround {
    private ReefGround() {
    }

    private static final int BRAIN = 0, FIRE = 1, HORN = 2, BUBBLE = 3, TUBE = 4;
    private static final BlockState[] LIVING = states(Blocks.BRAIN_CORAL_BLOCK, Blocks.FIRE_CORAL_BLOCK, Blocks.HORN_CORAL_BLOCK, Blocks.BUBBLE_CORAL_BLOCK, Blocks.TUBE_CORAL_BLOCK),
            DEAD = states(Blocks.DEAD_BRAIN_CORAL_BLOCK, Blocks.DEAD_FIRE_CORAL_BLOCK, Blocks.DEAD_HORN_CORAL_BLOCK, Blocks.DEAD_BUBBLE_CORAL_BLOCK, Blocks.DEAD_TUBE_CORAL_BLOCK),
            FANS = states(Blocks.BRAIN_CORAL_FAN, Blocks.FIRE_CORAL_FAN, Blocks.HORN_CORAL_FAN, Blocks.BUBBLE_CORAL_FAN, Blocks.TUBE_CORAL_FAN),
            PLANTS = states(Blocks.BRAIN_CORAL, Blocks.FIRE_CORAL, Blocks.HORN_CORAL, Blocks.BUBBLE_CORAL, Blocks.TUBE_CORAL);
    private static final BlockState SAND = Blocks.SAND.defaultBlockState(), RUBBLE = Blocks.GRAVEL.defaultBlockState(), SANDSTONE = Blocks.SANDSTONE.defaultBlockState(),
            LIMESTONE = Blocks.CALCITE.defaultBlockState();

    private static BlockState[] states(Block... b) {
        BlockState[] out = new BlockState[b.length];
        for (int i = 0; i < b.length; i++) out[i] = b[i].defaultBlockState();
        return out;
    }

    public static boolean isReef(int zone) {
        return zone >= CoastStep.REEF_FRONT && zone <= CoastStep.REEF_LEE;
    }

    /** Width of a patch in blocks: some 8 m, but at least 4 blocks. */
    private static int patch() {
        return patch(8f, 4);
    }

    private static int patch(float metres, int least) {
        return Math.max(least, Math.round(metres * WorldScaleManager.getCurrentScale() / 30f));
    }

    /** Which patch a column lies in: a hash of the nearest of the points scattered one to a cell. */
    private static long patchOf(int x, int z, int size, int salt) {
        int cx = Math.floorDiv(x, size), cz = Math.floorDiv(z, size), bx = 0, bz = 0;
        double best = 1e9;
        for (int i = cx - 1; i <= cx + 1; i++)
            for (int j = cz - 1; j <= cz + 1; j++) {
                double dx = (i + (double) CoastShore.hash01(i, j, salt)) * size - x - 0.5, dz = (j + (double) CoastShore.hash01(i, j, salt + 1)) * size - z - 0.5, d = dx * dx + dz * dz;
                if (d < best) {
                    best = d;
                    bx = i;
                    bz = j;
                }
            }
        return (long) bx << 32 | bz & 0xffffffffL;
    }

    /** What the top block of a column is: 0 to 4 living coral, 5 to 9 dead, or one of the two below. */
    private static final int OF_SAND = 10, OF_RUBBLE = 11;

    /** From this share (%) of living coral on the flat it is a belt or a line of it, on dead rock; less stands on sand. */
    private static final int DENSE = 35;

    static int top(int word, int x, int z) {
        int zone = CoastStep.zone(word), open = CoastStep.climate(word), deep = CoastStep.reefDepth(word), coral = CoastStep.reefCoral(word), size = patch();
        if (coral >= 0 && coral < DENSE) size = open < 2 ? patch(8f, 3) : patch(6f, 2);
        if (zone == CoastStep.REEF_FLOOR) return CoastShore.patch(x, z) > 0.55f ? OF_RUBBLE : OF_SAND;
        long at = patchOf(x, z, size, 701);
        float h = CoastShore.hash01((int) (at >> 32), (int) at, 703), kind = CoastShore.hash01((int) (at >> 32), (int) at, 704);
        // (patches of one kind lie together in larger stands, so that a reef has regions and no even mixture)
        long stand = patchOf(x, z, 5 * size, 705);
        if (CoastShore.hash01((int) (at >> 32), (int) at, 706) < 0.65f) kind = CoastShore.hash01((int) (stand >> 32), (int) stand, 707);
        int robust = kind < 0.55f ? BRAIN : kind < 0.8f ? FIRE : HORN, branching = kind < 0.45f ? HORN : kind < 0.75f ? BUBBLE : TUBE;
        int dead = 5 + (kind < 0.5f ? BRAIN : kind < 0.8f ? TUBE : HORN);
        switch (zone) {
            case CoastStep.REEF_FRONT: {
                float living = (deep < 5 ? 0.45f : deep < 20 ? 0.65f : 0.65f * Math.max(0f, (45 - deep) / 25f)) * (open == 0 ? 0.8f : 1f);
                return h >= living ? dead : open >= 2 && deep < 15 ? robust : kind < 0.4f ? BRAIN : branching;
            }
            case CoastStep.REEF_GROOVE:
                return h < 0.35f ? OF_RUBBLE : OF_SAND;
            case CoastStep.REEF_CREST:
                return h < (open >= 2 ? 0.2f : 0.35f) ? open >= 2 ? robust : branching : h < 0.9f ? dead : OF_RUBBLE;
            case CoastStep.REEF_FLAT:
            case CoastStep.REEF_LEE:
                float lives = coral / 100f;
                if (coral >= DENSE) return h < lives ? open >= 2 ? robust : kind < 0.5f ? BRAIN : branching : h < 0.9f ? dead : OF_RUBBLE;
                return h < lives ? open < 2 && kind >= 0.3f ? kind < 0.75f ? BRAIN : HORN : kind < 0.7f ? TUBE : BRAIN : h < 1.4f * lives ? dead : CoastShore.patch(x, z) > 0.62f ? OF_RUBBLE : OF_SAND;
            case CoastStep.REEF_BACK:
                return h < 0.4f ? branching : h < 0.47f ? BRAIN : h < 0.55f ? dead : OF_SAND;
            default:   // a head in the lagoon
                return h < 0.35f ? BRAIN : h < 0.65f ? branching : dead;
        }
    }

    /** The block {@code top - y} under the top of a column of the reef, or null deeper down. */
    static BlockState block(int word, int x, int y, int z, int top) {
        int d = top - y;
        if (d < 0 || d > 8) return null;
        int t = top(word, x, z);
        if (t >= OF_SAND) return d == 0 ? t == OF_SAND ? SAND : RUBBLE : d < 3 ? SAND : d < 5 ? SANDSTONE : LIMESTONE;
        return d == 0 ? t < 5 ? LIVING[t] : DEAD[t - 5] : d < 3 ? DEAD[t % 5] : LIMESTONE;
    }

    /** Small corals of the same kind on the living patches, and a few sea pickles. Everything by the column alone, so the order of the chunks does not count. */
    static void plant(WorldGenLevel level, BlockPos.MutableBlockPos pos, int word, int x, int z, int top) {
        int t = top(word, x, z);
        if (t >= 5 || !level.getBlockState(pos.set(x, top, z)).is(LIVING[t].getBlock())) return;
        float h = CoastShore.hash01(x, z, 708);
        if (h > 0.34f || top + 1 >= HeightConverter.seaLevel()) return;
        BlockState here = level.getBlockState(pos.set(x, top + 1, z));
        if (!here.is(Blocks.WATER) || !here.getFluidState().is(Fluids.WATER)) return;
        BlockState s = h < 0.02f ? Blocks.SEA_PICKLE.defaultBlockState().setValue(SeaPickleBlock.PICKLES, 1 + (int) (CoastShore.hash01(x, z, 709) * 3)) : (h < 0.18f ? PLANTS : FANS)[t];
        s = s.setValue(BlockStateProperties.WATERLOGGED, true);
        if (s.canSurvive(level, pos)) level.setBlock(pos, s, 2);
    }
}
