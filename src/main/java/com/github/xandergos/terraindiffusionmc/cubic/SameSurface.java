package com.github.xandergos.terraindiffusionmc.cubic;

import com.mojang.serialization.MapCodec;
import net.minecraft.core.Holder;
import net.minecraft.world.level.levelgen.NoiseGeneratorSettings;
import net.minecraft.world.level.levelgen.SurfaceRules;

/** The surface rules of other settings: the metre world has those of all the mod's worlds, and their list fills megabytes. */
public final class SameSurface extends SurfaceRules {
    private SameSurface() {
    }

    public record Source(Holder<NoiseGeneratorSettings> settings) implements SurfaceRules.RuleSource {
        public static final MapCodec<Source> CODEC = NoiseGeneratorSettings.CODEC.fieldOf("settings").xmap(Source::new, Source::settings);

        @Override
        public MapCodec<? extends SurfaceRules.RuleSource> codec() {
            return CODEC;
        }

        @Override
        public SurfaceRule apply(Context context) {
            return settings.value().surfaceRule().apply(context);
        }
    }
}
