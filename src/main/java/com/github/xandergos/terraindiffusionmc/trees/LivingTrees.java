package com.github.xandergos.terraindiffusionmc.trees;

import com.github.xandergos.terraindiffusionmc.TerrainDiffusionMc;
import com.github.xandergos.terraindiffusionmc.trees.core.TreeForm;
import com.github.xandergos.terraindiffusionmc.world.SeaLevelShift;
import com.github.xandergos.terraindiffusionmc.world.WorldFlora;
import it.unimi.dsi.fastutil.longs.LongArrayList;
import net.fabricmc.fabric.api.attachment.v1.AttachmentRegistry;
import net.fabricmc.fabric.api.attachment.v1.AttachmentTarget;
import net.fabricmc.fabric.api.attachment.v1.AttachmentType;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerChunkEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.LevelChunk;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * The register of living trees: which species stands where (kept with the chunk), and the slow round that lets them
 * grow. Every chunk that ticks is looked at about twice a minute; a look costs nothing but a comparison of times
 * unless a tree there is due for a step of growth, and steps are few and far between ({@link TreeLife}).
 */
public final class LivingTrees {
    public static final AttachmentType<TreeRecord.Trees> TREES = AttachmentRegistry.create(
            Identifier.fromNamespaceAndPath(TerrainDiffusionMc.MOD_ID, "living_trees"), b -> b.persistent(TreeRecord.Trees.CODEC));

    /** Ticks between two looks at a chunk. */
    private static final int ROUND = 600;
    /** Most time (ns) one tick spends on growth. */
    private static final long BUDGET = 1_500_000L;
    /**
     * Ticks a chunk is left alone after it was loaded. Clients are sent it in that time and draw it for the first time, and a renderer
     * may miss blocks that change while it does (Sodium drops the notice for a section whose first picture is still being made):
     * a trunk that grew just then would stay unseen until the next change near it.
     */
    private static final int SETTLE = 200;

    private static final class Watch {
        final List<LevelChunk> chunks = new ArrayList<>();
        final Map<LevelChunk, Integer> index = new HashMap<>();
        /** Game time at which each of the chunks was loaded. */
        final LongArrayList since = new LongArrayList();
        int next;
        double due;

        void add(LevelChunk c) {
            if (index.putIfAbsent(c, chunks.size()) != null) return;
            chunks.add(c);
            since.add(c.getLevel().getGameTime());
        }

        void remove(LevelChunk c) {
            Integer i = index.remove(c);
            if (i == null) return;
            LevelChunk last = chunks.remove(chunks.size() - 1);
            long at = since.removeLong(since.size() - 1);
            if (last != c) {
                chunks.set(i, last);
                since.set((int) i, at);
                index.put(last, i);
            }
        }
    }

    private static final Map<ServerLevel, Watch> WATCH = new HashMap<>();
    /** Time spent on growth since the server started (ns), and steps made; for reports. */
    public static long spent, steps;

    private LivingTrees() {
    }

    public static void register() {
        ServerChunkEvents.CHUNK_LOAD.register((level, chunk, fresh) -> {
            if (level.dimension() == Level.OVERWORLD && chunk.hasAttached(TREES)) watch(level).add(chunk);
        });
        ServerChunkEvents.CHUNK_UNLOAD.register((level, chunk) -> {
            Watch w = WATCH.get(level);
            if (w != null) w.remove(chunk);
        });
        ServerTickEvents.END_LEVEL_TICK.register(LivingTrees::tick);
        ServerLifecycleEvents.SERVER_STOPPED.register(s -> WATCH.clear());
    }

    private static Watch watch(ServerLevel level) {
        return WATCH.computeIfAbsent(level, l -> new Watch());
    }

    /** Whether trees in this level are living trees (saplings grow into them): the overworld of a world made with them. */
    public static boolean here(ServerLevel level) {
        return level.dimension() == Level.OVERWORLD && WorldFlora.livingTrees()
                && (SeaLevelShift.isOurs(level.getChunkSource().getGenerator()) || Boolean.getBoolean("td.trees.anywhere"));
    }

    private static void tick(ServerLevel level) {
        if (level.dimension() != Level.OVERWORLD) return;
        Watch w = WATCH.get(level);
        if (w == null || w.chunks.isEmpty() || TreeSettings.growthSpeed() <= 0 || !level.tickRateManager().runsNormally()) return;
        w.due = Math.min(w.chunks.size(), w.due + w.chunks.size() / (double) ROUND);
        long t0 = System.nanoTime(), end = t0 + BUDGET;
        while (w.due >= 1 && !w.chunks.isEmpty()) {
            w.due--;
            if (w.next >= w.chunks.size()) w.next = 0;
            LevelChunk c = w.chunks.get(w.next++);
            if (level.getGameTime() - w.since.getLong(w.next - 1) < SETTLE || !level.shouldTickBlocksAt(c.getPos().pack())) continue;
            TreeRecord.Trees trees = c.getAttached(TREES);
            if (trees == null || trees.list.isEmpty()) continue;
            if (!TreeLife.look(level, c, trees, end)) w.next--;   // out of time: the same chunk goes on next tick
            if (System.nanoTime() > end) break;
        }
        spent += System.nanoTime() - t0;
    }

    /** Lets days pass for every tree in ticking chunks at once, in steps of one day (tests and tools). Returns the steps of growth made. */
    public static long pass(ServerLevel level, int days) {
        Watch w = WATCH.get(level);
        if (w == null) return 0;
        long before = steps;
        for (int d = 0; d < days; d++) {
            for (LevelChunk c : new ArrayList<>(w.chunks)) {
                TreeRecord.Trees trees = c.getAttached(TREES);
                if (trees == null || !level.shouldTickBlocksAt(c.getPos().pack())) continue;
                for (TreeRecord t : trees.list) {
                    t.seen = (t.seen == 0 ? level.getGameTime() : t.seen) - 24000;
                    t.next = Math.min(t.next, 0);
                }
                TreeLife.look(level, c, trees, Long.MAX_VALUE);
            }
        }
        return steps - before;
    }

    // ------------------------------------------------------------------ records

    /** The register of a chunk; null if it has none and {@code create} is false. */
    public static TreeRecord.Trees of(ChunkAccess chunk, boolean create) {
        AttachmentTarget t = (AttachmentTarget) chunk;
        TreeRecord.Trees r = t.getAttached(TREES);
        if (r == null && create) {
            r = new TreeRecord.Trees();
            t.setAttached(TREES, r);
        }
        return r;
    }

    /** Notes a new tree. */
    public static TreeRecord add(net.minecraft.world.level.LevelAccessor level, BlockPos foot, String species, TreeForm form, long seed,
                                 float years, float full, float height, int flags) {
        ChunkAccess chunk = level.getChunk(foot);
        TreeRecord t = new TreeRecord();
        t.x = foot.getX() & 15;
        t.y = foot.getY();
        t.z = foot.getZ() & 15;
        t.species = species;
        t.form = form.id;
        t.seed = seed;
        t.years = years;
        t.full = full;
        t.height = height;
        t.flags = flags;
        if (level instanceof ServerLevel s) t.seen = s.getGameTime();
        TreeRecord.Trees all = of(chunk, true);
        all.list.removeIf(o -> o.x == t.x && o.z == t.z && o.y == t.y);
        all.list.add(t);
        if (!(level instanceof ServerLevel)) all.home++;
        chunk.markUnsaved();
        if (level instanceof ServerLevel s && chunk instanceof LevelChunk c) watch(s).add(c);
        return t;
    }

    /** The record of the tree whose foot is at (or, for one of several stems, close to) pos; null: none. */
    public static TreeRecord at(ServerLevel level, BlockPos foot) {
        LevelChunk c = level.getChunkSource().getChunkNow(foot.getX() >> 4, foot.getZ() >> 4);
        TreeRecord.Trees t = c == null ? null : c.getAttached(TREES);
        return t == null ? null : t.near(foot.getX(), foot.getY(), foot.getZ(), 2);
    }

    public static void remove(ServerLevel level, BlockPos foot, TreeRecord t) {
        LevelChunk c = level.getChunkSource().getChunkNow(foot.getX() >> 4, foot.getZ() >> 4);
        TreeRecord.Trees all = c == null ? null : c.getAttached(TREES);
        if (all != null && all.list.remove(t)) c.markUnsaved();
    }

    /** The tree the wood at pos belongs to; null if it is not known. */
    public static TreeRecord of(ServerLevel level, BlockPos wood) {
        return at(level, TreeCells.foot(level, wood));
    }
}
