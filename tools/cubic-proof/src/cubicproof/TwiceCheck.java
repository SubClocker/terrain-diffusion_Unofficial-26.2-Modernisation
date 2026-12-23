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
    static void main(String[] a) {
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
        System.out.printf("[save] shared sections after %d changes to sections made from them: %d times one of them changed%n", tried, wrong);
    }
}
