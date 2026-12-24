package com.github.xandergos.terraindiffusionmc.village;

import com.mojang.serialization.DataResult;
import java.nio.ByteBuffer;
import java.util.Random;
import net.minecraft.SharedConstants;
import net.minecraft.nbt.NbtOps;
import net.minecraft.nbt.Tag;
import net.minecraft.server.Bootstrap;

/** Self-checking test (run its main): what is written down with a chunk about its ways is read again as it was, at any height, and what is damaged is refused. */
public class ClearAirCheck {
    private static void check(String what, boolean ok) {
        if (!ok) throw new AssertionError("FAIL " + what);
        System.out.println("PASS " + what);
    }

    public static void main(String[] args) {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
        Random r = new Random(5);
        int wrong = 0, most = 0, cut = 0;
        for (int n = 0; n < 2000; n++) {
            int[] floor = n % 5 == 0 ? null : new int[256];
            long[] shut = n % 3 == 0 && floor != null ? null : new long[]{r.nextLong(), 0, -1, r.nextLong()};
            int y = r.nextInt(200_000) - 100_000;
            if (floor != null) for (int i = 0; i < 256; i++) floor[i] = r.nextInt(3) == 0 ? Integer.MIN_VALUE : y + r.nextInt(1 << n % 12);
            ClearAir a = new ClearAir(floor, shut);
            Tag saved = ClearAir.CODEC.encodeStart(NbtOps.INSTANCE, a).getOrThrow();
            ClearAir b = ClearAir.CODEC.parse(NbtOps.INSTANCE, saved).getOrThrow();
            for (int i = 0; i < 256; i++) if (b.floor(i & 15, i >> 4) != a.floor(i & 15, i >> 4) || b.shut(i & 15, i >> 4) != a.shut(i & 15, i >> 4)) wrong++;
            if (a.ways() != b.ways()) wrong++;
            ByteBuffer w = ClearAir.write(a);
            most = Math.max(most, w.remaining());
            DataResult<ClearAir> half = ClearAir.read(ByteBuffer.wrap(w.array(), 0, w.remaining() / 2));
            if (half.result().isEmpty()) cut++;
        }
        check("read as written: " + wrong + " columns differ, at most " + most + " bytes", wrong == 0);
        check("refused when half of it is missing: " + cut + " of 2000", cut == 2000);
        System.out.println("ClearAirCheck passed");
    }
}
