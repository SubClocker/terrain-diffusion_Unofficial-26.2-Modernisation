package cubicproof;

import com.github.xandergos.terraindiffusionmc.cubic.SharedSection;
import com.github.xandergos.terraindiffusionmc.cubic.WidePos;
import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.LevelHeightAccessor;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.level.chunk.LightChunk;
import net.minecraft.world.level.chunk.LightChunkGetter;
import net.minecraft.world.level.chunk.PalettedContainer;
import net.minecraft.world.level.chunk.ProtoChunk;
import net.minecraft.world.level.chunk.UpgradeData;
import net.minecraft.world.level.lighting.LevelLightEngine;

import java.util.HashMap;
import java.util.Map;

/**
 * -Dtd.check=table: what one loaded column holds in memory, in an ordinary world, at scale 8 and at true size, the last as the game
 * would hold it and as this trial does. Sections of one block are in the small form that a saved world has after loading; a freshly
 * made one holds 2 kB more for each until then, so "before" is the best the game can do. Every case with the same squares of columns, 9 x 9 and 15 x 15: their difference is the
 * column in the middle, without the edge of the square.
 */
final class MemTable {
    private record Case(String name, int minY, int height, int ground, int sea, boolean ours) {
    }

    private static final int[] SIDE = {9, 15};

    static void main(String[] a) {
        int m = WidePos.MIN_Y, h = WidePos.HEIGHT;
        Case[] all = {
                new Case("ordinary world, land", -64, 384, 70, 0, false),
                new Case("ordinary world, sea of 30", -64, 384, 62, 30, false),
                new Case("scale 8, land", -784, 2816, 70, 0, false),
                new Case("scale 8, high mountains", -784, 2816, 1900, 0, false),
                new Case("scale 8, sea of 102", -784, 2816, 0, 102, false),
                new Case("true size, land, before", m, h, 0, 0, false),
                new Case("true size, land, after", m, h, 0, 0, true),
                new Case("true size, high mountains, before", m, h, 8_000, 0, false),
                new Case("true size, high mountains, after", m, h, 8_000, 0, true),
                new Case("true size, deep sea, before", m, h, 0, 10_900, false),
                new Case("true size, deep sea, after", m, h, 0, 10_900, true)};
        String only = System.getProperty("td.table", "");
        for (Case c : all) {
            if (!c.name.contains(only)) continue;
            WidePos.on = c.height == h;
            blocks(c, 3, false);
            double[] full = {blocks(c, SIDE[0], false), blocks(c, SIDE[1], false)}, half = {blocks(c, SIDE[0], true), blocks(c, SIDE[1], true)}, light = {light(c, SIDE[0]), light(c, SIDE[1])};
            System.out.printf("[table] %s | blocks %.1f %.1f | half-made %.1f %.1f | light %.1f %.1f | middle: blocks %.1f, half-made %.1f, light %.1f kB%n", c.name, full[0], full[1], half[0], half[1], light[0], light[1],
                    middle(full), middle(half), middle(light));
        }
        WidePos.on = false;
        System.out.println("[table] done");
    }

    /** The cost of one more column, without the edge: total = a n^2 + b n. */
    private static double middle(double[] perColumn) {
        double n0 = SIDE[0], n1 = SIDE[1], t0 = perColumn[0] * n0 * n0, t1 = perColumn[1] * n1 * n1;
        return (t1 / n1 - t0 / n0) / (n1 - n0);
    }

    /** One column with 24 layers of mixed ground on top, as the other checks have it; empty = only its frame, as the half-made ones around the view. */
    private static ProtoChunk column(Case c, ChunkPos pos, boolean empty) {
        LevelHeightAccessor at = LevelHeightAccessor.create(c.minY, c.height);
        ProtoChunk p = new ProtoChunk(pos, UpgradeData.EMPTY, at, LightCheck.FACTORY, null);
        LevelChunkSection[] s = p.getSections();
        if (!c.ours) for (int i = 0; i < s.length; i++) if (s[i] instanceof SharedSection) s[i] = new LevelChunkSection(LightCheck.FACTORY);
        if (empty) return p;
        int floor = c.ground - c.sea;
        for (int i = 0; i < s.length; i++) {
            int y = p.getSectionYFromSectionIndex(i) << 4;
            BlockState b = y + 16 <= floor - 32 ? Blocks.DEEPSLATE.defaultBlockState() : y >= floor && y + 16 <= c.ground ? Blocks.WATER.defaultBlockState() : null;
            if (b != null) {
                if (s[i] instanceof SharedSection h) s[i] = h.of(b);
                else s[i] = new LevelChunkSection(new PalettedContainer<>(b, LightCheck.FACTORY.blockStatesStrategy()), s[i].getBiomes().copy());
            }
        }
        BlockPos.MutableBlockPos q = new BlockPos.MutableBlockPos();
        for (int y = Math.max(c.minY, Math.floorDiv(floor - 32, 16) * 16); y < floor; y++) for (int k = 0; k < 256; k++)
            p.setBlockState(q.set(pos.getMinBlockX() + (k & 15), y, pos.getMinBlockZ() + (k >> 4)), (y < floor - 24 ? Blocks.DEEPSLATE : k % 7 == 0 ? Blocks.DIRT : k % 11 == 0 ? Blocks.GRAVEL : Blocks.STONE).defaultBlockState(), 0);
        if (c.sea > 0) for (int y = floor; y < c.ground; y++) { // the water that fills no whole section, at the floor and at the surface
            if (y >= Math.ceilDiv(floor, 16) * 16 && y < Math.floorDiv(c.ground, 16) * 16) continue;
            for (int k = 0; k < 256; k++) p.setBlockState(q.set(pos.getMinBlockX() + (k & 15), y, pos.getMinBlockZ() + (k >> 4)), Blocks.WATER.defaultBlockState(), 0);
        }
        return p;
    }

    private static double blocks(Case c, int n, boolean empty) {
        Object[] keep = new Object[n * n];
        long before = used();
        for (int i = 0; i < keep.length; i++) keep[i] = column(c, new ChunkPos(i % n, i / n), empty);
        double b = (used() - before) / 1000.0 / keep.length;
        if (keep[0] == null) throw new IllegalStateException();
        return b;
    }

    private static double light(Case c, int n) {
        Map<ChunkPos, ProtoChunk> all = new HashMap<>();
        // the light needs only the blocks: rock shared where it can be, so that the check itself stays small
        Case small = new Case(c.name, c.minY, c.height, c.ground, c.sea, true);
        for (int i = 0; i < n * n; i++) {
            ChunkPos p = new ChunkPos(i % n, i / n);
            ProtoChunk q = column(small, p, false);
            q.initializeLightSources();
            all.put(p, q);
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
        long before = used();
        LevelLightEngine light = new LevelLightEngine(g, true, true);
        for (ProtoChunk q : all.values()) {
            if (c.ours) LightCheck.report(light, q);
            else for (int k = 0; k < q.getSectionsCount(); k++)
                if (!q.getSection(k).hasOnlyAir()) light.updateSectionStatus(SectionPos.of(q.getPos(), q.getSectionYFromSectionIndex(k)), false);
            light.setLightEnabled(q.getPos(), true);
            light.propagateLightSources(q.getPos());
        }
        light.runLightUpdates();
        double b = (used() - before) / 1000.0 / (n * n);
        int x = n * 8;
        if (light.getRawBrightness(new BlockPos(x, c.ground, x), 0) != 15) System.out.println("[table] and it is dark on the ground: " + c.name);
        return b;
    }

    private static long used() {
        long best = Long.MAX_VALUE;
        for (int i = 0; i < 3; i++) {
            System.gc();
            best = Math.min(best, Runtime.getRuntime().totalMemory() - Runtime.getRuntime().freeMemory());
        }
        return best;
    }
}
