package com.github.xandergos.terraindiffusionmc.client.foliage;

import it.unimi.dsi.fastutil.longs.Long2ByteMap;
import it.unimi.dsi.fastutil.longs.Long2ByteOpenHashMap;
import it.unimi.dsi.fastutil.longs.LongArrayList;
import it.unimi.dsi.fastutil.objects.ObjectIterator;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.world.phys.Vec3;

/**
 * Thins the detail out with distance. Chunk sections keep their quads whatever the player's distance,
 * so the density is chosen when a section is built, in eighths, by its distance then; as the player
 * moves, sections whose eighths no longer fit are built again (a few each tick, the nearest first, on
 * the threads that build sections anyway). Near the end of the range one block in a few has a card
 * left, a pixel or two high: the last of them go without a visible ring.
 */
final class DetailSections {
    static final int FULL = 8;
    /** Sections built again each tick, at most, and how far the player moves before a look around (blocks). */
    private static final int PER_TICK = 24;
    private static final double STEP = 8;

    /** Where distances count from; null before the first tick in a world. */
    private static volatile Vec3 centre;
    private static volatile double reach = 128;
    /** The eighths each section with detail blocks was last built with; also a guard for itself. */
    private static final Long2ByteOpenHashMap BUILT = new Long2ByteOpenHashMap();
    private static volatile int epoch;
    private static boolean pending;

    /** What this thread last looked up: a section's blocks come one after the other. */
    private static final class Last {
        long section = Long.MIN_VALUE;
        int epoch = -1;
        Vec3 centre;
        int eighths;
    }

    private static final ThreadLocal<Last> LAST = ThreadLocal.withInitial(Last::new);

    private DetailSections() {
    }

    /** The share of the detail to draw in the section of this block, 0..1; notes that the section has blocks with detail. */
    static float share(BlockPos pos) {
        long section = SectionPos.asLong(pos);
        Last last = LAST.get();
        Vec3 c = centre;
        if (last.section != section || last.epoch != epoch || last.centre != c) {
            last.section = section;
            last.epoch = epoch;
            last.centre = c;
            last.eighths = eighths(section, c);
            synchronized (BUILT) {
                BUILT.put(section, (byte) last.eighths);
            }
        }
        return last.eighths / (float) FULL;
    }

    private static int eighths(long section, Vec3 c) {
        if (c == null) return FULL;
        return eighths(Math.sqrt(distanceSq(section, c)) / reach);
    }

    /** {@code t}: distance as a share of the range. All of it to a third of the range, an eighth at its end. */
    static int eighths(double t) {
        if (t >= 1) return 0;
        double s = Math.clamp((t - 0.33) / 0.67, 0, 1);
        return Math.max(1, (int) Math.round(FULL * (1 - s * s * (3 - 2 * s))));
    }

    private static double distanceSq(long section, Vec3 c) {
        double dx = SectionPos.sectionToBlockCoord(SectionPos.x(section)) + 8 - c.x;
        double dy = SectionPos.sectionToBlockCoord(SectionPos.y(section)) + 8 - c.y;
        double dz = SectionPos.sectionToBlockCoord(SectionPos.z(section)) + 8 - c.z;
        return dx * dx + dy * dy + dz * dz;
    }

    /** Main thread, each tick. */
    static void tick(Minecraft mc) {
        if (mc.level == null || mc.player == null) {
            if (centre != null) reset();
            return;
        }
        Vec3 now = mc.player.getEyePosition();
        if (centre == null || centre.distanceToSqr(now) >= STEP * STEP) {
            centre = now;
            pending = true;
        }
        if (!pending) return;
        pending = refresh(mc, centre);
    }

    /** Marks the nearest sections that no longer fit; whether there are more. */
    private static boolean refresh(Minecraft mc, Vec3 c) {
        double forget = (mc.options.getEffectiveRenderDistance() + 4) * 16.0;
        LongArrayList wrong = new LongArrayList();
        synchronized (BUILT) {
            ObjectIterator<Long2ByteMap.Entry> it = BUILT.long2ByteEntrySet().fastIterator();
            while (it.hasNext()) {
                Long2ByteMap.Entry e = it.next();
                double d = distanceSq(e.getLongKey(), c);
                if (d > forget * forget + 512 * 512) it.remove();
                else if (eighths(Math.sqrt(d) / reach) != e.getByteValue()) wrong.add(e.getLongKey());
            }
        }
        if (wrong.isEmpty()) return false;
        wrong.sort((a, b) -> Double.compare(distanceSq(a, c), distanceSq(b, c)));
        int n = Math.min(PER_TICK, wrong.size());
        for (int i = 0; i < n; i++) {
            long s = wrong.getLong(i);
            synchronized (BUILT) {
                BUILT.put(s, (byte) eighths(s, c));
            }
            mc.levelExtractor.setSectionDirty(SectionPos.x(s), SectionPos.y(s), SectionPos.z(s));
        }
        return wrong.size() > n;
    }

    /** The settings changed: everything is built again, with this range (blocks). */
    static void range(double blocks) {
        reach = Math.max(16, blocks);
        synchronized (BUILT) {
            BUILT.clear();
        }
        epoch++;
    }

    static void reset() {
        centre = null;
        pending = false;
        synchronized (BUILT) {
            BUILT.clear();
        }
        epoch++;
    }

    /** Sections with detail blocks, and how many of them have some drawn (for the debug log). */
    static int[] counts() {
        synchronized (BUILT) {
            int drawn = 0;
            for (byte b : BUILT.values()) if (b > 0) drawn++;
            return new int[]{BUILT.size(), drawn};
        }
    }
}
