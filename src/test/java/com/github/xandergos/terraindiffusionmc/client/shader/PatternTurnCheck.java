package com.github.xandergos.terraindiffusionmc.client.shader;

/**
 * Self-checking test (run its main): a pattern in the clouds, 7000 km from the world's origin, while the wind aloft turns by
 * ten degrees and the player walks, flies and is taken elsewhere. Overhead it must not move, and it must go nowhere fast.
 */
public final class PatternTurnCheck {
    private PatternTurnCheck() {
    }

    public static void main(String[] args) {
        double px = 7_017_150, pz = 2_294_720;
        PatternTurn t = new PatternTurn();
        t.update(px, pz, 25, -8, 0);
        double a = Math.atan2(-8, 25), worst = 0, far = 0, naive = 0, dt = 1 / 60.0;
        int frames = 60 * 60 * 20;
        for (int f = 0; f < frames; f++) {
            double was = t.along(px, pz), wasAcross = t.across(px, pz), away = t.across(px + 50_000, pz), oldX = px, oldZ = pz, oldDX = t.dirX(), oldDZ = t.dirZ();
            // 10 degrees within 10 seconds, then the wind holds; the player flies 30 m/s
            double b = a + Math.toRadians(Math.min(f * dt, 10));
            px += 30 * dt;
            t.update(px, pz, Math.cos(b), Math.sin(b), dt);
            // what the pattern overhead moved by, less the player's own way
            worst = Math.max(worst, Math.max(Math.abs(t.along(oldX, oldZ) - was), Math.abs(t.across(oldX, oldZ) - wasAcross)));
            far = Math.max(far, Math.abs(t.across(oldX + 50_000, oldZ) - away) / dt);
            naive = Math.max(naive, Math.abs((oldZ * t.dirX() - oldX * t.dirZ()) - (oldZ * oldDX - oldX * oldDZ)) / dt);
        }
        double end = Math.toDegrees(Math.atan2(t.dirZ(), t.dirX()) - a);
        System.out.printf("overhead it moved by at most %.4f m a frame; 50 km off by %.1f m/s (turned about the origin: %.0f m/s); after 20 min it had turned %.2f of 10 degrees%n", worst, far, naive, end);
        boolean ok = worst < 0.05 && far < 60 && end > 8.5 && end < 10.01;
        // no wind: it stays; elsewhere at once: under the wind there
        double keep = t.dirX();
        t.update(px, pz, 0, 0, dt);
        ok &= t.dirX() == keep;
        t.update(px + 900_000, pz, 0, 5, dt);
        ok &= Math.abs(t.dirX()) < 1e-9 && Math.abs(t.dirZ() - 1) < 1e-9;
        System.out.println(ok ? "PASS" : "FAIL");
        if (!ok) System.exit(1);
    }
}
