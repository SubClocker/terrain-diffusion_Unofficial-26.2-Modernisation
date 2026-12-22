package com.github.xandergos.terraindiffusionmc.client.shader.waves;

/** The foam's look (td_photon_surf.glsl: td_foam) and the rivers' streaks (td_photon_river.glsl: td_river_streaks), word for word in Java, for the checks. */
final class FoamSample {
    /** The camera's block (cameraPositionInt), whose fraction is taken as 0. */
    final int cx, cz;

    FoamSample(int cx, int cz) {
        this.cx = cx;
        this.cz = cz;
    }

    private static int mix(int x, int y, int salt) {
        int h = x * 0x8da6b343 ^ y * 0xd8163841 ^ salt * 0xcb1ab31f;
        h = (h ^ (h >>> 15)) * 0x2c1b3c6d;
        h = (h ^ (h >>> 12)) * 0x297a2d39;
        return h ^ (h >>> 15);
    }

    static double hash(int x, int y, int salt) {
        return (mix(x, y, salt) & 0xffffff) / 16777215.0;
    }

    private static double lerp(double a, double b, double t) {
        return a + (b - a) * t;
    }

    static double step(double a, double b, double x) {
        double t = Math.max(0, Math.min(1, (x - a) / (b - a)));
        return t * t * (3 - 2 * t);
    }

    double noise(double x, double z, int k, int salt) {
        double qx = x * k, qz = z * k, ix = Math.floor(qx), iz = Math.floor(qz), u = qx - ix, v = qz - iz;
        int a = cx * k + (int) ix, b = cz * k + (int) iz;
        u = u * u * u * (u * (u * 6 - 15) + 10);
        v = v * v * v * (v * (v * 6 - 15) + 10);
        return lerp(lerp(hash(a, b, salt), hash(a + 1, b, salt), u), lerp(hash(a, b + 1, salt), hash(a + 1, b + 1, salt), u), v);
    }

    double patches(double x, double z, int shift, int salt) {
        int wx = cx >> shift, wz = cz >> shift;
        double qx = (cx - (wx << shift) + x) / (1 << shift), qz = (cz - (wz << shift) + z) / (1 << shift);
        double ix = Math.floor(qx), iz = Math.floor(qz), u = qx - ix, v = qz - iz;
        int a = wx + (int) ix, b = wz + (int) iz;
        u = u * u * (3 - 2 * u);
        v = v * v * (3 - 2 * v);
        return lerp(lerp(hash(a, b, salt), hash(a + 1, b, salt), u), lerp(hash(a, b + 1, salt), hash(a + 1, b + 1, salt), u), v);
    }

    double cells(double x, double z, double wx, double wz, int k, int salt) {
        double qx = x * k + wx, qz = z * k + wz, ix = Math.floor(qx), iz = Math.floor(qz), u = qx - ix, v = qz - iz, f1 = 8, f2 = 8;
        int a = cx * k + (int) ix, b = cz * k + (int) iz;
        for (int j = -1; j <= 1; j++) {
            for (int i = -1; i <= 1; i++) {
                int h = mix(a + i, b + j, salt);
                double rx = i + (h & 0xffff) / 65535.0 - u, rz = j + (h >>> 16) / 65535.0 - v, d = rx * rx + rz * rz;
                if (d < f1) {
                    f2 = f1;
                    f1 = d;
                } else if (d < f2) f2 = d;
            }
        }
        return Math.sqrt(f2) - Math.sqrt(f1);
    }

    /** td_foam: the cover at (x, z) blocks from the camera's block for a mean cover of density. */
    double foam(double x, double z, double density, double footprint) {
        double n1 = noise(x, z, 1, 61), n2 = noise(x, z, 1, 66), n3 = noise(x, z, 3, 62), near = 1 - step(0.04, 0.22, footprint);
        double large = 0.55 * patches(x, z, 2, 58) + 0.45 * patches(x + 0.5 * n1, z + 0.5 * n2, 1, 59);
        double d = Math.max(0, Math.min(1, density * (0.16 + 0.55 * lerp(n1, n3, 0.35) + 1.5 * step(0.25, 0.80, large))));
        d = lerp(d, 1, step(0.82, 1, density));
        d *= lerp(step(0.18, 0.62, n3 * 0.6 + n1 * 0.4), 1, step(0.15, 0.6, d));
        double wx = n1 * 1.5 + 0.55 * n3, wz = n2 * 1.5 + 0.55 * noise(x, z, 2, 67);
        double e = cells(x, z, wx, wz, 2, 63), cover = e;
        if (near > 0) {
            double e2 = cells(x, z, 2 * wx, 2 * wz, 5, 64), e3 = cells(x, z, n3, n3, 13, 65), fine = noise(x, z, 11, 68);
            cover = lerp(e, Math.min(e + 0.22 * (fine - 0.5), 0.45 * e + 0.45 * e2 + 0.10) + 0.42 * Math.max(e2 - 0.24, 0) + 0.14 * (0.40 - e3), near);
        }
        double t = 0.27 * Math.pow(-Math.log(Math.max(1 - 0.97 * d, 0.03)), 0.74), soft = 0.03 + 0.07 * d + footprint * 0.4;
        return (1 - step(t - soft, t + soft, cover)) * step(0, 0.05, d) * (0.62 + 0.38 * step(0, 0.16, t - cover));
    }

    /** td_river_streaks along (dx, dz): k cells a block, samples pace blocks apart. */
    double streaks(double x, double z, double dx, double dz, int k, double pace, int salt) {
        double sum = 0;
        for (int j = -3; j <= 3; j++) {
            double qx = (x + dx * pace * j) * k, qz = (z + dz * pace * j) * k, ix = Math.floor(qx), iz = Math.floor(qz), u = qx - ix, v = qz - iz;
            int a = cx * k + (int) ix, b = cz * k + (int) iz;
            u = u * u * (3 - 2 * u);
            v = v * v * (3 - 2 * v);
            sum += lerp(lerp(hash(a, b, salt), hash(a + 1, b, salt), u), lerp(hash(a, b + 1, salt), hash(a + 1, b + 1, salt), u), v);
        }
        return step(0.34, 0.66, sum / 7);
    }
}
