package com.github.xandergos.terraindiffusionmc.worldgen;

import com.github.xandergos.terraindiffusionmc.pipeline.BiomeClassifier;
import com.github.xandergos.terraindiffusionmc.world.WorldShapes;
import com.github.xandergos.terraindiffusionmc.pipeline.FastNoiseLite;
import com.github.xandergos.terraindiffusionmc.world.ExactPlaces;
import com.github.xandergos.terraindiffusionmc.worldgen.Geology.Formation;
import com.github.xandergos.terraindiffusionmc.worldgen.Geology.Sequence;
import com.github.xandergos.terraindiffusionmc.worldgen.rock.RockKind;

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
    /** The same in sandstone country of new worlds (see the walls measured in the wiki, Hills and Cliffs). */
    static final double SANDSTONE_STEEP = 3.0, SANDSTONE_MODERATE = 2.6;
    /** Half width (m, standard deviation) of the window of rock over which the mean slope is kept. */
    static final double KEEP = 85.0;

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

    /**
     * Whether a wall of this rock stands by its joints and not by its beds: massive rock, and lava, whose flows part along columns.
     * (Hills in worlds whose rock has a history.)
     */
    public static boolean bedless(RockKind k) {
        return k.group == RockKind.Group.VOLCANIC || k.group == RockKind.Group.PLUTONIC || k.mass == RockKind.Mass.MASSIVE;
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
        /** How much of the rock within some 15 m of each depth is weak enough to slide (0..1). */
        final float[] weak;
        /** How strong the rock is as the cap of a cliff at each depth (0..1): limestone, sandstone and lava, not red beds or shale. */
        final float[] cap;

        Pile(Sequence seq, double[][] units, long salt) {
            this(seq, units, salt, CONTRAST_STEEP, CONTRAST_MODERATE);
        }

        Pile(Sequence seq, double[][] units, long salt, double contrastSteep, double contrastModerate) {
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
                    // thin beds of the other kind, a few of them strong: hard ones 4 to 10 m thick every 9 to 27 m of
                    // shale make its ledges, soft ones 2 to 5 m thick every 7 to 55 m of hard rock the recesses in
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
                        i += (int) (weak ? 9 + 18.5 * far : lava * (7.5 + 47.5 * far * far));
                        h = Geology.mix(h + 2);
                        int t = weak ? 4 + (int) (6 * Geology.u01(h)) : 2 + (int) (3 * Geology.u01(h));
                        if (i + t >= b) break;
                        h = Geology.mix(h + 3);
                        double strong = 0.4 + 0.55 * Geology.u01(h);
                        double other = tan * Math.pow((weak ? 6.0 : 0.7) / tan, strong);
                        for (int q = i; q < i + t; q++) g[q] = 1 / other;
                        i += t;
                    }
                    filled = b;
                    top += u[0];
                }
            }
            weak = new float[n + 1];
            cap = new float[n + 1];
            double[] soft = new double[n], hard = new double[n];
            if (seq != null) {
                top = 0;
                for (int c = 0, i = 0; c < cycles; c++) {
                    for (double[] u : units) {
                        top += u[0];
                        // clay and shale fail in slides, hard beds only ride on them; old rock is hardened
                        double q = u[1] <= CLAYEY[0] ? 1 : u[1] <= WEAK[0] ? 0.8 : u[1] <= FAIR[0] ? 0.25 : 0;
                        if (seq == OLD) q = 0;
                        double strong = u[1] >= STRONG[0] && seq != OLD ? 1 : 0;
                        for (; i < n && i < top; i++) {
                            soft[i] = q;
                            hard[i] = strong;
                        }
                    }
                }
                soft = blur(soft, 14.0);
                hard = blur(hard, 2.0);
            }
            for (int i = 0; i <= n; i++) weak[i] = (float) soft[i % n];
            for (int i = 0; i <= n; i++) cap[i] = (float) hard[i % n];
            double less = seq == null ? 0.85 : 1.0;   // walls of one rock are less even in their steepness than beds
            double onSteep = less * contrastSteep, onModerate = less * contrastModerate;
            steep = spend(plain, onSteep);
            moderate = spend(plain, onModerate);
            steepThin = spend(g, onSteep);
            moderateThin = spend(g, onModerate);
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

    /** Panels of a wall between ramps: closer together than its ledges, and the ramps narrow. */
    private static final double[][] PANELS = {{34, 900, 40}, {11, 0, 37}, {58, 900, 40}, {15, 0, 38}, {24, 900, 40},
            {9, 0, 36}, {45, 900, 40}, {13, 0, 37}, {71, 900, 40}, {10, 0, 38}};

    /** The old, folded and broken rock of ordinary hills: soil covers its beds, and it is too hard to slide. */
    private static final Sequence OLD = Geology.sequenceFor(BiomeClassifier.Province.ORDINARY);

    /** The piles by index; 0 is unbedded rock. */
    private static final Pile[] PILES;
    /** Index of the pile of sandstone country, and that pile as new worlds have it (see {@link WorldShapes}). */
    private static final int SANDSTONE = 1;
    private static final Pile SANDSTONE_MEASURED;
    /** Index of the pile that holds the ramps of unbedded rock. */
    public static final int RAMPS;

    static {
        Sequence[] s = {null, Geology.sequenceFor(BiomeClassifier.Province.SANDSTONE),
                Geology.sequenceFor(BiomeClassifier.Province.LIMESTONE),
                Geology.sequenceFor(BiomeClassifier.Province.SOFT_SEDIMENT),
                Geology.VOLCANIC_V1_SEQ,
                Geology.sequenceFor(BiomeClassifier.Province.GRANITE),
                OLD};
        PILES = new Pile[s.length + 1];
        RAMPS = s.length;
        for (int i = 0; i < s.length; i++) PILES[i] = new Pile(s[i], s[i] == null ? CRYSTALLINE : units(s[i]), 0x51A7 + i);
        PILES[RAMPS] = new Pile(null, PANELS, 0x51C9);
        SANDSTONE_MEASURED = new Pile(s[SANDSTONE], units(s[SANDSTONE]), 0x51A7 + SANDSTONE, SANDSTONE_STEEP, SANDSTONE_MODERATE);
    }

    private static Pile pile(int i) {
        return i == SANDSTONE && WorldShapes.measured() ? SANDSTONE_MEASURED : PILES[i];
    }

    /** Whether soil covers a pile's beds even in dry country. */
    public static boolean mantled(int pile) {
        return pile > 0 && PILES[pile].seq == OLD;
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
        return pile(pile).at(depth, hillside, thin);
    }

    /** How weak the rock is (0..1) about a depth below the datum of a pile: clay, shale and tuff fail in slides. */
    public static float weakness(int pile, double depth) {
        return Pile.at(PILES[pile].weak, depth);
    }

    /**
     * How well the rock about a depth below the datum of a pile stands as a sharp rim over gentle ground (0..1): strong
     * limestone, sandstone and lava cap the beds under them; red beds, marl, mudstone and shale wear round.
     */
    public static float cap(int pile, double depth) {
        return Pile.at(PILES[pile].cap, depth);
    }

    /** Least thickness (m) of a formation of sandstone whose joints stand far apart, as in the Navajo Sandstone of Zion. */
    static final double THICK = 200;

    /** Whether a depth below the datum of a pile lies in a thick massive sandstone. */
    public static boolean thickSandstone(int pile, double depth) {
        if (pile != SANDSTONE) return false;
        Sequence seq = PILES[pile].seq;
        double cover = 0;
        for (Formation f : seq.formations()) cover += f.thick();
        double u = depth - Math.floor(depth / cover) * cover;
        for (Formation f : seq.formations()) {
            if (u < f.thick()) return f.thick() >= THICK && mass(f.name()) == MASSIVE;
            u -= f.thick();
        }
        return false;
    }

    /**
     * How far the thin beds stand out at a place and depth (0..1): a ledge runs on for some hundred metres and is then
     * lost, as beds thin out and debris from above covers them. Walls keep fewer: they break along joints from top to
     * bottom, thin beds and all.
     */
    public static float ledges(double mx, double mz, double depth, float hillside) {
        float n = LEDGE.GetNoise((float) (mx / 210.0), (float) (depth / 360.0), (float) (mz / 210.0));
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
        Geology.Column c = Geology.Column.byRegion(x, z, surfaceM, regionalM);
        Rock r = new Rock();
        r.pile = -1;
        for (int i = 1; i < RAMPS; i++) if (PILES[i].seq == c.seq) r.pile = i;
        r.along = c.along;
        r.across = c.across;
        r.datum = c.datum + (c.massive ? c.lobe : 0f);
        double top = c.folded ? Math.max(c.basementTop, c.plutonTop) : c.datum - c.seq.cover();
        r.crystalTop = (float) Math.max(-1e4, top);
        double res = c.res;
        r.crystalDatum = (float) (0.28 * c.across + 45f * SHEET.GetNoise((float) (x * res / 420.0), (float) (z * res / 420.0)));
        return r;
    }

    /** The same at world metres where the beds are read from the rock itself ({@link WallColumn}): only its joints and ledges. */
    public static Rock joints(double mx, double mz) {
        Rock r = new Rock();
        r.pile = -1;
        r.crystalTop = -1e4f;
        double[] f = foliation(mx, mz);
        r.along = f[0];
        r.across = f[1];
        r.crystalDatum = (float) (0.28 * r.across + 45f * SHEET.GetNoise((float) (mx / 420.0), (float) (mz / 420.0)));
        return r;
    }

    /**
     * Datum (m) of the ramps of unbedded rock: joints that dip steeply along the hillside cut a wall into leaning
     * panels, with a narrow ramp between each two.
     */
    public static double rampDatum(double mx, double mz, double along, double across) {
        return 0.4 * along - 0.2 * across + 12.0 * SHEET.GetNoise((float) (mx / 260.0) - 21f, (float) (mz / 260.0) + 9f);
    }

    /** Share (0..1) of the ramps at a place and height, where the ledges have {@code ledges} of it. */
    public static float ramps(double mx, double mz, double height, float ledges) {
        float n = SHEET.GetNoise((float) (mx / 280.0) - 33f, (float) (height / 480.0), (float) (mz / 280.0) + 5f);
        float t = Math.max(0f, Math.min(1f, (n + 0.15f) / 0.4f));
        return (1f - ledges) * t * t * (3f - 2f * t);
    }

    /**
     * How much of its cliffs and benches a pile of beds shows at a place and depth: beds pinch out, and soil and scree
     * lie over them for a while, then they come out again some hundred metres on.
     */
    public static float outcrop(double mx, double mz, double depth) {
        float n = LEDGE.GetNoise((float) (mx / 260.0) + 41f, (float) (depth / 450.0), (float) (mz / 260.0) - 17f);
        float t = Math.max(0f, Math.min(1f, (n + 0.6f) / 0.6f));
        return 0.1f + 0.9f * t * t * (3f - 2f * t);
    }

    /** Beds swell and thin along the hillside: depth (m) in the pile as if they did not. */
    public static double evenDepth(double mx, double mz, double depth) {
        return depth + 7.0 * LEDGE.GetNoise((float) (mx / 420.0) - 9f, (float) (depth / 270.0), (float) (mz / 420.0) + 23f);
    }

    private static final FastNoiseLite SHEET = Geology.noise(88_211, 2);
    private static final FastNoiseLite BEND = Geology.noise(88_427, 2), LEDGE = Geology.noise(88_609, 1);

    /**
     * Share (0..1) of the ledges and walls of unbedded rock at a place and height: sheeting joints and shear zones run
     * through a mountainside here and there, not all round it as beds do.
     */
    public static float sheeting(double mx, double mz, double height) {
        float n = SHEET.GetNoise((float) (mx / 330.0) + 17f, (float) (height / 390.0), (float) (mz / 330.0));
        float t = Math.max(0f, Math.min(1f, (n - 0.05f) / 0.5f));
        return t * t * (3f - 2f * t);
    }

    /** Mean width (m) of the large joint blocks along the first set, and how much wider they are along the second. */
    static final double JOINT = 46.0, JOINT_ACROSS = 1.33;

    /** Values of {@link #bends}. */
    public static final int BENDS = 4;

    /**
     * What changes slowly along the joints at a place: how far (m) the two sets are bent aside, and how broken the rock
     * is by the small joints and by the large ones (0..1). Smooth over some 20 m, so it may be read on a coarse lattice.
     */
    public static void bends(double mx, double mz, float[] out, int o) {
        out[o] = 13f * BEND.at(mx / 95.0, mz / 95.0)
                + 60f * BEND.GetNoise((float) (mx / 420.0) + 3.1f, (float) (mz / 420.0) + 7.7f);
        out[o + 1] = 13f * BEND.at(ExactPlaces.of(mx / 95.0) + 31.7f, ExactPlaces.of(mz / 95.0) - 12.3f)
                + 60f * BEND.GetNoise((float) (mx / 420.0) - 8.4f, (float) (mz / 420.0) + 1.9f);
        // joints are patchy: smooth panels between broken ones
        out[o + 2] = Math.max(0f, Math.min(1f, 0.5f + 1.1f * BEND.GetNoise((float) (mx / 240.0) - 5.2f, (float) (mz / 240.0) + 8.9f)));
        out[o + 3] = Math.max(0f, Math.min(1f, 0.5f + 1.1f * BEND.GetNoise((float) (mx / 310.0) + 14.8f, (float) (mz / 310.0) + 3.3f)));
    }

    /**
     * How far (m) the face stands out at a place: about -60 to 60, half of it within 12.
     *
     * <p>Large blocks lie between master joints of the two sets. Inside each one smaller joints break it up its own way:
     * their direction, their spacing (9 to 30 m) and how far the pieces stand apart are the block's own, and a third of
     * the blocks are whole. A block's face is a facet between its joints, seldom square to the hillside.
     *
     * @param along,across foliation coordinates there (m)
     * @param bend         {@link #bends} there
     */
    public static float jointOffset(double along, double across, float[] bend) {
        return new Joints().offset(along, across, bend);
    }

    /** {@link #jointOffset} of places close together: what is drawn for a block and its pieces is drawn once. For one thread. */
    public static final class Joints {
        private final Facet block = new Facet(), piece = new Facet();
        /** The block looked at last: its place along the first set, its joints of the second, and what was drawn for it. */
        private int i;
        private boolean known;
        private double shift, from = 0, to = -1, step, cs, sn, size;
        private boolean whole;
        private int s;
        private long salt;

        /** {@link RockFaces#jointOffset}. */
        public float offset(double along, double across, float[] bend) {
            double a = along + bend[0], b = across + bend[1], broken = bend[2], open = bend[3];
            double ua = a / JOINT, ub0 = b / (JOINT * JOINT_ACROSS);
            double face = block.at(ua, 0, ub0, 2, 0);
            if (!known || i != block.i) {
                known = true;
                i = block.i;
                shift = Geology.u01(Geology.hash(0x3C1F, i, 0, 0, 811));
                from = 0;
                to = -1;
            }
            double ub = ub0 + shift;
            if (!(ub >= from && ub < to)) draw(cell(ub, 2));
            double d = (0.3 + 1.2 * open) * JOINT * (0.08 * step + 0.92 * face);
            if (!whole) {
                double u = (a * cs - b * sn) / size, v = (a * sn + b * cs) / (size * 1.5);
                // the pieces meet the edge of their block at its own face
                double edge = Math.min(Math.min(ua - block.a0, block.a1 - ua), Math.min(ub - from, to - ub));
                d += Math.min(1.0, 6.0 * edge) * (0.3 + 1.2 * broken) * size * piece.at(u, 4 + s, v, 40 + s, salt);
            }
            return (float) d;
        }

        private void draw(int j) {
            from = joint(j, 2);
            to = joint(j + 1, 2);
            long h = Geology.hash(0x3C1F, i, 7, j, 812);
            step = 2.0 * Geology.u01(h) - 1.0;
            h = Geology.mix(h + 1);
            whole = !(Geology.u01(h) > 0.33);
            if (whole) return;
            h = Geology.mix(h + 1);
            double turn = 0.6 * (2.0 * Geology.u01(h) - 1.0);
            cs = Math.cos(turn);
            sn = Math.sin(turn);
            h = Geology.mix(h + 1);
            size = 9.0 * Math.exp(1.2 * Geology.u01(h));
            s = (int) (h >>> 40) & 31;
            salt = h >>> 20 & 4095;
        }
    }

    /** Flat facets (-1..1) that meet along the joints: a random height at each crossing of joints, straight between them. */
    private static final class Facet {
        private int i, j, setU = -1, setV;
        private long salt;
        private double a0, a1, b0, b1, z00, z01, z10, z11;

        double at(double u, int setU, double v, int setV, long salt) {
            // (between two joints is the cell between them, see cell)
            if (setU != this.setU || setV != this.setV || salt != this.salt || !(u >= a0 && u < a1 && v >= b0 && v < b1)) {
                this.setU = setU;
                this.setV = setV;
                this.salt = salt;
                i = cell(u, setU);
                j = cell(v, setV);
                a0 = joint(i, setU);
                a1 = joint(i + 1, setU);
                b0 = joint(j, setV);
                b1 = joint(j + 1, setV);
                z00 = node(i, j, salt);
                z01 = node(i, j + 1, salt);
                z10 = node(i + 1, j, salt);
                z11 = node(i + 1, j + 1, salt);
            }
            double t = (u - a0) / (a1 - a0), w = (v - b0) / (b1 - b0);
            return 2.0 * ((1 - t) * ((1 - w) * z00 + w * z01) + t * ((1 - w) * z10 + w * z11)) - 1.0;
        }
    }

    private static double node(int i, int j, long salt) {
        return Geology.u01(Geology.hash(0x3C1F, i, (int) salt, j, 817));
    }

    /** Place of joint i of a set, in mean spacings: neighbours are 0.4 to 1.6 apart. */
    private static double joint(int i, int set) {
        return i + 0.6 * (Geology.u01(Geology.hash(0x3C1F, i, set, 0, 815)) - 0.5);
    }

    /**
     * The large joint block a place is in, as {@link #jointOffset} has them: {slab between two joints of the first set, slab
     * between two of the second within it}. The joints of the second set end at those of the first and stand elsewhere behind them.
     */
    static void block(double along, double across, float[] bend, int[] out) {
        out[0] = cell((along + bend[0]) / JOINT, 0);
        out[1] = cell((across + bend[1]) / (JOINT * JOINT_ACROSS) + Geology.u01(Geology.hash(0x3C1F, out[0], 0, 0, 811)), 2);
    }

    /** One number for the joint between two neighbouring blocks that share a slab of the first set. */
    static int crossJoint(int slab, int upper) {
        return (int) Geology.hash(0x3C1F, slab, 9, upper, 818);
    }

    /** The joint-bounded slab a coordinate (in mean spacings) lies in: spacings between 0.4 and 1.6 of the mean. */
    private static int cell(double u, int set) {
        int i = (int) Math.floor(u + 0.5);
        return u >= joint(i, set) ? i : i - 1;
    }

    private static final double LN5 = Math.log(5.0);

    /**
     * How much more easily water cuts here than in the rock between fracture zones (1 .. about 5): zones of close
     * joints, some 70 and 110 m apart in two sets, are where chutes and couloirs open.
     */
    public static float fracture(double mx, double mz, double along, double across) {
        return new Zones().fracture(mx, mz, along, across);
    }

    /**
     * How much of a couloir a place is in (0..1): master fracture zones some 300 m apart, which snow, falling rock and
     * debris flows keep open from the top of a wall to its foot.
     */
    public static float couloir(double mx, double mz, double along, double across) {
        return new Zones().couloir(mx, mz, along, across);
    }

    /** {@link #fracture} and {@link #couloir} of places close together: what they draw for a zone is drawn once. For one thread. */
    public static final class Zones {
        /** Per set of joints: the zone drawn last, where it is, how wide, and how open at the corners around place {@link #from} along it. */
        private final int[] zone = {NONE, NONE}, from = {NONE, NONE}, chute = {NONE, NONE};
        private final double[] at = new double[2], down = new double[2], wide = new double[2];
        private final float[][] open = new float[2][4];
        private static final int NONE = Integer.MIN_VALUE;

        /** {@link RockFaces#fracture}. */
        public float fracture(double mx, double mz, double along, double across) {
            double v = 1.0;
            for (int k = 0; k < 2; k++) {
                double sp = k == 0 ? 70.0 : 112.0;
                double u = (k == 0 ? along : 0.35 * along + 0.94 * across)
                        + 30.0 * BEND.GetNoise((float) (mx / 170.0) + 9f * k, (float) (mz / 170.0));
                int i = (int) Math.floor(u / sp);
                if (zone[k] != i) {
                    zone[k] = i;
                    from[k] = NONE;
                    at[k] = (0.25 + 0.5 * Geology.u01(Geology.hash(0x3C1F, i, k, 0, 813))) * sp;
                }
                double d = (u - i * sp - at[k]) / 7.0, d2 = d * d;
                if (d2 > 40) continue;   // (times 1 to the last digit)
                double w = k == 0 ? across : 0.94 * along - 0.35 * across;
                v *= Math.exp(LN5 * (0.5 + 0.5 * open(k, i, (float) (w / 220.0) + 7.7f * i)) * Math.exp(-d2));
            }
            return (float) Math.min(6.0, v);
        }

        /** {@code Geology.value2(0x3C1F, xx, 3.1f * i, 814 + k)}, its corners drawn once. */
        private float open(int k, int i, double xx) {
            double x = ExactPlaces.of(xx), z = ExactPlaces.of(3.1f * i);
            int x0 = (int) Math.floor(x), z0 = (int) Math.floor(z);
            float[] o = open[k];
            if (from[k] != x0) {
                from[k] = x0;
                for (int q = 0; q < 4; q++) o[q] = Geology.u01(Geology.hash(0x3C1F, x0 + (q & 1), 0, z0 + (q >> 1), 814 + k));
            }
            float fx = (float) (x - x0), fz = (float) (z - z0);
            fx = fx * fx * (3 - 2 * fx);
            fz = fz * fz * (3 - 2 * fz);
            float a = o[0], b = o[1], c = o[2], d = o[3];
            float v = a + (b - a) * fx + (c - a) * fz + (a - b - c + d) * fx * fz;
            return v * 2f - 1f;
        }

        /** {@link RockFaces#couloir}. */
        public float couloir(double mx, double mz, double along, double across) {
            double least = Double.MAX_VALUE;
            for (int k = 0; k < 2; k++) {
                double sp = k == 0 ? 300.0 : 1.4 * 300.0;
                double u = (k == 0 ? 0.94 * along + 0.34 * across : 0.5 * across - 0.87 * along)
                        + 60.0 * BEND.GetNoise((float) (mx / 330.0) + 5f + 9f * k, (float) (mz / 330.0) - 4f);
                int i = (int) Math.floor(u / sp);
                if (chute[k] != i) {
                    chute[k] = i;
                    down[k] = (0.2 + 0.6 * Geology.u01(Geology.hash(0x3C1F, i, k, 0, 816))) * sp;
                    wide[k] = 8.0 + 8.0 * Geology.u01(Geology.hash(0x3C1F, i, k, 1, 816));
                }
                double d = (u - i * sp - down[k]) / wide[k];
                least = Math.min(least, d * d);
            }
            return least > 105 ? 0f : (float) Math.exp(-least);   // (less than the smallest float)
        }
    }
}
