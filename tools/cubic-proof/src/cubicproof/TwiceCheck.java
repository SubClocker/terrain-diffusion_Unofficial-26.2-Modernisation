package cubicproof;

import com.github.xandergos.terraindiffusionmc.cubic.SharedSection;
import com.github.xandergos.terraindiffusionmc.cubic.WidePos;
import io.netty.buffer.Unpooled;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunkSection;

/**
 * -Dtd.check=twice: a section of a column's own that comes from a shared one is read from a packet, written to and copied; the shared
 * one, which all columns of both sides hold, must stay what it is. (It did not: the game's copy of a container of one block keeps the
 * same palette, and reading a packet changes that. A column sent a second time turned the rock of the whole world into air.)
 */
final class TwiceCheck {
    static void main(String[] a) throws ReflectiveOperationException {
        WidePos.on = true;
        LevelChunkSection[] column = new LevelChunkSection[3];
        SharedSection.fill(LightCheck.FACTORY, column);
        SharedSection air = (SharedSection) column[0];
        Block[] kinds = {Blocks.AIR, Blocks.DEEPSLATE, Blocks.WATER, Blocks.STONE};
        int wrong = 0, tried = 0;
        for (Block from : kinds) for (Block to : kinds) for (int way = 0; way < 4; way++) {
            SharedSection h = air.of(from.defaultBlockState());
            BlockState b = to.defaultBlockState();
            LevelChunkSection own = h.own();
            switch (way) {
                case 0 -> {
                    FriendlyByteBuf buf = new FriendlyByteBuf(Unpooled.buffer());
                    air.of(b).write(buf);
                    own.read(buf);
                }
                case 1 -> {
                    for (int i = 0; i < 4096; i++) own.setBlockState(i & 15, i >> 8, i >> 4 & 15, b);
                }
                case 2 -> own.getStates().set(3, 4, 5, b);
                default -> own.setBlockState(1, 2, 3, b, false);
            }
            tried++;
            boolean good = way >= 2 || own.getBlockState(9, 9, 9) == b;
            for (Block k : kinds) for (int i = 0; i < 4096; i += 7) good &= air.of(k.defaultBlockState()).getBlockState(i & 15, i >> 8, i >> 4 & 15) == k.defaultBlockState();
            if (!good) {
                wrong++;
                System.out.println("[save] way " + way + ": " + from + " read as " + to + ", now the shared one of " + from + " holds " + h.getBlockState(9, 9, 9).getBlock());
                FriendlyByteBuf buf = new FriendlyByteBuf(Unpooled.buffer()); // put right again for the next one
                buf.writeShort(4096);
                buf.writeShort(0);
                own.getStates().set(0, 0, 0, from.defaultBlockState());
            }
        }
        System.out.printf("[save] shared sections: found changed by their own guard %d times%n", SharedSection.BROKEN.get());
        biomes(air);
        guard(air);
        System.out.printf("[save] shared sections after %d changes to sections made from them: %d times one of them changed%n", tried, wrong);
    }

    /** The same for the biomes, which all sections of a column and all columns of a biome share: one biome, and a border of two. */
    private static void biomes(SharedSection air) {
        var kinds = LightCheck.BIOMES;
        int wrong = 0, tried = 0;
        for (boolean border : new boolean[]{false, true}) for (int from = 0; from < 3; from++) for (int to = 0; to < 3; to++) for (int way = 0; way < 5; way++) {
            int f = from, t = to;
            LevelChunkSection plain = new LevelChunkSection(LightCheck.FACTORY), other = new LevelChunkSection(LightCheck.FACTORY);
            plain.fillBiomesFromNoise((x, y, z, s) -> kinds.get(border ? (x & 3) < 2 ? f : (f + 1) % 3 : f), null, 0, 0, 0);
            other.fillBiomesFromNoise((x, y, z, s) -> kinds.get(t), null, 0, 0, 0);
            LevelChunkSection h = air.shared(plain, null);
            if (!(h instanceof SharedSection shared)) throw new IllegalStateException("not shared");
            LevelChunkSection own = shared.own();
            FriendlyByteBuf buf = new FriendlyByteBuf(Unpooled.buffer());
            switch (way) {
                case 0 -> {
                    other.write(buf);
                    own.read(buf);
                }
                case 1 -> {
                    other.getBiomes().write(buf);
                    own.readBiomes(buf);
                }
                case 2 -> own.fillBiomesFromNoise((x, y, z, s) -> kinds.get(t), null, 0, 0, 0);
                case 3 -> ((net.minecraft.world.level.chunk.PalettedContainer<net.minecraft.core.Holder<net.minecraft.world.level.biome.Biome>>) own.getBiomes()).set(1, 2, 3, kinds.get(t));
                default -> shared.getBiomes().recreate().set(1, 2, 3, kinds.get(t));
            }
            tried++;
            boolean good = true;
            for (int i = 0; i < 64; i++) good &= shared.getBiomes().get(i & 3, i >> 4, i >> 2 & 3) == kinds.get(border ? (i & 3) < 2 ? f : (f + 1) % 3 : f);
            if (!good) wrong++;
        }
        System.out.printf("[save] shared biomes after %d changes to sections made from them: %d times changed%n", tried, wrong);
    }

    /** Somebody changes the inside of a shared section all the same: nothing that is read, sent or saved may show it. */
    private static void guard(SharedSection air) throws ReflectiveOperationException {
        SharedSection rock = air.of(Blocks.ANDESITE.defaultBlockState());
        var data = net.minecraft.world.level.chunk.PalettedContainer.class.getDeclaredField("data");
        data.setAccessible(true);
        Object d = data.get(rock.getStates());
        var palette = d.getClass().getDeclaredField("palette");
        palette.setAccessible(true);
        Object one = palette.get(d);
        var value = one.getClass().getDeclaredField("value");
        value.setAccessible(true);
        value.set(one, Blocks.AIR.defaultBlockState());
        int before = SharedSection.BROKEN.get();
        FriendlyByteBuf buf = new FriendlyByteBuf(Unpooled.buffer());
        rock.write(buf);
        LevelChunkSection sent = new LevelChunkSection(LightCheck.FACTORY);
        sent.read(buf);
        var ops = net.minecraft.nbt.NbtOps.INSTANCE;
        var f = LightCheck.FACTORY;
        String saved = net.minecraft.world.level.chunk.PalettedContainer.codecRW(BlockState.CODEC, f.blockStatesStrategy(), f.defaultBlockState()).encodeStart(ops, rock.getStates()).getOrThrow().toString();
        // and a border of two biomes that is overwritten
        LevelChunkSection plain = new LevelChunkSection(LightCheck.FACTORY);
        plain.fillBiomesFromNoise((x, y, z, q) -> LightCheck.BIOMES.get((x & 3) < 2 ? 0 : 1), null, 0, 0, 0);
        SharedSection border = (SharedSection) air.shared(plain, null);
        Object inside = data.get(border.getBiomes());
        var storage = inside.getClass().getDeclaredField("storage");
        storage.setAccessible(true);
        ((net.minecraft.util.BitStorage) storage.get(inside)).set(5, 1 - ((net.minecraft.util.BitStorage) storage.get(inside)).get(5));
        int bad = 0, reports = SharedSection.BROKEN.get();
        var given = border.getBiomes();
        for (int i = 0; i < 64; i++) if (given.get(i & 3, i >> 4, i >> 2 & 3) != LightCheck.BIOMES.get((i & 3) < 2 ? 0 : 1)) bad++;
        System.out.println("[save] a border of biomes with one of 64 places changed: " + bad + " places wrong in what is given out, reported " + (SharedSection.BROKEN.get() - reports) + " times");
        System.out.println("[save] a shared section of andesite with air put into its inside: read " + rock.getBlockState(1, 2, 3).getBlock() + ", sent " + sent.getBlockState(1, 2, 3).getBlock() + ", saved " + saved
                + ", copied " + rock.own().getBlockState(1, 2, 3).getBlock() + "; reported " + (SharedSection.BROKEN.get() - before) + " times");
    }
}
