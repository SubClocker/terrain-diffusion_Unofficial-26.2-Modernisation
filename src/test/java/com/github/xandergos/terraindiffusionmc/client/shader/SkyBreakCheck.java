package com.github.xandergos.terraindiffusionmc.client.shader;

import com.github.xandergos.terraindiffusionmc.weather.WeatherGridPayload;

import java.util.Arrays;

/**
 * Self-checking test (run its main): when the sky counts as another one, for packs that build their clouds up from earlier
 * frames. Weather that drifts by, new grids and weather that changes over the blend must not; a new place must, once.
 */
public final class SkyBreakCheck {
    private static final int N = 64, CELL = 256;

    private SkyBreakCheck() {
    }

    public static void main(String[] args) {
        ClientWeatherGrid grid = new ClientWeatherGrid();
        double x = 1_871_240, z = 611_925;
        long t = 1000;
        grid.receive(payload(t, x, z, 0, 0.5));
        int first = grid.anotherSky(x, z, t) ? 1 : 0, calm = 0, change = 0, place = 0, back = 0;
        // five minutes: a new grid every 40 ticks, broken clouds drifting by, the player flying 60 m/s
        for (int k = 1; k <= 6000; k++) {
            x += 0.8;
            t++;
            if (k % 40 == 0) grid.receive(payload(t, x, z, 0, 0.5));
            grid.tick(t);
            if (grid.takeDirty() && grid.anotherSky(x, z, t)) calm++;
        }
        // overcast by command: it comes over the blend
        for (int k = 1; k <= 200; k++) {
            t++;
            if (k % 40 == 1) grid.receive(payload(t, x, z, 1, 1));
            grid.tick(t);
            if (grid.takeDirty() && grid.anotherSky(x, z, t)) change++;
        }
        // elsewhere, and in the middle of a blend back again
        for (int k = 0; k < 2; k++) {
            x += k == 0 ? 90_000 : -90_000;
            t++;
            grid.receive(payload(t, x, z, k == 0 ? 0 : 1, k == 0 ? 0.1 : 1));
            boolean b = grid.anotherSky(x, z, t);
            if (k == 0 && b) place++;
            if (k == 1 && b) back++;
            for (int j = 0; j < 5; j++) {
                t++;
                grid.tick(t);
                if (grid.takeDirty() && grid.anotherSky(x, z, t)) place += 10;
            }
        }
        System.out.printf("first grid %d, five minutes of drifting clouds %d, overcast over the blend %d, a new place %d, back %d%n", first, calm, change, place, back);
        boolean ok = first == 1 && calm == 0 && change == 0 && place == 1 && back == 1;
        System.out.println(ok ? "PASS" : "FAIL");
        if (!ok) System.exit(1);
    }

    /** Weather of patches some 6 km wide, drifting; base: how much cloud there is at least, amount: how much more in a patch. */
    private static WeatherGridPayload payload(long t, double x, double z, double base, double amount) {
        float dx = 0.15f, dz = 0.05f;
        int ox = (int) Math.floor(x / CELL - N / 2.0) * CELL, oz = (int) Math.floor(z / CELL - N / 2.0) * CELL;
        byte[] c = new byte[N * N], mid = new byte[N * N], high = new byte[N * N], none = new byte[N * N], temp = new byte[N * N];
        Arrays.fill(temp, (byte) 160);
        for (int k = 0; k < N * N; k++) {
            double a = ox + (k % N + 0.5) * CELL - dx * t, b = oz + (k / N + 0.5) * CELL - dz * t;
            double p = 0.5 + 0.5 * Math.sin(a / 260) * Math.cos(b / 300), q = 0.5 + 0.5 * Math.sin(a / 420 + 1) * Math.cos(b / 370);
            c[k] = (byte) Math.round(255 * Math.min(1, base + amount * p));
            mid[k] = (byte) Math.round(255 * Math.min(1, base + amount * q));
            high[k] = (byte) Math.round(255 * Math.min(1, base + amount * (1 - p)));
        }
        return new WeatherGridPayload(WeatherGridPayload.NEAR, t, ox, oz, CELL, N, 3.75f, 63, dx, dz, c, none, none, temp, none, none, none, mid, high, none, none, none, none);
    }
}
