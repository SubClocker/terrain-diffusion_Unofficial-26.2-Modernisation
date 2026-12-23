package com.github.xandergos.terraindiffusionmc.client.surf;

/**
 * A river at the sea's height that runs out into it (a delta's arm): its look must change to the sea's step by step along
 * its own water, not across the land beside it, and every column of water must know how much of the sea's waves come to it.
 *
 * <p>The sea lies west of x 0; a spit three blocks wide parts a lagoon from an arm; a second arm runs a block higher; a brook
 * two blocks wide comes down to the sea's height eight blocks before the coast.
 */
public final class RiverMouthCheck {
    private static int failed;

    private static boolean arm(int x, int z) { return x >= 0 && z >= -6 && z < 6; }
    private static boolean lagoon(int x, int z) { return x >= 30 && x < 60 && z >= 9 && z < 40; }
    private static boolean high(int x, int z) { return x >= 0 && z >= -40 && z < -30; }

    private static boolean brook(int x, int z) { return x >= 0 && z >= 60 && z < 62; }

    public static void main(String[] a) {
        int n = SurfField.N, ox = -n / 2, oz = -n / 2;
        float[] ground = new float[n * n];
        for (int k = 0; k < n * n; k++) {
            int x = ox + k % n, z = oz + k / n;
            ground[k] = (x < 0 ? Math.max(-9, x / 8 - 1) : arm(x, z) || lagoon(x, z) || brook(x, z) && x < 8 ? -2 : 3) + 0.111f;
        }
        SurfField f = new SurfField(ox, oz, ground, new SurfField.Sea(1.5, 8, 0, 6, 9.81, 3.75), null, 0.8, 0, 0, 100);
        RiverSurface r = new RiverSurface(-RiverSurface.N / 2, -RiverSurface.N / 2, (x, z, o) -> {
            boolean up = high(x, z);
            if (!arm(x, z) && !up && !brook(x, z)) return false;
            o.dx = -1;
            o.dz = 0;
            o.speed = 0.5f;
            o.level = up || brook(x, z) && x >= 8 ? 64 : 63;
            o.ground = o.level - 2;
            o.flood = 1;
            return true;
        }, 1, 1, f, 20, 62);
        say("the sea's own water is no river's", at(r, -3, 0, 2) == 0 && at(r, 45, 20, 2) == 0);
        say("a river ends as the sea", at(r, 0, 0, 2) < 0.02);
        boolean grows = true;
        for (int x = 1; x < 20; x++) grows &= at(r, x, 0, 2) >= at(r, x - 1, 0, 2) && at(r, x, 0, 2) - at(r, x - 1, 0, 2) < 0.14;
        say("no step along its last blocks", grows);
        say("and is all river from twelve blocks on", at(r, 13, 0, 2) == 1 && at(r, 13, 5, 2) == 1);
        say("a lagoon behind a spit changes nothing", at(r, 45, 5, 2) == 1);
        say("nor does the sea before a river that stands higher", at(r, 0, -35, 2) == 1);
        say("a brook two blocks wide: the same, over the blocks it has", at(r, 0, 60, 2) < 0.02 && at(r, 7, 61, 2) > 0.5 && at(r, 7, 61, 2) < 1 && at(r, 8, 60, 2) == 1);
        say("its last step down is a fall", r.falls.stream().anyMatch(e -> r.ox + e[0] == 8 && r.oz + e[1] == 60 && e[5] == 1));
        double out = at(r, -20, 0, 0), in = at(r, 3, 0, 0), up = at(r, 40, 0, 0), pond = at(r, 45, 20, 0);
        System.out.printf("waves that come there: sea %.2f, mouth %.2f, 40 blocks up %.2f, lagoon %.2f%n", out, in, up, pond);
        say("the waves are told in running water too, fewer inland", out > in && in > up && up < 0.35 && pond < 0.1);
        boolean sheet = false;
        for (int x = 0; x < 12; x++) for (int z = -6; z < 6; z++) sheet |= at(r, x, z, 1) >= 1 && at(r, x, z, 2) > 0;
        say("under the breakers' sheet no river's surface", !sheet);
        if (failed > 0) System.exit(1);
    }

    private static float at(RiverSurface r, int x, int z, int what) {
        return r.sea[((z - r.oz) * RiverSurface.N + x - r.ox) * 4 + what];
    }

    private static void say(String what, boolean ok) {
        System.out.println((ok ? "PASS " : "FAIL ") + what);
        if (!ok) failed++;
    }
}
