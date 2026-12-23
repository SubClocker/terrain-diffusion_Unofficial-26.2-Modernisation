package com.github.xandergos.terraindiffusionmc.weather;

import com.github.xandergos.terraindiffusionmc.config.TerrainDiffusionConfig;
import com.github.xandergos.terraindiffusionmc.pipeline.LocalTerrainProvider;
import com.github.xandergos.terraindiffusionmc.weather.core.LocalWindKernel;
import com.github.xandergos.terraindiffusionmc.world.HeightConverter;
import com.github.xandergos.terraindiffusionmc.world.Loaded;
import com.github.xandergos.terraindiffusionmc.world.WorldScaleManager;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.level.levelgen.Heightmap;

/**
 * The wind where a player stands: the regional flow of {@link WeatherModel} as the land around
 * bends, slows and speeds it, and how gusty it is there.
 *
 * <ul>
 *   <li><b>Shelter.</b> Hills, walls and trees on the side the wind comes from slow it: the higher
 *   they rise above the eye for their distance, the stiller the air. Out of their lee, and on
 *   crests and cliff tops with nothing higher upwind, it blows harder than in the open.</li>
 *   <li><b>Channelling.</b> Where the land is open only along a line, as in a valley, a street or
 *   a forest aisle, the wind turns to blow along it, towards the end nearest its own direction.</li>
 *   <li><b>Height.</b> Wind strengthens with height above the surrounding tops and with altitude:
 *   summits and high plateaus are windy.</li>
 *   <li><b>Roofs.</b> Under a roof only what reaches through openings is left: sky light at the
 *   eye stands in for how open the place is (a tree canopy, a porch, a closed room, a cave).</li>
 *   <li><b>Gusts.</b> How unsteady the wind is grows over rough ground (trees, buildings, broken
 *   terrain), in the lee of obstacles, under afternoon heating, in rain and above all in
 *   thunderstorms; it is calmer on still clear nights. The client turns it into gusts and lulls.</li>
 * </ul>
 *
 * <p>Everything is measured in blocks around the player, out to 192 blocks.
 *
 * <p><b>Atmosphere contract (FINAL_ATMOSPHERE §3.2, §3.3, §8; WP1).</b> The open-air wind is now diagnosed by
 * {@code core.AirModel} over the ring scan of {@code core.LocalWindKernel}, which this class feeds with the NATURAL
 * ground ({@link NaturalHeights}: the terrain model's tile heightmap, else the live {@code MOTION_BLOCKING_NO_LEAVES}
 * heightmap, flagged): no altitude factor, no 45 m/s clamp, one speed-up, shelter by natural horizons only. Walls, roofs
 * and buildings are the sibling's; only the legacy payload keeps today's roof factor ({@link #roof}).
 * {@link #compute} is today's formula, kept (deprecated) for one release.
 */
public final class LocalWind {
    /**
     * The natural ground around a point for the ring scan (§3.3): the terrain model's cached tile heightmap (never starts
     * generation), else the live {@code MOTION_BLOCKING_NO_LEAVES} heightmap of a loaded chunk (then {@link #natural()}
     * is false), else unknown. Leaves over the ground count as canopy. Server thread (it reads loaded chunks).
     */
    public static final class NaturalHeights implements LocalWindKernel.Heights {
        private final ServerLevel level;
        private final int scale, seaY, shift;
        private int tx0 = Integer.MIN_VALUE, tz0 = Integer.MIN_VALUE;
        private LocalTerrainProvider.HeightmapData tile;
        private boolean fallback;

        public NaturalHeights(ServerLevel level) {
            this.level = level;
            this.scale = WorldScaleManager.getCurrentScale();
            this.seaY = HeightConverter.seaLevel();
            this.shift = Integer.numberOfTrailingZeros(TerrainDiffusionConfig.tileSize());
        }

        @Override
        public float groundY(int x, int z) {
            int x0 = (x >> shift) << shift, z0 = (z >> shift) << shift;
            if (x0 != tx0 || z0 != tz0) {
                tx0 = x0;
                tz0 = z0;
                tile = LocalTerrainProvider.peekTile(x, z);
            }
            LocalTerrainProvider.HeightmapData t = tile;
            if (t != null) {
                int r = Math.floorMod(z, t.height), c = Math.floorMod(x, t.width);
                return Math.max(HeightConverter.convertToMinecraftHeight(t.heightmap[r][c], scale) + 1, seaY);
            }
            if (Loaded.at(level, x, z)) {
                fallback = true;
                return Math.max(level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, x, z), seaY);
            }
            return Float.NaN;
        }

        @Override
        public boolean natural() {
            return !fallback;
        }

        @Override
        public float canopyTopY(int x, int z) {
            if (!Loaded.at(level, x, z)) return Float.NaN;
            int withLeaves = level.getHeight(Heightmap.Types.MOTION_BLOCKING, x, z);
            int without = level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, x, z);
            return withLeaves > without + 1 ? withLeaves : Float.NaN;
        }
    }

    /**
     * What stands over an eye, from the live heightmap and the sky light (today's rule, for the legacy payload only):
     * the first free block over the column, whether something is overhead, whether no sky light reaches the eye, and
     * today's roof factor (sky/15)² that the legacy {@code weather} payload's wind carries.
     */
    public record Roof(boolean roofed, boolean enclosed, float surfaceY, float factor) {
    }

    public static Roof roof(ServerLevel level, double ex, double ey, double ez) {
        int bx = (int) Math.floor(ex), bz = (int) Math.floor(ez), by = (int) Math.floor(ey);
        float surface = Loaded.at(level, bx, bz) ? level.getHeight(Heightmap.Types.MOTION_BLOCKING, bx, bz) : Float.NaN;
        boolean roofed = !Float.isNaN(surface) && surface > ey;
        int sky = roofed ? level.getBrightness(LightLayer.SKY, new BlockPos(bx, by, bz)) : 15;
        float f = roofed ? (sky / 15f) * (sky / 15f) : 1f;
        return new Roof(roofed, roofed && sky == 0, surface, f);
    }

    /** What the wind needs to know of the surroundings, in blocks. */
    public interface Surroundings {
        /**
         * Y of the first free block above column (x, z), counting terrain, water, trees and
         * buildings; NaN where it is not known (not loaded).
         */
        float top(int x, int z);

        /** Sky light (0..15) at block (x, y, z). */
        int skyLight(int x, int y, int z);
    }

    /**
     * @param u          mean wind towards +x (east), m/s
     * @param v          mean wind towards +z (south), m/s
     * @param gustiness  turbulence intensity: the spread of gusts and lulls relative to the mean (0.06..0.6)
     * @param roofed     something stands overhead
     * @param enclosed   roofed with no sky light reaching the eye (a closed room or a cave)
     * @param surfaceY   Y of the first free block above the player's column (NaN if unknown)
     */
    public record Result(float u, float v, float gustiness, boolean roofed, boolean enclosed, float surfaceY) {
    }

    static final int DIRS = 16;
    private static final int[] RINGS = {2, 3, 5, 8, 12, 16, 24, 32, 48, 64, 96, 128, 192};
    /** Rings that describe the immediate surroundings (roughness, height above the tops). */
    private static final int NEAR = 16;

    private static final double[] COS = new double[DIRS], SIN = new double[DIRS];

    static {
        for (int k = 0; k < DIRS; k++) {
            COS[k] = Math.cos(2 * Math.PI * k / DIRS);
            SIN[k] = Math.sin(2 * Math.PI * k / DIRS);
        }
    }

    private LocalWind() {
    }

    /**
     * The wind at an eye position: TODAY's formula (altitude factor, 45 m/s clamp, exposure × height factors over the
     * live heightmap). Superseded by {@code AirModel} over {@link NaturalHeights} (§8); kept for one release.
     *
     * @deprecated use {@code WeatherService.air} / {@code local}, which diagnose the wind through {@code core.AirModel}
     *
     * @param regU      regional wind towards +x (m/s)
     * @param regV      regional wind towards +z (m/s)
     * @param day       phase of the day-night swing (1 warmest hour, -1 coldest)
     * @param altitudeM height of the eye above sea level (world metres, 0 at or below the sea)
     */
    @Deprecated
    public static Result compute(Surroundings s, double ex, double ey, double ez, float regU, float regV,
                                 float rain, float thunder, float cloud, float day, float altitudeM) {
        // the horizon in each direction: the steepest rise of the tops seen from the eye
        // and, close by, the mean of the tops and how broken they are: the departure of each from the
        // line through its neighbours on the ray (trees and walls stand out, a smooth slope does not)
        double[] horizon = new double[DIRS];
        float[] hs = new float[RINGS.length];
        double sum = 0, rough = 0;
        int n = 0, nr = 0;
        for (int k = 0; k < DIRS; k++) {
            double best = Double.NEGATIVE_INFINITY;
            for (int i = 0; i < RINGS.length; i++) {
                int d = RINGS[i];
                float h = s.top((int) Math.floor(ex + COS[k] * d), (int) Math.floor(ez + SIN[k] * d));
                hs[i] = h;
                if (Float.isNaN(h)) continue;
                best = Math.max(best, Math.atan2(h - ey, d));
                if (d <= NEAR) {
                    sum += h;
                    n++;
                }
            }
            horizon[k] = best == Double.NEGATIVE_INFINITY ? 0 : best;
            for (int i = 1; i + 1 < RINGS.length && RINGS[i + 1] <= NEAR; i++) {
                if (Float.isNaN(hs[i - 1]) || Float.isNaN(hs[i]) || Float.isNaN(hs[i + 1])) continue;
                double f = (RINGS[i] - RINGS[i - 1]) / (double) (RINGS[i + 1] - RINGS[i - 1]);
                rough += Math.abs(hs[i] - (hs[i - 1] + (hs[i + 1] - hs[i - 1]) * f));
                nr++;
            }
        }
        double meanNear = n > 0 ? sum / n : ey - 1.6;
        double broken = nr > 0 ? rough / nr : 0;   // blocks

        int bx = (int) Math.floor(ex), bz = (int) Math.floor(ez), by = (int) Math.floor(ey);
        float surface = s.top(bx, bz);
        boolean roofed = !Float.isNaN(surface) && surface > ey;
        int sky = roofed ? s.skyLight(bx, by, bz) : 15;
        boolean enclosed = roofed && sky == 0;

        double speed0 = Math.hypot(regU, regV);
        double to = speed0 > 1e-4 ? Math.atan2(regV, regU) : 0;

        // channelling: the flow follows the lines open at both ends, nearest its own direction first
        double[] line = new double[DIRS];
        for (int k = 0; k < DIRS; k++) {
            line[k] = openness(horizon[k]) * openness(horizon[(k + DIRS / 2) % DIRS]);
        }
        double cx = 0, cz = 0;
        for (int k = 0; k < DIRS; k++) {
            double a = Math.max(0, Math.cos(2 * Math.PI * k / DIRS - to) + 0.35);
            double w = a * a * line[k] * line[k];
            cx += w * COS[k];
            cz += w * SIN[k];
        }
        double local = Math.hypot(cx, cz) > 1e-4 ? Math.atan2(cz, cx) : to;

        // shelter (or exposure) from what lies upwind, along the local and the regional flow
        double upwind = 0.6 * upwindHorizon(horizon, local) + 0.4 * upwindHorizon(horizon, to);
        // behind a low rise (10 degrees) about 0.7 of the open wind, a wall close by (25) 0.3,
        // a forest interior (35 and more) about a tenth; crests up to 1.6 times
        double exposure = upwind >= 0
                ? Math.pow(Math.max(0.2, 1 - upwind / 0.75), 1.4)
                : Math.min(1.6, 1 - 1.5 * upwind);

        double above = ey - meanNear;   // height above the surrounding tops
        double fHeight = above > 2 ? Math.min(1.6, 1 + 0.22 * Math.log(1 + (above - 2) / 6)) : 1;
        double fAltitude = 1 + Math.min(1.2, Math.max(0f, altitudeM) / 2500.0);
        double fRoof = roofed ? (sky / 15.0) * (sky / 15.0) : 1;
        double speed = Math.min(45, speed0 * fAltitude * exposure * fHeight * fRoof);

        // how unsteady it is
        double lee = clamp01(upwind / 0.3);
        double gust = 0.10 + 0.20 * clamp01(broken / 3) + 0.15 * lee + 0.12 * Math.max(0, day) * (1 - cloud)
                + 0.25 * thunder + 0.08 * rain;
        if (day < -0.3f && cloud < 0.5f) gust *= 0.8;   // still, clear nights
        gust = Math.max(0.06, Math.min(0.6, gust));

        return new Result((float) (speed * Math.cos(local)), (float) (speed * Math.sin(local)), (float) gust,
                roofed, enclosed, surface);
    }

    /** How open a direction is (1 flat or falling away, 0 walled off) from its horizon angle. */
    private static double openness(double horizon) {
        return clamp01(1 - Math.max(0, horizon) / 0.6);
    }

    /** Mean horizon over the sector the wind comes from (about 45 degrees either side). */
    private static double upwindHorizon(double[] horizon, double towards) {
        double from = towards + Math.PI, s = 0, w = 0;
        for (int k = 0; k < DIRS; k++) {
            double c = Math.max(0, Math.cos(2 * Math.PI * k / DIRS - from));
            double a = c * c * c * c;
            s += a * horizon[k];
            w += a;
        }
        return w > 0 ? s / w : 0;
    }

    private static double clamp01(double v) {
        return v < 0 ? 0 : (v > 1 ? 1 : v);
    }
}
