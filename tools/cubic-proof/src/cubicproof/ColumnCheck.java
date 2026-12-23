package cubicproof;

import com.github.xandergos.terraindiffusionmc.cubic.SharedSection;
import com.github.xandergos.terraindiffusionmc.cubic.WidePos;
import io.netty.buffer.Unpooled;
import net.minecraft.core.BlockPos;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.LevelHeightAccessor;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.level.chunk.LightChunk;
import net.minecraft.world.level.chunk.LightChunkGetter;
import net.minecraft.world.level.chunk.ProtoChunk;
import net.minecraft.world.level.chunk.UpgradeData;
import net.minecraft.world.level.lighting.LevelLightEngine;

import java.util.HashMap;
import java.util.Map;

/**
 * What a column of the true-size planet weighs: ground at 0 or 8,000 with a surface of its own, 11 to 19 km of rock below, air
 * above; as made, as given on, as copied for saving and as received. More than 20 kB a column without its surface is a failure.
 */
final class ColumnCheck {
    private static final int N = Integer.getInteger("columns", 1000), MOST = 20_000;
    private static final LevelHeightAccessor TALL = LevelHeightAccessor.create(WidePos.MIN_Y, WidePos.HEIGHT);

    static void main(String[] a) {
        WidePos.on = true;
        int bad = 0;
        weigh(null, 50, 0); // classes and tables loaded
        double surface = 0;
        {
            Object[] keep = new Object[100];
            LevelChunkSection[] one = column(new ChunkPos(0, 0), 0).getSections();
            long before = used();
            for (int i = 0; i < keep.length; i++) keep[i] = java.util.Arrays.stream(one).map(q -> q instanceof SharedSection h ? h.own() : q.copy()).toArray();
            System.out.printf("[columns] sections as the game holds them: %.1f kB a column%n", (used() - before) / 1000.0 / keep.length);
            keep[0] = null;
        }
        for (int ground : new int[]{0, 8_000}) for (String kind : new String[]{"made", "given on", "copied for saving", "received"}) {
            if (kind.equals("made")) surface = surface();
            double b = weigh(kind, N, ground) - (kind.equals("received") ? surface : kind.equals("given on") ? 0 : surface);
            boolean ok = b <= MOST;
            if (!ok) bad++;
            System.out.printf("[columns] ground at %,d, %s: %.1f kB a column besides its surface of %.1f kB, %s%n", ground, kind, b / 1000, surface / 1000, ok ? "ok" : "TOO MUCH, most is " + MOST / 1000 + " kB");
        }
        if (light(0, 0) + light(8_000, 0) + light(0, 10_900) > 3 * MOST) {
            System.out.println("[columns] light: TOO MUCH, most is " + MOST / 1000 + " kB");
            bad++;
        }
        // the same columns as the game would hold them, every section one of its own and every one reported
        for (int[] q : new int[][]{{0, 0}, {8_000, 0}, {0, 10_900}}) light(q[0], q[1], true);
        System.out.println("[columns] open: rock of one kind only. Ores, caves and borders of rock layers need sections of their own, some 2.5 kB each, until cubes load by distance.");
        System.out.println("[columns] RESULT " + (bad == 0 ? "pass" : bad + " too heavy"));
        WidePos.on = false;
    }

    /** Ground at a height: two sections of surface with many blocks, rock below, as a generator would leave it. */
    static ProtoChunk column(ChunkPos pos, int ground) {
        ProtoChunk c = new ProtoChunk(pos, UpgradeData.EMPTY, TALL, LightCheck.FACTORY, null);
        LevelChunkSection[] s = c.getSections();
        for (int i = 0; i < c.getSectionIndex(ground - 32); i++) s[i] = s[i] instanceof SharedSection h ? h.of(Blocks.DEEPSLATE.defaultBlockState()) : rock();
        BlockPos.MutableBlockPos p = new BlockPos.MutableBlockPos();
        for (int k = 0; k < 256 * 24; k++)
            c.setBlockState(p.set(pos.getMinBlockX() + (k & 15), ground - 32 + (k >> 8), pos.getMinBlockZ() + (k >> 4 & 15)), (k % 7 == 0 ? Blocks.DIRT : k % 11 == 0 ? Blocks.GRAVEL : Blocks.STONE).defaultBlockState(), 0);
        return c;
    }

    private static LevelChunkSection rock() {
        LevelChunkSection r = new LevelChunkSection(LightCheck.FACTORY);
        for (int k = 0; k < 4096; k++) r.setBlockState(k & 15, k >> 8, k >> 4 & 15, Blocks.DEEPSLATE.defaultBlockState(), false);
        return r;
    }

    private static long used() {
        long best = Long.MAX_VALUE;
        for (int i = 0; i < 3; i++) {
            System.gc();
            best = Math.min(best, Runtime.getRuntime().totalMemory() - Runtime.getRuntime().freeMemory());
        }
        return best;
    }

    private static double surface() {
        LevelChunkSection[][] keep = new LevelChunkSection[N][];
        ProtoChunk c = column(new ChunkPos(0, 0), 0);
        int i0 = c.getSectionIndex(-32);
        long before = used();
        for (int i = 0; i < N; i++) keep[i] = new LevelChunkSection[]{c.getSection(i0).copy(), c.getSection(i0 + 1).copy()};
        double b = (used() - before) / (double) N;
        keep[0] = null;
        return b;
    }

    private static double weigh(String kind, int n, int ground) {
        Object[] keep = new Object[n];
        ProtoChunk one = column(new ChunkPos(0, 0), ground);
        FriendlyByteBuf buf = new FriendlyByteBuf(Unpooled.buffer());
        for (LevelChunkSection s : one.getSections()) s.write(buf);
        if ("received".equals(kind)) System.out.printf("[columns] a packet of all its sections: %,d bytes%n", buf.writerIndex());
        ProtoChunk[] first = new ProtoChunk[n];
        if ("given on".equals(kind)) for (int i = 0; i < n; i++) first[i] = column(new ChunkPos(i, 0), ground);
        long before = used();
        int m = n;
        for (int i = 0; i < n; i++) {
            ChunkPos pos = new ChunkPos(i, 0);
            keep[i] = kind == null || kind.equals("made") ? column(pos, ground) : switch (kind) {
                case "given on" -> new ProtoChunk(pos, UpgradeData.EMPTY, first[i].getSections(), null, null, TALL, LightCheck.FACTORY, null); // as a LevelChunk takes over what its ProtoChunk made
                case "received" -> receive(new ProtoChunk(pos, UpgradeData.EMPTY, TALL, LightCheck.FACTORY, null), buf);
                default -> java.util.Arrays.stream(one.getSections()).map(LevelChunkSection::copy).toArray(LevelChunkSection[]::new);
            };
            if (i % 100 == 99 && Runtime.getRuntime().maxMemory() - Runtime.getRuntime().totalMemory() + Runtime.getRuntime().freeMemory() < 40_000_000 && used() - before > 100_000_000) {
                m = i + 1;
                break;
            }
        }
        double b = (used() - before) / (double) m;
        if (m < n && kind != null) System.out.println("[columns] the memory was full after " + m + " columns");
        keep[0] = first[0] = null;
        return b;
    }

    /** As LevelChunk.replaceWithPacketData does for a client. */
    private static ProtoChunk receive(ProtoChunk c, FriendlyByteBuf buf) {
        buf.readerIndex(0);
        LevelChunkSection[] s = c.getSections();
        for (int i = 0; i < s.length; i++) {
            LevelChunkSection own = s[i] instanceof SharedSection h ? h.own() : s[i];
            own.read(buf);
            s[i] = s[i] instanceof SharedSection h ? h.shared(own) : own;
        }
        return c;
    }

    /** The light engine keeps a record for each section that is not air. */
    private static double light(int ground, int sea) {
        return light(ground, sea, false);
    }

    private static double light(int ground, int sea, boolean game) {
        int n = game ? 9 : 15; // columns square
        Map<ChunkPos, ProtoChunk> all = new HashMap<>();
        for (int i = 0; i < n * n; i++) {
            ChunkPos p = new ChunkPos(i % n, i / n);
            ProtoChunk c = column(p, ground - sea);
            LevelChunkSection[] s = c.getSections();
            for (int k = c.getSectionIndex(ground - sea); k < c.getSectionIndex(ground); k++)
                if (s[k] instanceof SharedSection h) s[k] = h.of(Blocks.WATER.defaultBlockState());
            c.initializeLightSources();
            all.put(p, c);
        }
        LightChunkGetter g = new LightChunkGetter() {
            @Override
            public LightChunk getChunkForLighting(int x, int z) {
                return all.get(new ChunkPos(x, z));
            }

            @Override
            public BlockGetter getLevel() {
                return all.get(new ChunkPos(0, 0));
            }
        };
        long before = used(), t = System.nanoTime();
        LevelLightEngine light = new LevelLightEngine(g, true, true);
        for (ProtoChunk c : all.values()) {
            if (game) {
                for (int k = 0; k < c.getSectionsCount(); k++)
                    if (!c.getSection(k).hasOnlyAir()) light.updateSectionStatus(net.minecraft.core.SectionPos.of(c.getPos(), c.getSectionYFromSectionIndex(k)), false);
            } else LightCheck.report(light, c);
            light.setLightEnabled(c.getPos(), true);
            light.propagateLightSources(c.getPos());
        }
        light.runLightUpdates();
        double ms = (System.nanoTime() - t) / 1e6 / (n * n);
        double b = (used() - before) / (double) (n * n);
        System.out.printf("[columns] light%s, %s at %,d: %.1f kB a column (%d x %d columns, %d sections with blocks each), %.1f ms each%n", game ? " as the game does it" : "", sea > 0 ? "sea of " + sea + " blocks" : "ground", ground, b / 1000, n, n, column(new ChunkPos(0, 0), ground).getSectionIndex(ground), ms);
        if (light.getRawBrightness(new BlockPos(100, ground, 100), 0) != 15) System.out.println("[columns] and it is dark on the ground");
        return b;
    }
}
