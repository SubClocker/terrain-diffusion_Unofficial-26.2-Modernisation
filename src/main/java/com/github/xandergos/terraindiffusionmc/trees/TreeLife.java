package com.github.xandergos.terraindiffusionmc.trees;

import com.github.xandergos.terraindiffusionmc.trees.block.CrownBlock;
import com.github.xandergos.terraindiffusionmc.trees.block.LivingBlocks;
import com.github.xandergos.terraindiffusionmc.trees.block.LivingWood;
import com.github.xandergos.terraindiffusionmc.trees.block.LivingWoodBlock;
import com.github.xandergos.terraindiffusionmc.trees.block.SeedlingBlock;
import com.github.xandergos.terraindiffusionmc.trees.core.CrownKind;
import com.github.xandergos.terraindiffusionmc.trees.core.Neighbours;
import com.github.xandergos.terraindiffusionmc.trees.core.StandingTree;
import com.github.xandergos.terraindiffusionmc.trees.core.TreeForm;
import com.github.xandergos.terraindiffusionmc.trees.core.TreeGrowth;
import com.github.xandergos.terraindiffusionmc.trees.core.Wood;
import com.github.xandergos.terraindiffusionmc.village.ClearAir;
import com.github.xandergos.terraindiffusionmc.weather.WeatherService;
import com.github.xandergos.terraindiffusionmc.weather.snow.SnowBlocks;
import com.github.xandergos.terraindiffusionmc.world.Loaded;
import com.github.xandergos.terraindiffusionmc.worldgen.flora.FloraCatalogue;
import com.github.xandergos.terraindiffusionmc.worldgen.flora.FloraFeature;
import it.unimi.dsi.fastutil.HashCommon;
import it.unimi.dsi.fastutil.ints.IntArrayList;
import it.unimi.dsi.fastutil.longs.Long2ObjectLinkedOpenHashMap;
import it.unimi.dsi.fastutil.longs.LongArrayList;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.BlockTags;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LeavesBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.material.Fluids;

/**
 * How living trees grow in a world.
 *
 * <p>A game day is about a year of a tree's life at growth speed 1. The height follows the growth curve foresters use
 * (Chapman and Richards), so a tree shoots up in youth and levels off at the height its place allows; the years run
 * faster or slower with the season's warmth, the light at the top of the tree and how well climate and soil suit the
 * species. Whenever the height is a block ahead of the wood, the tree is read back from the world and grown by one
 * step with the same model that made the forests ({@link TreeGrowth}): towards the light, round walls, never into
 * anything a player built. Between steps a tree costs one comparison every half minute.
 */
public final class TreeLife {
    /** Ticks of a day. */
    private static final int DAY = 24000;
    /** Longest time away from a tree that is made up for (days). */
    private static final float GAP = 60;
    private static final int FLAGS = Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE | Block.UPDATE_SUPPRESS_DROPS;
    /** For changes nobody can see (a leaf's distance to the wood). */
    private static final int HIDDEN = Block.UPDATE_KNOWN_SHAPE | Block.UPDATE_INVISIBLE | Block.UPDATE_SUPPRESS_DROPS;

    private TreeLife() {
    }

    // ------------------------------------------------------------------ the curve of growth

    /** Height after so many years of a tree that reaches {@code full} (Chapman-Richards). */
    public static float heightAt(TreeForm f, float years, float full) {
        return full * (float) Math.pow(1 - Math.exp(-3.2 * Math.max(0f, years) / f.years), 1.2);
    }

    /** Years it takes to a height. */
    public static float yearsAt(TreeForm f, float height, float full) {
        double q = Math.min(0.985, Math.pow(Math.max(0f, height) / Math.max(0.1f, full), 1 / 1.2));
        return (float) (-Math.log(1 - q) * f.years / 3.2);
    }

    /**
     * Gives a tree of an earlier version the years of its height, once. One that came up in the shade had as large a share of a
     * tall tree's years as of its height; but an old tree hardly grows, so at a third of its years it would be tall, and it shot
     * up two blocks at every look. Seedlings and what somebody planted have counted their years since they were set.
     */
    static void own(TreeRecord t, TreeForm form, boolean seedling) {
        if (t.is(TreeRecord.OWN_YEARS)) return;
        t.flags |= TreeRecord.OWN_YEARS;
        if (seedling || t.is(TreeRecord.PLANTED) || t.is(TreeRecord.DEAD)) return;
        // (a tree that is well owes a block at the most)
        if (heightAt(form, t.years, t.full) > t.height + 1f) t.years = yearsAt(form, t.height, t.full);
    }

    // ------------------------------------------------------------------ the round

    /**
     * The trees of a chunk that has been loaded. Whose next look lies ahead keeps its time. Those whose time came while nobody
     * was there are looked at one by one in the course of a day (their growth is made up for then): else a whole wood would stir
     * before the eyes of whoever opens the world. Each has its own moment of every day, whenever and in what order chunks come.
     */
    static void opened(TreeRecord.Trees trees, long now) {
        long day = (long) (DAY / Math.max(1, Math.min(20, TreeSettings.growthSpeed())));
        for (TreeRecord t : trees.list) {
            if (t.seen == 0 || t.next > now) continue;
            long n = Math.floorDiv(now, day), at = moment(t, n, day);
            t.next = at > now ? at : moment(t, n + 1, day);
        }
    }

    private static long moment(TreeRecord t, long n, long day) {
        return n * day + Math.floorMod(HashCommon.mix(t.seed + n * 0x9E3779B97F4A7C15L), day);
    }

    /** Looks after all trees of a chunk that are due, each to the end at once (tests and tools). */
    static void look(ServerLevel level, LevelChunk chunk, TreeRecord.Trees trees) {
        long now = level.getGameTime();
        for (int i = trees.list.size() - 1; i >= 0; i--) {
            TreeRecord t = trees.list.get(i);
            if (now >= t.next) look(level, chunk, trees, t, false);
        }
    }

    /**
     * Looks after one tree. When it is time for a step of growth and {@code spread} is set, the step is only made ready: the
     * caller goes on with it ({@link Step#run}) as it has time. Null: nothing is left to do.
     */
    static Step look(ServerLevel level, LevelChunk chunk, TreeRecord.Trees trees, TreeRecord t, boolean spread) {
        BlockPos foot = new BlockPos(chunk.getPos().getBlockX(t.x), t.y, chunk.getPos().getBlockZ(t.z));
        ready = null;
        if (!visit(level, foot, t, trees, level.getGameTime(), spread)) {
            trees.list.remove(t);
            chunk.markUnsaved();
        }
        Step s = ready;
        ready = null;
        return s;
    }

    /** A step of growth {@link #visit} has made ready for its caller. */
    private static Step ready;

    private static int later(RandomSource r, float days) {
        return Math.max(200, (int) (days * DAY * (0.8f + 0.4f * r.nextFloat())));
    }

    /** One look at a tree; false when it is no more. */
    private static boolean visit(ServerLevel level, BlockPos foot, TreeRecord t, TreeRecord.Trees trees, long now, boolean spread) {
        BlockState at = level.getBlockState(foot);
        boolean seedling = at.getBlock() instanceof SeedlingBlock;
        RandomSource random = level.getRandom();
        if (!seedling && SnowBlocks.buried(level, foot) instanceof BlockState b && (b.getBlock() instanceof SeedlingBlock || b.getBlock() instanceof CrownBlock)) {
            t.next = now + later(random, 2);   // under the snow: it waits for the thaw
            return true;
        }
        if (!seedling && !TreeCells.isWood(at)) return false;
        TreeForm form = TreeForm.get(t.form);
        if (form == null) {
            t.next = now + 20L * DAY;
            return true;
        }
        own(t, form, seedling);
        if (t.seen == 0) {
            // made with the land: it starts to live now
            t.seen = now;
            t.next = now + random.nextInt(DAY);
            return true;
        }
        // where its boughs reach into land that is not finished the server would stand still until it is: the tree waits, and
        // makes up for the time it has lost ({@code seen} stays) once the land is there
        if (spread && !Loaded.around(level, foot, reach(t))) {
            if (!t.late) LivingTrees.putOff++;
            t.late = true;
            t.next = now + 200;
            return true;
        }
        if (t.late) LivingTrees.madeUp++;
        t.late = false;
        float days = Math.min(GAP, (now - t.seen) / (float) DAY);
        t.seen = now;
        if (t.is(TreeRecord.DEAD)) {
            t.years += days;
            t.next = now + later(random, 2);
            // in a village or a garden nothing comes down by itself: a dead tree stands until somebody fells it
            if (t.years > t.full && !t.is(TreeRecord.KEPT)) {
                TreeFelling.collapse(level, foot);
                return false;
            }
            return true;
        }
        float speed = (float) TreeSettings.growthSpeed();
        float rate = speed * rate(level, foot, t, form);
        boolean grown = !seedling && t.height >= t.full * 0.97f && !t.is(TreeRecord.PRUNED);
        if (grown) {
            // old age runs ten times slower than youth, so that forests keep their face for years of play
            t.years += 0.1f * days * speed;
            t.next = now + later(random, 5);
            return mature(level, foot, t, form, trees, days * speed);
        }
        t.years += days * rate;
        if (seedling && t.fit < 0.05f && random.nextFloat() < days * 0.35f) {
            // the wrong place altogether: it withers
            level.setBlock(foot, at.getFluidState().is(Fluids.WATER) ? Blocks.WATER.defaultBlockState()
                    : level.getBlockState(foot.below()).is(BlockTags.SUPPORTS_VEGETATION) ? Blocks.DEAD_BUSH.defaultBlockState()
                    : Blocks.AIR.defaultBlockState(), Block.UPDATE_ALL);
            return false;
        }
        float h = Math.min(t.full, heightAt(form, t.years, t.full));
        float need = seedling ? 2f - t.height : t.height < 4 ? 0.7f : 1f;
        float at1 = Math.min(t.full, t.height + need);
        boolean mend = t.is(TreeRecord.PRUNED);
        if (h >= at1 - 0.01f || mend) {
            if (seedling && t.is(TreeRecord.CLASSIC)) return classic(level, foot, t, at, random, now);
            float to = mend ? Math.max(t.height, Math.min(h, t.height + 1f)) : Math.min(h, t.height + 2f);
            Step step = new Step(level, foot, t, trees, form, Math.max(to, Math.min(t.full, 2f)), spread, made -> grown(level, t, form, made, need, rate, mend));
            if (spread) ready = step;
            else step.run(Long.MAX_VALUE);
            return true;
        }
        rest(level, t, form, need, rate);
        return true;
    }

    /** Blocks round its foot within which a tree is read and written: a bough is no longer than the tree is high, leaves hang up to seven steps off it. */
    private static int reach(TreeRecord t) {
        return Math.min(TreeGrowth.RX, (int) Math.ceil(t.height) + 4) + LeavesBlock.DECAY_DISTANCE;
    }

    /** After a step of growth that made so many new cells of wood; -1: there was no way on. */
    private static void grown(ServerLevel level, TreeRecord t, TreeForm form, int made, float need, float rate, boolean mend) {
        LivingTrees.steps++;
        long now = level.getGameTime();
        RandomSource random = level.getRandom();
        if (made < 0) {
            // nothing can grow here now (a roof, a wall): tried again after some days
            t.years = Math.min(t.years, yearsAt(form, t.height + need, t.full));
            t.next = now + later(random, 4);
        } else if (mend) {
            if (made < 3) t.flags &= ~TreeRecord.PRUNED;
            t.next = now + later(random, Math.max(0.05f, 1.5f / Math.max(0.05f, rate)));
        } else {
            rest(level, t, form, need, rate);
        }
    }

    /** Sets when a tree is looked at again. */
    private static void rest(ServerLevel level, TreeRecord t, TreeForm form, float need, float rate) {
        float left = rate <= 0.0001f ? 5f : (yearsAt(form, Math.min(t.full * 0.98f, t.height + need), t.full) - t.years) / rate;
        // (who has been left alone for long makes up for it step by step, not in one go)
        float least = left <= 0 ? 0.05f / Math.max(1f, (float) TreeSettings.growthSpeed()) : 0.01f;
        t.next = level.getGameTime() + later(level.getRandom(), Math.max(least, Math.min(3f, left * 0.6f)));
    }

    private static float smooth(float a, float b, float x) {
        float t = Math.max(0f, Math.min(1f, (x - a) / (b - a)));
        return t * t * (3 - 2 * t);
    }

    /** Years of growth a day brings here now, at growth speed 1. */
    static float rate(ServerLevel level, BlockPos foot, TreeRecord t, TreeForm form) {
        // warmth of the season: trees rest under 5 degrees and in great heat; the year as a whole gives about one
        float temp = WeatherService.groundTemperatureAt(foot, 0f);
        float season = Float.isNaN(temp) ? 1f : 0.12f + 1.28f * smooth(4f, 13f, temp) * (1f - 0.7f * smooth(31f, 40f, temp));
        FloraCatalogue.Species s = FloraCatalogue.get().byId(t.species);
        BlockPos top = foot.above(Math.max(1, Math.round(t.height)));
        float l = Math.max(level.getBrightness(LightLayer.SKY, top), level.getBrightness(LightLayer.BLOCK, top) + 2) / 15f;
        float light = Math.min(1f, l < 0.3f ? 0f : s == null ? l : s.light(Math.min(1f, (l - 0.2f) / 0.75f)));
        // under the crowns of taller neighbours
        float shade = overtopped(level, foot, t, s == null ? 0.4f : s.tau);
        return (0.15f + 0.85f * t.fit) * season * light * shade;
    }

    /**
     * 1 in the open; under higher crowns a tree puts on little height, whatever its kind: a young beech, fir or spruce waits
     * there for decades with some 5 cm a year (up to a fifth of its growth in the open), one that needs light hardly lives.
     * What somebody planted gets on better, as if it were looked after.
     */
    private static float overtopped(ServerLevel level, BlockPos foot, TreeRecord t, float tau) {
        float[] most = {0f};
        near(level, foot, t, (o, f, dx, dy, dz) -> {
            if (o.height + dy < t.height * 1.15f + 1f) return;
            float r = Math.max(1f, f.crown(o.height, 0.5f * (f.radiusOpen + f.radiusForest)));
            float d = (float) Math.sqrt(dx * dx + dz * dz) / r;
            most[0] = Math.max(most[0], 1f - smooth(0.6f, 1.1f, d));
        });
        return 1f - most[0] * (t.is(TreeRecord.PLANTED) ? 0.92f - 0.6f * tau : 0.95f - 0.15f * tau);
    }

    private interface Other {
        void at(TreeRecord o, TreeForm f, int dx, int dy, int dz);
    }

    /** Every other living tree within {@link Neighbours#REACH} blocks. */
    private static void near(ServerLevel level, BlockPos foot, TreeRecord t, Other out) {
        near(level, foot, t, Neighbours.REACH, out);
    }

    /** How closed the forest round a tree is, 0..1: the crowns of the trees within {@link #WOOD} blocks that are not much lower. */
    private static float stand(ServerLevel level, BlockPos foot, TreeRecord t, float h) {
        float[] area = {0f};
        near(level, foot, t, WOOD, (o, f, dx, dy, dz) -> {
            float d2 = dx * dx + dz * dz, r = f.crown(o.height, 0.5f * (f.radiusOpen + f.radiusForest));
            if (d2 <= WOOD * WOOD && o.height >= 0.5f * h) area[0] += r * r;
        });
        return smooth(0.2f, 0.65f, area[0] / (WOOD * WOOD));
    }

    private static final int WOOD = 13;

    private static void near(ServerLevel level, BlockPos foot, TreeRecord t, int r, Other out) {
        for (int cz = foot.getZ() - r >> 4; cz <= foot.getZ() + r >> 4; cz++) {
            for (int cx = foot.getX() - r >> 4; cx <= foot.getX() + r >> 4; cx++) {
                LevelChunk c = level.getChunkSource().getChunkNow(cx, cz);
                TreeRecord.Trees all = c == null ? null : c.getAttached(LivingTrees.TREES);
                if (all == null) continue;
                for (TreeRecord o : all.list) {
                    if (o == t || o.is(TreeRecord.DEAD) || o.height < 1f) continue;
                    int dx = (cx << 4) + o.x - foot.getX(), dz = (cz << 4) + o.z - foot.getZ();
                    if (Math.abs(dx) > r || Math.abs(dz) > r || (dx | dz) == 0) continue;
                    TreeForm f = TreeForm.get(o.form);
                    if (f != null) out.at(o, f, dx, o.y - foot.getY(), dz);
                }
            }
        }
    }

    // ------------------------------------------------------------------ a step of growth

    /** The surroundings of a standing tree, read from the level as needed and kept for the step. */
    private static final class Surroundings implements TreeGrowth.Site, StandingTree.Cells {
        private static final int R = TreeGrowth.RX, W = 2 * R + 1, Y0 = TreeGrowth.Y0, HT = TreeGrowth.Y1 - Y0 + 1;
        final TreeGrowth growth = new TreeGrowth();
        final StandingTree tree = new StandingTree();
        final Neighbours others = new Neighbours();
        final float[] room = new float[TreeGrowth.SECTORS];
        private final int[] seen = new int[W * W * HT];
        private final boolean[] free = new boolean[W * W * HT], dark = new boolean[W * W * HT];
        private final int[] groundSeen = new int[W * W], ground = new int[W * W];
        private int stamp;
        private final BlockPos.MutableBlockPos p = new BlockPos.MutableBlockPos();
        ServerLevel level;
        LivingWood wood;
        int fx, fy, fz;
        /** A tree that people keep: its boughs stay off walls and roofs and leave the way under them free. */
        boolean kept;
        private final WayRoom ways = new WayRoom();

        void begin(ServerLevel l, BlockPos foot, LivingWood w, boolean kept) {
            level = l;
            wood = w;
            this.kept = kept;
            fx = foot.getX();
            fy = foot.getY();
            fz = foot.getZ();
            ways.begin(l, fx, fz);
            stamp++;
        }

        private final Wood.Cells raw = this::plain;

        BlockState state(int x, int y, int z) {
            return level.getBlockState(p.set(fx + x, fy + y, fz + z));
        }

        @Override
        public int wood(int x, int y, int z) {
            return Wood.joined(raw, x, y, z, plain(x, y, z));
        }

        private int plain(int x, int y, int z) {
            BlockState s = state(x, y, z);
            if (s.getBlock() instanceof CrownBlock) return LivingWoodBlock.packed(s);
            return s.getBlock() instanceof LivingWoodBlock b && (b.wood == wood || b.wood == wood.stripped() || b.wood == LivingWood.bare()) ? LivingWoodBlock.packed(s) : 0;
        }

        private int look(int x, int y, int z) {
            int c = ((y - Y0) * W + z + R) * W + x + R;
            if (seen[c] != stamp) {
                seen[c] = stamp;
                BlockState s = state(x, y, z);
                free[c] = tree.at(x, y, z) != 0 || yields(s) && !level.isOutsideBuildHeight(p) && ((x | z) == 0 || !ways.low(fx + x, fy + y, fz + z) && !(kept && pruned(x, y, z)));
                dark[c] = free[c] && level.getBrightness(LightLayer.SKY, p) < 5 && level.getBrightness(LightLayer.BLOCK, p) < 9;
            }
            return c;
        }

        /** Whether people would cut a bough there: under three blocks over the ground, beside something built or close over it. */
        private boolean pruned(int x, int y, int z) {
            if (y < ground(x, z) + 3) return true;
            for (int d = 0; d < 4; d++) if (built(state(x + (d == 0 ? 1 : d == 1 ? -1 : 0), y, z + (d == 2 ? 1 : d == 3 ? -1 : 0)))) return true;
            boolean near = built(state(x, y - 1, z)) || built(state(x, y - 2, z));
            state(x, y, z);
            return near;
        }

        private static boolean built(BlockState s) {
            return s.blocksMotion() && !(s.getBlock() instanceof LivingWoodBlock) && !(s.getBlock() instanceof LeavesBlock && !s.getValue(LeavesBlock.PERSISTENT))
                    && !s.is(BlockTags.SUBSTRATE_OVERWORLD);
        }

        @Override
        public boolean soil(int x, int z) {
            return !kept || state(x, ground(x, z) - 1, z).is(BlockTags.SUBSTRATE_OVERWORLD);
        }

        @Override
        public boolean free(int x, int y, int z) {
            if (x < -R || x > R || z < -R || z > R || y < Y0 || y > TreeGrowth.Y1) return false;
            return free[look(x, y, z)];
        }

        @Override
        public float light(int x, int y, int z) {
            if (x < -R || x > R || z < -R || z > R || y < Y0 || y > TreeGrowth.Y1) return 0f;
            return dark[look(x, y, z)] ? 0.1f : others.light(x, y, z);
        }

        @Override
        public int ground(int x, int z) {
            if (x < -R || x > R || z < -R || z > R) return 99;
            int c = (z + R) * W + x + R;
            if (groundSeen[c] != stamp) {
                groundSeen[c] = stamp;
                int y = 3;
                while (y < 9 && !passable(state(x, y, z))) y++;
                while (y > -7 && passable(state(x, y - 1, z))) y--;
                ground[c] = y;
            }
            return ground[c];
        }

        private static boolean passable(BlockState s) {
            return s.isAir() || s.getBlock() instanceof LivingWoodBlock || s.getBlock() instanceof LeavesBlock || !s.blocksMotion();
        }
    }

    /** One for steps made at once, one for the step that goes on from tick to tick. */
    private static Surroundings around, spreading;

    /** The server has stopped: nothing of its world is kept. */
    static void forget() {
        around = spreading = null;
    }

    /** What a growing tree may take the place of; a leaf somebody placed stays. */
    static boolean yields(BlockState s) {
        if (s.isAir()) return true;
        if (s.getBlock() instanceof LeavesBlock) return !s.getValue(LeavesBlock.PERSISTENT);
        if (s.getBlock() instanceof LivingWoodBlock) return false;
        return s.is(BlockTags.REPLACEABLE_BY_TREES) || s.getBlock() instanceof SeedlingBlock
                || s.canBeReplaced() && (s.getFluidState().isEmpty() || s.is(Blocks.WATER));
    }

    /**
     * A step of growth of one tree: reads it back from the world, grows it to the height {@code h} and writes what has changed.
     * It can be made at once or bit by bit over several ticks, with the same result. Server thread only; one spread step at a time.
     */
    static final class Step {
        private static final int READ = 0, HANGING = 1, WOOD = 2, LEAVES = 3, PLAN = 4, WRITE = 5, RECOUNT = 6, TIDY = 7, SETTLE = 8, DONE = 9;

        private final ServerLevel level;
        private final LevelChunk chunk;
        private final BlockPos foot;
        private final TreeRecord t;
        private final TreeRecord.Trees trees;
        private final TreeForm form;
        private final float h, from;
        private final int flags;
        private final boolean spread;
        private final java.util.function.IntConsumer then;
        private final Surroundings a;
        private final LivingWood wood;
        private int phase, next, made, top;
        private long tick;
        /** The leaves that hang on this tree now; later those of them that go. */
        private final Long2ObjectLinkedOpenHashMap<BlockState> old = new Long2ObjectLinkedOpenHashMap<>();
        /** What is written, in this order: place, what was there when the step was planned, what comes there, and how. */
        private final LongArrayList at = new LongArrayList();
        private final java.util.ArrayList<BlockState> was = new java.util.ArrayList<>(), will = new java.util.ArrayList<>();
        private final IntArrayList how = new IntArrayList();
        private final LongArrayList changed = new LongArrayList(), gone = new LongArrayList(), left = new LongArrayList();
        private final BlockPos.MutableBlockPos p = new BlockPos.MutableBlockPos();

        Step(ServerLevel level, BlockPos foot, TreeRecord t, TreeRecord.Trees trees, TreeForm form, float h, boolean spread, java.util.function.IntConsumer then) {
            this.level = level;
            this.chunk = level.getChunkAt(foot);
            this.foot = foot;
            this.t = t;
            this.trees = trees;
            this.form = form;
            this.h = h;
            this.spread = spread;
            this.then = then;
            from = t.height;
            flags = t.flags;
            wood = LivingWood.get(form.wood);
            if (spread) {
                if (spreading == null) spreading = new Surroundings();
                a = spreading;
            } else {
                if (around == null) around = new Surroundings();
                a = around;
            }
            tick = level.getGameTime();
        }

        /**
         * Goes on until the time {@code end} ({@link LivingTrees#clock}). True when the step is finished, or given up because the
         * tree is no longer as it was: then the record is unchanged and the tree is soon looked at again.
         */
        boolean run(long end) {
            if (tick != level.getGameTime()) {
                tick = level.getGameTime();
                if (!same()) return giveUp();
            }
            boolean[] done = {false};
            TreeFelling.quietly(() -> done[0] = work(end));
            return done[0];
        }

        private boolean work(long end) {
            while (phase != DONE) {
                switch (phase) {
                    case READ -> read();
                    case HANGING -> hanging();
                    case WOOD -> {
                        a.growth.lengthen(h, 4, t.full);
                        phase++;
                    }
                    case LEAVES -> {
                        a.growth.finish();
                        phase++;
                    }
                    case PLAN -> {
                        if (a.growth.woodCount + a.growth.crownCount == 0) {
                            phase = DONE;
                            then.accept(-1);
                            return true;
                        }
                        plan();
                    }
                    case WRITE -> {
                        if (!write(end)) return giveUp();
                    }
                    case RECOUNT -> {
                        if (next < gone.size()) TreeCells.recount(level, gone.getLong(next++));
                        else ahead();
                    }
                    case TIDY -> {
                        if (next < left.size()) TreeFelling.tidy(level, left.getLong(next++));
                        else ahead();
                    }
                    case SETTLE -> {
                        if (next < changed.size()) Hangings.settle(level, changed.getLong(next++));
                        else finish();
                    }
                    default -> throw new IllegalStateException();
                }
                if (phase != DONE && LivingTrees.clock.getAsLong() > end) return false;
            }
            return true;
        }

        private void ahead() {
            phase++;
            next = 0;
        }

        /** Whether the tree still stands as it did when the step began, in a chunk that is still in use. */
        private boolean same() {
            return (!spread || level.shouldTickBlocksAt(chunk.getPos().pack()) && Loaded.around(level, foot, reach(t))) && t.height == from && t.flags == flags && level.getChunkSource().getChunkNow(foot.getX() >> 4, foot.getZ() >> 4) == chunk && trees.list.contains(t);
        }

        private boolean giveUp() {
            phase = DONE;
            t.next = Math.max(t.next, level.getGameTime() + 100);
            return true;
        }

        private void read() {
            a.begin(level, foot, wood, t.is(TreeRecord.KEPT));
            Neighbours others = a.others;
            others.begin(h, Math.max(1f, form.crown(h, form.radiusOpen)));
            near(level, foot, t, (o, f, dx, dy, dz) -> {
                if (o.height >= 0.35f * h) others.add(dx, dz, dy, o.height, Math.max(1f, f.crown(o.height, f.radiusOpen)), o.height * f.baseForest);
            });
            others.room(a.room);
            TreeGrowth g = a.growth;
            g.begin(form, t.seed, a, a.room, t.leanX, t.leanZ);
            g.stand = stand(level, foot, t, h);
            if (t.is(TreeRecord.STOUT)) g.girth = TreeGrowth.stout(form, t.full);
            a.tree.read(a, g, form.arch == TreeForm.Arch.MULTI);
            phase++;
        }

        private void hanging() {
            StandingTree st = a.tree;
            java.util.ArrayList<Long> cells = new java.util.ArrayList<>(st.count());
            for (int i = 0; i < st.count(); i++) cells.add(BlockPos.asLong(a.fx + st.x(i), a.fy + st.y(i), a.fz + st.z(i)));
            if (!cells.isEmpty()) TreeCells.leaves(level, cells, old);
            phase++;
        }

        private void set(BlockState is, BlockState to, int flags) {
            at.add(p.asLong());
            was.add(is);
            will.add(to);
            how.add(flags);
        }

        /** Compares the grown tree with the one that stands and notes every change. */
        private void plan() {
            TreeGrowth g = a.growth;
            StandingTree st = a.tree;
            LongOpenHashSet now = new LongOpenHashSet(g.woodCount * 2);
            for (int i = 0; i < g.woodCount; i++) {
                int x = g.wx[i], y = g.wy[i], z = g.wz[i];
                p.set(a.fx + x, a.fy + y, a.fz + z);
                now.add(p.asLong());
                int before = st.at(x, y, z);
                if (before == g.w[i]) continue;
                BlockState is = level.getBlockState(p);
                if (before == 0) {
                    boolean soil = y <= 0 && is.is(BlockTags.SUBSTRATE_OVERWORLD) && Wood.kind(g.w[i]) != Wood.BRANCH;
                    if (!soil && !yields(is)) continue;
                    if (is.is(BlockTags.LEAVES) || Hangings.hangs(is)) changed.add(p.asLong());
                    made++;
                }
                LivingWood w = is.getBlock() instanceof LivingWoodBlock b && before != 0 && !(b instanceof CrownBlock) ? b.wood : wood;
                set(is, LivingBlocks.state(w, g.w[i], is.getFluidState().is(Fluids.WATER)), FLAGS);
            }
            CrownKind crown = CrownKind.of(form.crown);
            for (int i = 0; crown != null && i < g.crownCount; i++) {
                p.set(a.fx + g.kx[i], a.fy + g.ky[i], a.fz + g.kz[i]);
                now.add(p.asLong());
                BlockState is = level.getBlockState(p);
                boolean own = st.at(g.kx[i], g.ky[i], g.kz[i]) != 0;
                if (!own && !yields(is)) continue;
                if (!own) made++;
                BlockState want = LivingBlocks.crown(crown, g.ks[i], is.getFluidState().is(Fluids.WATER));
                if (is != want) set(is, want, FLAGS);
            }
            for (int i = 0; i < st.count(); i++) {
                p.set(a.fx + st.x(i), a.fy + st.y(i), a.fz + st.z(i));
                if (now.contains(p.asLong())) continue;
                BlockState is = level.getBlockState(p);
                if (!(is.getBlock() instanceof LivingWoodBlock)) continue;
                set(is, is.getFluidState().createLegacyBlock(), FLAGS);
                gone.add(p.asLong());
            }
            BlockState one = LivingTreePlacer.leaves(form.leaves), two = form.leaves2.isEmpty() ? one : LivingTreePlacer.leaves(form.leaves2);
            if (one.getBlock() instanceof LeavesBlock) {
                for (int i = 0; i < g.leavesCount; i++) {
                    p.set(a.fx + g.lx[i], a.fy + g.ly[i], a.fz + g.lz[i]);
                    boolean own = old.remove(p.asLong()) != null;
                    // a new branch comes there
                    if (now.contains(p.asLong())) continue;
                    BlockState is = level.getBlockState(p);
                    BlockState want = ((g.l[i] & 8) != 0 ? two : one).setValue(LeavesBlock.DISTANCE, Math.max(1, g.l[i] & 7));
                    if (is.getBlock() instanceof LeavesBlock) {
                        if (is.getValue(LeavesBlock.PERSISTENT)) continue;
                        // branches come and go: a leaf of this tree is as far from the wood as it is now
                        int d = own ? want.getValue(LeavesBlock.DISTANCE) : Math.min(is.getValue(LeavesBlock.DISTANCE), want.getValue(LeavesBlock.DISTANCE));
                        if ((is.is(one.getBlock()) || is.is(two.getBlock())) && is.getValue(LeavesBlock.DISTANCE) != d) set(is, is.setValue(LeavesBlock.DISTANCE, d), HIDDEN);
                        continue;
                    }
                    // where a branch was taken back a leaf may come
                    boolean free = is.getBlock() instanceof LivingWoodBlock && gone.contains(p.asLong());
                    if (!free && (is.getBlock() instanceof LivingWoodBlock || !yields(is))) continue;
                    if (Hangings.hangs(is)) changed.add(p.asLong());
                    if (is.getFluidState().is(Fluids.WATER)) want = want.setValue(BlockStateProperties.WATERLOGGED, true);
                    set(free ? is.getFluidState().createLegacyBlock() : is, want, FLAGS);
                }
            }
            // leaves that got no light any more, and what lay on them
            for (var e : old.long2ObjectEntrySet()) {
                left.add(e.getLongKey());
                p.set(e.getLongKey());
                if (now.contains(e.getLongKey()) || level.getBlockState(p) != e.getValue()) continue;
                set(e.getValue(), e.getValue().getFluidState().createLegacyBlock(), FLAGS);
                gone.add(e.getLongKey());
            }
            top = g.topmost() + 1;
            ahead();
        }

        /** Writes until the time is up; false if somebody has cut into the tree meanwhile. */
        private boolean write(long end) {
            while (next < at.size()) {
                int i = next++;
                p.set(at.getLong(i));
                if (spread && !Loaded.at(level, p)) return false;
                BlockState is = level.getBlockState(p), before = was.get(i), to = will.get(i);
                if (is.getBlock() != before.getBlock()) {
                    // the world went on: wood that is gone means the tree was cut, anything else is left as it is now
                    if (before.getBlock() instanceof LivingWoodBlock && !(is.getBlock() instanceof LivingWoodBlock)) return false;
                    if (!yields(is) || to.isAir()) continue;
                }
                level.setBlock(p, to, how.getInt(i));
                if (LivingTrees.clock.getAsLong() > end) return true;
            }
            ahead();
            return true;
        }

        private void finish() {
            boolean stuck = top < h - 2.5f && top < h * 0.8f;
            t.height = stuck ? Math.max(1f, top) : h;
            chunk.markUnsaved();
            phase = DONE;
            then.accept(stuck && made < 2 ? -1 : made);
        }
    }

    // ------------------------------------------------------------------ grown trees: seeds and death

    private static boolean mature(ServerLevel level, BlockPos foot, TreeRecord t, TreeForm form, TreeRecord.Trees trees, float days) {
        RandomSource random = level.getRandom();
        if (!t.is(TreeRecord.PLANTED) && t.years > 0.6f * form.life && random.nextFloat() < 0.25f * days / form.life) {
            die(level, foot, t, random);
            return true;
        }
        if (TreeSettings.seeding() && !t.is(TreeRecord.KEPT) && random.nextFloat() < 0.03f * Math.min(days, 10f)) sprout(level, foot, t, form, random);
        return true;
    }

    /** A tree dies standing: the leaves go, the bark bleaches; some seasons later it comes down. */
    static void die(ServerLevel level, BlockPos foot, TreeRecord t, RandomSource random) {
        t.flags |= TreeRecord.DEAD;
        t.years = 0;
        t.full = 30 + 60 * random.nextFloat();
        Long2ObjectLinkedOpenHashMap<BlockState> cut = new Long2ObjectLinkedOpenHashMap<>(), up = new Long2ObjectLinkedOpenHashMap<>(),
                leaves = new Long2ObjectLinkedOpenHashMap<>();
        TreeCells.above(level, foot, level.getBlockState(foot), cut, up);
        cut.putIfAbsent(foot.asLong(), level.getBlockState(foot));
        java.util.ArrayList<Long> wood = new java.util.ArrayList<>(up.keySet());
        wood.addAll(cut.keySet());
        TreeCells.leaves(level, wood, leaves);
        LivingWood grey = LivingWood.get("weathered");
        TreeFelling.quietly(() -> {
            BlockPos.MutableBlockPos p = new BlockPos.MutableBlockPos();
            for (long k : leaves.keySet()) level.setBlock(p.set(k), leaves.get(k).getFluidState().createLegacyBlock(), FLAGS);
            for (var m : java.util.List.of(cut, up)) {
                for (var e : m.long2ObjectEntrySet()) {
                    if (e.getValue().getBlock() instanceof LivingWoodBlock) level.setBlock(p.set(e.getLongKey()), TreeCells.inWood(level, p, e.getValue(), grey), FLAGS);
                }
            }
        });
        TreeFelling.tidy(level, up, leaves);
        TreeCells.recount(level, leaves.keySet());
        level.getChunkAt(foot).markUnsaved();
    }

    /** A seed comes up near its mother, where there is open sky, wild ground and room for one more tree. */
    private static void sprout(ServerLevel level, BlockPos mother, TreeRecord t, TreeForm form, RandomSource random) {
        double a = random.nextDouble() * 2 * Math.PI, d = 2.5 + random.nextDouble() * Math.max(4, t.height * 1.1);
        int x = mother.getX() + (int) Math.round(Math.cos(a) * d), z = mother.getZ() + (int) Math.round(Math.sin(a) * d);
        if (!Loaded.around(level, new BlockPos(x, mother.getY(), z), 6)) return;
        LevelChunk c = level.getChunkAt(new BlockPos(x, mother.getY(), z));
        TreeRecord.Trees there = c.getAttached(LivingTrees.TREES);
        // a wood closes its gaps, but spreads no further than it stood when the land was made
        if (there == null || there.list.size() >= there.home + there.home / 4 + 1) return;
        int y = level.getHeight(Heightmap.Types.MOTION_BLOCKING, x, z);
        if (Math.abs(y - mother.getY()) > 12) return;
        BlockPos p = new BlockPos(x, y, z);
        BlockState here = level.getBlockState(p), soil = level.getBlockState(p.below());
        if (!soil.is(BlockTags.SUPPORTS_VEGETATION) || soil.is(Blocks.FARMLAND) || !here.isAir() && !(here.canBeReplaced() && here.getFluidState().isEmpty())) return;
        if (crowded(level, p) || !free(level, p, ClearAir.near(level))) return;
        plant(level, p, t.species, form, false, t.fit);
    }

    /** Whether trees stand so close that a seed would not come up. */
    static boolean crowded(ServerLevel level, BlockPos p) {
        boolean[] crowded = {false};
        near(level, p, new TreeRecord(), (o, f, dx, dy, dz) -> crowded[0] |= dx * dx + dz * dz < Math.max(9f, 0.12f * o.height * o.height));
        return crowded[0];
    }

    /** Whether a tree may come up at a place by itself: nobody has built round it, no way runs there, and people keep no trees off. */
    static boolean free(BlockGetter level, BlockPos p, ClearAir.Near near) {
        ClearAir air = near.at(p.getX(), p.getZ());
        return air != null && !air.shut(p.getX(), p.getZ()) && ClearAir.floor(air, p.getX(), p.getZ(), near) == Integer.MIN_VALUE && wild(level, p);
    }

    /** Whether nothing round a place was made by somebody; a road may lie up to two blocks lower than the ground beside it. */
    private static boolean wild(BlockGetter level, BlockPos p) {
        BlockPos.MutableBlockPos q = new BlockPos.MutableBlockPos();
        for (int dy = -3; dy <= 3; dy++) {
            for (int dz = -5; dz <= 5; dz++) {
                for (int dx = -5; dx <= 5; dx++) {
                    BlockState s = level.getBlockState(q.set(p.getX() + dx, p.getY() + dy, p.getZ() + dz));
                    if (s.isAir() || s.is(BlockTags.SUBSTRATE_OVERWORLD) || s.getBlock() instanceof LivingWoodBlock) continue;
                    if (s.getBlock() instanceof LeavesBlock) {
                        if (s.getValue(LeavesBlock.PERSISTENT)) return false;
                        continue;
                    }
                    if (s.is(BlockTags.BASE_STONE_OVERWORLD) || s.is(BlockTags.SAND) || s.is(BlockTags.LOGS) || s.is(Blocks.GRAVEL) || s.is(Blocks.WATER)
                            || s.is(BlockTags.REPLACEABLE_BY_TREES) || s.is(BlockTags.FLOWERS) || s.is(Blocks.SNOW) || s.is(BlockTags.ICE)
                            || s.is(Blocks.SANDSTONE) || s.is(BlockTags.TERRACOTTA) || s.getBlock() instanceof net.minecraft.world.level.block.VegetationBlock
                            || s.getBlock() instanceof net.minecraft.world.level.block.SnowyBlock) {
                        if (!s.is(Blocks.FARMLAND)) continue;
                    }
                    if (s.canBeReplaced() || !s.blocksMotion() && !(s.getBlock() instanceof net.minecraft.world.level.block.BaseRailBlock)
                            && !(s.getBlock() instanceof net.minecraft.world.level.block.CropBlock) && !s.hasBlockEntity()
                            && !(s.getBlock() instanceof net.minecraft.world.level.block.TorchBlock)) continue;
                    return false;
                }
            }
        }
        return true;
    }

    // ------------------------------------------------------------------ planting

    /** Sets a seedling of a species; {@code fit} is how well the place suits it (0..1). */
    public static TreeRecord plant(ServerLevel level, BlockPos p, String species, TreeForm form, boolean byHand, float fit) {
        RandomSource random = level.getRandom();
        BlockState now = level.getBlockState(p);
        level.setBlock(p, LivingBlocks.seedling.defaultBlockState().setValue(SeedlingBlock.LOOK, SeedlingBlock.Look.of(form))
                .setValue(SeedlingBlock.WATERLOGGED, now.getFluidState().is(Fluids.WATER)), Block.UPDATE_ALL);
        float full = (form.hLo + (form.hHi - form.hLo) * random.nextFloat()) * (0.4f + 0.6f * smooth(0.05f, 0.7f, fit))
                * FloraFeature.reach(species, form, p.getX(), p.getZ());
        TreeRecord t = LivingTrees.add(level, p, species, form, random.nextLong(), 0f, full, 0f, byHand ? TreeRecord.PLANTED : 0);
        t.fit = fit;
        t.next = level.getGameTime() + 100;
        return t;
    }

    /** Bone meal: two or three years at once for a seedling or a young tree. */
    public static void feed(ServerLevel level, BlockPos at) {
        BlockPos foot = level.getBlockState(at).getBlock() instanceof SeedlingBlock ? at : TreeCells.foot(level, at);
        TreeRecord t = LivingTrees.at(level, foot);
        TreeForm f = t == null ? null : TreeForm.get(t.form);
        if (f == null) return;
        t.years += (0.03f + 0.03f * level.getRandom().nextFloat()) * f.years * Math.max(0.2f, t.fit);
        t.next = 0;
        LevelChunk c = level.getChunkAt(foot);
        c.markUnsaved();
        TreeRecord.Trees all = c.getAttached(LivingTrees.TREES);
        if (all != null && !visit(level, new BlockPos(c.getPos().getBlockX(t.x), t.y, c.getPos().getBlockZ(t.z)), t, all, level.getGameTime(), false)) all.list.remove(t);
    }

    /** Whether bone meal does anything to the wood at a place: for trees up to about a third of their height. */
    public static boolean feedable(ServerLevel level, BlockPos at) {
        TreeRecord t = LivingTrees.of(level, at);
        return t != null && !t.is(TreeRecord.DEAD) && t.height < Math.max(4f, 0.35f * t.full);
    }

    /** A seedling in a world with the usual block trees becomes one of them. */
    private static boolean classic(ServerLevel level, BlockPos foot, TreeRecord t, BlockState at, RandomSource random, long now) {
        FloraCatalogue.Species s = FloraCatalogue.get().byId(TreeSeeds.classicOf(t.species));
        if (s == null) return false;
        level.setBlock(foot, at.getFluidState().createLegacyBlock(), Block.UPDATE_INVISIBLE);
        if (FloraFeature.placeClassic(level, s, foot, random)) return false;
        level.setBlock(foot, at, Block.UPDATE_ALL);
        t.next = now + later(random, 1);
        return true;
    }

    /**
     * A sapling of the game is ready to become a tree: in worlds with living trees it becomes a young living tree of
     * the species that fits its wood and the place best. Four in a square make one big old tree.
     */
    public static boolean fromSapling(ServerLevel level, BlockPos pos, BlockState sapling) {
        if (!LivingTrees.here(level)) return false;
        String wood = net.minecraft.core.registries.BuiltInRegistries.BLOCK.getKey(sapling.getBlock()).getPath();
        String leaves = wood.replace("_sapling", "").replace("_propagule", "") + "_leaves";
        RandomSource random = level.getRandom();
        BlockPos square = null;
        for (int i = 0; i < 4 && square == null; i++) {
            BlockPos q = pos.offset(-(i & 1), 0, -(i >> 1));
            boolean all = true;
            for (int k = 0; k < 4; k++) all &= level.getBlockState(q.offset(k & 1, 0, k >> 1)).is(sapling.getBlock());
            if (all) square = q;
        }
        boolean big = square != null;
        FloraCatalogue.Species s = FloraFeature.likely(x -> formOf(x, leaves, big) != null, pos.getX(), pos.getZ(), random.nextFloat());
        if (s == null) return false;
        TreeForm form = formOf(s, leaves, big);
        if (big) for (int k = 0; k < 4; k++) level.setBlock(square.offset(k & 1, 0, k >> 1), Blocks.AIR.defaultBlockState(), Block.UPDATE_CLIENTS);
        FloraFeature.Fit fit = FloraFeature.fit(s, pos.getX(), pos.getZ(), WeatherService.normalsAt(pos));
        TreeRecord t = plant(level, pos, s.id, form, true, fit == null ? 1f : Math.max(0.2f, fit.value()));
        t.years = yearsAt(form, 2.05f, t.full);
        visit(level, pos, t, LivingTrees.of(level.getChunkAt(pos), true), level.getGameTime(), false);
        return true;
    }

    /** The form a seed of a species takes at a place: a low one where cold or drought holds it down, now and then a big old one. */
    static TreeForm formFor(FloraCatalogue.Species s, FloraFeature.Fit fit, RandomSource random) {
        if (s == null) return null;
        boolean poor = fit.value() < 0.35f;
        FloraCatalogue.Form[] some = poor && fit.low() && s.cold.length > 0 ? s.cold : poor && s.small.length > 0 ? s.small
                : !poor && s.old.length > 0 && random.nextFloat() < 0.15f ? s.old : s.mature.length > 0 ? s.mature : s.small;
        for (int i = 0; i < 8 && some.length > 0; i++) {
            TreeForm f = FloraFeature.living(some[random.nextInt(some.length)]);
            if (f != null) return f;
        }
        return null;
    }

    /** The living form of a species with these leaves: an old one for {@code big}, else a common one; null if it has none. */
    static TreeForm formOf(FloraCatalogue.Species s, String leaves, boolean big) {
        FloraCatalogue.Form[][] order = big ? new FloraCatalogue.Form[][]{s.old, s.mature} : new FloraCatalogue.Form[][]{s.mature, s.old, s.small};
        for (FloraCatalogue.Form[] fs : order) {
            for (FloraCatalogue.Form f : fs) {
                TreeForm t = FloraFeature.living(f);
                if (t != null && t.leaves.equals(leaves)) return t;
            }
        }
        return null;
    }
}
