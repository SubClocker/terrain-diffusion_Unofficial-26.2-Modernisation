package com.github.xandergos.terraindiffusionmc.indoor;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import it.unimi.dsi.fastutil.longs.Long2DoubleOpenHashMap;
import it.unimi.dsi.fastutil.longs.Long2LongOpenHashMap;
import it.unimi.dsi.fastutil.longs.LongArrayList;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.level.saveddata.SavedDataType;

import java.util.ArrayList;
import java.util.List;

/**
 * How far each cooling block in a room has melted or dried out: the heat it has taken up (J) and the tick it was last
 * booked, per block position (SavedData {@code td_indoor_melt} of the overworld). A block changes (ice into water, a
 * snow layer less...) when its heat reaches its budget ({@code ThermalProps.budget}). Entries untouched for a game day
 * are dropped. Server thread only.
 */
public final class IndoorMeltData extends SavedData {
    /** Ticks an entry is kept untouched; most entries kept. */
    static final long TTL = 24000L;
    static final int MAX = 65536;

    private static final Codec<IndoorMeltData> CODEC = RecordCodecBuilder.create(i -> i.group(
            Codec.LONG.listOf().optionalFieldOf("pos", List.of()).forGetter(IndoorMeltData::positions),
            Codec.DOUBLE.listOf().optionalFieldOf("j", List.of()).forGetter(IndoorMeltData::energies),
            Codec.LONG.listOf().optionalFieldOf("t", List.of()).forGetter(IndoorMeltData::ticks)
    ).apply(i, IndoorMeltData::new));

    public static final SavedDataType<IndoorMeltData> TYPE = new SavedDataType<>(
            Identifier.fromNamespaceAndPath("terrain-diffusion-mc", "td_indoor_melt"), IndoorMeltData::new, CODEC, null);

    private final Long2DoubleOpenHashMap joules = new Long2DoubleOpenHashMap();
    private final Long2LongOpenHashMap tick = new Long2LongOpenHashMap();

    private IndoorMeltData() {
        tick.defaultReturnValue(Long.MIN_VALUE);
    }

    private IndoorMeltData(List<Long> pos, List<Double> j, List<Long> t) {
        this();
        int n = Math.min(pos.size(), Math.min(j.size(), t.size()));
        for (int k = 0; k < n; k++) {
            joules.put((long) pos.get(k), (double) j.get(k));
            tick.put((long) pos.get(k), (long) t.get(k));
        }
    }

    private List<Long> positions() {
        return new ArrayList<>(joules.keySet());
    }

    private List<Double> energies() {
        List<Double> out = new ArrayList<>(joules.size());
        for (long k : joules.keySet()) out.add(joules.get(k));
        return out;
    }

    private List<Long> ticks() {
        List<Long> out = new ArrayList<>(joules.size());
        for (long k : joules.keySet()) out.add(tick.get(k));
        return out;
    }

    /** The overworld's. */
    public static IndoorMeltData of(ServerLevel overworld) {
        return overworld.getDataStorage().computeIfAbsent(TYPE);
    }

    public boolean has(long pos) {
        return joules.containsKey(pos);
    }

    public double joules(long pos) {
        return joules.get(pos);
    }

    /** The tick a block was last booked (Long.MIN_VALUE: never). */
    public long lastTick(long pos) {
        return tick.get(pos);
    }

    /** Books heat taken up by a block; returns its total (J). */
    public double add(long pos, double j, long now) {
        double v = joules.get(pos) + j;
        joules.put(pos, v);
        tick.put(pos, now);
        setDirty();
        return v;
    }

    /** Sets a block's total (what is left over after a step melted). */
    public void set(long pos, double j, long now) {
        joules.put(pos, j);
        tick.put(pos, now);
        setDirty();
    }

    public void remove(long pos) {
        if (joules.containsKey(pos)) {
            joules.remove(pos);
            tick.remove(pos);
            setDirty();
        }
    }

    /** Drops entries untouched for a game day (or from the future), and the oldest beyond {@link #MAX}. */
    public void prune(long now) {
        LongArrayList drop = new LongArrayList();
        for (long k : tick.keySet()) {
            long t = tick.get(k);
            if (now - t > TTL || t > now) drop.add(k);
        }
        if (tick.size() - drop.size() > MAX) {
            long[] ts = new long[tick.size()];
            int n = 0;
            for (long k : tick.keySet()) ts[n++] = tick.get(k);
            java.util.Arrays.sort(ts);
            long cut = ts[tick.size() - MAX];
            for (long k : tick.keySet()) if (tick.get(k) < cut) drop.add(k);
        }
        for (int i = 0; i < drop.size(); i++) remove(drop.getLong(i));
    }

    public int size() {
        return joules.size();
    }
}
