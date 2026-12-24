package com.github.xandergos.terraindiffusionmc.client.foliage;

import com.github.xandergos.terraindiffusionmc.weather.snow.SnowCoverPayload;
import it.unimi.dsi.fastutil.longs.Long2IntMap;
import it.unimi.dsi.fastutil.longs.Long2IntOpenHashMap;
import it.unimi.dsi.fastutil.longs.LongArrayList;
import it.unimi.dsi.fastutil.objects.ObjectIterator;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;

/**
 * What the time of the year has drawn in each chunk section, from what the server tells of the land around
 * ({@link SnowCoverPayload}): how deep the snow is on roofs and paths ({@link SnowCaps}), and how many of the flowers in
 * window boxes and gardens are out. It is the same in all of a section. Sections that have something of the kind are
 * remembered with what they were built with, and built again, a few a tick, when that has changed.
 */
final class WinterSections {
    private static final int PER_TICK = 12;
    /** What the server told last, and what holds in the world the player is in: nothing outside the overworld. */
    private static SnowCoverPayload told;
    private static volatile SnowCoverPayload snow;
    /** A number for every change, so that threads that build sections look again. */
    private static volatile int epoch;
    /** Beside the kinds of {@link SnowCaps.Kind}: eighths of the flowers that are out. */
    static final int FLOWERS = 3, ALL_OUT = 8;
    /**
     * Mean temperature of the season (degC) at which the first flowers are out and at which all are: in the middle of
     * Europe from May to the beginning of October, where no month is colder all year.
     */
    private static final float FIRST_OUT = 8.5f, LAST_OUT = 11.5f;
    /** What each section was last built with, a byte for each kind ({@link #of}), all ones in those it has nothing of; also a guard for itself. */
    private static final Long2IntOpenHashMap BUILT = new Long2IntOpenHashMap();
    private static ClientLevel level;
    private static boolean pending;

    private static final class Last {
        long section = Long.MIN_VALUE;
        int epoch = -1, now, noted;
    }

    private static final ThreadLocal<Last> LAST = ThreadLocal.withInitial(Last::new);

    private WinterSections() {
    }

    /** Client thread: the server told of the snow; null when it no longer does. */
    static void told(SnowCoverPayload s) {
        told = s;
    }

    /** What there is of one kind in the section of this block: pixels of snow, or eighths of the flowers; notes that the section has some. */
    static int at(BlockPos pos, int kind) {
        long section = SectionPos.asLong(pos);
        Last last = LAST.get();
        if (last.section != section || last.epoch != epoch) {
            last.epoch = epoch;
            last.section = section;
            last.now = now(section, snow);
            last.noted = 0;
        }
        if ((last.noted & 1 << kind) == 0) {
            last.noted |= 1 << kind;
            int of = 0xff << 8 * kind;
            synchronized (BUILT) {
                BUILT.put(section, BUILT.getOrDefault(section, -1) & ~of | last.now & of);
            }
        }
        return of(last.now, kind);
    }

    /** The same for a block beside the one that is being built, in this section or the next: notes nothing. */
    static int beside(BlockPos pos, int kind) {
        long section = SectionPos.asLong(pos);
        Last last = LAST.get();
        return of(last.section == section && last.epoch == epoch ? last.now : now(section, snow), kind);
    }

    private static int of(int packed, int kind) {
        return packed >> 8 * kind & 0xff;
    }

    private static int now(long section, SnowCoverPayload s) {
        if (s == null) return ALL_OUT << 8 * FLOWERS;
        double x = SectionPos.sectionToBlockCoord(SectionPos.x(section)) + 8, y = SectionPos.sectionToBlockCoord(SectionPos.y(section)) + 8,
                z = SectionPos.sectionToBlockCoord(SectionPos.z(section)) + 8;
        float d = s.depth(x, y, z), warm = (s.season(x, y, z) - FIRST_OUT) / (LAST_OUT - FIRST_OUT);
        int out = Math.round(ALL_OUT * Math.clamp(warm, 0f, 1f)) << 8 * FLOWERS;
        for (SnowCaps.Kind k : SnowCaps.Kind.values()) out |= SnowCaps.pixels(k, d) << 8 * k.ordinal();
        return out;
    }

    /** What a section should be built with instead, where it is not what it was built with; else the same. */
    private static int fresh(long section, int built, SnowCoverPayload s) {
        int now = now(section, s);
        for (int k = 0; k <= FLOWERS; k++) if (of(built, k) == 0xff) now |= 0xff << 8 * k;
        return now;
    }

    /** Client thread, each tick. */
    static void tick(Minecraft mc) {
        if (mc.level != level) {
            level = mc.level;
            synchronized (BUILT) {
                BUILT.clear();
            }
        }
        SnowCoverPayload here = level != null && level.dimension() == Level.OVERWORLD ? told : null;
        if (here != snow) {
            snow = here;
            epoch++;
            pending = true;
        }
        if (level == null || mc.player == null) return;
        if (pending) pending = refresh(mc, mc.player.getEyePosition());
    }

    /** Has the nearest sections that are not up to date built again; whether there are more. */
    private static boolean refresh(Minecraft mc, Vec3 eye) {
        SnowCoverPayload s = snow;
        double forget = (mc.options.getEffectiveRenderDistance() + 4) * 16.0;
        LongArrayList wrong = new LongArrayList();
        synchronized (BUILT) {
            ObjectIterator<Long2IntMap.Entry> it = BUILT.long2IntEntrySet().fastIterator();
            while (it.hasNext()) {
                Long2IntMap.Entry e = it.next();
                if (distanceSq(e.getLongKey(), eye) > forget * forget) it.remove();
                else if (fresh(e.getLongKey(), e.getIntValue(), s) != e.getIntValue()) wrong.add(e.getLongKey());
            }
        }
        if (wrong.isEmpty()) return false;
        wrong.sort((a, b) -> Double.compare(distanceSq(a, eye), distanceSq(b, eye)));
        int n = Math.min(PER_TICK, wrong.size());
        for (int i = 0; i < n; i++) {
            long q = wrong.getLong(i);
            synchronized (BUILT) {
                BUILT.put(q, fresh(q, BUILT.get(q), s));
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

    /** For measurements: sections with something for snow to lie on, those with some drawn, sections with flowers, and those with all of them out. */
    static int[] counts() {
        int[] n = new int[4];
        synchronized (BUILT) {
            for (int b : BUILT.values()) {
                if ((b | 0xff << 8 * FLOWERS) != -1) n[0]++;
                for (int k = 0; k < FLOWERS; k++) {
                    if (of(b, k) == 0 || of(b, k) == 0xff) continue;
                    n[1]++;
                    break;
                }
                if (of(b, FLOWERS) != 0xff) n[2]++;
                if (of(b, FLOWERS) == ALL_OUT) n[3]++;
            }
        }
        return n;
    }
}
