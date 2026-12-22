package com.github.xandergos.terraindiffusionmc.worldgen;

import com.github.xandergos.terraindiffusionmc.pipeline.FastNoiseLite;
import com.github.xandergos.terraindiffusionmc.worldgen.Geology.Formation;
import com.github.xandergos.terraindiffusionmc.worldgen.Geology.Sequence;

/**
 * How the rock shapes a steep hillside: which beds stand as cliffs, which lie back as slopes and benches, and how the
 * joints break a face into buttresses. It works on the same {@link Geology} the world is built from, so a cliff is a
 * hard bed you can see and the bench below it a soft one.
 *
 * <h2>Cliffs and benches</h2>
 * The steepest slope a rock mass can hold falls with its height (Culmann 1875, as Schmidt and Montgomery 1995, Science
 * 270: 617-620, use it for the relief of mountains):
 * <pre>Hc = 4 c / gamma * sin(beta) cos(phi) / (1 - cos(beta - phi))</pre>
 * with the cohesion {@code c} and friction angle {@code phi} of the whole jointed mass, not of a hand sample. Each
 * formation gets its angle {@code beta} from its thickness: massive sandstone, limestone and basalt stand near
 * vertical, thick shale and mudstone lie back at 35 to 45 degrees (Selby 1980 finds the same from rock-mass strength).
 * Inside a formation thin beds of the other kind make ledges in the shale and recesses in the cliffs.
 *
 * <p>A hillside cut through a pile of beds keeps its mean slope but spends it unevenly: each bed is as steep, compared
 * with its neighbours, as its limit angle is ({@link #displacement}). The ground height is moved up or down by at most
 * a few tens of metres to do so, the mean over a couple of hundred metres of rock staying where it was.
 *
 * <h2>Joints</h2>
 * Faces break along near-vertical joints in two sets, along and across the foliation, into blocks from ten to some
 * seventy metres wide that stand a little forward or back of each other ({@link #jointOffset}).
 */
public final class RockFaces {
    private RockFaces() {
    }

    /** Unit weight of rock (kN/m3). */
    private static final double GAMMA = 25.0;
    /** Steepest face (degrees): faces lean back a little even in the strongest rock. */
    private static final double STEEPEST = 80.0;
    /** Rock mass classes: cohesion (kPa) and friction angle (degrees). */
    private static final double[] MASSIVE = {900, 40}, STRONG = {450, 37}, FAIR = {140, 32}, WEAK = {45, 27}, CLAYEY = {25, 24};
    /** The pile repeats its formations; how strong each is and the thin beds in it repeat only after this much rock (m). */
    private static final double REPEAT = 3500.0;
    /** How unevenly a hillside's run is spent between hard and soft beds, on steep and on moderate hillsides. */
    private static final double CONTRAST_STEEP = 2.1, CONTRAST_MODERATE = 2.2;
    /** Half width (m, standard deviation) of the window of rock over which the mean slope is kept. */
    private static final double KEEP = 85.0;

    /** Rock mass of a formation, by name (blocks do not tell: a stone "shale" is as weak as shale). */
    private static double[] mass(String formation) {
        return switch (formation) {
            case "white sandstone", "red sandstone", "massive limestone", "basalt flow", "ridge quartzite" -> MASSIVE;
            case "cap limestone", "grey limestone", "dolomite", "marble", "limestone", "sandstone", "andesite",
                    "ridge sandstone", "valley limestone" -> STRONG;
            case "chalk", "brown sandstone", "arkose", "red beds", "breccia" -> FAIR;
            case "mudstone", "marl", "flow top" -> CLAYEY;
            default -> WEAK;   // shales, coal measures, siltstone, tuff
        };
    }

    /** Resistance -1 (clay) .. 1 (massive sandstone, limestone, basalt) of a formation, for the 3D weathering of faces. */
    static float resistance(Formation f) {
        double[] m = mass(f.name());
        return m == MASSIVE ? 1f : m == STRONG ? 0.7f : m == FAIR ? 0f : m == WEAK ? -0.7f : -1f;
    }

    /** The steepest gradient (rise over run) a face of height h (m) in this rock mass holds. */
    static double limitGradient(double cohesion, double phiDeg, double h) {
        if (cohesion <= 0) return Math.tan(Math.toRadians(phiDeg));
        double phi = Math.toRadians(phiDeg), lo = phi + 1e-3, hi = Math.toRadians(STEEPEST);
        double k = 4 * cohesion / GAMMA * Math.cos(phi);
        if (k * Math.sin(hi) / (1 - Math.cos(hi - phi)) >= h) return Math.tan(hi);
        for (int i = 0; i < 40; i++) {
            double b = 0.5 * (lo + hi);
            if (k * Math.sin(b) / (1 - Math.cos(b - phi)) > h) lo = b;
            else hi = b;
        }
        return Math.tan(lo);
    }

    /** Displacement of the ground (m, up) by depth below the pile's datum, repeating. */
    private static final class Pile {
        final Sequence seq;
        /** Displacement by depth on steep hillsides and on moderate ones: of the formations alone, and with their thin beds. */
        final float[] steep, moderate, steepThin, moderateThin;

        Pile(Sequence seq, double[][] units, long salt) {
            this.seq = seq;
            double period = 0, mean = 0, lava = seq == Geology.VOLCANIC_V1_SEQ ? 2 : 1;
            for (double[] u : units) {
                period += u[0];
                mean += u[0] * Math.log(limitGradient(u[1], u[2], Math.min(120, u[0])));
            }
            mean /= period;
            int cycles = Math.max(3, (int) Math.ceil(REPEAT / period));
            int n = (int) Math.round(period * cycles);
            double[] g = new double[n], plain = new double[n];
            double top = 0;
            int filled = 0;
            for (int c = 0; c < cycles; c++) {
                for (int k = 0; k < units.length; k++) {
                    double[] u = units[k];
                    int a = filled, b = Math.min(n, (int) Math.round(top + u[0]));
                    if (c == cycles - 1 && k == units.length - 1) b = n;
                    double tan = limitGradient(u[1], u[2], Math.min(120, u[0]));
                    // no two beds of a kind are alike: most are middling, some make the cliffs and slopes one sees; a
                    // thin one is easily covered or cut through, a thick one hardly
                    double least = 0.1 + 0.65 * Math.min(1, u[0] / 120), odd = Geology.u01(Geology.hash(salt, c, k, units.length, 7002));
                    tan = Math.exp(mean + (least + (1 - least) * odd * Math.sqrt(odd)) * (Math.log(tan) - mean));
                    for (int i = a; i < b; i++) plain[i] = g[i] = 1 / tan;
                    // thin beds of the other kind, a few of them strong: hard ones 4 to 10 m thick every 18 to 55 m of
                    // shale make its ledges, soft ones 2 to 5 m thick every 15 to 110 m of hard rock the recesses in
                    // its cliffs (rubble between lava flows, which are thicker: half as many)
                    boolean weak = tan < 1.6;
                    if (u[1] <= 0) {
                        filled = b;
                        top += u[0];
                        continue;
                    }
                    long h = Geology.hash(salt, c, k, units.length, 7001);
                    int i = a;
                    while (true) {
                        h = Geology.mix(h + 1);
                        double far = Geology.u01(h);
                        i += weak ? 18 + (int) (37 * far) : (int) (lava * (15 + 95 * far * far));
                        h = Geology.mix(h + 2);
                        int t = weak ? 4 + (int) (6 * Geology.u01(h)) : 2 + (int) (3 * Geology.u01(h));
                        if (i + t >= b) break;
                        h = Geology.mix(h + 3);
                        double strong = 0.15 + 0.8 * Geology.u01(h);
                        double other = tan * Math.pow((weak ? 6.0 : 0.7) / tan, strong);
                        for (int q = i; q < i + t; q++) g[q] = 1 / other;
                        i += t;
                    }
                    filled = b;
                    top += u[0];
                }
            }
            double less = seq == null ? 0.85 : 1.0;   // walls of one rock are less even in their steepness than beds
            steep = spend(plain, CONTRAST_STEEP * less);
            moderate = spend(plain, CONTRAST_MODERATE * less);
            steepThin = spend(g, CONTRAST_STEEP * less);
            moderateThin = spend(g, CONTRAST_MODERATE * less);
        }

        /**
         * Displacement (m) that gives each metre of rock a share {@code run^contrast} of the hillside's horizontal run.
         * On a hillside about as steep as its beds can stand the share is the run the bed needs at its limit angle. On a
         * gentler one the hard beds still stand at theirs, undercut as the soft ones wear back, and the soft beds take
         * up the difference: a stronger contrast.
         */
        private static float[] spend(double[] run, double contrast) {
            int n = run.length;
            double[] g = new double[n];
            for (int i = 0; i < n; i++) g[i] = Math.pow(run[i], contrast);
            g = blur(g, 1.0);
            double[] mean = blur(g, KEEP);
            double sum = 0;
            for (int i = 0; i < n; i++) sum += g[i] /= mean[i];
            // horizontal position (as depth of the old, even slope) of each depth of the new one, then turned round
            double[] at = new double[n + 1];
            for (int i = 0; i < n; i++) at[i + 1] = at[i] + g[i] * n / sum;
            float[] move = new float[n + 1];
            int q = 0;
            double avg = 0;
            for (int i = 0; i < n; i++) {
                while (q < n - 1 && at[q + 1] < i) q++;
                double d = q + (i - at[q]) / Math.max(1e-9, at[q + 1] - at[q]);
                move[i] = (float) (i - d);
                avg += move[i] / n;
            }
            for (int i = 0; i < n; i++) move[i] -= (float) avg;
            move[n] = move[0];
            return move;
        }

        float at(double depth, float hillside, float thin) {
            float t = Math.max(0f, Math.min(1f, (hillside - 0.55f) / 0.8f)), d = 0f;
            if (t > 0f && thin < 1f) d += t * (1f - thin) * at(steep, depth);
            if (t > 0f && thin > 0f) d += t * thin * at(steepThin, depth);
            if (t < 1f && thin < 1f) d += (1f - t) * (1f - thin) * at(moderate, depth);
            if (t < 1f && thin > 0f) d += (1f - t) * thin * at(moderateThin, depth);
            return d;
        }

        private static float at(float[] move, double depth) {
            int n = move.length - 1;
            double u = depth - Math.floor(depth / n) * n;
            int i = Math.min(n - 1, (int) u);
            float t = (float) (u - i);
            return move[i] + t * (move[i + 1] - move[i]);
        }

        private static double[] blur(double[] a, double sd) {
            int n = a.length, r = Math.min(n / 2, (int) Math.ceil(3 * sd));
            double[] k = new double[2 * r + 1], o = new double[n];
            double s = 0;
            for (int i = -r; i <= r; i++) s += k[i + r] = Math.exp(-0.5 * i * i / (sd * sd));
            for (int i = 0; i < n; i++) {
                double v = 0;
                for (int d = -r; d <= r; d++) v += k[d + r] * a[Math.floorMod(i + d, n)];
                o[i] = v / s;
            }
            return o;
        }
    }

    private static double[][] units(Sequence s) {
        Formation[] f = s.formations();
        double[][] u = new double[f.length][];
        for (int i = 0; i < f.length; i++) {
            double[] m = mass(f[i].name());
            u[i] = new double[]{f[i].thick(), m[0], m[1]};
        }
        return u;
    }

    /**
     * Unbedded rock (granite, gneiss): walls 40 to 100 m high, and between them ledges and ramps along sheeting joints
     * and shear zones, where the rock is crushed and debris rests near its angle of repose (cohesion 0).
     */
    private static final double[][] CRYSTALLINE = {{62, 900, 40}, {24, 0, 36}, {97, 900, 40}, {33, 0, 38}, {44, 900, 40},
            {16, 0, 35}, {78, 900, 40}, {28, 0, 37}};

    /** The piles by index; 0 is unbedded rock. */
    private static final Pile[] PILES;

    static {
        Sequence[] s = {null, Geology.sequenceFor(com.github.xandergos.terraindiffusionmc.pipeline.BiomeClassifier.Province.SANDSTONE),
                Geology.sequenceFor(com.github.xandergos.terraindiffusionmc.pipeline.BiomeClassifier.Province.LIMESTONE),
                Geology.sequenceFor(com.github.xandergos.terraindiffusionmc.pipeline.BiomeClassifier.Province.SOFT_SEDIMENT),
                Geology.VOLCANIC_V1_SEQ,
                Geology.sequenceFor(com.github.xandergos.terraindiffusionmc.pipeline.BiomeClassifier.Province.GRANITE),
                Geology.sequenceFor(com.github.xandergos.terraindiffusionmc.pipeline.BiomeClassifier.Province.ORDINARY)};
        PILES = new Pile[s.length];
        for (int i = 0; i < s.length; i++) PILES[i] = new Pile(s[i], s[i] == null ? CRYSTALLINE : units(s[i]), 0x51A7 + i);
    }

    /** Coordinates (m) along and across the foliation of this world's rock at world metres. */
    public static double[] foliation(double mx, double mz) {
        return Geology.foliation(Geology.rockSeed(), mx, mz);
    }

    /**
     * How far (m, up) the ground moves where the even slope lies {@code depth} metres below the datum of pile
     * {@code pile}, on a hillside of mean gradient {@code hillside}, the thin beds showing by {@code thin} (0..1).
     */
    public static float displacement(int pile, double depth, float hillside, float thin) {
        return PILES[pile].at(depth, hillside, thin);
    }

    /**
     * How far the thin beds stand out at a place and depth (0..1): a ledge runs on for some hundred metres and is then
     * lost, as beds thin out and debris from above covers them. Walls keep fewer: they break along joints from top to
     * bottom, thin beds and all.
     */
    public static float ledges(double mx, double mz, double depth, float hillside) {
        float n = LEDGE.GetNoise((float) (mx / 210.0), (float) (depth / 120.0), (float) (mz / 210.0));
        float t = Math.max(0f, Math.min(1f, (hillside - 0.6f) / 0.6f));
        return Math.max(0f, Math.min(1f, 1f - 0.6f * t + 1.3f * n));
    }

    /** The rock under one place, as the shape of the ground needs it. */
    public static final class Rock {
        /** Pile of beds, or -1 where the beds shape nothing (sea floor, fold belts whose ridges are drawn already). */
        public int pile;
        /** Height (m) of the pile's datum: beds lie at {@code datum - depth}. */
        public float datum;
        /** Height (m) of the top of the unbedded rock, or -1e4. */
        public float crystalTop;
        /** Datum (m) of the ledges of the unbedded rock, tilted across the foliation. */
        public float crystalDatum;
        /** Coordinates (m) along and across the foliation. */
        public double along, across;
    }

    /**
     * The rock at a block column whose ground stands at surfaceM (m), regionalM in the mean over about 1 km.
     */
    public static Rock rock(int x, int z, float surfaceM, float regionalM) {
        Geology.Column c = new Geology.Column(x, z, surfaceM, regionalM, 0f);
        Rock r = new Rock();
        r.pile = -1;
        for (int i = 1; i < PILES.length; i++) if (PILES[i].seq == c.seq) r.pile = i;
        r.along = c.along;
        r.across = c.across;
        r.datum = c.datum + (c.massive ? c.lobe : 0f);
        double top = c.folded ? Math.max(c.basementTop, c.plutonTop) : c.datum - c.seq.cover();
        r.crystalTop = (float) Math.max(-1e4, top);
        double res = c.res;
        r.crystalDatum = (float) (0.28 * c.across + 45.0 * SHEET.GetNoise((float) (x * res / 420.0), (float) (z * res / 420.0)));
        return r;
    }

    private static final FastNoiseLite SHEET = Geology.noise(88_211, 2);
    private static final FastNoiseLite BEND = Geology.noise(88_427, 2), LEDGE = Geology.noise(88_609, 1);

    /**
     * Share (0..1) of the ledges and walls of unbedded rock at a place and height: sheeting joints and shear zones run
     * through a mountainside here and there, not all round it as beds do.
     */
    public static float sheeting(double mx, double mz, double height) {
        float n = SHEET.GetNoise((float) (mx / 330.0) + 17f, (float) (height / 130.0), (float) (mz / 330.0));
        float t = Math.max(0f, Math.min(1f, (n - 0.05f) / 0.5f));
        return t * t * (3f - 2f * t);
    }

    /** Joint block sizes (m) along the first set (the second is a third wider), and how far they stand out, as a share. */
    private static final double[] JOINT = {46.0, 17.0};
    private static final double[] STAND = {0.30, 0.30};

    /**
     * How far (m) the face stands out at a place, one value for each joint-bounded block: about -21 to 21.
     *
     * @param mx,mz        world metres
     * @param along,across foliation coordinates there (m)
     */
    public static float jointOffset(double mx, double mz, double along, double across) {
        double a = along + 13.0 * BEND.GetNoise((float) (mx / 95.0), (float) (mz / 95.0));
        double b = across + 13.0 * BEND.GetNoise((float) (mx / 95.0) + 31.7f, (float) (mz / 95.0) - 12.3f);
        double d = 0;
        // joints are patchy: smooth panels between broken ones
        double broken = Math.max(0.0, Math.min(1.0, 0.5 + 1.1 * BEND.GetNoise((float) (mx / 240.0) - 5.2f, (float) (mz / 240.0) + 8.9f)));
        double open = Math.max(0.0, Math.min(1.0, 0.5 + 1.1 * BEND.GetNoise((float) (mx / 310.0) + 14.8f, (float) (mz / 310.0) + 3.3f)));
        for (int k = 0; k < JOINT.length; k++) {
            int i = cell(a / JOINT[k], k);
            double off = Geology.u01(Geology.hash(0x3C1F, i, k, 0, 811));
            int j = cell(b / (JOINT[k] * 1.33) + off, k + 2);
            d += (k == 0 ? 0.3 + 1.2 * open : 0.3 + 1.2 * broken) * STAND[k] * JOINT[k] * (2.0 * Geology.u01(Geology.hash(0x3C1F, i, k + 7, j, 812)) - 1.0);
        }
        return (float) d;
    }

    /** The joint-bounded slab a coordinate (in mean spacings) lies in: spacings between 0.4 and 1.6 of the mean. */
    private static int cell(double u, int set) {
        int i = (int) Math.floor(u + 0.5);
        double joint = i + 0.6 * (Geology.u01(Geology.hash(0x3C1F, i, set, 0, 815)) - 0.5);
        return u >= joint ? i : i - 1;
    }

    /**
     * How much more easily water cuts here than in the rock between fracture zones (1 .. about 5): zones of close
     * joints, some 70 and 110 m apart in two sets, are where chutes and couloirs open.
     */
    public static float fracture(double mx, double mz, double along, double across) {
        double v = 1.0;
        for (int k = 0; k < 2; k++) {
            double sp = k == 0 ? 70.0 : 112.0;
            double u = (k == 0 ? along : 0.35 * along + 0.94 * across)
                    + 30.0 * BEND.GetNoise((float) (mx / 170.0) + 9f * k, (float) (mz / 170.0));
            double w = k == 0 ? across : 0.94 * along - 0.35 * across;
            int i = (int) Math.floor(u / sp);
            double at = (0.25 + 0.5 * Geology.u01(Geology.hash(0x3C1F, i, k, 0, 813))) * sp;
            double open = 0.5 + 0.5 * Geology.value2(0x3C1F, (float) (w / 220.0) + 7.7f * i, 3.1f * i, 814 + k);
            double d = (u - i * sp - at) / 7.0;
            v *= Math.exp(Math.log(5.0) * open * Math.exp(-d * d));
        }
        return (float) Math.min(6.0, v);
    }
}
