package com.github.xandergos.terraindiffusionmc.worldgen;

import com.github.xandergos.terraindiffusionmc.world.WorldCoast;
import com.mojang.serialization.MapCodec;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.SurfaceRules;

/**
 * Surface rule {@code terrain-diffusion-mc:shore}: the ground of the shore zones of coast version 1
 * ({@link CoastShore#block}), first in the surface sequence, above and below the water. In classic worlds
 * it compiles to a rule that never places anything, so their ground is unchanged.
 */
public final class CoastSurfaceRule extends SurfaceRules {
    private CoastSurfaceRule() {
    }

    public record Source() implements SurfaceRules.RuleSource {
        public static final Source INSTANCE = new Source();
        public static final MapCodec<Source> CODEC = MapCodec.unit(INSTANCE);

        @Override
        public MapCodec<? extends SurfaceRules.RuleSource> codec() {
            return CODEC;
        }

        @Override
        public SurfaceRule apply(Context context) {
            if (!WorldCoast.beaches()) return NONE;
            return new Rule();
        }
    }

    /** A compiled rule that never places anything. */
    static final SurfaceRule NONE = (x, y, z) -> null;

    /** Compiled per chunk; reads the zone and top of the current column once. */
    private static final class Rule implements SurfaceRule {
        private int lastX = Integer.MIN_VALUE, lastZ = Integer.MIN_VALUE, word, top;

        @Override
        public BlockState tryApply(int x, int y, int z) {
            if (x != lastX || z != lastZ) {
                lastX = x;
                lastZ = z;
                word = CoastShore.wordAt(x, z);
                top = word != 0 ? CoastShore.topAt(x, z) : 0;
            }
            return word == 0 ? null : CoastShore.block(word, x, y, z, top);
        }
    }
}
