package com.github.xandergos.terraindiffusionmc.weather.snow;

import com.github.xandergos.terraindiffusionmc.config.TerrainDiffusionConfig;
import com.github.xandergos.terraindiffusionmc.pipeline.LocalTerrainProvider;
import com.github.xandergos.terraindiffusionmc.trees.block.CrownBlock;
import com.github.xandergos.terraindiffusionmc.trees.block.LivingWoodBlock;
import com.github.xandergos.terraindiffusionmc.village.SettlementIndex;
import com.github.xandergos.terraindiffusionmc.village.SettlementVeto;
import com.github.xandergos.terraindiffusionmc.weather.SnowWeather;
import com.github.xandergos.terraindiffusionmc.weather.WeatherService;
import com.github.xandergos.terraindiffusionmc.world.HeightConverter;
import com.github.xandergos.terraindiffusionmc.world.SeaLevelShift;
import com.github.xandergos.terraindiffusionmc.worldgen.disturbance.WindField;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerChunkEvents;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.LevelAccessor;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.gamerules.GameRules;
import net.minecraft.world.level.levelgen.Heightmap;

import java.util.ArrayDeque;
import java.util.ArrayList;

/**
 * The snowpack in the world's blocks. Every loaded chunk remembers the snow it was last laid by ({@link SnowChunk}); when
 * the snow of its place has moved on by a quarter of a layer, its columns are changed by what is new since, a quarter of
 * them at a time, nearest chunks first, a fraction of a millisecond a tick (a millisecond where much waits). World generation lays the same snow at the end
 * of a chunk's features.
 *
 * <p>Columns change by the difference, so a path somebody shovelled stays lower than the snow beside it and only fills with
 * what falls, and a pile stays higher until all snow around has gone. Nothing but air and small wild plants gives way to
 * snow; it evens the ground out ({@link SnowShape}); against anything built it lies one layer deep at most; where a lamp shines, on steep rock and on blocks that carry
 * none it does not lie at all. The game rule {@code max_snow_accumulation_height} at 0 keeps new snow away altogether.
 */
public final class SnowBlocks {
    private SnowBlocks() {
    }

    /** Time a tick may take before no further columns are begun (ns), and columns between two looks at the time. */
    private static final long BUDGET_NS = 250_000;
    /** The same while more chunks than this wait: old land that gets its first snow, or a long sleep. */
    private static final long BUDGET_LONG_NS = 1_000_000;
    private static final int LONG = 48;
    /** Ticks after the world opens in which the code runs cold and gets the shorter time. */
    private static final int COLD = 200;
    private static final int AT_ONCE = 2;
    /** Chunks looked at a tick for whether their snow has moved on. */
    private static final int LOOKS = 24, STEPS = 256;
    /** Change of the snow (layers) from which a chunk is laid again. */
    private static final float DUE = 0.25f;
    /** Layers up to which a column's depth is told apart. */
    private static final int DEEP = 200;
    /** Light of lamps at which snow no longer settles, as vanilla. */
    private static final int LAMP = 10;
    private static final int PLAY = Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE | Block.UPDATE_SUPPRESS_DROPS;

    /** A loaded chunk under the follower's care. */
    private static final class Loaded {
        final LevelChunk chunk;
        final SnowChunk snow;
        /** Which way each column lies, by {@code dx | dz << 4}, known for the first {@code ranked} rows. */
        byte[] rank;
        int ranked;
        /** The lie while it is worked out, and how many of its rows are. */
        byte[] lie;
        int lies;
        /** Heights (m) the chunk's ground and crowns span. */
        float lo = Float.NaN, hi;
        /** The snow to lay, which quarters still await it (bits), and how many columns of the next one have it. */
        SnowField to;
        int left, done;
        /** How the snow settles over the ground's blocks, while the chunk is being laid. */
        SnowShape shape;
        int epoch = Integer.MIN_VALUE;
        /** {@code alone}: some chunk beside it is not loaded; its snow waits until all are, as it depends on their ground. */
        boolean queued, gone, alone;

        Loaded(LevelChunk chunk, SnowChunk snow) {
            this.chunk = chunk;
            this.snow = snow;
        }
    }

    private static final Long2ObjectOpenHashMap<Loaded> CHUNKS = new Long2ObjectOpenHashMap<>();
    private static final ArrayList<Loaded> ROUND = new ArrayList<>();
    private static int next;
    @SuppressWarnings("unchecked")
    private static final ArrayDeque<Loaded>[] DUE_NOW = new ArrayDeque[]{new ArrayDeque<>(), new ArrayDeque<>(), new ArrayDeque<>()};
    /** Figures: ticks, time, worst tick, quarters laid, blocks changed. */
    private static long ticks, spentNs, mostNs, parts, changed;

    /** Registers the attachment and the chunk events (once, from the mod's start). */
    public static void init() {
        Object loaded = SnowChunk.Attached.TYPE;
        loaded = com.github.xandergos.terraindiffusionmc.indoor.IndoorMeltData.TYPE;   // every block change asks it: loaded here, not by the session's first snow
        ServerChunkEvents.CHUNK_LOAD.register((level, chunk, generated) -> {
            if (!Snowpack.governs(level) || !SeaLevelShift.isOurs(level.getChunkSource().getGenerator())) return;
            SnowChunk s = chunk.getAttached(SnowChunk.Attached.TYPE);
            if (s == null) s = new SnowChunk();
            // a chunk just made is looked over once whole: neighbours made after it may have put trees over its snow
            else if (generated) java.util.Arrays.fill(s.laid, null);
            Loaded l = new Loaded(chunk, s);
            Loaded was = CHUNKS.put(chunk.getPos().pack(), l);
            if (was != null) was.gone = true;
            ROUND.add(l);
            for (int k = 0; k < 9; k++) {
                Loaded n = CHUNKS.get(net.minecraft.world.level.ChunkPos.pack(chunk.getPos().x() + k % 3 - 1, chunk.getPos().z() + k / 3 - 1));
                if (n == null || !n.alone) continue;
                n.alone = false;
                n.epoch = Integer.MIN_VALUE;
            }
        });
        ServerChunkEvents.CHUNK_UNLOAD.register((level, chunk) -> {
            Loaded l = CHUNKS.get(chunk.getPos().pack());
            if (l != null && l.chunk == chunk) {
                CHUNKS.remove(chunk.getPos().pack());
                l.gone = true;
            }
        });
    }

    private static int waiting() {
        return DUE_NOW[0].size() + DUE_NOW[1].size() + DUE_NOW[2].size();
    }

    static void clear() {
        CHUNKS.clear();
        ROUND.clear();
        for (ArrayDeque<Loaded> q : DUE_NOW) q.clear();
        next = 0;
        ticks = spentNs = mostNs = parts = changed = 0;
    }

    /** The arithmetic of a few hundred chunks, on another thread: the first real ones then do not run cold on the server's. */
    static void rehearse() {
        SnowField f = SnowField.flat(0, 12);
        float sum = 0f;
        for (int k = 0; k < 400; k++) {
            int x0 = 16 * k;
            SnowLie lie = SnowLie.of((x, z) -> 100 + ((x * 7 + z * 13) & 31), x0, 0, false);
            for (int c = 0; c < 256; c++) {
                int dx = c & 15, dz = c >> 4;
                float rank = lie.rank(x0 + dx, dz, dx, dz), alt = 1000f * k / 400;
                sum += SnowField.layers(f.column(alt, lie.sun(dx, dz), (c & 1) == 0, rank), DEEP) + (f.crown(alt, rank) ? 1 : 0);
            }
            if ((k & 7) == 0) {
                SnowShape shape = SnowShape.of((x, z) -> 64 + (x * x + 3 * z >> 5 & 7) << 2 | ((x * 5 + z & 63) == 0 ? SnowShape.BUILT : SnowShape.LAND), x0, 0, 0);
                for (int c = 0; c < 256; c++) sum += Math.min(shape.depth(1f, c & 15, c >> 4), shape.most(c & 15, c >> 4));
            }
            sum += f.differs(f.over(1, 9).over(0, 12));
        }
        rehearsed = sum;
    }

    /** Kept so that the rehearsal is not optimised away. */
    private static volatile float rehearsed;

    static String status() {
        return String.format(java.util.Locale.ROOT, "%d chunks followed, %d waiting; %.3f ms a tick, most %.2f; %d blocks changed",
                CHUNKS.size(), waiting(), spentNs / 1e6 / Math.max(1, ticks),
                mostNs / 1e6, changed);
    }

    /** Whether the snowpack has snow lying at a place now, so that nothing else may melt it (server thread). */
    public static boolean lies(ServerLevel level, BlockPos pos) {
        Loaded l = CHUNKS.get(net.minecraft.world.level.ChunkPos.pack(pos.getX() >> 4, pos.getZ() >> 4));
        if (l == null) return false;
        SnowField f = l.snow.laid[SnowChunk.part(pos.getX() & 15, pos.getZ() & 15)];
        return f != null && !f.empty();
    }

    /** Snow was taken away here by something else (a thaw): what grew under it comes back. */
    public static void bare(ServerLevel level, BlockPos pos) {
        Loaded l = CHUNKS.get(net.minecraft.world.level.ChunkPos.pack(pos.getX() >> 4, pos.getZ() >> 4));
        if (l == null || l.snow.under.isEmpty()) return;
        BlockState plant = l.snow.under.remove(SnowChunk.cell(pos.getX() & 15, pos.getY(), pos.getZ() & 15));
        if (plant != null) {
            new Column(level, l.chunk, l.snow, null, null, null, false, true).uncover(plant, pos.getX(), pos.getY(), pos.getZ());
        }
    }

    // ------------------------------------------------------------------
    // Following
    // ------------------------------------------------------------------

    static void tick(ServerLevel level) {
        long t0 = System.nanoTime();
        int epoch = Snowpack.epoch();
        for (int looks = 0, steps = 0; looks < LOOKS && steps < STEPS && !ROUND.isEmpty(); steps++) {
            if (next >= ROUND.size()) next = 0;
            Loaded l = ROUND.get(next);
            if (l.gone) {
                ROUND.set(next, ROUND.get(ROUND.size() - 1));
                ROUND.remove(ROUND.size() - 1);
                continue;
            }
            next++;
            if (l.epoch == epoch || l.queued) continue;
            looks++;
            look(level, l, epoch);
            if ((looks & 3) == 0 && System.nanoTime() - t0 > BUDGET_NS) break;
        }
        boolean much = waiting() > LONG;
        if (much && ticks % 20 == 0) sort(level);
        long until = t0 + (much && ticks > COLD ? BUDGET_LONG_NS : BUDGET_NS);
        while (System.nanoTime() < until) {
            ArrayDeque<Loaded> q = !DUE_NOW[0].isEmpty() ? DUE_NOW[0] : !DUE_NOW[1].isEmpty() ? DUE_NOW[1] : DUE_NOW[2];
            Loaded l = q.peek();
            if (l == null) break;
            if (!l.gone && l.left != 0) lay(level, l, until);
            if (l.gone || l.left == 0) {
                q.poll();
                l.queued = false;
            }
        }
        long ns = System.nanoTime() - t0;
        ticks++;
        spentNs += ns;
        mostNs = Math.max(mostNs, ns);
    }

    /** Whether a chunk's snow has moved on, and into the queue with it if so. */
    private static void look(ServerLevel level, Loaded l, int epoch) {
        if (grounds(level, l.chunk) == null) {
            l.alone = true;
            l.epoch = epoch;
            return;
        }
        if (Float.isNaN(l.lo)) span(l);
        int x0 = l.chunk.getPos().getMinBlockX(), z0 = l.chunk.getPos().getMinBlockZ();
        double mpb = WeatherService.metresPerBlock();
        SnowField f = Snowpack.field((x0 + 8) * mpb, (z0 + 8) * mpb, l.lo, l.hi, false);
        if (f == null) return;   // on its way: again next round
        l.epoch = epoch;
        int due = 0;
        for (int k = 0; k < SnowChunk.PARTS; k++) {
            SnowField was = l.snow.laid[k];
            if (was != null) was = was.over(f.k0, f.n);
            if (was == null || was.differs(f) >= DUE) due |= 1 << k;
        }
        if (due == 0) return;
        l.to = f;
        l.left = due;
        l.queued = true;
        DUE_NOW[distance(level, l)].add(l);
    }

    /** Which queue a chunk belongs to by its distance to the nearest player: 0 near, 1 in sight, 2 far. */
    private static int distance(ServerLevel level, Loaded l) {
        double near = Double.MAX_VALUE;
        for (ServerPlayer p : level.players()) {
            double dx = p.getX() - l.chunk.getPos().getMinBlockX() - 8, dz = p.getZ() - l.chunk.getPos().getMinBlockZ() - 8;
            near = Math.min(near, dx * dx + dz * dz);
        }
        return near < 64 * 64 ? 0 : near < 160 * 160 ? 1 : 2;
    }

    /** Players have moved on: every waiting chunk into the queue it belongs to now, those that are gone out. */
    private static void sort(ServerLevel level) {
        int[] n = {DUE_NOW[0].size(), DUE_NOW[1].size(), DUE_NOW[2].size()};
        for (int q = 0; q < n.length; q++) {
            for (int k = 0; k < n[q]; k++) {
                Loaded l = DUE_NOW[q].poll();
                if (!l.gone) DUE_NOW[distance(level, l)].add(l);
            }
        }
    }

    /** The heights the chunk's columns span, crowns included. */
    private static void span(Loaded l) {
        float[] s = span(l.chunk);
        l.lo = s[0];
        l.hi = s[1];
    }

    private static float[] span(ChunkAccess chunk) {
        int lo = Integer.MAX_VALUE, hi = Integer.MIN_VALUE, at = 0;
        for (int k = 0; k < 256; k++) {
            int y = chunk.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, k & 15, k >> 4);
            if (y < lo) {
                lo = y;
                at = k;
            }
            hi = Math.max(hi, chunk.getHeight(Heightmap.Types.MOTION_BLOCKING, k & 15, k >> 4));
        }
        // nothing but branches over the whole chunk: the ground is lower than the lowest of them
        BlockPos.MutableBlockPos p = new BlockPos.MutableBlockPos();
        int x0 = chunk.getPos().getMinBlockX(), z0 = chunk.getPos().getMinBlockZ(), foot = SnowRules.foot(chunk, x0 + (at & 15), z0 + (at >> 4), p) - 1;
        if (foot < lo) for (int k = 0; k < 256; k++) lo = Math.min(lo, SnowRules.foot(chunk, x0 + (k & 15), z0 + (k >> 4), p) - 1);
        return new float[]{altitude(lo + 1), altitude(hi + 1)};
    }

    /** Height (m) above the sea of a block's foot. */
    private static float altitude(int y) {
        return (float) (Math.max(0, y - HeightConverter.seaLevel()) * WeatherService.metresPerBlock());
    }

    /**
     * Goes on with the next quarter of a chunk until {@code until}. A quarter left half done counts as not laid: laying it
     * again changes nothing in the columns that have their snow.
     */
    private static void lay(ServerLevel level, Loaded l, long until) {
        int part = Integer.numberOfTrailingZeros(l.left);
        int x0 = l.chunk.getPos().getMinBlockX(), z0 = l.chunk.getPos().getMinBlockZ();
        if (l.snow.lie == null) {
            if (l.lie == null) l.lie = new byte[SnowLie.BYTES];
            SnowLie.row(l.lie, l.lies++, playHeights(level), x0, z0, SnowWeather.south(z0 * WeatherService.metresPerBlock()));
            if (l.lies == SnowLie.SIDE) {
                l.snow.lie = new SnowLie(l.lie);
                l.lie = null;
            }
            return;
        }
        if (l.ranked < 16) {
            if (l.rank == null) l.rank = new byte[256];
            int dz = l.ranked++;
            for (int dx = 0; dx < 16; dx++) l.rank[dx | dz << 4] = (byte) Math.round(255 * l.snow.lie.rank(x0 + dx, z0 + dz, dx, dz));
            return;
        }
        if (l.shape == null || !l.shape.done()) {
            SnowShape.Grounds g = grounds(level, l.chunk);
            if (g == null) {   // a chunk beside it was unloaded meanwhile: later
                l.shape = null;
                l.left = l.done = 0;
                l.alone = true;
                return;
            }
            if (l.shape == null) l.shape = new SnowShape(x0, z0, WindField.dirAt(level.getSeed(), x0, z0));
            l.shape.step(g);
            return;
        }
        SnowField was = l.snow.laid[part];
        if (was != null) was = was.over(l.to.k0, l.to.n);
        Column c = new Column(level, l.chunk, l.snow, l.shape, was, l.to, falls(level), true);
        while (l.done < 64) {
            for (int q = 0; q < AT_ONCE; q++, l.done++) {
                int dx = part & 1 | (l.done & 7) << 1, dz = part >> 1 | l.done >> 3 << 1;
                c.lay(x0 + dx, z0 + dz, (l.rank[dx | dz << 4] & 0xff) / 255f);
            }
            if (System.nanoTime() >= until) break;
        }
        changed += c.changed;
        if (l.done < 64) {
            if (c.changed > 0) l.chunk.markUnsaved();
            return;
        }
        l.done = 0;
        l.left &= l.left - 1;
        l.snow.laid[part] = l.to;
        parts++;
        if (l.chunk.getAttached(SnowChunk.Attached.TYPE) != l.snow) l.chunk.setAttached(SnowChunk.Attached.TYPE, l.snow);
        else l.chunk.markUnsaved();
        if (l.left == 0) {   // what was built or dug since counts from the next time on
            span(l);
            l.shape = null;
        }
    }

    /** The ground of a loaded chunk and of the eight around it, or null while one of them is not loaded. */
    static SnowShape.Grounds grounds(ServerLevel level, LevelChunk chunk) {
        int cx = chunk.getPos().x(), cz = chunk.getPos().z();
        LevelChunk[] c = new LevelChunk[9];
        for (int k = 0; k < 9; k++) {
            c[k] = k == 4 ? chunk : level.getChunkSource().getChunkNow(cx + k % 3 - 1, cz + k / 3 - 1);
            if (c[k] == null) return null;
        }
        SnowChunk[] s = new SnowChunk[9];
        for (int k = 0; k < 9; k++) s[k] = c[k].getAttached(SnowChunk.Attached.TYPE);
        BlockPos.MutableBlockPos p = new BlockPos.MutableBlockPos();
        return new SnowShape.Grounds() {
            private int chunk(int x, int z) {
                return (x >> 4) - cx + 1 + 3 * ((z >> 4) - cz + 1);
            }

            @Override
            public int at(int x, int z) {
                int k = chunk(x, z), v = SnowRules.ground(c[k], x, z, p);
                return s[k] != null && s[k].trod(x & 15, z & 15) ? v & ~3 | SnowShape.BUILT : v;
            }

            @Override
            public boolean door(int x, int y, int z) {
                return c[chunk(x, z)].getBlockState(p.set(x, y, z)).getBlock() instanceof DoorBlock;
            }
        };
    }

    /**
     * The same while the world is made: this chunk as it is, those beside it before their features, which may or may not be
     * there yet (the chunk is looked over once more when all are made).
     */
    private static SnowShape.Grounds grounds(WorldGenLevel level, ChunkAccess chunk) {
        int cx = chunk.getPos().x(), cz = chunk.getPos().z();
        ChunkAccess[] c = new ChunkAccess[9];
        for (int k = 0; k < 9; k++) c[k] = k == 4 ? chunk : level.getChunk(cx + k % 3 - 1, cz + k / 3 - 1);
        BlockPos.MutableBlockPos p = new BlockPos.MutableBlockPos();
        boolean roads = SettlementIndex.enabled();
        return new SnowShape.Grounds() {
            private ChunkAccess chunk(int x, int z) {
                return c[(x >> 4) - cx + 1 + 3 * ((z >> 4) - cz + 1)];
            }

            @Override
            public int at(int x, int z) {
                ChunkAccess o = chunk(x, z);
                int v;
                if (o == chunk) {
                    v = SnowRules.ground(chunk, x, z, p);
                } else {
                    int y = o.getHeight(Heightmap.Types.OCEAN_FLOOR_WG, x & 15, z & 15);
                    v = y << 2 | (y <= o.getMinY() || o.getHeight(Heightmap.Types.WORLD_SURFACE_WG, x & 15, z & 15) > y ? SnowShape.NONE : SnowShape.LAND);
                }
                return roads && SettlementVeto.vetoed(x, z, false) ? v & ~3 | SnowShape.BUILT : v;
            }

            @Override
            public boolean door(int x, int y, int z) {
                return chunk(x, z) == chunk && chunk.getBlockState(p.set(x, y, z)).getBlock() instanceof DoorBlock;
            }
        };
    }

    /** The plant that waits under the snow at a place (or where somebody has just shovelled it away), or null. */
    public static BlockState buried(ServerLevel level, BlockPos pos) {
        LevelChunk c = level.getChunkSource().getChunkNow(pos.getX() >> 4, pos.getZ() >> 4);
        SnowChunk s = c == null ? null : c.getAttached(SnowChunk.Attached.TYPE);
        BlockState plant = s == null || s.under.isEmpty() ? null : s.under.get(SnowChunk.cell(pos.getX() & 15, pos.getY(), pos.getZ() & 15));
        if (plant == null) return null;
        BlockState at = c.getBlockState(pos);
        return at.isAir() || at.is(Blocks.SNOW) ? plant : null;
    }

    /** Whether new snow may lie, by the game rule; what lies melts either way. */
    private static boolean falls(ServerLevel level) {
        return level.getGameRules().get(GameRules.MAX_SNOW_ACCUMULATION_HEIGHT) > 0;
    }

    /** The terrain as it was made where it is at hand, else the world's own ground in loaded chunks. */
    private static SnowLie.Heights playHeights(ServerLevel level) {
        SnowLie.Heights made = madeHeights();
        return (x, z) -> {
            float h = made.at(x, z);
            if (!Float.isNaN(h)) return h;
            LevelChunk c = level.getChunkSource().getChunkNow(x >> 4, z >> 4);
            return c == null ? Float.NaN : c.getHeight(Heightmap.Types.OCEAN_FLOOR, x & 15, z & 15);
        };
    }

    private static SnowLie.Heights madeHeights() {
        double mpb = WeatherService.metresPerBlock();
        return new SnowLie.Heights() {
            private LocalTerrainProvider.HeightmapData tile;
            private int tx = Integer.MIN_VALUE, tz;
            private final int shift = Integer.numberOfTrailingZeros(TerrainDiffusionConfig.tileSize());

            @Override
            public float at(int x, int z) {
                int a = x >> shift, b = z >> shift;
                if (a != tx || b != tz) {
                    tx = a;
                    tz = b;
                    tile = LocalTerrainProvider.peekTile(x, z);
                }
                LocalTerrainProvider.HeightmapData t = tile;
                if (t == null || t.heightmap == null) return Float.NaN;
                return (float) (t.heightmap[Math.floorMod(z, t.height)][Math.floorMod(x, t.width)] / mpb);
            }
        };
    }

    // ------------------------------------------------------------------
    // World generation
    // ------------------------------------------------------------------

    /** The end of a chunk's features (a world generation thread): lays the snow of the place and date, and remembers it. */
    public static void generate(WorldGenLevel level, BlockPos origin) {
        if (!Snowpack.on()) return;
        ChunkAccess chunk = level.getChunk(origin.getX() >> 4, origin.getZ() >> 4);
        int x0 = chunk.getPos().getMinBlockX(), z0 = chunk.getPos().getMinBlockZ();
        double mpb = WeatherService.metresPerBlock();
        float[] s = span(chunk);
        SnowField f = Snowpack.field((x0 + 8) * mpb, (z0 + 8) * mpb, s[0], s[1], true);
        SnowChunk sc = new SnowChunk();
        if (SettlementIndex.enabled()) {
            for (int k = 0; k < 256; k++) {
                if (!SettlementVeto.vetoed(x0 + (k & 15), z0 + (k >> 4), false)) continue;
                if (sc.trod == null) sc.trod = new int[8];
                sc.trod[k >> 5] |= 1 << (k & 31);
            }
        }
        if (f == null) {   // the climate is not known yet: the follower lays it once the chunk is loaded
            if (sc.trod != null) chunk.setAttached(SnowChunk.Attached.TYPE, sc);
            return;
        }
        sc.lie = SnowLie.of(madeHeights(), x0, z0, SnowWeather.south(z0 * mpb));
        if (!f.empty() && falls(level.getLevel())) {
            Column c = new Column(level, chunk, sc, SnowShape.of(grounds(level, chunk), x0, z0, WindField.dirAt(level.getSeed(), x0, z0)), null, f, true, false);
            for (int k = 0; k < 256; k++) {
                int dx = k & 15, dz = k >> 4;
                c.lay(x0 + dx, z0 + dz, Math.round(255 * sc.lie.rank(x0 + dx, z0 + dz, dx, dz)) / 255f);
            }
        }
        java.util.Arrays.fill(sc.laid, f);
        chunk.setAttached(SnowChunk.Attached.TYPE, sc);
    }

    // ------------------------------------------------------------------
    // One column
    // ------------------------------------------------------------------

    /**
     * The layers a column has next. {@code to}: what the land and the weather give it, {@code old}: what they gave it before
     * (-1: not known), {@code grown}: layers fallen since, 0 or less when none did and it thawed, {@code own}: whether it lies
     * as it was left. On something new or cleared lies what fell since, no more than on the land. Snow somebody piled up
     * changes by the difference. The rest goes to where it belongs, by what fell and one layer more: beside a new wall the
     * wind takes snow away or brings it, no more than that at once.
     */
    static int next(int cur, int to, int old, int grown, boolean own) {
        if (to == 0) return 0;
        if (old < 0) return to;
        if (own) return Math.max(cur - Math.abs(grown) - 1, Math.min(grown < 0 ? cur : cur + grown + 1, to));
        if (cur >= old && to < old) return Math.max(1, cur - (old - to));   // as deep as the land's or deeper: it thaws with it
        if (grown > 0) {   // a shovelled path, a new roof: what fell since
            int layers = Math.max(cur, Math.min(to, cur + grown));
            return to - layers <= (to + 1) / 3 ? to : layers;   // a dent no deeper than a third of the snow is blown full
        }
        return Math.min(cur, to);
    }

    /**
     * Lays columns of one chunk. The surface of a column is asked for in one place ({@link #lay}), as a list of the open
     * ground and what stands over it, so a world with other surfaces has one method to change.
     */
    static final class Column {
        private final LevelAccessor level;
        private final ChunkAccess chunk;
        private final SnowChunk snow;
        private final SnowShape shape;
        private final SnowField was, is;
        /** The most layers on even ground, and with what settles into hollows: a second block of snow on a full one. */
        private final int most, high, flags;
        private final boolean play, falls;
        /** Of the column being laid: the snow (m) on its ground now and at the last laying, whether crowns there are white now and were. */
        private float nowM, wasM;
        private boolean white, wasWhite;
        private final BlockPos.MutableBlockPos p = new BlockPos.MutableBlockPos();
        int changed;

        Column(LevelAccessor level, ChunkAccess chunk, SnowChunk snow, SnowShape shape, SnowField was, SnowField is, boolean falls, boolean play) {
            this.level = level;
            this.chunk = chunk;
            this.snow = snow;
            this.shape = shape;
            this.was = was;
            this.is = is;
            this.most = TerrainDiffusionConfig.snowpackMaxLayers();
            this.high = most == 8 ? 16 : most;
            this.falls = falls;
            this.play = play;
            this.flags = play ? PLAY : Block.UPDATE_CLIENTS;
        }

        void lay(int x, int z, float rank) {
            int dx = x & 15, dz = z & 15;
            int ground = SnowRules.foot(chunk, x, z, p);
            int crown = chunk.getHeight(Heightmap.Types.MOTION_BLOCKING, dx, dz) + 1;
            ground(x, ground, z, crown > ground, rank);
            if (crown > ground) {
                crown(x, crown, z);
                if (nowM < SnowField.SHOWS_M && !white && (wasM >= SnowField.SHOWS_M || wasWhite)) shake(x, ground, crown, z);
            }
        }

        /** The last snow of a column has thawed, that in its crown too: a tree that has grown since may have put leaves over it, or under it. */
        private void shake(int x, int ground, int crown, int z) {
            for (int y = ground + 1; y <= crown; y++) {
                if (SnowRules.layers(chunk.getBlockState(p.set(x, y, z))) == 0) continue;
                BlockState below = chunk.getBlockState(p.set(x, y - 1, z));
                if (!below.isAir() && !below.is(BlockTags.LEAVES) && !(below.getBlock() instanceof LivingWoodBlock)) continue;
                p.set(x, y, z);
                set(Blocks.AIR.defaultBlockState());
            }
        }

        private void ground(int x, int y, int z, boolean trees, float rank) {
            float alt = altitude(y), sun = snow.lie.sun(x & 15, z & 15);
            // the depth itself, past what a column carries: a path beside deep snow still fills with what falls
            float lies = is.column(alt, sun, trees, rank), lay = was == null ? 0f : was.column(alt, sun, trees, rank);
            nowM = lies;
            wasM = lay;
            int deep = settled(lies, x, z, DEEP), before = was == null ? -1 : settled(lay, x, z, DEEP);
            int left = snow.left(x & 15, z & 15, y), grown = deep - before;
            // layers that fell since, wherever the wind then took them and whatever thawed: what a cleared street or a new
            // roof gets, and no more
            int fell = was == null ? 0 : is.fell(was, alt);
            boolean told = fell >= 0;
            if (!told) fell = lies > lay ? Math.round(lies / SnowField.LAYER_M) - Math.round(lay / SnowField.LAYER_M) : 0;
            else if (before == 0 && deep > 0) fell = Math.max(1, fell);
            if (!falls) {
                if (grown > 0) return;
                fell = 0;
            }
            if (grown == 0 && fell == 0 && left < 0) return;
            // past the depth that fills a column the snow's surface stays as even as it was then
            float full = most * SnowField.LAYER_M;
            int want = lies <= full ? Math.min(high, deep) : settled(full, x, z, high);
            if (grown == 0 && fell == 0 && (want == left && left <= shape.sure(x & 15, z & 15) || want > left && !falls
                    || left == 0 && !shape.holds(x & 15, z & 15))) return;
            int old = was == null ? -1 : lay <= full ? Math.min(high, before) : settled(full, x, z, high);
            p.set(x, y, z);
            BlockState at = chunk.getBlockState(p);
            int cur = SnowRules.layers(at);
            if (cur == 8) cur += SnowRules.layers(chunk.getBlockState(p.set(x, y + 1, z)));
            // snow that lies as it was left follows the ground's shape, whatever was built beside it since
            boolean own = old >= 0 && cur == left;
            if (!own && old >= 0) {
                if (told) grown = fell > 0 ? fell : Math.min(0, grown);
                else if (grown >= 0 && deep <= Math.round(lies / SnowField.LAYER_M)) grown = fell;
            }
            int cell = SnowChunk.cell(x & 15, y, z & 15);
            // (a winter that thaws at once, while nobody was there: a plant may wait under snow that has gone long ago)
            boolean waits = cur == 0 && want == 0 && snow.under.containsKey(cell);
            if (!waits && (own ? want == cur && (grown < 0 || cur <= shape.sure(x & 15, z & 15)) : grown == 0 || want == old && (grown < 0 || cur >= want))) {
                if (cur == want) snow.leave(x & 15, z & 15, y, cur);
                return;
            }
            if (cur == 0 && !at.isAir()) {
                // something stands here: only small wild plants give way, all at once, to snow as deep as they are high and
                // no deeper than it can have grown among them
                int hides = SnowRules.hides(at);
                if (hides == 0 || want < hides) {
                    none(x, y, z, at);
                    return;
                }
                if (before >= hides) want = Math.min(want, hides - 1 + Math.max(1, grown));
                old = -1;
            }
            BlockState plant = snow.under.isEmpty() ? null : snow.under.get(cell);
            int to = want;
            if (want > cur || old < 0 && want > 1 || own && grown >= 0 && want > 1) {
                if (cur == 0 && !takes(x, y, z)) {
                    none(x, y, z, at);
                    return;
                }
                if (want > 1) {
                    int cap = cap(x, y, z);
                    to = Math.min(want, cap);
                    old = Math.min(old, cap);
                }
            }
            int layers = next(cur, to, old, grown, own);
            snow.leave(x & 15, z & 15, y, own || old < 0 ? layers : to);
            // where snow is kept low (beside a fence or a field), a plant is hidden when the snow around would hide it
            boolean low = layers > 0 && to < want;
            if (plant != null) {
                int hides = SnowRules.hides(plant);
                if (low && !SnowRules.tall(plant) ? want < hides : layers < hides) {
                    snow.under.remove(cell);
                    if (cur > 8) pile(x, y, z, at, cur, 8);
                    if (cur > 0 || at.isAir()) uncover(plant, x, y, z);
                    snow.leave(x & 15, z & 15, y, 0);
                    return;
                }
            } else if (cur == 0 && !at.isAir()) {
                if ((!low || SnowRules.tall(at)) && layers < SnowRules.hides(at)) {
                    snow.leave(x & 15, z & 15, y, 0);
                    return;
                }
                snow.under.put(cell, at);
                if (SnowRules.tall(at)) {
                    p.set(x, y + 1, z);
                    BlockState top = chunk.getBlockState(p);
                    if (top.is(at.getBlock())) set(Blocks.AIR.defaultBlockState());
                }
            }
            if (layers == cur) {
                if (cur == 0) under(x, y, z, false);   // (the same where such a leaf has gone again)
                return;
            }
            pile(x, y, z, at, cur, layers);
            under(x, y, z, layers > 0);
        }

        /** No snow of ours lies on a column: a tree whose leaves grew into it has left the ground's side white. Under powder snow it stays so. */
        private void none(int x, int y, int z, BlockState at) {
            if (!at.is(BlockTags.SNOW)) under(x, y, z, false);
            snow.leave(x & 15, z & 15, y, 0);
        }

        /** Changes the snow on the ground from {@code cur} layers to {@code layers}: past a full block a second lies on it. */
        private void pile(int x, int y, int z, BlockState at, int cur, int layers) {
            int up = Math.max(0, layers - 8);
            if (up < cur - 8) {
                p.set(x, y + 1, z);
                set(up == 0 ? Blocks.AIR.defaultBlockState() : SnowRules.snow(up));
            }
            if (Math.min(8, layers) != Math.min(8, cur) || cur == 0) {
                p.set(x, y, z);
                BlockState now = layers == 0 ? Blocks.AIR.defaultBlockState() : SnowRules.snow(Math.min(8, layers));
                if (play && layers > cur) Block.pushEntitiesUp(at, now, level, p);
                set(now);
            }
            if (up > Math.max(0, cur - 8)) {
                BlockState on = chunk.getBlockState(p.set(x, y + 1, z));
                if (!on.isAir() && !on.is(Blocks.SNOW)) return;   // a branch, or something somebody put there
                BlockState now = SnowRules.snow(up);
                if (play) Block.pushEntitiesUp(on, now, level, p);
                set(now);
            }
        }

        /** Layers of a depth (m) once it has settled over the blocks around. */
        private int settled(float depth, int x, int z, int most) {
            return SnowField.layers(shape.depth(depth, x & 15, z & 15), most);
        }

        /** A plant comes out of the snow; where it can no longer stand, nothing does. */
        private void uncover(BlockState plant, int x, int y, int z) {
            p.set(x, y, z);
            boolean stands = plant.canSurvive(level, p);
            if (stands && SnowRules.tall(plant)) {
                p.set(x, y + 1, z);
                stands = chunk.getBlockState(p).isAir();
                p.set(x, y, z);
                set(stands ? plant : Blocks.AIR.defaultBlockState());
                if (stands) {
                    p.set(x, y + 1, z);
                    set(plant.setValue(BlockStateProperties.DOUBLE_BLOCK_HALF, DoubleBlockHalf.UPPER));
                }
            } else {
                set(stands ? plant : Blocks.AIR.defaultBlockState());
            }
            under(x, y, z, false);
        }

        private void set(BlockState s) {
            if (level.setBlock(p, s, flags)) changed++;
        }

        private void under(int x, int y, int z, boolean snowy) {
            p.set(x, y - 1, z);
            BlockState below = chunk.getBlockState(p), b = SnowRules.under(below, snowy);
            if (b != below) set(b);
        }

        /** Whether snow settles here at all: a block that bears it, no lamp near, no steep rock. */
        private boolean takes(int x, int y, int z) {
            p.set(x, y - 1, z);
            if (!SnowRules.bears(chunk.getBlockState(p), chunk, p)) return false;
            p.set(x, y, z);
            return shape.holds(x & 15, z & 15) && !(play && level.getBrightness(LightLayer.BLOCK, p) >= LAMP);
        }

        /** The most layers a column may carry: one on and against anything built, rising away from it, two against a trunk. */
        private int cap(int x, int y, int z) {
            p.set(x, y - 1, z);
            if (!SnowRules.wild(chunk.getBlockState(p))) return 1;
            p.set(x, y - 2, z);
            if (chunk.getBlockState(p).isAir()) return 1;   // a roof or a floor over a cellar
            int cap = shape.most(x & 15, z & 15);
            for (Direction d : Direction.Plane.HORIZONTAL) {
                int nx = x + d.getStepX(), nz = z + d.getStepZ();
                p.set(nx, y, nz);
                BlockState n;
                if (nx >> 4 == x >> 4 && nz >> 4 == z >> 4) {
                    n = chunk.getBlockState(p);
                } else if (play) {
                    LevelChunk c = ((ServerLevel) level).getChunkSource().getChunkNow(nx >> 4, nz >> 4);
                    if (c == null) continue;
                    n = c.getBlockState(p);
                } else {
                    n = level.getBlockState(p);
                }
                if (n.getBlock() instanceof CrownBlock) continue;
                if (n.is(BlockTags.LOGS)) cap = Math.min(cap, 2);
                else if (!SnowRules.wild(n)) return 1;
            }
            return cap;
        }

        /** Snow caught by a crown: one layer or none. */
        private void crown(int x, int y, int z) {
            float alt = altitude(y);
            white = is.crown(alt, 0f);
            wasWhite = was != null && was.crown(alt, 0f);
            if (was != null && !white && !wasWhite) return;   // no crown was white or is
            float rank = SnowLie.bough(x, z);
            boolean want = is.crown(alt, rank);
            // (once every crown is bare, all are looked at: worlds of before the boughs have single white squares elsewhere)
            if (white && was != null && was.crown(alt, rank) == want || want && !falls) return;
            p.set(x, y, z);
            BlockState at = chunk.getBlockState(p);
            if (want) {
                if (!at.isAir()) return;
                p.set(x, y - 1, z);
                BlockState below = chunk.getBlockState(p);
                if (!below.is(BlockTags.LEAVES) || !SnowRules.bears(below, chunk, p)) return;
                p.set(x, y, z);
                if (play && level.getBrightness(LightLayer.BLOCK, p) >= LAMP) return;
                set(SnowRules.snow(1));
            } else if (SnowRules.layers(at) == 1) {
                p.set(x, y - 1, z);
                if (!chunk.getBlockState(p).is(BlockTags.LEAVES)) return;
                p.set(x, y, z);
                set(Blocks.AIR.defaultBlockState());
            }
        }
    }
}
