package com.github.xandergos.terraindiffusionmc.client.surf;

/**
 * What a breaking wave sounds like, by its height, the stage of its breaking and how far it plunges. No Minecraft in here:
 * {@link SurfMesh} asks it for each path near the ear, {@link SurfVoices} makes the few sounds of it that are played.
 *
 * <ul>
 *   <li>Level: Bolin and Abom (2010, J. Acoust. Soc. Am. 127, 2771) measured 60 dB in the air beside waves of 0.4 m and
 *       78 dB beside waves of 2.0 m: 25.8 dB for ten times the height, power as H^2.6, close to the H^2.5 at which a
 *       breaking wave loses energy per block of crest. Breaking raises every third octave by 5 to 12 dB over the surf's
 *       own noise, the low ones most: the share of the bore behind the landing here.</li>
 *   <li>The thump: air shut in and the plume of bubbles beaten under swing together as one body (Carey and others 1993;
 *       Loewen and Melville 1994), far below any bubble's own note (Minnaert 1933: 3.26 m/s over the radius). Sound
 *       goes through water with a share a of air at (1.4 P / (rho a (1 - a)))^(1/2), some 25 m/s; the lowest note of a
 *       round plume of radius R is 0.38 of that over R.</li>
 *   <li>Spectrum: plunging waves have more of the low sounds and fall off faster to the high ones than spilling ones (10
 *       and 8.3 dB per octave above 2 kHz under water, Means and Heitmeyer 2002); the hiss is that of bubbles of a tenth
 *       to two millimetres (Deane and Stokes 2002).</li>
 *   <li>Inside the tube: a round pipe rings across at 1.84, 3.05, 3.83 .. times c / (2 pi R) (the zeros of J').</li>
 * </ul>
 */
public final class SurfSound {
    private SurfSound() {
    }

    /** Most breaking sections heard at once, and how far one reaches along the crest to either side (blocks). */
    public static final int SECTIONS = 3;
    public static final double REACH = 14;
    /** Kinds of {@link Shot}. */
    public static final int LIP = 0, LAND = 1, SPIT = 2, ROCK = 3, SLAP = 4;
    /** Smallest wave (m) that shuts air in with a thump, and the smallest tube (radius, m) that spits. */
    public static final double THUMP_FROM = 0.35, SPIT_FROM = 0.38;

    /** One breaking section as the ear has it: its place (by loudness) and the power of its low and high sounds there. */
    public record Section(long wave, double x, double y, double z, double low, double high, float height, float plunge) {
    }

    /** Something short: the lip thrown, landed, a tube's spit, a wave against rock; power at the ear, height in metres. */
    public record Shot(int kind, double x, double y, double z, double power, float height) {
    }

    /**
     * The edge of the water on the shore, on one side of the ear: where it is (by loudness), how fast it runs up there and
     * back (blocks/s, each counted by how near it is: whole for ten blocks of shore three blocks off), its waves' height (m).
     */
    public record Edge(double x, double y, double z, double up, double back, float height, float near) {
    }

    /** How far the edge of the water is heard (blocks). */
    public static final double EDGE_REACH = 17;

    /** What a block of the edge counts at the square of this distance. */
    public static double edge(double d2) {
        double d = Math.sqrt(d2);
        return d >= EDGE_REACH ? 0 : 1.65 / (2 + d2) * smooth((EDGE_REACH - d) / 6);
    }

    /**
     * The shore as a whole: its point nearest to the ear, the way along it (unit), how far that point is (blocks) and the
     * height of the waves out at sea (m).
     */
    public record Shore(double x, double y, double z, double tx, double tz, double distance, double height) {
    }

    /** All the ear has of the surf at one moment. {@code inside}: how much of the sky a tube shuts out (0..1), its radius (m). */
    public record Heard(java.util.List<Section> sections, java.util.List<Shot> shots, float inside, float radius, boolean drowned,
                        java.util.List<Edge> edges, Shore shore) {
        public static final Heard NOTHING = new Heard(java.util.List.of(), java.util.List.of(), 0, 0, false, java.util.List.of(), null);
    }

    /** Sound power of a block of crest of a wave as it breaks, 1 at 2 m of height. */
    public static double power(double metres) {
        return Math.pow(Math.max(metres, 0) / 2, 2.575);
    }

    /** The same of its high sounds, which grow a little less with the height. */
    public static double powerHigh(double metres) {
        return Math.pow(Math.max(metres, 0) / 2, 2.1);
    }

    /** What the air leaves of the high sounds over d blocks (some 0.04 dB for each at 5 kHz, ISO 9613-1). */
    public static double air(double d) {
        return Math.pow(10, -0.004 * d);
    }

    /** How much of a block's power comes to an ear at the square of this distance: 1 for ten blocks of crest ten blocks off. */
    public static double near(double d2) {
        return 10 / Math.max(4, d2);
    }

    /**
     * The low roar, 1 as a plunging wave has just landed.
     *
     * @param p     the stage: 0 the face stands, 1 the lip lands
     * @param after seconds since it landed (below 0: before)
     * @param left  what is left of the height it broke at
     * @param metres that height
     */
    public static double roar(double p, double after, double plunge, double left, double metres) {
        double burst = after <= 0 ? 0 : Math.min(1, after / 0.07) * Math.exp(-after / (0.45 + 0.35 * Math.sqrt(metres)));
        double bore = smooth((p + 0.2 - 1.1 * plunge) / 0.7) * Math.pow(left, 2.6);
        return plunge * burst + (0.12 + 0.10 * plunge) * bore;
    }

    /** The high sounds: the lip tearing through the air, the spray and the bubbles of the foam. */
    public static double rush(double p, double after, double plunge, double left, double metres) {
        double lip = plunge * 0.10 * smooth((p - 0.15) / 0.6) * (after <= 0 ? 1 : Math.exp(-after / 0.12));
        double foam = after <= 0 ? 0 : Math.min(1, after / 0.12) * Math.exp(-after / (0.7 + 0.6 * Math.sqrt(metres)));
        double bore = smooth((p + 0.4 - 1.1 * plunge) / 0.7) * Math.pow(left, 2.2);
        return lip + 0.45 * plunge * foam + 0.24 * bore;
    }

    /** The lowest note (Hz) of the air and the bubbles a wave of this height (m) beats under. */
    public static double thumpHz(double metres) {
        double share = 0.3, sound = Math.sqrt(1.4 * 101325 / (1025 * share * (1 - share)));
        return 0.383 * sound / plume(metres);
    }

    /** Radius (m) of the plume under a wave as it lands: about a third of its height. */
    public static double plume(double metres) {
        return 0.3 * Math.max(0.05, metres);
    }

    /** The lowest note (Hz) of the air in a tube of this radius (m) across it. */
    public static double pipeHz(double radius) {
        return 1.841 * 343 / (2 * Math.PI * Math.max(0.05, radius));
    }

    /**
     * How much of the directions round the ear (across the crest) a tube shuts out: 0 outside, 1 where the lip has come
     * down, -1 with the ear in the water. {@code x} (blocks from the crest), {@code y} (heights over the trough): a wave's
     * outline; (a, e) the ear in it.
     */
    static double inside(float[] x, float[] y, double h, double a, double e) {
        int tip = BreakerTable.REAR + BreakerTable.TOP - 1, above = 0;
        double under = 0;
        for (int i = 0; i < BreakerTable.POINTS - 1; i++) {
            double u = x[i], v = x[i + 1];
            if (u == v || (a < u) == (a < v)) continue;
            double at = (y[i] + (y[i + 1] - y[i]) * (a - u) / (v - u)) * h;
            if (at > e) above++;
            else under = Math.max(under, at);
        }
        if ((above & 1) != 0) return -1;
        if (above == 0 || a >= x[tip]) return 0;
        double ahead = Math.max(1e-3, x[tip] - a), gap = Math.atan2(y[tip] * h - e, ahead) + Math.atan2(Math.max(0, e - under), ahead);
        return Math.max(0, Math.min(1, 1 - gap / Math.PI));
    }

    static double smooth(double u) {
        u = Math.max(0, Math.min(1, u));
        return u * u * (3 - 2 * u);
    }
}
