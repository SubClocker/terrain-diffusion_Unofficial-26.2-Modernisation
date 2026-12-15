package com.github.xandergos.terraindiffusionmc.world;

import java.util.concurrent.atomic.AtomicReference;

/**
 * Planet worlds: a finite world of Earth's true size for the {@link ContinentSize#SUPERCONTINENT} and
 * {@link ContinentSize#EARTH} presets, fixed when the world is created and kept in
 * {@link WorldScaleSettingsState} ({@code planet_version}), like {@link WorldBiomes}.
 *
 * <ul>
 *   <li>{@link #ENDLESS} (0): the endless plane of every world made before (and of the other presets).</li>
 *   <li>{@link #V1} (1): a planet. x is longitude and repeats every {@link #periodNative()} native pixels
 *   (Earth's circumference, 39,813 km); z is latitude at TRUE north-south distance (the equirectangular or
 *   plate carree map: {@code z = -(latitude / 90) * C / 4}, C the circumference), so a block north-south is the same
 *   ground everywhere and pole to pole is half the circumference (the world is 2:1). The north pole is the line
 *   {@code z = -Zp}, the south pole {@code z = +Zp}, the equator {@code z = 0}. East-west a block stands for
 *   {@code cos(latitude)} of its equatorial ground ({@link #areaWeight}): the map is stretched east-west by
 *   {@code 1 / cos(latitude)} away from the equator, like any flat world map, and the poles (points on a globe) are
 *   lines. Walking off the east or west edge brings the player back in on the other side; walking over a pole
 *   brings them out on the far side of it.</li>
 * </ul>
 *
 * <p>Every conversion between z (blocks, native pixels, coarse rows, metres) and latitude goes through
 * {@link #latitudeAt} and {@link #positionOf} of this class; nothing else may assume the mapping.
 *
 * <p>All lengths have one period in every unit: native pixel (30 m), coarse cell (256 px, 7.68 km), block
 * ({@code px * scale}). The period is 5,184 coarse cells, a multiple of every tile and window grid of the
 * generator (coarse stride 48, drainage region 32, decoder 4/3), so the generator repeats exactly.
 */
public final class WorldPlanet {
    public static final int ENDLESS = 0, V1 = 1;
    public static final int CURRENT = V1;

    /** Coarse cells around the planet (x period). */
    public static final int PERIOD_CELLS = 5184;
    /** Native pixels per coarse cell. */
    public static final int CELL_PX = 256;
    /** Native pixels around the planet. */
    public static final int PERIOD_PX = PERIOD_CELLS * CELL_PX;
    /** Coarse cells from the equator to a pole: a quarter of the circumference (true north-south distance). */
    public static final int POLE_CELLS = PERIOD_CELLS / 4;
    /** Native pixels from the equator to a pole. */
    public static final int POLE_PX = POLE_CELLS * CELL_PX;
    /** Highest scale whose planet fits Minecraft's +-29,999,984 limit with room for the margin past the edge. */
    public static final int MAX_FIT_SCALE = 45;

    private static volatile int version = ENDLESS;
    private static volatile ContinentSize size = ContinentSize.DEFAULT;
    private static volatile int scale = 2;
    private static final AtomicReference<Integer> PENDING = new AtomicReference<>();

    private WorldPlanet() {
    }

    // ---- state ----

    public static int version() {
        return version;
    }

    /** Whether the current world is a planet (a planet version, a planet preset, and a scale that fits). */
    public static boolean active() {
        return version >= V1 && supports(size) && fits(scale);
    }

    /** Whether a continent preset can be a planet. */
    public static boolean supports(ContinentSize s) {
        return s == ContinentSize.SUPERCONTINENT || s == ContinentSize.EARTH;
    }

    /**
     * Whether the planet at this scale fits inside Minecraft's coordinate limit (with 32k blocks of margin). The
     * east-west half-width (C/2) is the limit; the poles are at half of it (C/4).
     */
    public static boolean fits(int scale) {
        return scale >= 1 && (long) PERIOD_PX * scale / 2 + 32_768 <= 29_999_984L;
    }

    /** @return true if whether the world is a planet changed (caches and the pipeline must then be rebuilt) */
    public static boolean set(int v, ContinentSize s, int sc) {
        boolean before = active();
        version = Math.max(ENDLESS, Math.min(CURRENT, v));
        size = s;
        scale = sc;
        return before != active();
    }

    /** The version a new world of this preset and scale gets when nothing was chosen. */
    public static int defaultFor(ContinentSize s, int sc) {
        return supports(s) && fits(sc) ? CURRENT : ENDLESS;
    }

    // ---- world-creation handoff (client and integrated server share the JVM) ----

    public static void setPending(int v) {
        PENDING.set(Math.max(ENDLESS, Math.min(CURRENT, v)));
    }

    public static Integer peekPending() {
        return PENDING.get();
    }

    public static Integer consumePending() {
        return PENDING.getAndSet(null);
    }

    // ---- geometry ----

    public static int scale() {
        return scale;
    }

    /** Native pixels around the planet. */
    public static int periodNative() {
        return PERIOD_PX;
    }

    /** Blocks around the planet (the x period). */
    public static int periodBlocks() {
        return PERIOD_PX * scale;
    }

    /** Blocks from the equator to a pole. */
    public static int poleBlocks() {
        return POLE_PX * scale;
    }

    /** Metres per block of this world. */
    public static double metresPerBlock() {
        return com.github.xandergos.terraindiffusionmc.pipeline.WorldPipelineModelConfig.nativeResolution() / (double) scale;
    }

    /** x moved by whole periods into [-period/2, period/2). */
    public static int wrap(int x, int period) {
        return Math.floorMod(x + period / 2, period) - period / 2;
    }

    public static long wrap(long x, long period) {
        return Math.floorMod(x + period / 2, period) - period / 2;
    }

    public static double wrap(double x, double period) {
        double h = period / 2;
        double r = (x + h) % period;
        if (r < 0) r += period;
        return r - h;
    }

    /** Block x moved into the canonical range [-C/2, C/2) (unchanged when the world is not a planet). */
    public static int wrapBlockX(int x) {
        return active() ? wrap(x, periodBlocks()) : x;
    }

    /**
     * Latitude (degrees, north positive) of a position given in units where the pole is at {@code pole}: linear in
     * z (true north-south distance), clamped at the poles. THE z-to-latitude mapping of planet worlds.
     */
    public static double latitudeAt(double z, double pole) {
        double s = -z / pole;
        if (s >= 1) return 90.0;
        if (s <= -1) return -90.0;
        return 90.0 * s;
    }

    /** The position (north negative) of a latitude (degrees) in units where the pole is at {@code pole}: the inverse of {@link #latitudeAt}. */
    public static double positionOf(double latDeg, double pole) {
        return -pole * Math.max(-90.0, Math.min(90.0, latDeg)) / 90.0;
    }

    /** Coarse row of a latitude (degrees). */
    public static double rowOfLatitude(double latDeg) {
        return positionOf(latDeg, POLE_CELLS);
    }

    /**
     * Ground area of a block (or cell) at a latitude against one at the equator, and the same for its east-west
     * ground length: {@code cos(latitude)}. Statistics over the planet must weigh each cell by this.
     */
    public static double areaWeight(double latDeg) {
        return Math.max(0.0, Math.cos(Math.toRadians(latDeg)));
    }

    /** Ground metres east-west per block at block z (north-south it is {@link #metresPerBlock} everywhere). */
    public static double eastWestMetresPerBlock(double blockZ) {
        return metresPerBlock() * areaWeight(latitudeDeg(canonical(0, blockZ)[1]));
    }

    /** Latitude (degrees, north positive) at block z of the current world, for |z| <= pole. */
    public static double latitudeDeg(double blockZ) {
        return latitudeAt(blockZ, poleBlocks());
    }

    /** Latitude (degrees) at coarse row {@code row} (coarse cell centres at native row*256). */
    public static double latitudeOfRow(double row) {
        return latitudeAt(row, POLE_CELLS);
    }

    /** Block z of a latitude (degrees). */
    public static double blockZOf(double latDeg) {
        return positionOf(latDeg, poleBlocks());
    }

    /** Longitude (degrees, east positive, the seam at +-180) at block x. */
    public static double longitudeDeg(double blockX) {
        return 360.0 * wrap(blockX, periodBlocks()) / periodBlocks();
    }

    /**
     * Where a position past a pole really is: the same distance from the pole on its far side, half way
     * round the planet. Positions inside the planet are returned unchanged. Closed form with period 4 Zp in z,
     * so any position folds in one step.
     *
     * @return {x, z, mirrored (1) or not (0)}
     */
    public static double[] canonical(double x, double z) {
        double zp = poleBlocks(), c = periodBlocks();
        double m = (z + zp) % (4 * zp);
        if (m < 0) m += 4 * zp;
        boolean mirrored = m > 2 * zp;
        double zc = mirrored ? 4 * zp - m - zp : m - zp;
        double xc = wrap(mirrored ? x + c / 2 : x, c);
        return new double[]{xc, zc, mirrored ? 1 : 0};
    }

    /** Latitude (degrees) at world metres z (positions past a pole fold back); NaN when not a planet. */
    public static double latitudeAtMetres(double zM) {
        if (!active()) return Double.NaN;
        double zb = zM / metresPerBlock();
        double[] c = canonical(0, zb);
        return latitudeDeg(c[1]);
    }

    /**
     * The day of the year whose season it is at world metres z: half a year on in the southern hemisphere of a
     * planet (seasons are opposite there), the day itself anywhere else.
     */
    public static double seasonDoy(double doy, double zM) {
        if (Double.isNaN(doy) || !active()) return doy;
        double lat = latitudeAtMetres(zM);
        return lat < 0 ? (doy + 182.5) % 365.0 : doy;
    }

    /**
     * A seasonal quantity {@code f(day of year)} at world metres z: on a planet the southern hemisphere's is half a
     * year on, blended with the northern one's over 8S-8N ({@link #southWeight}) so nothing flips at the equator;
     * anywhere else {@code f(doy)}. {@code doy} is the calendar's day; NaN stays NaN.
     */
    public static double seasonal(java.util.function.DoubleUnaryOperator f, double doy, double zM) {
        if (Double.isNaN(doy) || !active()) return f.applyAsDouble(doy);
        double wS = southWeight(latitudeAtMetres(zM));
        if (wS <= 0) return f.applyAsDouble(doy);
        double s = f.applyAsDouble((doy + 182.5) % 365.0);
        if (wS >= 1) return s;
        return (1 - wS) * f.applyAsDouble(doy) + wS * s;
    }

    /**
     * How much of the southern hemisphere's season applies at a latitude (degrees): 0 north of 8N, 1 south of 8S,
     * a smooth blend between, so the seasons do not flip at the equator.
     */
    public static double southWeight(double latDeg) {
        double t = Math.max(0, Math.min(1, (8 - latDeg) / 16));
        return t * t * (3 - 2 * t);
    }

    /** Metres around the planet (the x period in world metres). */
    public static double periodMetres() {
        return PERIOD_PX * com.github.xandergos.terraindiffusionmc.pipeline.WorldPipelineModelConfig.nativeResolution();
    }

    /**
     * Block row {@code z} folded over the poles into [-Zp, Zp), for a pole at {@code zp} blocks: row
     * {@code Zp + k} past the south pole is row {@code Zp - 1 - k} (the plane z = Zp is the mirror), and so on with
     * period 4 Zp. Same fold as {@link #canonical}.
     */
    public static long foldRow(long z, long zp) {
        long m = Math.floorMod(z + zp, 4 * zp);
        return m < 2 * zp ? m - zp : 3 * zp - m - 1;
    }

    /** Whether block row {@code z} is past a pole (its fold is half way round the planet). */
    public static boolean rowMirrored(long z, long zp) {
        return Math.floorMod(z + zp, 4 * zp) >= 2 * zp;
    }

    /**
     * Weight (0.5 .. 1) of a place's own ground against the ground on the same row half way round the planet, at
     * {@code d} blocks from the pole line: the two are blended over {@code band} blocks before a pole so that the
     * ground runs on without a step over it (at the line both sides are the same mean).
     */
    public static double poleOwnWeight(double d, double band) {
        if (d >= band) return 1.0;
        double t = Math.max(0, d / band);
        return 0.5 + 0.5 * t * t * (3 - 2 * t);
    }

    /** Short text for logs and the creation screen: the extent of the planet at a scale. */
    public static String describe(int sc) {
        long c = (long) PERIOD_PX * sc, zp = (long) POLE_PX * sc;
        return String.format(java.util.Locale.ROOT, "%,d x %,d blocks (x %,d..%,d, poles at z %,d / %,d, true "
                        + "north-south distance)", c, 2 * zp, -c / 2, c / 2, -zp, zp);
    }
}
