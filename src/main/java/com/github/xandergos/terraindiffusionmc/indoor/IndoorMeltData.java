package com.github.xandergos.terraindiffusionmc.indoor;

import com.github.xandergos.terraindiffusionmc.world.Loaded;
import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import it.unimi.dsi.fastutil.longs.Long2DoubleOpenHashMap;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.longs.LongArrayList;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.level.saveddata.SavedDataType;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * How far each cooling block in a room has melted or dried out: the heat it has taken up (J), and per side of the block
 * the tick it was last booked from that side, per block position (SavedData {@code td_indoor_melt} of the overworld). A
 * side is a direction to the air of the room that booked it: a wet block in the wall between two rooms dries out on
 * both sides, and each room books its own intervals. A block changes (ice into water, a snow layer less...) when its
 * heat reaches its budget ({@code ThermalProps.budget}). An entry goes when its block changes into something else (the
 * block-change hook, the melting itself), or, untouched for a game day, when its chunk is loaded and the block there no
 * longer melts; the heat taken up is never dropped by age alone. Server thread only.
 */
public final class IndoorMeltData extends SavedData {
    /** At most this long (ticks) of a gap is made up for at the room's temperature now; and the age of a "stale" entry. */
    static final long TTL = 24000L;
    static final int MAX = 65536;
    static final int SIDES = 6;
    private static final long NEVER = Long.MIN_VALUE;

    private static final Codec<IndoorMeltData> CODEC = RecordCodecBuilder.create(i -> i.group(
            Codec.LONG.listOf().optionalFieldOf("pos", List.of()).forGetter(IndoorMeltData::positions),
            Codec.DOUBLE.listOf().optionalFieldOf("j", List.of()).forGetter(IndoorMeltData::energies),
            // per entry, SIDES ticks (NEVER: not booked from that side)
            Codec.LONG.listOf().optionalFieldOf("ts", List.of()).forGetter(IndoorMeltData::sideTicks),
            // an earlier layout: one tick per entry
            Codec.LONG.listOf().optionalFieldOf("t", List.of()).forGetter(d -> List.of())
    ).apply(i, IndoorMeltData::new));

    public static final SavedDataType<IndoorMeltData> TYPE = new SavedDataType<>(
            Identifier.fromNamespaceAndPath("terrain-diffusion-mc", "td_indoor_melt"), IndoorMeltData::new, CODEC, null);

    private final Long2DoubleOpenHashMap joules = new Long2DoubleOpenHashMap();
    private final Long2ObjectOpenHashMap<long[]> ticks = new Long2ObjectOpenHashMap<>();

    private IndoorMeltData() {
    }

    private IndoorMeltData(List<Long> pos, List<Double> j, List<Long> ts, List<Long> t) {
        this();
        int n = Math.min(pos.size(), j.size());
        for (int k = 0; k < n; k++) {
            long[] side = new long[SIDES];
            if (ts.size() >= (k + 1) * SIDES) {
                for (int d = 0; d < SIDES; d++) side[d] = ts.get(k * SIDES + d);
            } else if (k < t.size()) {
                Arrays.fill(side, (long) t.get(k));
            } else {
                continue;
            }
            joules.put((long) pos.get(k), (double) j.get(k));
            ticks.put((long) pos.get(k), side);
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

    private List<Long> sideTicks() {
        List<Long> out = new ArrayList<>(joules.size() * SIDES);
        for (long k : joules.keySet()) for (long v : ticks.get(k)) out.add(v);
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

    /** The tick a block was last booked from a side (Long.MIN_VALUE: never, or no entry). */
    public long lastTick(long pos, int side) {
        long[] t = ticks.get(pos);
        return t == null ? NEVER : t[side];
    }

    /** Books heat taken up by a block through one side; returns its total (J). */
    public double add(long pos, int side, double j, long now) {
        double v = joules.get(pos) + j;
        joules.put(pos, v);
        long[] t = ticks.get(pos);
        if (t == null) {
            t = new long[SIDES];
            Arrays.fill(t, NEVER);
            ticks.put(pos, t);
        }
        t[side] = now;
        setDirty();
        return v;
    }

    /** Sets a block's total (what is left over after a step melted); its sides' ticks are kept. */
    public void set(long pos, double j, long now) {
        joules.put(pos, j);
        if (!ticks.containsKey(pos)) {
            long[] t = new long[SIDES];
            Arrays.fill(t, NEVER);
            ticks.put(pos, t);
        }
        setDirty();
    }

    public void remove(long pos) {
        if (joules.containsKey(pos)) {
            joules.remove(pos);
            ticks.remove(pos);
            setDirty();
        }
    }

    private static long newest(long[] t) {
        long m = NEVER;
        for (long v : t) m = Math.max(m, v);
        return m;
    }

    /**
     * Drops entries untouched for a game day whose chunk is loaded and whose block no longer melts (it changed while no
     * hook saw it), and the oldest beyond {@link #MAX}. Entries in unloaded chunks keep their heat however old.
     */
    public void prune(ServerLevel level, long now) {
        var p = InsulationTable.props();
        LongArrayList drop = new LongArrayList();
        for (var e : ticks.long2ObjectEntrySet()) {
            long k = e.getLongKey();
            long t = newest(e.getValue());
            if (now - t <= TTL && t <= now) continue;
            BlockPos bp = BlockPos.of(k);
            if (!Loaded.at(level, bp)) continue;
            if (p == null || !p.consumed(Block.getId(level.getBlockState(bp)))) drop.add(k);
        }
        for (int i = 0; i < drop.size(); i++) remove(drop.getLong(i));
        if (ticks.size() > MAX) {
            long[] ts = new long[ticks.size()];
            int n = 0;
            for (long[] t : ticks.values()) ts[n++] = newest(t);
            Arrays.sort(ts);
            long cut = ts[ticks.size() - MAX];
            drop.clear();
            for (var e : ticks.long2ObjectEntrySet()) if (newest(e.getValue()) < cut) drop.add(e.getLongKey());
            for (int i = 0; i < drop.size(); i++) remove(drop.getLong(i));
        }
    }

    public int size() {
        return joules.size();
    }
}
