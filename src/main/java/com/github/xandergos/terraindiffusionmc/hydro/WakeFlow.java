package com.github.xandergos.terraindiffusionmc.hydro;

/**
 * What a river does behind and before a thing that stands in it: pure functions, real units (m, s; a block counts as a
 * metre here, as for everything of a body's size). The picture of the water and the push on a swimmer both use them.
 *
 * <ul>
 *   <li><b>In front</b> the water is brought to rest and stands higher by its velocity head, {@code U^2 / 2g} (Bernoulli).</li>
 *   <li><b>Behind</b> lies slack water that turns back a little, about 1.5 widths long behind a thing that sheds eddies; then
 *       the water catches up slowly, as in every plane wake: the deficit at a distance x is {@code 0.98 (x / Cd D)^(-1/2)} and
 *       the wake {@code 0.57 (x Cd D)^(1/2)} wide to either side (Schlichting's far wake, with his constant 0.18).</li>
 *   <li><b>Eddies</b> break off left and right in turn, {@code St U / D} of them a second to each side with a Strouhal number
 *       of 0.2. In shallow water the bed's friction holds them back: up to a wake number {@code S = cf D / h} of 0.2 there is
 *       a street of eddies, to 0.5 a bubble that sways, beyond it one that lies still (Chen and Jirka 1995).</li>
 * </ul>
 */
public final class WakeFlow {
    public static final double G = 9.81, STROUHAL = 0.2;
    /** Drag coefficient of a rough boulder or post, on its width. */
    public static final double CD = 1.2;
    /** Manning's n of a bed of cobbles, for its friction on the wake. */
    private static final double N = 0.035;

    private WakeFlow() {
    }

    /** How high the water stands up where it is brought to rest (m). */
    public static double head(double u) {
        return u * u / (2 * G);
    }

    /**
     * How much of a rapid the river is, 0 .. 1, by its Froude number {@code U / (g h)^(1/2)}: deep water runs smooth and dark
     * at the same speed at which it is white from bank to bank where it is shallow. To 0.45 it is a quiet stream; near 1,
     * where no wave gets up against it, it breaks everywhere.
     */
    public static double rapid(double u, double h) {
        return smooth((u / Math.sqrt(G * Math.max(h, 0.1)) - 0.45) / 0.55);
    }

    /** The bed's friction coefficient (of {@code rho U^2 / 2}) in water {@code h} deep. */
    public static double friction(double h) {
        return 2 * G * N * N / Math.cbrt(Math.max(h, 0.1));
    }

    /** The wake number of a thing {@code d} wide in water {@code h} deep. */
    public static double number(double d, double h) {
        return friction(h) * d / Math.max(h, 0.1);
    }

    /** How strongly eddies break off, 0 (a still bubble) .. 1 (a street of them). */
    public static double shedding(double d, double h) {
        double s = number(d, h);
        return 1 - 0.6 * smooth((s - 0.15) / 0.1) - 0.4 * smooth((s - 0.4) / 0.2);
    }

    /** The length (m) of the slack water right behind it. */
    public static double bubble(double d, double h) {
        double s = number(d, h);
        // (friction holds the shear layers apart: longer in shallow water, but no longer than the bed lets it)
        return Math.min((1.5 + 3 * Math.min(s, 0.5)) * d, Math.max(d, h / friction(h)));
    }

    /**
     * How much slower the water is than the river, as a share of its speed: over 1 where it runs back.
     *
     * @param x behind the thing's lower edge (m, negative beside and before it)
     * @param n sideways from its middle (m)
     * @param d its width (m), {@code h} the water's depth
     */
    public static double deficit(double x, double n, double d, double h) {
        return deficit(x, n, d, h, bubble(d, h), friction(h));
    }

    /** The same with {@link #bubble} and {@link #friction} worked out before, for many places behind one thing. */
    public static double deficit(double x, double n, double d, double h, double bubble, double friction) {
        if (x < -0.5 * d) return 0;
        double a = 0.5 * d, m = Math.abs(n);
        double near = 0;
        if (x < 1.6 * bubble && m < 1.3 * a) near = 1.15 * (1 - smooth((m / a - 0.7) / 0.6));
        double way = Math.max(x, 0) + d, b = 0.569 * Math.sqrt(way * CD * d);
        double far = 0;
        if (m < b) {
            double q = m / b, p = 1 - q * Math.sqrt(q);
            far = Math.min(1, 0.976 * Math.sqrt(CD * d / way)) * p * p;
        }
        double t = smooth((x - 0.4 * bubble) / (1.2 * bubble));
        return (near + (far - near) * t) * smooth((x + 0.5 * d) / (0.5 * d)) * Math.exp(-friction * Math.max(x, 0) / Math.max(h, 0.1));
    }

    /** Half the width (m) of the wake at {@code x} behind the thing. */
    public static double halfWidth(double x, double d) {
        return Math.max(0.5 * d, 0.569 * Math.sqrt((Math.max(x, 0) + d) * CD * d));
    }

    /** Length (m) of the wave that stands in water running at {@code u}: {@code 2 pi u^2 / g} in deep water; 0 where none can stand. */
    public static double standing(double u, double h) {
        double k = G / (u * u);
        if (u * u >= G * h) return 0;
        for (int i = 0; i < 30; i++) k = 0.5 * (k + G * Math.tanh(k * h) / (u * u));
        return 2 * Math.PI / k;
    }

    public static double smooth(double t) {
        t = Math.max(0, Math.min(1, t));
        return t * t * (3 - 2 * t);
    }
}
