package com.github.xandergos.terraindiffusionmc.farming;

import com.github.xandergos.terraindiffusionmc.world.WorldFarming;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.CocoaBlock;
import net.minecraft.world.level.block.CropBlock;
import net.minecraft.world.level.block.StemBlock;
import net.minecraft.world.level.block.SweetBerryBushBlock;
import net.minecraft.world.level.block.state.BlockState;

/**
 * The crop mixins' entry points. Vanilla grows a crop on a random tick when {@code random.nextInt(n) == 0}; the mixins
 * wrap that one roll, and {@link #roll} makes it succeed with chance {@code min(1, m/n)} instead of {@code 1/n}, so the
 * growth rate is exactly {@code m} times vanilla's (capped at every tick). Melon and pumpkin stems place their fruit
 * with the same roll, so the fruit follows the climate too.
 */
public final class FarmGrowth {
    private FarmGrowth() {
    }

    /** Replaces vanilla's growth roll {@code random.nextInt(bound)} (0 means grow at every call site). */
    public static int roll(Operation<Integer> original, RandomSource random, int bound, BlockState state,
                           ServerLevel level, BlockPos pos) {
        if (WorldFarming.current() == WorldFarming.OFF || bound <= 0) return original.call(random, bound);
        FarmClimate.Eval e = reuse(level, pos, state);
        if (e == null) e = FarmClimate.evaluate(level, pos, state, false);
        // soil or climate not known yet: this tick passes, a later one asks again
        if (e == null && FarmClimate.waits(level, pos, state)) return 1;
        if (e == null || e.result() == null) return original.call(random, bound);
        float m = e.result().m();
        if (m == 1f) return original.call(random, bound);
        if (m <= 0f) return 1;
        float p = Math.min(1f, m / bound);
        return random.nextFloat() < p ? 0 : 1;
    }

    /** The evaluation made by the frost check at the head of this same random tick, so the growth roll need not redo it. */
    private record Last(long pos, long tick, BlockState state, FarmClimate.Eval eval) {
    }

    private static volatile Last last;

    private static FarmClimate.Eval reuse(ServerLevel level, BlockPos pos, BlockState state) {
        Last l = last;
        if (l == null || l.state() != state || l.pos() != pos.asLong() || l.tick() != level.getGameTime()) return null;
        return l.eval();
    }

    /**
     * Realistic only: a hard frost (the air at or below the crop's limit, not in a greenhouse) sets a growing crop back
     * one stage with chance {@link FarmModel#FROST_DAMAGE_CHANCE} per random tick. Never below the first stage, never
     * a ripe crop (it waits for the harvest), never destroys the crop. True when it did (the rest of the tick is
     * cancelled).
     */
    public static boolean frostDamage(BlockState state, ServerLevel level, BlockPos pos, RandomSource random) {
        if (WorldFarming.current() != WorldFarming.REALISTIC) return false;
        FarmClimate.Eval e = FarmClimate.evaluate(level, pos, state, false);
        if (e != null) last = new Last(pos.asLong(), level.getGameTime(), state, e);
        if (e == null || e.result() == null || !e.result().damage()) return false;
        if (random.nextFloat() >= FarmModel.FROST_DAMAGE_CHANCE) return false;
        BlockState back = setBack(state);
        if (back == null) return false;
        level.setBlock(pos, back, Block.UPDATE_CLIENTS);
        return true;
    }

    /** Whether a hard frost could set this crop back: it is growing, past its first stage and not yet ripe. */
    public static boolean canSetBack(BlockState state) {
        return setBack(state) != null;
    }

    /**
     * The state one growth stage back, or null at the first stage, when ripe (a fully grown stem, a bush with ripe
     * berries) or for a crop without plain stages.
     */
    private static BlockState setBack(BlockState state) {
        Block b = state.getBlock();
        if (b instanceof CropBlock crop) {
            int age = crop.getAge(state);
            return age > 0 && !crop.isMaxAge(state) ? crop.getStateForAge(age - 1) : null;
        }
        if (b instanceof StemBlock) {
            int age = state.getValue(StemBlock.AGE);
            return age > 0 && age < StemBlock.MAX_AGE ? state.setValue(StemBlock.AGE, age - 1) : null;
        }
        if (b instanceof SweetBerryBushBlock) {
            int age = state.getValue(SweetBerryBushBlock.AGE);
            return age > 0 && age < SweetBerryBushBlock.MAX_AGE ? state.setValue(SweetBerryBushBlock.AGE, age - 1) : null;
        }
        if (b instanceof CocoaBlock) {
            int age = state.getValue(CocoaBlock.AGE);
            return age > 0 && age < CocoaBlock.MAX_AGE ? state.setValue(CocoaBlock.AGE, age - 1) : null;
        }
        return null;
    }
}
