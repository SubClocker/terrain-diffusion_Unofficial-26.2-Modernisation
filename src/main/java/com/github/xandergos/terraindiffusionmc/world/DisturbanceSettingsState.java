package com.github.xandergos.terraindiffusionmc.world;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import net.minecraft.resources.Identifier;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.level.saveddata.SavedDataType;

/**
 * The vegetation disturbance version of a world ({@link WorldDisturbance}), in its own saved file
 * ({@code data/terrain-diffusion-mc/disturbance_settings.dat}) rather than in {@link WorldScaleSettingsState},
 * whose record codec is close to its field limit. {@code -1} means "not decided yet".
 */
public final class DisturbanceSettingsState extends SavedData {
    private static final Codec<DisturbanceSettingsState> CODEC = RecordCodecBuilder.create(i -> i.group(
            Codec.INT.optionalFieldOf("disturbance_version", -1).forGetter(DisturbanceSettingsState::version)
    ).apply(i, DisturbanceSettingsState::new));

    public static final SavedDataType<DisturbanceSettingsState> TYPE = new SavedDataType<>(
            Identifier.fromNamespaceAndPath("terrain-diffusion-mc", "disturbance_settings"),
            () -> new DisturbanceSettingsState(-1), CODEC, null);

    private int version;

    private DisturbanceSettingsState(int version) {
        this.version = version;
    }

    public int version() {
        return version;
    }

    public void setVersion(int v) {
        if (v != version) {
            version = v;
            setDirty();
        }
    }
}
