package com.github.xandergos.terraindiffusionmc.client.foliage;

import com.github.xandergos.terraindiffusionmc.weather.snow.SnowCoverPayload;
import it.unimi.dsi.fastutil.longs.Long2IntMap;
import it.unimi.dsi.fastutil.longs.Long2IntOpenHashMap;
import it.unimi.dsi.fastutil.longs.LongArrayList;
import it.unimi.dsi.fastutil.objects.ObjectIterator;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.world.phys.Vec3;

/**
 * How deep the drawn snow is in each chunk section ({@link SnowCaps}), from what the server tells of the snow around
 * ({@link SnowCoverPayload}). All of a section has the same depth. Sections that have something for it to lie on are
 * remembered with the depth they were built with, and built again, a few a tick, when it is another.
 */
final class SnowCapSections {
    private static final int PER_TICK = 12;
    private static volatile SnowCoverPayload snow;
    /** A number for every change, so that threads that build sections look again. */
    private static volatile int epoch;
    /** The depths ({@link #of}) each section was last built with; also a guard for itself. */
    private static final Long2IntOpenHashMap BUILT = new Long2IntOpenHashMap();
    private static boolean pending;

    private static final class Last {
        long section = Long.MIN_VALUE;
        int epoch = -1, deep;
    }

    private static final ThreadLocal<Last> LAST = ThreadLocal.withInitial(Last::new);

    private SnowCapSections() {
    }

    /** Client thread: the server told of the snow; null when it no longer does. */
    static void told(SnowCoverPayload s) {
        snow = s;
        epoch++;
        pending = true;
    }

    /** Pixels of snow on each kind of surface in the section of this block, {@link #of} by kind; notes that the section has some. */
    static int at(BlockPos pos) {
        long section = SectionPos.asLong(pos);
        Last last = LAST.get();
        if (last.section != section || last.epoch != epoch) {
            last.epoch = epoch;
            last.section = section;
            last.deep = deep(section, snow);
            synchronized (BUILT) {
                BUILT.put(section, last.deep);
            }
        }
        return last.deep;
    }

    static int of(int packed, SnowCaps.Kind kind) {
        return packed >> 8 * kind.ordinal() & 0xff;
    }

    private static int deep(long section, SnowCoverPayload s) {
        if (s == null) return 0;
        float d = s.depth(SectionPos.sectionToBlockCoord(SectionPos.x(section)) + 8, SectionPos.sectionToBlockCoord(SectionPos.y(section)) + 8,
                SectionPos.sectionToBlockCoord(SectionPos.z(section)) + 8);
        int out = 0;
        for (SnowCaps.Kind k : SnowCaps.Kind.values()) out |= SnowCaps.pixels(k, d) << 8 * k.ordinal();
        return out;
    }

    /** Client thread, each tick. */
    static void tick(Minecraft mc) {
        if (mc.level == null || mc.player == null) {
            if (snow == null) return;
            told(null);
            synchronized (BUILT) {
                BUILT.clear();
            }
            return;
        }
        if (pending) pending = refresh(mc, mc.player.getEyePosition());
    }

    /** Has the nearest sections with other snow built again; whether there are more. */
    private static boolean refresh(Minecraft mc, Vec3 eye) {
        SnowCoverPayload s = snow;
        double forget = (mc.options.getEffectiveRenderDistance() + 4) * 16.0;
        LongArrayList wrong = new LongArrayList();
        synchronized (BUILT) {
            ObjectIterator<Long2IntMap.Entry> it = BUILT.long2IntEntrySet().fastIterator();
            while (it.hasNext()) {
                Long2IntMap.Entry e = it.next();
                if (distanceSq(e.getLongKey(), eye) > forget * forget) it.remove();
                else if (deep(e.getLongKey(), s) != e.getIntValue()) wrong.add(e.getLongKey());
            }
        }
        if (wrong.isEmpty()) return false;
        wrong.sort((a, b) -> Double.compare(distanceSq(a, eye), distanceSq(b, eye)));
        int n = Math.min(PER_TICK, wrong.size());
        for (int i = 0; i < n; i++) {
            long q = wrong.getLong(i);
            synchronized (BUILT) {
                BUILT.put(q, deep(q, s));
            }
            mc.levelExtractor.setSectionDirty(SectionPos.x(q), SectionPos.y(q), SectionPos.z(q));
        }
        return wrong.size() > n;
    }

    /** (Across only: a section high over the player's head is as near as the chunk it is in.) */
    private static double distanceSq(long section, Vec3 eye) {
        double dx = SectionPos.sectionToBlockCoord(SectionPos.x(section)) + 8 - eye.x, dz = SectionPos.sectionToBlockCoord(SectionPos.z(section)) + 8 - eye.z;
        return dx * dx + dz * dz;
    }

    /** Sections known to have something for snow to lie on, and how many of them have some drawn (for measurements). */
    static int[] counts() {
        synchronized (BUILT) {
            int drawn = 0;
            for (int d : BUILT.values()) if (d != 0) drawn++;
            return new int[]{BUILT.size(), drawn};
        }
    }
}
