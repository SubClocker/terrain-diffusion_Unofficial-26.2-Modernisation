package com.github.xandergos.terraindiffusionmc.far;

import com.github.xandergos.terraindiffusionmc.world.HeightConverter;
import com.github.xandergos.terraindiffusionmc.world.WorldScaleManager;

/** The worlds of so many blocks to a point of the terrain model. */
public record ScaleWorld(int scale) implements FarWorld {
    public static ScaleWorld current() {
        return new ScaleWorld(WorldScaleManager.getCurrentScale());
    }

    @Override
    public double metresPerBlock() {
        return metresPerPixel() / scale;
    }

    @Override
    public double blocksOverSea(double metres) {
        return HeightConverter.blocksOverSea(metres, scale);
    }

    @Override
    public double waterOverSea(int metres) {
        return HeightConverter.convertToMinecraftHeight((short) metres, scale) - HeightConverter.convertToMinecraftHeight((short) 0, scale) + SEA;
    }
}
