package cubicproof.cubes;

import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.level.chunk.PalettedContainerFactory;

import java.util.SplittableRandom;

/** The made-up land: a floor at y = -1, and in every cube three blocks that say which cube it is; one in sixteen is full of rubble. */
final class CubeLand {
    private static final Block[] MARK = {Blocks.STONE, Blocks.DIRT, Blocks.BRICKS, Blocks.GOLD_BLOCK, Blocks.IRON_BLOCK, Blocks.DIAMOND_BLOCK, Blocks.LAPIS_BLOCK, Blocks.EMERALD_BLOCK,
            Blocks.OBSIDIAN, Blocks.SANDSTONE, Blocks.NETHERRACK, Blocks.END_STONE, Blocks.PRISMARINE, Blocks.QUARTZ_BLOCK, Blocks.DEEPSLATE, Blocks.COAL_BLOCK};

    static long hash(int cx, int cy, int cz) {
        long h = cx * 0x9E3779B97F4A7C15L ^ cy * 0xC2B2AE3D27D4EB4FL ^ cz * 0x165667B19E3779F9L;
        h = (h ^ h >>> 30) * 0xBF58476D1CE4E5B9L;
        h = (h ^ h >>> 27) * 0x94D049BB133111EBL;
        return h ^ h >>> 31;
    }

    static BlockState mark(long h, int i) {
        return MARK[(int) (h >>> 8 + 4 * i & 15)].defaultBlockState();
    }

    static LevelChunkSection make(PalettedContainerFactory f, int cx, int cy, int cz) {
        LevelChunkSection s = new LevelChunkSection(f);
        long h = hash(cx, cy, cz);
        if (cy == -1) for (int k = 0; k < 256; k++) s.setBlockState(k & 15, 15, k >> 4, Blocks.STONE.defaultBlockState(), false);
        else if ((h & 15) == 0) {
            SplittableRandom r = new SplittableRandom(h);
            for (int k = 0; k < 1500; k++) s.setBlockState(r.nextInt(16), r.nextInt(16), r.nextInt(16), MARK[r.nextInt(16)].defaultBlockState(), false);
        }
        for (int i = 0; i < 3; i++) s.setBlockState(3 + 5 * i, 7, 12 - 4 * i, mark(h, i), false);
        return s;
    }

    /** Whether a section is the cube it stands for. */
    static boolean is(LevelChunkSection s, int cx, int cy, int cz) {
        long h = hash(cx, cy, cz);
        for (int i = 0; i < 3; i++) if (s.getBlockState(3 + 5 * i, 7, 12 - 4 * i) != mark(h, i)) return false;
        return true;
    }

    private CubeLand() {
    }
}
