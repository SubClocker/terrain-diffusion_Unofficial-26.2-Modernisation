package cubicproof;

import com.github.xandergos.terraindiffusionmc.cubic.SharedSection;
import com.github.xandergos.terraindiffusionmc.cubic.WidePos;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.LevelHeightAccessor;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.chunk.DataLayer;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.level.chunk.ProtoChunk;
import net.minecraft.world.level.chunk.UpgradeData;
import net.minecraft.world.level.chunk.storage.SerializableChunkData;

import java.util.ArrayList;
import java.util.List;
import java.util.SplittableRandom;

/**
 * -Dtd.check=save: random columns, made hard on purpose (short runs of rock, water and air, a biome that changes in the middle, sections
 * of several blocks, light here and there), saved as the game's own loop does it and put together again. Every section must come back
 * with the same blocks, biomes and light; a column of plain rock must need only a handful of entries.
 */
final class SaveCheck {
    private static final LevelHeightAccessor TALL = LevelHeightAccessor.create(WidePos.MIN_Y, WidePos.HEIGHT);
    private static final Block[] KINDS = {Blocks.AIR, Blocks.AIR, Blocks.DEEPSLATE, Blocks.DEEPSLATE, Blocks.WATER, Blocks.STONE};

    static void main(String[] a) {
        WidePos.on = true;
        int columns = Integer.getInteger("n", 400), wrong = 0, entries = 0, lights = 0, all = 0;
        for (int n = 0; n < columns; n++) {
            SplittableRandom r = new SplittableRandom(n);
            int mean = 1 + r.nextInt(n % 4 == 0 ? 300 : 4), k = 0, p = r.nextInt(4);
            boolean border = r.nextBoolean();
            ProtoChunk c = new ProtoChunk(new ChunkPos(n, 0), UpgradeData.EMPTY, TALL, LightCheck.FACTORY, null);
            int one = r.nextInt(3), change = r.nextInt(-3_000, 3_000), other = r.nextInt(3);
            c.fillBiomesFromNoise((x, y, z, s) -> LightCheck.BIOMES.get(border ? x + (y > change ? z : 0) & 1 : y > change ? other : one), null);
            LevelChunkSection[] s = c.getSections();
            for (int i = 0; i < s.length; i++) {
                if (r.nextInt(mean) == 0) k = r.nextInt(KINDS.length);
                if (s[i] instanceof SharedSection h) s[i] = h.of(KINDS[k].defaultBlockState());
                if (r.nextInt(200) < p) c.setBlockState(new BlockPos(c.getPos().getMinBlockX() + r.nextInt(16), (c.getSectionYFromSectionIndex(i) << 4) + r.nextInt(16), r.nextInt(16)), Blocks.GOLD_BLOCK.defaultBlockState(), 0);
            }
            DataLayer[] light = new DataLayer[s.length];
            List<SerializableChunkData.SectionData> list = new ArrayList<>();
            for (int i = 0; i < s.length; i++) {
                if (r.nextInt(100) < p) light[i] = new DataLayer(5);
                var d = new SerializableChunkData.SectionData(c.getSectionYFromSectionIndex(i), s[i].copy(), light[i], null);
                if (!SharedSection.save(list, d)) list.add(d);
            }
            // written to the file and read from it, every section is one of its own
            LevelChunkSection[] back = new LevelChunkSection[s.length];
            DataLayer[] lit = new DataLayer[s.length];
            for (var d : list) {
                int i = c.getSectionIndexFromSectionY(d.y());
                if (back[i] != null) wrong++;
                back[i] = d.chunkSection() instanceof SharedSection h ? h.own() : d.chunkSection();
                lit[i] = d.blockLight();
            }
            SharedSection.fill(LightCheck.FACTORY, back);
            for (int i = 0; i < s.length; i++) {
                if (light[i] != lit[i]) wrong++;
                if (light[i] != null) lights++;
                boolean same = true;
                boolean plain = s[i] instanceof SharedSection && back[i] instanceof SharedSection;
                if (s[i] instanceof SharedSection != back[i] instanceof SharedSection) same = false;
                for (int q = 0; q < 4096 && same; q += plain ? 4096 : 1) same = s[i].getBlockState(q & 15, q >> 8, q >> 4 & 15) == back[i].getBlockState(q & 15, q >> 8, q >> 4 & 15);
                for (int q = 0; q < 64 && same; q++) same = s[i].getNoiseBiome(q & 3, q >> 4, q >> 2 & 3) == back[i].getNoiseBiome(q & 3, q >> 4, q >> 2 & 3);
                if (!same) wrong++;
            }
            entries += list.size();
            all += s.length;
        }
        ProtoChunk c = ColumnCheck.column(new ChunkPos(0, 0), 0);
        List<SerializableChunkData.SectionData> list = new ArrayList<>();
        for (int i = 0; i < c.getSectionsCount(); i++) {
            var d = new SerializableChunkData.SectionData(c.getSectionYFromSectionIndex(i), c.getSection(i).copy(), null, null);
            if (!SharedSection.save(list, d)) list.add(d);
        }
        WidePos.on = false;
        System.out.printf("[save] %d hard columns: %,d entries for %,d sections, %,d with light, %d wrong%n", columns, entries, all, lights, wrong);
        System.out.println("[save] a column of rock with its ground at 0: " + list.size() + " entries instead of " + c.getSectionIndex(0));
        Proof.compared(all, 1, "sections");
        Proof.compared(lights, 1, "sections with light");
        System.out.println("[save] RESULT " + (wrong == 0 && list.size() < 8 ? "pass" : "NOT OK"));
    }
}
