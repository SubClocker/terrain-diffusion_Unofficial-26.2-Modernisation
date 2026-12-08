package com.github.xandergos.terraindiffusionmc.weather;

/**
 * One lightning flash, as {@link LightningField} makes it and {@code weather_lightning1} carries it. Positions and
 * heights are world metres (x, z from the world origin; heights above sea level), so the record needs no game classes.
 *
 * @param id         stable id (the same for every player and every run of the same world): also the seed of its strokes
 * @param type       {@link #INTRA_CLOUD}, {@link #CLOUD_TO_GROUND} or {@link #CLOUD_TO_CLOUD}
 * @param bolt       whether the server strikes a real bolt for it (a cloud-to-ground flash over a ticking chunk)
 * @param xM         where it is, world metres east
 * @param zM         world metres south
 * @param baseM      cloud base there, m above sea level
 * @param topM       cloud top there, m above sea level
 * @param heightFrac where its light sits between base (0) and top (1): the centre of an intra-cloud flash, the top of a
 *                   ground flash's channel, the level of a cloud-to-cloud discharge
 * @param groundM    the ground under it, m above sea level (the bottom of a ground flash's channel)
 * @param lengthM    a cloud-to-cloud discharge's length (it runs from (x, z) along the heading), else 0
 * @param heading    its direction, radians from east towards south (world +x towards +z)
 * @param peak       its brightness, 1 typical (0.3 to 3)
 * @param startMs    when it begins, ms after the game tick its payload names
 */
public record LightningEvent(int id, int type, boolean bolt, float xM, float zM, float baseM, float topM,
                             float heightFrac, float groundM, float lengthM, float heading, float peak, int startMs) {
    public static final int INTRA_CLOUD = 0, CLOUD_TO_GROUND = 1, CLOUD_TO_CLOUD = 2;

    /** The height of its light (m above sea level). */
    public float lightM() {
        return baseM + heightFrac * Math.max(0f, topM - baseM);
    }

    public LightningEvent withBolt(boolean b) {
        return new LightningEvent(id, type, b, xM, zM, baseM, topM, heightFrac, groundM, lengthM, heading, peak, startMs);
    }

    public LightningEvent withStart(int ms) {
        return new LightningEvent(id, type, bolt, xM, zM, baseM, topM, heightFrac, groundM, lengthM, heading, peak, ms);
    }
}
