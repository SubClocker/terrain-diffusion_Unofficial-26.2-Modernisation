package com.github.xandergos.terraindiffusionmc.weather;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import it.unimi.dsi.fastutil.longs.Long2IntOpenHashMap;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.level.saveddata.SavedDataType;

import java.util.ArrayList;
import java.util.List;

/**
 * Per-chunk stamps of the snow and ice state last applied to a chunk by {@link WorldHooks} (FINAL_ATMOSPHERE §7.6,
 * gap c): SavedData {@code td_weather_chunk_stamps} of the overworld. A stamp packs the target snow layers (bits 1-4)
 * and whether still water is frozen (bit 0) at the chunk's centre; {@link #NONE} when the chunk was never stamped.
 * Server thread only.
 */
public final class ChunkWeatherStamps extends SavedData {
    /** No stamp: the chunk has never been brought to the weather's state. */
    public static final int NONE = -1;

    private static final Codec<ChunkWeatherStamps> CODEC = RecordCodecBuilder.create(i -> i.group(
            Codec.LONG.listOf().optionalFieldOf("chunks", List.of()).forGetter(ChunkWeatherStamps::keys),
            Codec.INT.listOf().optionalFieldOf("stamps", List.of()).forGetter(ChunkWeatherStamps::values)
    ).apply(i, ChunkWeatherStamps::new));

    public static final SavedDataType<ChunkWeatherStamps> TYPE = new SavedDataType<>(
            Identifier.fromNamespaceAndPath("terrain-diffusion-mc", "td_weather_chunk_stamps"),
            ChunkWeatherStamps::new, CODEC, null);

    private final Long2IntOpenHashMap stamps = new Long2IntOpenHashMap();

    private ChunkWeatherStamps() {
        stamps.defaultReturnValue(NONE);
    }

    private ChunkWeatherStamps(List<Long> keys, List<Integer> values) {
        this();
        int n = Math.min(keys.size(), values.size());
        for (int k = 0; k < n; k++) stamps.put((long) keys.get(k), (int) values.get(k));
    }

    private List<Long> keys() {
        return new ArrayList<>(stamps.keySet());
    }

    private List<Integer> values() {
        List<Integer> out = new ArrayList<>(stamps.size());
        for (long k : stamps.keySet()) out.add(stamps.get(k));
        return out;
    }

    /** The overworld's stamps. */
    public static ChunkWeatherStamps of(ServerLevel overworld) {
        return overworld.getDataStorage().computeIfAbsent(TYPE);
    }

    /** A stamp of a target layer count and the ice state. */
    public static int stamp(int targetLayers, boolean frozen) {
        return (Math.max(0, Math.min(15, targetLayers)) << 1) | (frozen ? 1 : 0);
    }

    public int get(long chunk) {
        return stamps.get(chunk);
    }

    public void put(long chunk, int stamp) {
        if (stamps.put(chunk, stamp) != stamp) setDirty();
    }

    public int size() {
        return stamps.size();
    }
}
