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
 *       down to 0.8 m. Most of them lie in the energy-carrying bands (from 1.5 x a peak wavelength to a ninth of
 *       it): of the longest sea in the box, and, when the sea where the player is has a much shorter peak (a lake,
 *       a young sea, an inlet), of that one too; the rest cover the whole range. Half the directions lie within
 *       ±60° of the reference direction (the sea's mean direction where the player is), or of two directions when
 *       a swell crosses the wind sea there; half over the whole circle, so seas from any direction (swell, a wind
 *       change, a front) are represented;</li>
 *   <li>the <b>ripple</b> set: 0.8 m down to 5 cm, directions over the whole circle.</li>
 * </ul>
 * Each component's wavenumber and direction are drawn (jittered strata, from a 64-bit seed) so no two share a lattice:
 * the sum has no period, nothing tiles. A component's frequency is fixed by the gravity-capillary dispersion; the
 * shader gives it an amplitude from the local sea state, {@code a = sqrt(2 S(ω) D(θ) M)} with M the component's bin
 * measure, an importance-sampling weight ({@code M = (dω/dk) k / (N p(ln k) p(θ))}, p the mixtures of the strata
 * actually drawn: the balance heuristic), so the sum of a²/2 estimates the spectrum's variance without bias, whatever
 * the local sea.
 *
 * <p>When a reference direction turns by more than 30°, a peak wavelength changes by more than 25% or the quality
 * setting changes, a new sea set is drawn and the two cross-fade over 20 s with weights cos/sin (their energies sum to one); the sets are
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
    /** With a second (local) peak: the shares of the box's peak band and of the local peak band. */
    static final double SHARE_MAX = 0.4, SHARE_LOCAL = 0.3;
    /** Anchor reset distance (blocks): phases k·p of the shortest ripples (5 cm) stay below about 3e4 rad. */
    static final double ANCHOR_RESET = 64;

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
        final double dirRef, lambdaHiM, lambdaLocalM, dir2;

        SeaSet(List<Comp> comps, double dirRef, double lambdaHiM, double lambdaLocalM, double dir2) {
            this.comps = comps;
            this.dirRef = dirRef;
            this.lambdaHiM = lambdaHiM;
            this.lambdaLocalM = lambdaLocalM;
            this.dir2 = dir2;
        }
    }

    private final SplittableRandom seeds;
    private int seaCount = 36, rippleCount = 12;
    private boolean recount;
    private SeaSet current, previous;
    private List<Comp> ripples;
    private double fadeStart = Double.NaN;
    private double anchorX = Double.NaN, anchorZ = Double.NaN;
    private final float[] texels = new float[WIDTH * 2 * 4];
    private final Comp[] order = new Comp[WIDTH];
    private final double[] orderWeight = new double[WIDTH];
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
            if (ripple != rippleCount) ripples = null;
            rippleCount = ripple;
            recount = true;   // the sea set cross-fades to the new count
        }
    }

    public void reset() {
        current = previous = null;
        ripples = null;
        anchorX = anchorZ = Double.NaN;
        fadeStart = Double.NaN;
    }

    /** As {@link #update(double, double, double, double, double)} with one peak and one direction. */
    public void update(double timeS, double dirRef, double lambdaPeakMaxM) {
        update(timeS, dirRef, lambdaPeakMaxM, lambdaPeakMaxM, Double.NaN);
    }

    /**
     * Brings the sets up to date with the sea: {@code dirRef} the mean direction of the waves where the player is
     * (rad, atan2(z, x)), {@code lambdaPeakMaxM} the longest peak wavelength in the box (m), {@code lambdaLocalM} the
     * peak wavelength where the player is (m, 0 or NaN: none), {@code dir2} a second direction there (a swell
     * crossing the wind sea; NaN: none).
     */
    public void update(double timeS, double dirRef, double lambdaPeakMaxM, double lambdaLocalM, double dir2) {
        double hi = Math.max(4, Math.min(800, 1.5 * lambdaPeakMaxM));
        double local = lambdaLocalM > 0 && 1.5 * lambdaLocalM < hi / 4 ? Math.max(1.2, 1.5 * lambdaLocalM) : Double.NaN;
        double d2 = Double.isNaN(dir2) || Math.abs(SeaStateMemory.angle(dirRef, dir2)) < Math.toRadians(45) ? Double.NaN : dir2;
        if (ripples == null) ripples = drawRipples(seeds.nextLong(), rippleCount);
        if (current == null) {
            current = drawSea(seeds.nextLong(), seaCount, dirRef, hi, local, d2);
            previous = null;
            fadeStart = Double.NaN;
            recount = false;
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
        boolean turned2 = Double.isNaN(current.dir2) != Double.isNaN(d2)
                || !Double.isNaN(d2) && Math.abs(SeaStateMemory.angle(current.dir2, d2)) > TURN;
        double ratio = hi / current.lambdaHiM;
        boolean localChanged = Double.isNaN(current.lambdaLocalM) != Double.isNaN(local)
                || !Double.isNaN(local) && Math.abs(Math.log(local / current.lambdaLocalM)) > Math.log(1.25);
        if (recount || turned || turned2 || localChanged || ratio > 1.25 || ratio < 0.8) {
            previous = current;
            current = drawSea(seeds.nextLong(), seaCount, dirRef, hi, local, d2);
            fadeStart = timeS;
            recount = false;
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
        // merge the two sets by falling wavelength (each set is sorted)
        List<Comp> a = current != null ? current.comps : List.of(), b = previous != null ? previous.comps : List.of();
        int ia = 0, ib = 0, i = 0;
        double wa = previous == null ? 1 : wCur;
        while (i < WIDTH && (ia < a.size() || ib < b.size())) {
            boolean takeA = ib >= b.size() || ia < a.size() && a.get(ia).kM <= b.get(ib).kM;
            order[i] = takeA ? a.get(ia++) : b.get(ib++);
            orderWeight[i] = takeA ? wa : wPrev;
            i++;
        }
        for (int j = 0; j < i; j++) put(j, order[j], orderWeight[j], timeS, mpb);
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
        return dirPdf(rel, 0.5, 0.0, Double.NaN);
    }

    /** The direction mixture: share {@code s1} in a ±60° window around 0, {@code s2} around {@code rel2}, the rest over the circle. */
    static double dirPdf(double rel, double s1, double s2, double rel2) {
        double p = (1 - s1 - s2) / (2 * Math.PI);
        if (Math.abs(rel) < WINDOW) p += s1 / (2 * WINDOW);
        if (s2 > 0 && Math.abs(SeaStateMemory.angle(rel2, rel)) < WINDOW) p += s2 / (2 * WINDOW);
        return p;
    }

    static SeaSet drawSea(long seed, int n, double dirRef, double lambdaHiM) {
        return drawSea(seed, n, dirRef, lambdaHiM, Double.NaN, Double.NaN);
    }

    /**
     * A sea set: {@code lambdaHiM} the longest wavelength (1.5 x the box's longest peak), {@code lambdaLocalM} 1.5 x
     * a much shorter peak where the player is (NaN: none), {@code dir2} a second direction window (NaN: none).
     */
    static SeaSet drawSea(long seed, int n, double dirRef, double lambdaHiM, double lambdaLocalM, double dir2) {
        SplittableRandom r = new SplittableRandom(seed);
        double kLo = 2 * Math.PI / lambdaHiM, kHi = 2 * Math.PI / SEA_MIN_M, lnK = Math.log(kHi / kLo);
        // strata of ln k (relative to kLo): [lo, hi) and their counts. Most of a sea's energy lies within
        // 0.67-9 x its peak wavenumber (to 3 x its frequency): more waves where the energy is (a few dominant waves
        // would beat visibly)
        double[][] band = new double[3][];
        int[] cnt = new int[3];
        band[0] = new double[]{0, Math.min(Math.log(PEAK_BAND), lnK)};
        boolean two = !Double.isNaN(lambdaLocalM) && lambdaLocalM < lambdaHiM;
        if (two) {
            double l0 = Math.log(lambdaHiM / lambdaLocalM);
            band[1] = new double[]{Math.min(l0, lnK), Math.min(l0 + Math.log(PEAK_BAND), lnK)};
            if (band[1][1] - band[1][0] < 0.1) two = false;
        }
        band[2] = new double[]{0, lnK};
        boolean rest = band[0][1] < lnK;
        if (two) {
            cnt[0] = (int) Math.round(SHARE_MAX * n);
            cnt[1] = (int) Math.round(SHARE_LOCAL * n);
        } else {
            cnt[0] = rest ? (int) Math.round(PEAK_SHARE * n) : n;
        }
        cnt[2] = n - cnt[0] - cnt[1];
        double[] us = new double[n];
        int m = 0;
        for (int g = 0; g < 3; g++) {
            for (int j = 0; j < cnt[g]; j++) us[m++] = band[g][0] + (j + r.nextDouble()) / cnt[g] * (band[g][1] - band[g][0]);
        }
        java.util.Arrays.sort(us);
        // directions: half in windows (split between the two when a second direction is given), half over the circle
        boolean win2 = !Double.isNaN(dir2);
        double rel2 = win2 ? SeaStateMemory.angle(dirRef, dir2) : Double.NaN;
        int nWin = (n + 1) / 2, nAll = n - nWin;
        int nW2 = win2 ? nWin / 2 : 0, nW1 = nWin - nW2;
        int[] permW1 = permutation(nW1, r), permW2 = permutation(nW2, r), permAll = permutation(nAll, r);
        double offAll = r.nextDouble() * 2 * Math.PI;
        double s1 = (double) nW1 / n, s2 = (double) nW2 / n;
        List<Comp> out = new ArrayList<>(n);
        int i1 = 0, i2 = 0, ia = 0;
        for (int j = 0; j < n; j++) {
            double u = us[j];
            double pdf = 0;   // density of ln k: the mixture of the strata drawn
            for (int g = 0; g < 3; g++) {
                if (cnt[g] > 0 && u >= band[g][0] && u <= band[g][1]) pdf += (double) cnt[g] / n / (band[g][1] - band[g][0]);
            }
            double k = kLo * Math.exp(u);
            double rel;
            if (j % 2 == 0 && i1 + i2 < nWin) {
                boolean second = win2 && (i2 < nW2) && ((j / 2) % 2 == 1 || i1 >= nW1);
                if (second) rel = rel2 - WINDOW + (permW2[i2++] + r.nextDouble()) * (2 * WINDOW / nW2);
                else rel = -WINDOW + (permW1[i1++] + r.nextDouble()) * (2 * WINDOW / nW1);
            } else if (ia < nAll) {
                rel = offAll + (permAll[ia++] + r.nextDouble()) * (2 * Math.PI / nAll);
            } else {
                rel = -WINDOW + (permW1[i1++] + r.nextDouble()) * (2 * WINDOW / nW1);
            }
            rel = Math.atan2(Math.sin(rel), Math.cos(rel));
            Comp c = comp(k, dirRef + rel, r);
            c.measure = SeaSpectrum.groupVelocity(k) * k / (n * pdf) / dirPdf(rel, s1, s2, rel2);
            c.set = 0;
            out.add(c);
        }
        out.sort(Comparator.comparingDouble(c -> -c.lambda()));
        return new SeaSet(out, dirRef, lambdaHiM, lambdaLocalM, dir2);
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
