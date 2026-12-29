package cubicproof;

import com.github.xandergos.terraindiffusionmc.world.TerrainDiffusionDensityFunction;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;

/** A place on a river's bank to look from: nothing within 6 blocks of the eye but the ground, no leaves for 12 blocks in the direction of the picture. */
final class Bank {
    /** x, y of the eye, z, turn, tilt; null when there is none within 160 blocks. */
    static double[] find(ServerLevel l, int x, int z) {
        int[] rows = new int[3];
        double[] bank = null;
        double best = 1e9;
        for (int i = -160; i <= 160; i += 2) for (int j = -160; j <= 160; j += 2) {
            if (i * i + j * j >= best || !l.hasChunk(x + i >> 4, z + j >> 4) || water(x + i, z + j)) continue;
            int wx = 0, wz = 0, n = 0;
            for (int a = 0; a < 32; a++) for (int d = 3; d <= 24; d += 7) {
                int p = (int) Math.round(Math.cos(a * Math.PI / 16) * d), q = (int) Math.round(Math.sin(a * Math.PI / 16) * d);
                if (water(x + i + p, z + j + q)) {
                    n++;
                    wx += p;
                    wz += q;
                }
            }
            if (n < 30 || n > 80) continue;
            TerrainDiffusionDensityFunction.column(x + i, z + j, rows);
            double eye = rows[0] + 2.6, turn = Math.atan2(-wx, wz) + Math.toRadians(35);
            if (!free(l, x + i, eye, z + j, turn)) continue;
            best = i * i + j * j;
            bank = new double[]{x + i, rows[0] + 1.0, z + j, Math.toDegrees(turn), 8};
        }
        return bank;
    }

    private static boolean water(int x, int z) {
        return com.github.xandergos.terraindiffusionmc.world.RiverWater.surface(x, z) != Integer.MIN_VALUE;
    }

    private static boolean free(ServerLevel l, int x, double eye, int z, double turn) {
        for (int a = 0; a < 16; a++) for (int d = 1; d <= 6; d++) if (!open(l, x + 0.5 + Math.cos(a * Math.PI / 8) * d, eye, z + 0.5 + Math.sin(a * Math.PI / 8) * d)) return false;
        for (int d = 0; d <= 12; d++) for (int side = -3; side <= 3; side++) {
            double way = turn + side * 0.2;
            if (!open(l, x + 0.5 - Math.sin(way) * d, eye, z + 0.5 + Math.cos(way) * d)) return false;
        }
        return true;
    }

    /** No leaves and nothing else at the eye's height, just above and just below; grass and the ground itself lower down do no harm. */
    private static boolean open(ServerLevel l, double x, double eye, double z) {
        for (int up = 0; up <= 2; up++) {
            BlockPos p = BlockPos.containing(x, eye + up, z);
            if (l.hasChunkAt(p) && !l.getBlockState(p).isAir()) return false;
        }
        return true;
    }

    private Bank() {
    }
}
