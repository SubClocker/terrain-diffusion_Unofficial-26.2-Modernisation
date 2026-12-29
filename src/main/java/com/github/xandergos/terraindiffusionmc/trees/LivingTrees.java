package com.github.xandergos.terraindiffusionmc.trees;

import com.github.xandergos.terraindiffusionmc.TerrainDiffusionMc;
import com.github.xandergos.terraindiffusionmc.trees.core.TreeForm;
import com.github.xandergos.terraindiffusionmc.world.SeaLevelShift;
import com.github.xandergos.terraindiffusionmc.world.WorldFlora;
import com.github.xandergos.terraindiffusionmc.worldgen.flora.FloraCatalogue;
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
    /** Time (ns) one tick spends on growth; the piece of work in hand is brought to its end. */
    private static final long BUDGET = 1_200_000L;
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
        /** Trees that are due, and the one whose step of growth is under way. */
        final List<Waiting> waiting = new ArrayList<>();
        Waiting now;
        TreeLife.Step step;

        /** Takes the waiting tree nearest to a player out of the list; null: none. */
        Waiting nearest(ServerLevel level) {
            int best = -1;
            double least = Double.MAX_VALUE;
            for (int i = waiting.size() - 1; i >= 0; i--) {
                Waiting t = waiting.get(i);
                double d = Double.MAX_VALUE / 2;
                for (var p : level.players()) {
                    double dx = p.getX() - t.chunk.getPos().getBlockX(t.tree.x), dz = p.getZ() - t.chunk.getPos().getBlockZ(t.tree.z);
                    d = Math.min(d, dx * dx + dz * dz);
                }
                if (d < least) {
                    least = d;
                    best = i;
                }
            }
            if (best < 0) return null;
            Waiting found = waiting.get(best), last = waiting.remove(waiting.size() - 1);
            if (last != found) waiting.set(best, last);
            return found;
        }

        void add(LevelChunk c) {
            if (index.putIfAbsent(c, chunks.size()) != null) return;
            chunks.add(c);
            since.add(c.getLevel().getGameTime());
        }

        void remove(LevelChunk c) {
            Integer i = index.remove(c);
            if (i == null) return;
            waiting.removeIf(t -> {
                if (t.chunk != c) return false;
                t.tree.waits = false;
                return true;
            });
            LevelChunk last = chunks.remove(chunks.size() - 1);
            long at = since.removeLong(since.size() - 1);
            if (last != c) {
                chunks.set(i, last);
                since.set((int) i, at);
                index.put(last, i);
            }
        }
    }

    private record Waiting(LevelChunk chunk, TreeRecord.Trees trees, TreeRecord tree) {
    }

    private static final Map<ServerLevel, Watch> WATCH = new HashMap<>();
    /** Time spent on growth since the server started (ns), the longest in one tick, and steps made; for reports. */
    public static long spent, longest, steps;
    /** Trees put off because they reach into land that is not finished, and those of them looked after since. */
    public static long putOff, madeUp;
    /** The clock (ns) by which growth keeps its time; a test on a busy machine puts the processor time of the thread here. */
    static java.util.function.LongSupplier clock = System::nanoTime;

    private LivingTrees() {
    }

    public static void register() {
        ServerChunkEvents.CHUNK_LOAD.register((level, chunk, fresh) -> {
            if (level.dimension() != Level.OVERWORLD || !chunk.hasAttached(TREES)) return;
            TreeLife.opened(chunk.getAttached(TREES), level.getGameTime());
            watch(level).add(chunk);
        });
        ServerChunkEvents.CHUNK_UNLOAD.register((level, chunk) -> {
            Watch w = WATCH.get(level);
            if (w != null) w.remove(chunk);
        });
        ServerTickEvents.END_LEVEL_TICK.register(LivingTrees::tick);
        // the tables of shapes and species are read while the world opens: at the first tree's turn the whole world stood still for it
        ServerLifecycleEvents.SERVER_STARTING.register(s -> {
            Thread t = new Thread(() -> {
                TreeForm.all();
                FloraCatalogue.get();
            }, "tree-tables");
            t.setDaemon(true);
            t.start();
        });
        ServerLifecycleEvents.SERVER_STOPPED.register(s -> {
            WATCH.clear();
            TreeLife.forget();
        });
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
        long t0 = clock.getAsLong(), end = t0 + BUDGET, now = level.getGameTime();
        // the round: which trees are due
        while (w.due >= 1 && !w.chunks.isEmpty()) {
            w.due--;
            if (w.next >= w.chunks.size()) w.next = 0;
            LevelChunk c = w.chunks.get(w.next++);
            if (now - w.since.getLong(w.next - 1) < SETTLE || !level.shouldTickBlocksAt(c.getPos().pack())) continue;
            TreeRecord.Trees trees = c.getAttached(TREES);
            if (trees == null) continue;
            for (TreeRecord t : trees.list) {
                if (now < t.next || t.waits) continue;
                t.waits = true;
                w.waiting.add(new Waiting(c, trees, t));
            }
        }
        // their turns, those near a player first; a step of growth goes on from tick to tick
        while (clock.getAsLong() < end) {
            if (w.step == null) {
                w.now = w.nearest(level);
                if (w.now == null) break;
                boolean here = w.index.containsKey(w.now.chunk) && level.shouldTickBlocksAt(w.now.chunk.getPos().pack()) && w.now.trees.list.contains(w.now.tree);
                if (here && now >= w.now.tree.next) w.step = TreeLife.look(level, w.now.chunk, w.now.trees, w.now.tree, true);
            }
            if (w.step == null || w.step.run(end)) {
                w.now.tree.waits = false;
                w.step = null;
            }
        }
        long took = clock.getAsLong() - t0;
        spent += took;
        longest = Math.max(longest, took);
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
                TreeLife.look(level, c, trees);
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
        t.flags = flags | TreeRecord.OWN_YEARS;
        if (level instanceof ServerLevel s) t.seen = s.getGameTime();
        TreeRecord.Trees all = of(chunk, true);
        all.list.removeIf(o -> o.x == t.x && o.z == t.z && o.y == t.y);
        all.list.add(t);
        if (!(level instanceof ServerLevel) && (flags & TreeRecord.KEPT) == 0) all.home++;
        chunk.markUnsaved();
        if (level instanceof ServerLevel s && chunk instanceof LevelChunk c) watch(s).add(c);
        return t;
    }

    /** While land is made: the seedling at a place is gone, a tree has its place. */
    static void forget(net.minecraft.world.level.LevelAccessor level, BlockPos foot) {
        TreeRecord.Trees all = of(level.getChunk(foot), false);
        if (all != null && all.list.removeIf(t -> t.x == (foot.getX() & 15) && t.z == (foot.getZ() & 15) && t.y == foot.getY())) all.home--;
    }

    /** While land is made: whether a place belongs to the lowest four blocks of a living tree's trunk. */
    static boolean foot(net.minecraft.world.level.LevelAccessor level, BlockPos p) {
        TreeRecord.Trees all = of(level.getChunk(p), false);
        if (all != null) for (TreeRecord t : all.list) if (t.x == (p.getX() & 15) && t.z == (p.getZ() & 15) && p.getY() >= t.y && p.getY() <= t.y + 3) return true;
        return false;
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
