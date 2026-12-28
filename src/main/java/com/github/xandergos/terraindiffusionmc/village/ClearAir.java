package com.github.xandergos.terraindiffusionmc.village;

import com.github.xandergos.terraindiffusionmc.TerrainDiffusionMc;
import com.github.xandergos.terraindiffusionmc.trees.block.LivingWoodBlock;
import com.mojang.serialization.Codec;
import com.mojang.serialization.DataResult;
import java.nio.ByteBuffer;
import java.util.Arrays;
import net.fabricmc.fabric.api.attachment.v1.AttachmentRegistry;
import net.fabricmc.fabric.api.attachment.v1.AttachmentType;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.SlabBlock;
import net.minecraft.world.level.block.StairBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.levelgen.Heightmap;

/**
 * What people keep free of trees in a chunk, kept with the chunk itself: how high the boughs over its streets and roads have to
 * stay, and where no tree may come up. {@link SettlementPlan} and {@link RoadTile} are made with new land and forgotten when the
 * world is closed, but trees grow on for years. So it is written down once, when the chunk has been made and all that is planned
 * round it is known; a tree that grows there later reads it and asks for no plan and no ground.
 *
 * <p>Most chunks have none of it, and nothing is written down for them. Nor is it for chunks made before this was done, and
 * where something could not be worked out when they were made. So where nothing is written down the first tree that grows after
 * the chunk was loaded looks at the ground of that chunk for paving ({@link #seen}): a path that a player laid counts then too.
 * The plans also keep the edges of a way free; where it was only seen, that is made up for by {@link #floor(ClearAir, int, int, Near)}.
 */
public final class ClearAir {
    private static final byte VERSION = 1;
    private static final int OPEN = Integer.MIN_VALUE;
    /** Over paving that was only seen a bough may fill the block so far above it, which leaves five free: as {@link Layout#emit} has it where wagons pass. */
    static final int OVER = 6;
    /** So many columns beside such paving belong to the way, where the ground is no more than {@link #STEP} blocks higher or lower. */
    static final int EDGE = 2;
    private static final int STEP = 2;
    /** That of land where people have nothing. */
    public static final ClearAir NOTHING = new ClearAir(null, null);
    /** That of a chunk in whose ground nothing was seen. */
    private static final ClearAir BARE = new ClearAir(null, null, true);

    static final Codec<ClearAir> CODEC = Codec.BYTE_BUFFER.comapFlatMap(ClearAir::read, ClearAir::write);

    /** Where a chunk keeps it; apart from the rest, as these can only be made in the game. */
    private static final class In {
        static final AttachmentType<ClearAir> CHUNK = AttachmentRegistry.create(Identifier.fromNamespaceAndPath(TerrainDiffusionMc.MOD_ID, "clear_air"), b -> b.persistent(CODEC));
        /** What was seen in a chunk with nothing written down; forgotten when the chunk is unloaded. */
        static final AttachmentType<ClearAir> SEEN = AttachmentRegistry.create(Identifier.fromNamespaceAndPath(TerrainDiffusionMc.MOD_ID, "clear_air_seen"));
    }

    /** By column, row by row: the lowest block a bough may fill, {@link #OPEN} where no way runs; null when none runs in the chunk. */
    private final int[] floor;
    /** By column, a bit where no tree may come up; null when it may everywhere. */
    private final long[] shut;
    /** Whether it is only what was seen of the ground. */
    private final boolean looked;

    ClearAir(int[] floor, long[] shut) {
        this(floor, shut, false);
    }

    private ClearAir(int[] floor, long[] shut, boolean looked) {
        this.floor = floor;
        this.shut = shut;
        this.looked = looked;
    }

    /** Makes known what chunks keep, before any world is opened. */
    public static void register() {
        if (In.CHUNK == null) throw new IllegalStateException();
    }

    /** Whether a street or road runs in the chunk. */
    public boolean ways() {
        return floor != null;
    }

    /** The lowest block a bough may fill over column (x, z), {@link Integer#MIN_VALUE} where no way runs. */
    public int floor(int x, int z) {
        return floor == null ? OPEN : floor[i(x, z)];
    }

    /** Whether no tree may come up at (x, z). */
    public boolean shut(int x, int z) {
        return shut != null && (shut[i(x, z) >> 6] >> (i(x, z) & 63) & 1) != 0;
    }

    private static int i(int x, int z) {
        return (z & 15) << 4 | x & 15;
    }

    // ------------------------------------------------------------------ writing it down

    /** Writes it down for a chunk whose decoration ends: the plans round it are at hand then. Not where something is missing. */
    static void note(ChunkAccess chunk) {
        int x0 = chunk.getPos().getMinBlockX(), z0 = chunk.getPos().getMinBlockZ(), before = RoadNetwork.misses();
        ClearAir a = SettlementVeto.ready(x0, z0) ? of(x0, z0) : NOTHING;
        if (a != NOTHING && RoadNetwork.misses() == before) chunk.setAttached(In.CHUNK, a);
    }

    /** That of a chunk by the plans that are at hand. */
    static ClearAir of(int x0, int z0) {
        int[] floor = SettlementVeto.ways(x0, z0, x0 + 15, z0 + 15) ? new int[256] : null;
        long[] shut = new long[4];
        for (int i = 0; i < 256; i++) {
            int x = x0 + (i & 15), z = z0 + (i >> 4);
            if (floor != null) floor[i] = SettlementVeto.crownFloor(x, z);
            if (SettlementVeto.vetoed(x, z, true)) shut[i >> 6] |= 1L << (i & 63);
        }
        if ((shut[0] | shut[1] | shut[2] | shut[3]) == 0) shut = null;
        return floor == null && shut == null ? NOTHING : new ClearAir(floor, shut);
    }

    // ------------------------------------------------------------------ asking

    /** That of the chunk of block column (x, z); null when the chunk is not finished. For the server's thread; never waits. */
    public static ClearAir at(ServerLevel level, int x, int z) {
        if (!SettlementIndex.enabled()) return NOTHING;
        LevelChunk c = level.getChunkSource().getChunkNow(x >> 4, z >> 4);
        if (c == null) return null;
        ClearAir a = c.getAttached(In.CHUNK);
        if (a == null) a = c.getAttached(In.SEEN);
        if (a == null) c.setAttached(In.SEEN, a = seen(c.getPos().getMinBlockX(), c.getPos().getMinBlockZ(), c, (bx, bz) -> c.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, bx, bz)));
        return a;
    }

    /** The land round a place. */
    public interface Near {
        /** That of the chunk of column (x, z); null when it is not known. */
        ClearAir at(int x, int z);

        /** The highest block of column (x, z) that belongs to no tree: {@link ClearAir#under}. */
        int ground(int x, int z);
    }

    /** The land round a place of the running world. */
    public static Near near(ServerLevel level) {
        return new Near() {
            @Override
            public ClearAir at(int x, int z) {
                return ClearAir.at(level, x, z);
            }

            @Override
            public int ground(int x, int z) {
                BlockPos.MutableBlockPos p = new BlockPos.MutableBlockPos(x, level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, x, z) - 1, z);
                under(level, p);
                return p.getY();
            }
        };
    }

    /**
     * Moves {@code p} down to the first block that is not part of a tree or the snow on it, and says which one that is. A bough that
     * hangs over the edge of a way would else be taken for the ground there, the edge for no part of the way, and the next one
     * would hang lower.
     */
    static BlockState under(BlockGetter c, BlockPos.MutableBlockPos p) {
        BlockState s = c.getBlockState(p);
        for (int n = 0; n < 48 && (s.isAir() || s.is(BlockTags.LOGS) || s.is(BlockTags.LEAVES) || s.is(Blocks.SNOW) || s.getBlock() instanceof LivingWoodBlock); n++) s = c.getBlockState(p.move(0, -1, 0));
        return s;
    }

    /**
     * The lowest block a bough may fill over column (x, z) of the chunk of {@code a}, {@link Integer#MIN_VALUE} where no way runs.
     * Beside paving that was only seen the edge of the way counts with it: two columns, where the ground lies about as high.
     */
    public static int floor(ClearAir a, int x, int z, Near near) {
        int y = a.floor(x, z);
        if (y != OPEN || !a.looked) return y;
        int ground = OPEN;
        for (int dz = -EDGE; dz <= EDGE; dz++) {
            for (int dx = -EDGE; dx <= EDGE; dx++) {
                ClearAir b = (x + dx >> 4) == (x >> 4) && (z + dz >> 4) == (z >> 4) ? a : near.at(x + dx, z + dz);
                int f = b == null ? OPEN : b.floor(x + dx, z + dz);
                if (f <= y) continue;
                if (ground == OPEN) ground = near.ground(x, z);
                if (Math.abs(f - OVER - ground) <= STEP) y = f;
            }
        }
        return y;
    }

    /**
     * That of a finished chunk by what lies there: over a pavement, a path, a deck or a roof boughs stay as high as over a street.
     * People lay no stone that is also natural ground ({@link Paving#laid}); gravel and bare earth count beside other paving.
     *
     * @param top the highest block of a column that is not of leaves
     */
    static ClearAir seen(int x0, int z0, BlockGetter c, java.util.function.IntBinaryOperator top) {
        int[] floor = new int[256];
        boolean any = false;
        BlockPos.MutableBlockPos p = new BlockPos.MutableBlockPos();
        for (int i = 0; i < 256; i++) {
            int x = x0 + (i & 15), z = z0 + (i >> 4);
            p.set(x, top.applyAsInt(x, z), z);
            BlockState s = under(c, p);
            boolean laid = s.is(Blocks.DIRT_PATH) || s.getBlock() instanceof SlabBlock || s.getBlock() instanceof StairBlock || s.is(BlockTags.PLANKS)
                    || s.is(BlockTags.STONE_BRICKS) || s.is(Blocks.COBBLESTONE) || s.is(Blocks.BRICKS) || s.is(Blocks.MUD_BRICKS);
            floor[i] = laid || s.is(Blocks.GRAVEL) || s.is(Blocks.COARSE_DIRT) ? p.getY() + OVER : OPEN;
            any |= laid;
        }
        return any ? new ClearAir(floor, null, true) : BARE;
    }

    // ------------------------------------------------------------------ bytes

    /** The form's number, what follows, the columns without trees as 32 bytes, then the floors as runs: how many columns, and how much higher than the last. */
    static ByteBuffer write(ClearAir a) {
        ByteBuffer b = ByteBuffer.allocate(2 + 32 + 256 * 6);
        b.put(VERSION).put((byte) ((a.shut != null ? 1 : 0) | (a.floor != null ? 2 : 0)));
        if (a.shut != null) for (long l : a.shut) b.putLong(l);
        if (a.floor != null) for (int i = 0, last = 0, n; i < 256; i += n) {
            int y = a.floor[i];
            for (n = 1; i + n < 256 && a.floor[i + n] == y; n++) ;
            b.put((byte) (n - 1));
            // 0: no way; else one more than the step from the last floor, up and down in turn
            long d = (long) y - last;
            for (long v = y == OPEN ? 0 : (d << 1 ^ d >> 63) + 1; ; v >>>= 7) {
                b.put((byte) (v > 127 ? v & 127 | 128 : v));
                if (v <= 127) break;
            }
            if (y != OPEN) last = y;
        }
        return ByteBuffer.wrap(Arrays.copyOf(b.array(), b.position()));
    }

    static DataResult<ClearAir> read(ByteBuffer from) {
        ByteBuffer b = from.slice();
        try {
            if (b.get() != VERSION) return DataResult.error(() -> "written by another form of the mod");
            int has = b.get();
            long[] shut = null;
            int[] floor = null;
            if ((has & 1) != 0) {
                shut = new long[4];
                for (int i = 0; i < 4; i++) shut[i] = b.getLong();
            }
            if ((has & 2) != 0) {
                floor = new int[256];
                for (int i = 0, last = 0; i < 256; ) {
                    int n = (b.get() & 255) + 1;
                    long v = 0;
                    for (int s = 0, q = 128; q > 127; s += 7) v |= (long) ((q = b.get() & 255) & 127) << s;
                    if (v != 0) last += (int) (v - 1 >>> 1 ^ -(v - 1 & 1));
                    Arrays.fill(floor, i, i += n, v == 0 ? OPEN : last);
                }
            }
            return DataResult.success(floor == null && shut == null ? NOTHING : new ClearAir(floor, shut));
        } catch (java.nio.BufferUnderflowException | IndexOutOfBoundsException | IllegalArgumentException e) {
            return DataResult.error(() -> "damaged: " + e);
        }
    }
}
