package com.github.xandergos.terraindiffusionmc.client.shader.waves;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.SplittableRandom;

/**
 * The wave components the shader sums, and their phases, pure Java.
 *
 * <p>Two sets of trochoidal (Gerstner) components with fixed wavenumber vectors:
 * <ul>
 *   <li>the <b>sea</b> set: wavelengths log-stratified from 1.5 x the longest peak wavelength in the sea-state box
 *       down to 0.8 m, 70% of them within the energy-carrying band (to a ninth of the peak wavelength); half the directions within ±60° of the reference direction (the sea's mean direction where the
 *       player is), half over the whole circle, so seas from any direction (swell, a wind change, a front) are
 *       represented;</li>
 *   <li>the <b>ripple</b> set: 0.8 m down to 5 cm, directions over the whole circle.</li>
 * </ul>
 * Each component's wavenumber and direction are drawn (jittered strata, from a 64-bit seed) so no two share a lattice:
 * the sum has no period, nothing tiles. A component's frequency is fixed by the gravity-capillary dispersion; the
 * shader gives it an amplitude from the local sea state, {@code a = sqrt(2 S(ω) D(θ) M)} with M the component's bin
 * measure, an importance-sampling weight ({@code M = (dω/dk) / (N p_k(k) p_θ(θ))}), so the sum of a²/2 estimates the
 * spectrum's variance without bias, whatever the local sea.
 *
 * <p>When the reference direction turns by more than 30° or the longest wavelength changes by more than 25%, a new
 * sea set is drawn and the two cross-fade over 20 s with weights cos/sin (their energies sum to one); the sets are
 * independent, so no pattern jumps. Phases are kept in double precision relative to an integer anchor near the
 * camera ({@code ψ = k·A − ω t + ψ0}), so wave time never wraps and positions stay exact far from the origin.
 *
 * <p>Texture (RGBA32F, {@link #WIDTH} x 2): row 0 kx, kz (rad/block), ψ (rad), ω (rad/s); row 1 M (rad²/s), the
 * wavelength (blocks), the cross-fade weight, the set (0 sea, 1 ripple). Sea components first, then ripples, each
 * by falling wavelength (the shader stops at the first one shorter than its pixel).
 */
public final class WaveField {
    public static final int WIDTH = 128;
    /** Shortest sea-set wavelength and the ripple set's range (m). */
    public static final double SEA_MIN_M = 0.8, RIPPLE_MIN_M = 0.05;
    static final double TURN = Math.toRadians(30), FADE_S = 20, WINDOW = Math.PI / 3;
    /** The sea set's energy band (kLo to PEAK_BAND x kLo, kLo = the peak's / 1.5) and the share of components in it. */
    static final double PEAK_BAND = 13.5, PEAK_SHARE = 0.7;
    /** Anchor reset distance (blocks): phases k·p stay small enough for float precision. */
    static final double ANCHOR_RESET = 512;

    /** One component. */
    static final class Comp {
        double kxM, kzM, kM, w, measure, psi0;
        int set;
        /** Wavelength in metres. */
        double lambda() {
            return 2 * Math.PI / kM;
        }
    }

    /** A drawn set of sea components. */
    static final class SeaSet {
        final List<Comp> comps;
        final double dirRef, lambdaHiM;

        SeaSet(List<Comp> comps, double dirRef, double lambdaHiM) {
            this.comps = comps;
            this.dirRef = dirRef;
            this.lambdaHiM = lambdaHiM;
        }
    }

    private final SplittableRandom seeds;
    private int seaCount = 36, rippleCount = 12;
    private SeaSet current, previous;
    private List<Comp> ripples;
    private double fadeStart = Double.NaN;
    private double anchorX = Double.NaN, anchorZ = Double.NaN;
    private final float[] texels = new float[WIDTH * 2 * 4];
    private int seaUsed, rippleUsed;

    public WaveField(long seed) {
        this.seeds = new SplittableRandom(seed);
    }

    /** Components per set (sea, ripple); takes effect at the next {@link #update}. */
    public void setCounts(int sea, int ripple) {
        sea = Math.max(4, Math.min(56, sea));
        ripple = Math.max(0, Math.min(16, ripple));
        if (sea != seaCount || ripple != rippleCount) {
            seaCount = sea;
            rippleCount = ripple;
            current = previous = null;
            ripples = null;
        }
    }

    public void reset() {
        current = previous = null;
        ripples = null;
        anchorX = anchorZ = Double.NaN;
        fadeStart = Double.NaN;
    }

    /**
     * Brings the sets up to date with the sea: {@code dirRef} the mean direction of the waves where the player is
     * (rad, atan2(z, x)), {@code lambdaPeakMaxM} the longest peak wavelength in the box (m).
     */
    public void update(double timeS, double dirRef, double lambdaPeakMaxM) {
        double hi = Math.max(4, Math.min(800, 1.5 * lambdaPeakMaxM));
        if (ripples == null) ripples = drawRipples(seeds.nextLong(), rippleCount);
        if (current == null) {
            current = drawSea(seeds.nextLong(), seaCount, dirRef, hi);
            previous = null;
            fadeStart = Double.NaN;
            return;
        }
        if (previous != null) {
            if (timeS - fadeStart >= FADE_S || timeS < fadeStart) {
                previous = null;
                fadeStart = Double.NaN;
            }
            return;   // one change at a time
        }
        boolean turned = Math.abs(SeaStateMemory.angle(current.dirRef, dirRef)) > TURN;
        double ratio = hi / current.lambdaHiM;
        if (turned || ratio > 1.25 || ratio < 0.8) {
            previous = current;
            current = drawSea(seeds.nextLong(), seaCount, dirRef, hi);
            fadeStart = timeS;
        }
    }

    /** Fills the texture for time {@code timeS} (s) and a camera at (camX, camZ) blocks; returns it. */
    public float[] texels(double timeS, double camX, double camZ, double mpb) {
        if (!(Math.abs(camX - anchorX) <= ANCHOR_RESET && Math.abs(camZ - anchorZ) <= ANCHOR_RESET)) {
            anchorX = Math.floor(camX);
            anchorZ = Math.floor(camZ);
        }
        java.util.Arrays.fill(texels, 0f);
        double f = previous == null ? 1 : Math.max(0, Math.min(1, (timeS - fadeStart) / FADE_S));
        double wCur = Math.sin(0.5 * Math.PI * f), wPrev = Math.cos(0.5 * Math.PI * f);
        List<Comp> sea = new ArrayList<>();
        List<Double> weights = new ArrayList<>();
        if (current != null) sea.addAll(current.comps);
        if (previous != null) sea.addAll(previous.comps);
        sea.sort(Comparator.comparingDouble(c -> -c.lambda()));
        int i = 0;
        for (Comp c : sea) {
            if (i >= WIDTH) break;
            double w = previous == null ? 1 : current.comps.contains(c) ? wCur : wPrev;
            put(i++, c, w, timeS, mpb);
        }
        seaUsed = i;
        if (ripples != null) {
            for (Comp c : ripples) {
                if (i >= WIDTH) break;
                put(i++, c, 1, timeS, mpb);
            }
        }
        rippleUsed = i - seaUsed;
        return texels;
    }

    private void put(int i, Comp c, double weight, double timeS, double mpb) {
        double kx = c.kxM * mpb, kz = c.kzM * mpb;   // rad/block
        double psi = kx * anchorX + kz * anchorZ - c.w * timeS + c.psi0;
        psi -= 2 * Math.PI * Math.floor(psi / (2 * Math.PI));
        int a = i * 4, b = (WIDTH + i) * 4;
        texels[a] = (float) kx;
        texels[a + 1] = (float) kz;
        texels[a + 2] = (float) psi;
        texels[a + 3] = (float) c.w;
        texels[b] = (float) c.measure;
        texels[b + 1] = (float) (c.lambda() / mpb);
        texels[b + 2] = (float) weight;
        texels[b + 3] = c.set;
    }

    public int seaUsed() {
        return seaUsed;
    }

    public int rippleUsed() {
        return rippleUsed;
    }

    public double anchorX() {
        return anchorX;
    }

    public double anchorZ() {
        return anchorZ;
    }

    /** Whether two sea sets are cross-fading now. */
    public boolean fading() {
        return previous != null;
    }

    // --- drawing ----------------------------------------------------------------------------------

    /** Probability density of a sea component's direction relative to the reference: a mixture of a ±60° window and the circle. */
    static double seaDirPdf(double rel) {
        double p = 0.5 / (2 * Math.PI);
        if (Math.abs(rel) < WINDOW) p += 0.5 / (2 * WINDOW);
        return p;
    }

    static SeaSet drawSea(long seed, int n, double dirRef, double lambdaHiM) {
        SplittableRandom r = new SplittableRandom(seed);
        double kLo = 2 * Math.PI / lambdaHiM, kHi = 2 * Math.PI / SEA_MIN_M, lnK = Math.log(kHi / kLo);
        // most of the sea's energy lies within 0.67-9 x the peak wavenumber (to 3 x its frequency): PEAK_SHARE of
        // the components go there, the rest down to SEA_MIN_M (more waves where the energy is: the sum of a few
        // dominant waves would beat visibly)
        double lnB = Math.min(Math.log(PEAK_BAND), lnK);
        double share = lnB < lnK ? PEAK_SHARE : 1.0;
        int nWin = (n + 1) / 2, nAll = n - nWin;
        int[] permWin = permutation(nWin, r), permAll = permutation(nAll, r);
        double offAll = r.nextDouble() * 2 * Math.PI;
        List<Comp> out = new ArrayList<>(n);
        int iw = 0, ia = 0;
        for (int j = 0; j < n; j++) {
            double q = (j + r.nextDouble()) / n;
            double u = q < share ? q / share * lnB : lnB + (q - share) / (1 - share) * (lnK - lnB);
            double pdf = q < share ? share / lnB : (1 - share) / (lnK - lnB);   // density of ln k
            double k = kLo * Math.exp(u);
            double rel;
            if (j % 2 == 0 && iw < nWin) {
                rel = -WINDOW + (permWin[iw++] + r.nextDouble()) * (2 * WINDOW / nWin);
            } else {
                rel = offAll + (permAll[ia++] + r.nextDouble()) * (2 * Math.PI / nAll);
                rel = Math.atan2(Math.sin(rel), Math.cos(rel));
            }
            Comp c = comp(k, dirRef + rel, r);
            c.measure = SeaSpectrum.groupVelocity(k) * k / (n * pdf) / seaDirPdf(rel);
            c.set = 0;
            out.add(c);
        }
        return new SeaSet(out, dirRef, lambdaHiM);
    }

    static List<Comp> drawRipples(long seed, int n) {
        SplittableRandom r = new SplittableRandom(seed);
        List<Comp> out = new ArrayList<>(n);
        if (n == 0) return out;
        double kLo = 2 * Math.PI / SEA_MIN_M, kHi = 2 * Math.PI / RIPPLE_MIN_M, lnK = Math.log(kHi / kLo);
        int[] perm = permutation(n, r);
        double off = r.nextDouble() * 2 * Math.PI;
        for (int j = 0; j < n; j++) {
            double k = kLo * Math.exp(lnK * (j + r.nextDouble()) / n);
            double dir = off + (perm[j] + r.nextDouble()) * (2 * Math.PI / n);
            Comp c = comp(k, dir, r);
            c.measure = SeaSpectrum.groupVelocity(k) * k * lnK / n * (2 * Math.PI);
            c.set = 1;
            out.add(c);
        }
        out.sort(Comparator.comparingDouble(c -> -c.lambda()));
        return out;
    }

    private static Comp comp(double k, double dir, SplittableRandom r) {
        Comp c = new Comp();
        c.kM = k;
        c.kxM = k * Math.cos(dir);
        c.kzM = k * Math.sin(dir);
        c.w = SeaSpectrum.omega(k);
        c.psi0 = r.nextDouble() * 2 * Math.PI;
        return c;
    }

    private static int[] permutation(int n, SplittableRandom r) {
        int[] p = new int[n];
        for (int i = 0; i < n; i++) p[i] = i;
        for (int i = n - 1; i > 0; i--) {
            int j = r.nextInt(i + 1);
            int t = p[i];
            p[i] = p[j];
            p[j] = t;
        }
        return p;
    }

    /** The sea components now (for checks and the preview renderer). */
    List<Comp> seaComponents() {
        List<Comp> l = new ArrayList<>();
        if (current != null) l.addAll(current.comps);
        return l;
    }

    List<Comp> rippleComponents() {
        return ripples == null ? List.of() : ripples;
    }
}
