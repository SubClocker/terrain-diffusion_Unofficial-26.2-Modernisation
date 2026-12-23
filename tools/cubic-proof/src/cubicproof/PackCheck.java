package cubicproof;

import com.github.xandergos.terraindiffusionmc.cubic.WidePos;
import com.github.xandergos.terraindiffusionmc.mixin.cubic.BlockPosWideMixin;
import com.github.xandergos.terraindiffusionmc.mixin.cubic.SectionPosWideMixin;

import java.util.SplittableRandom;

/** The wide packing alone, without a game: every place in range comes back, and nothing outside lands on a place in range. */
public class PackCheck {
    static final int X = WidePos.NX / 2, Z = WidePos.NZ / 2, Y0 = 11_136, Y1 = 1_447 * 16 - Y0;

    static boolean inside(int x, int y, int z) {
        return x >= -X && x < X && z >= -Z && z < Z && y >= -Y0 && y < Y1;
    }

    static boolean valid(long k) {
        return inside(WidePos.x(k), WidePos.y(k), WidePos.z(k));
    }

    /** Switched off, the hooks give the same numbers as the game's own class (here untouched, as no loader runs). */
    static void usual(SplittableRandom r, int n) {
        long bad = 0;
        var dirs = net.minecraft.core.Direction.values();
        for (int i = 0; i < n; i++) {
            int x = i % 4 == 0 ? r.nextInt() : r.nextInt(-30_000_000, 30_000_001), z = i % 4 == 0 ? r.nextInt() : r.nextInt(-30_000_000, 30_000_001), y = i % 3 == 0 ? r.nextInt() : r.nextInt(-2_100, 2_100);
            long k = net.minecraft.core.BlockPos.asLong(x, y, z), any = i % 2 == 0 ? k : r.nextLong();
            var d = dirs[r.nextInt(6)];
            int a = r.nextInt(-40, 41), b = r.nextInt(-40, 41), c = r.nextInt(-40, 41);
            if (BlockPosWideMixin.asLong(x, y, z) != k || BlockPosWideMixin.getX(any) != net.minecraft.core.BlockPos.getX(any) || BlockPosWideMixin.getY(any) != net.minecraft.core.BlockPos.getY(any)
                    || BlockPosWideMixin.getZ(any) != net.minecraft.core.BlockPos.getZ(any) || BlockPosWideMixin.offset(any, d) != net.minecraft.core.BlockPos.offset(any, d)
                    || BlockPosWideMixin.offset(any, a, b, c) != net.minecraft.core.BlockPos.offset(any, a, b, c)
                    || SectionPosWideMixin.blockToSection(any) != net.minecraft.core.SectionPos.blockToSection(any)) bad++;
        }
        System.out.printf("switched off, against the game's own class: %,d positions, %d different%n", n, bad);
    }

    public static void main(String[] a) {
        SplittableRandom r = new SplittableRandom(7);
        int[] ex = {-X, -X + 1, -1, 0, 1, X - 1}, ez = {-Z, -Z + 1, -1, 0, 1, Z - 1}, ey = {-Y0, -Y0 + 15, WidePos.MIN_Y, -1, 0, 15, WidePos.MAX_Y, Y1 - 1};
        int n = Integer.getInteger("n", 20_000_000);
        long bad = 0, steps = 0, out = 0;
        for (int i = 0; i < n; i++) {
            int x = i % 8 == 0 ? ex[r.nextInt(6)] : r.nextInt(-X, X), z = i % 8 < 2 ? ez[r.nextInt(6)] : r.nextInt(-Z, Z), y = i % 4 == 0 ? ey[r.nextInt(8)] : r.nextInt(-Y0, Y1);
            long k = WidePos.pack(x, y, z);
            if (WidePos.x(k) != x || WidePos.y(k) != y || WidePos.z(k) != z || (k & 15) != (y & 15)) bad++;
            int d = r.nextInt(6), dx = d == 0 ? 1 : d == 1 ? -1 : 0, dy = d == 2 ? 1 : d == 3 ? -1 : 0, dz = d == 4 ? 1 : d == 5 ? -1 : 0;
            if (inside(x + dx, y + dy, z + dz)) {
                steps++;
                if (WidePos.step(k, dx, dy, dz) != WidePos.pack(x + dx, y + dy, z + dz)) bad++;
            }
            // anything outside
            int ox = r.nextInt(-30_000_000, 30_000_000), oz = r.nextInt(-30_000_000, 30_000_000), oy = r.nextInt(3) == 0 ? r.nextInt(-20_000_000, 20_000_000) : r.nextInt(-40_000, 40_000);
            if (!inside(ox, oy, oz)) {
                out++;
                if (WidePos.pack(ox, oy, oz) != WidePos.NOWHERE) bad++;
            }
        }
        usual(r, n);
        System.out.printf("%,d places, %,d steps, %,d places outside: %d wrong%n", n, steps, out, bad);
        for (long k : new long[]{Long.MAX_VALUE, Long.MIN_VALUE, Long.MAX_VALUE - 1, Long.MIN_VALUE + 1, -1, 0, 1})
            System.out.printf("number %d is x %d y %d z %d: %s%n", k, WidePos.x(k), WidePos.y(k), WidePos.z(k), valid(k) ? "a place" : "no place");
        // the game's packing for comparison
        System.out.println("steps that leave the range upwards by one section: " + (valid(WidePos.pack(5, Y1 - 1, 5) + 1) ? "land on a place" : "no place") + "; downwards: " + (valid(WidePos.pack(5, -Y0, 5) - 1) ? "land on a place" : "no place"));
    }
}
