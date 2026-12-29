package cubicproof.rock;

import com.github.xandergos.terraindiffusionmc.cubic.SharedSection;
import cubicproof.LightCheck;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunkSection;

import java.util.HashSet;
import java.util.Set;

/** -Dtd.check=stone: the rock of the second proof, made without a game: how long a section takes, whether it is the same when made twice, how many kinds it holds by depth. */
public final class StoneCheck {
    public static void main(String[] a) {
        LevelChunkSection[] s = new LevelChunkSection[1];
        SharedSection.fill(LightCheck.FACTORY, s);
        LevelChunkSection standIn = s[0];
        int wrong = 0;
        for (int from : new int[]{-5, -20, -100, -300, -625}) {
            long t = System.nanoTime();
            Set<BlockState> kinds = new HashSet<>();
            int one = 0, n = 60;
            for (int i = 0; i < n; i++) {
                MadeRock m = Stone.make(LightCheck.FACTORY, standIn, i / 10 * 7 - 20, from - i % 10, i / 10 * 3);
                if (!Stone.is(m, i / 10 * 7 - 20, from - i % 10, i / 10 * 3)) wrong++;
                BlockState b = m.getBlockState(0, 0, 0);
                if (!m.maybeHas(x -> x != b)) one++;
                for (int k = 0; k < 4096; k++) kinds.add(m.getBlockState(k & 15, k >> 8, k >> 4 & 15));
            }
            System.out.printf("[rock] sections %d to %d: %d of %d of one kind, %d kinds in all, e.g. %s%n", from, from - 9, one, n, kinds.size(), kinds.stream().limit(6).map(k -> k.getBlock().getDescriptionId().replaceAll(".*\\.", "")).toList());
        }
        System.out.printf("[rock] %d sections, %.2f ms each, %d wrong%n", Stone.COUNT.get(), Stone.NANOS.get() / 1e6 / Stone.COUNT.get(), wrong);
    }
}
