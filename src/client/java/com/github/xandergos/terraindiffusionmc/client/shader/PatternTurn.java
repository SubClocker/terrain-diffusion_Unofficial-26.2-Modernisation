package com.github.xandergos.terraindiffusionmc.client.shader;

/**
 * The direction of a pattern in the clouds that is drawn along a wind, turned about the player.
 *
 * <p>A shader reads such a pattern at a point's metres along and across the wind, counted from the {@link WorldOrigin}. Turned
 * about the origin, a pattern 7000 km from there jumps by 120 km for each degree, whenever the wind turns. So the pattern
 * is turned about the player here: each turn's shift overhead is made up for by an offset, and the pattern stays where it
 * was. The offset stays as the player moves on, so the pattern stays where it is then too.
 *
 * <p>Far from the player a turn still moves the pattern sideways, so it turns slowly after the wind: at 0.05 degrees a
 * second cloud 50 km off moves by 44 m/s. Pure arithmetic (no Minecraft), one instance for each pattern.
 */
public final class PatternTurn {
    /** The slowest full rate (degrees a second), and the time (s) in which it takes a greater turn. */
    static final double RATE = 0.05, TIME = 600;
    /** The player went this far at once (metres): elsewhere, under another wind; the pattern may turn at once. */
    static final double ELSEWHERE = 50_000;

    private double dirX = 1, dirZ, offX, offZ, lastX, lastZ;
    private boolean known;

    /**
     * One frame. x, z: the player in the layer's drifting air (metres from the origin); windX, windZ: the direction wanted,
     * of any length (none, 0: it stays); seconds since the last frame.
     */
    public void update(double x, double z, double windX, double windZ, double seconds) {
        double l = Math.hypot(windX, windZ);
        boolean elsewhere = known && Math.hypot(x - lastX, z - lastZ) > ELSEWHERE;
        lastX = x;
        lastZ = z;
        if (!(l > 1e-3)) return;
        double wx = windX / l, wz = windZ / l;
        if (!known) {
            known = true;
            dirX = wx;
            dirZ = wz;
            return;
        }
        double by = Math.atan2(dirX * wz - dirZ * wx, dirX * wx + dirZ * wz);
        if (!elsewhere) {
            double most = Math.max(Math.toRadians(RATE), Math.abs(by) / TIME) * Math.max(0, Math.min(1, seconds));
            by = Math.max(-most, Math.min(most, by));
        }
        double c = Math.cos(by), s = Math.sin(by), nx = dirX * c - dirZ * s, nz = dirX * s + dirZ * c, n = Math.hypot(nx, nz);
        nx /= n;
        nz /= n;
        offX += x * (dirX - nx) + z * (dirZ - nz);
        offZ += x * (nz - dirZ) + z * (dirX - nx);
        dirX = nx;
        dirZ = nz;
    }

    /** The origin has moved, and every other pattern with it: this one begins again there, with small numbers. */
    public void restart() {
        offX = offZ = 0;
        known = false;
    }

    /** Metres along the pattern of a point (x, z) of the layer's air, as the shader has it (td_turn). */
    public double along(double x, double z) {
        return x * dirX + z * dirZ + offX;
    }

    /** Metres across it. */
    public double across(double x, double z) {
        return z * dirX - x * dirZ + offZ;
    }

    public double dirX() {
        return dirX;
    }

    public double dirZ() {
        return dirZ;
    }

    public double offX() {
        return offX;
    }

    public double offZ() {
        return offZ;
    }
}
