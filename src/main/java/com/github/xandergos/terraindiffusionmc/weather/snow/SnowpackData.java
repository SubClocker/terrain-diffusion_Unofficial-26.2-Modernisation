package com.github.xandergos.terraindiffusionmc.weather.snow;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import net.minecraft.resources.Identifier;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.level.saveddata.SavedDataType;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.IntStream;

/**
 * The snow at the points players have been near, saved with the overworld ({@code td_snowpack}): at most
 * {@link Snowpack#SAVED_MAX} of them, the longest unvisited dropped first (their snow is then worked out from the weather
 * of the past, as anywhere nobody has been). Worlds without it start the same way. Nothing here can fail a load: a point
 * that does not read is worked out anew.
 */
final class SnowpackData extends SavedData {
    private static final Codec<SnowNode.Saved> NODE = RecordCodecBuilder.create(i -> i.group(
            Codec.INT.fieldOf("i").forGetter(SnowNode.Saved::i),
            Codec.INT.fieldOf("j").forGetter(SnowNode.Saved::j),
            Codec.LONG.fieldOf("hour").forGetter(SnowNode.Saved::hour),
            Codec.INT_STREAM.fieldOf("state").forGetter(s -> IntStream.of(s.state()))
    ).apply(i, (a, b, h, s) -> new SnowNode.Saved(a, b, h, s.toArray())));

    private static final Codec<SnowpackData> CODEC = RecordCodecBuilder.create(i -> i.group(
            Codec.LONG.optionalFieldOf("calendar", 0L).forGetter(d -> d.calendar),
            NODE.listOf().optionalFieldOf("points", List.of()).forGetter(SnowpackData::list)
    ).apply(i, SnowpackData::new));

    static final SavedDataType<SnowpackData> TYPE = new SavedDataType<>(
            Identifier.fromNamespaceAndPath("terrain-diffusion-mc", "td_snowpack"), SnowpackData::new, CODEC, null);

    private volatile long calendar;
    private final ConcurrentHashMap<Long, SnowNode.Saved> points = new ConcurrentHashMap<>();

    private SnowpackData() {
    }

    private SnowpackData(long calendar, List<SnowNode.Saved> list) {
        this.calendar = calendar;
        for (SnowNode.Saved s : list) points.put(Snowpack.key(s.i(), s.j()), s);
    }

    private List<SnowNode.Saved> list() {
        List<SnowNode.Saved> l = new ArrayList<>(points.values());
        if (l.size() > Snowpack.SAVED_MAX) {
            l.sort(java.util.Comparator.comparingLong(SnowNode.Saved::hour).reversed());
            l = new ArrayList<>(l.subList(0, Snowpack.SAVED_MAX));
        }
        return l;
    }

    boolean sameCalendar(long offsetDays) {
        return points.isEmpty() || calendar == offsetDays;
    }

    /** Forgets every point: the date is another. */
    void clear(long offsetDays) {
        points.clear();
        calendar = offsetDays;
        setDirty();
    }

    SnowNode.Saved get(long key) {
        return points.get(key);
    }

    /** Any thread; null: nothing worth keeping there. */
    void put(long key, SnowNode.Saved s) {
        SnowNode.Saved was = s == null ? points.remove(key) : points.put(key, s);
        if (points.size() > 2 * Snowpack.SAVED_MAX) {
            long oldest = Long.MAX_VALUE;
            Long drop = null;
            for (var e : points.entrySet()) {
                if (e.getValue().hour() < oldest) {
                    oldest = e.getValue().hour();
                    drop = e.getKey();
                }
            }
            if (drop != null) points.remove(drop);
        }
        if (s != null || was != null) setDirty();
    }
}
