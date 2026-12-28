package com.github.xandergos.terraindiffusionmc.worldgen;

import com.github.xandergos.terraindiffusionmc.pipeline.LocalTerrainProvider;
import com.github.xandergos.terraindiffusionmc.world.HeightConverter;
import com.github.xandergos.terraindiffusionmc.world.WorldStrata;
import com.github.xandergos.terraindiffusionmc.worldgen.Geology.Column;
import com.github.xandergos.terraindiffusionmc.worldgen.rock.Rock;
import com.github.xandergos.terraindiffusionmc.worldgen.rock.RockFault;
import com.github.xandergos.terraindiffusionmc.worldgen.rock.RockField;
import com.github.xandergos.terraindiffusionmc.worldgen.rock.RockKind;
import com.github.xandergos.terraindiffusionmc.worldgen.rock.RockSection;
import com.github.xandergos.terraindiffusionmc.worldgen.rock.Rocks;

import java.util.List;

/**
 * The layers of {@link Geology} as a {@link RockField}: the same rock its blocks are made of, without the thin beds, lenses
 * and ores in them. It knows no faults and no ages. The deepslate far below the sea counts as gneiss, which does not
 * dissolve, whatever rock would lie there.
 *
 * <p>It reads the finished terrain tile under a point, so it is for chunks, not for what makes the tiles. A block is one point
 * to it: {@link #at} gives the rock of the block that holds the point.
 */
public final class RockToday implements RockField {
    /** On the ground of the world that is open. */
    public static final RockField FIELD = new RockToday(null);

    /** Heights (m) of made-up ground, to try something on without a world: there, and the mean within about 1 km. */
    public interface Ground {
        void at(int blockX, int blockZ, float[] hereAndMean);
    }

    /** The same rock under made-up ground. */
    public static RockField under(Ground ground) {
        return new RockToday(ground);
    }

    private final Ground ground;

    private RockToday(Ground ground) {
        this.ground = ground;
    }

    private Column column(int bx, int bz) {
        if (ground == null) return new Column(bx, bz);
        float[] h = new float[2];
        ground.at(bx, bz, h);
        return new Column(bx, bz, h[0], h[1], 0f);
    }

    /** Layer numbers of rock without beds; those of beds are negative. */
    private static final int DEEP = 1, PLUTON = 2, BASEMENT = 3, PIPE = 4, OCEAN = 5, BEDS = 0;
    /** The slope of the layers is taken between columns this far (m) to each side, and at least this many blocks. */
    private static final double REACH = 60.0;
    private static final int REACH_BLOCKS = 8;

    @Override
    public void at(double x, double y, double z, int parts, Rock out) {
        double res = Rocks.metresPerBlock();
        int bx = block(x, res), bz = block(z, res);
        if ((parts & (KIND | PLANE)) != 0) {
            Column c = ground == null ? TDSurfaceRules.sharedColumn(bx, bz) : column(bx, bz);
            int by = block(y, res) + c.sea;
            int body = body(c, by);
            if ((parts & KIND) != 0) {
                double[] place = new double[3];
                int f = body == BEDS ? c.formation(middle(c, by), place) : -1;
                out.kind = kind(c, body, f);
                out.layer = f < 0 ? body : number(c, f, place[0]);
                out.age = Float.NaN;
                out.hard = f < 0 ? out.kind.mass.hard : RockFaces.resistance(c.seq.formations()[f]);
                out.dissolves = out.kind.dissolves;
                out.above = f < 0 ? Float.NaN : (float) (place[2] - place[1]);
                out.thick = f < 0 ? Float.NaN : (float) place[2];
            }
            if ((parts & PLANE) != 0) {
                double[] up = new double[2];
                if (body == BEDS) slope(bx, bz, res, up);
                else if (body == BASEMENT || body == DEEP) steep(c.seed, x, z, up);
                double l = 1.0 / Math.sqrt(1.0 + up[0] * up[0] + up[1] * up[1]);
                out.layered = body != PLUTON && body != PIPE;
                out.nx = (float) (-up[0] * l);
                out.ny = (float) l;
                out.nz = (float) (-up[1] * l);
            }
        }
        if ((parts & JOINTS) != 0) joints(x, z, out);
        if ((parts & FAULT) != 0) {
            out.fault = null;
            out.faultDistance = Float.POSITIVE_INFINITY;
            out.broken = 0f;
        }
    }

    @Override
    public void section(double x0, double y0, double z0, double step, int parts, RockSection out) {
        int n = RockSection.N;
        double res = Rocks.metresPerBlock();
        boolean kinds = (parts & KIND) != 0, planes = (parts & PLANE) != 0;
        if (kinds || planes) {
            Columns here = columns(x0, z0, step, res);
            if (planes) here.slopes(x0, z0, step, res);
            double[] beds = here.beds, old = here.old, place = new double[3];
            RockKind first = null;
            boolean one = true;
            for (int k = 0; k < n; k++) {
                for (int i = 0; i < n; i++) {
                    Column c = here.of[k << 4 | i];
                    for (int j = 0; j < n; j++) {
                        int q = RockSection.index(i, j, k), by = block(y0 + (j + 0.5) * step, res) + c.sea, body = body(c, by);
                        if (kinds) {
                            int f = body == BEDS ? c.formation(middle(c, by), place) : -1;
                            RockKind kind = kind(c, body, f);
                            out.kind[q] = (byte) kind.ordinal();
                            out.layer[q] = f < 0 ? body : number(c, f, place[0]);
                            out.hard[q] = f < 0 ? kind.mass.hard : RockFaces.resistance(c.seq.formations()[f]);
                            out.dissolves[q] = kind.dissolves;
                            if (first == null) first = kind;
                            one &= kind == first;
                        }
                        if (planes) {
                            double[] of = body == BEDS ? beds : body == BASEMENT || body == DEEP ? old : FLAT;
                            double tx = i / (n - 1.0), tz = k / (n - 1.0);
                            double a = between(of, 0, tx, tz), b = between(of, 1, tx, tz), l = 1.0 / Math.sqrt(1.0 + a * a + b * b);
                            out.nx[q] = (float) (-a * l);
                            out.ny[q] = (float) l;
                            out.nz[q] = (float) (-b * l);
                        }
                    }
                }
            }
            if (kinds) out.single = one ? first : null;
        }
        if ((parts & FAULT) != 0) {
            java.util.Arrays.fill(out.faultDistance, Float.POSITIVE_INFINITY);
            java.util.Arrays.fill(out.broken, 0f);
        }
    }

    /** The columns under the last section a thread asked for: the sections above and below it stand on the same ones. */
    private static final class Columns {
        RockToday field;
        final Column[] of = new Column[RockSection.N * RockSection.N];
        final double[] beds = new double[8], old = new double[8];
        double x0, z0, step;
        boolean sloped;

        /** The slopes of the layers change slowly: those of the four corner columns are kept, and between them evenly. */
        void slopes(double x0, double z0, double step, double res) {
            if (sloped) return;
            double[] up = new double[2];
            for (int q = 0; q < 4; q++) {
                double x = x0 + ((q & 1) * 15 + 0.5) * step, z = z0 + ((q >> 1) * 15 + 0.5) * step;
                field.slope(block(x, res), block(z, res), res, up);
                beds[2 * q] = up[0];
                beds[2 * q + 1] = up[1];
                steep(of[0].seed, x, z, up);
                old[2 * q] = up[0];
                old[2 * q + 1] = up[1];
            }
            sloped = true;
        }
    }

    private static final ThreadLocal<Columns> COLUMNS = ThreadLocal.withInitial(Columns::new);

    private Columns columns(double x0, double z0, double step, double res) {
        Columns h = COLUMNS.get();
        Column c = h.of[0];
        if (c != null && h.field == this && h.x0 == x0 && h.z0 == z0 && h.step == step && c.stamp == LocalTerrainProvider.cacheStamp()
                && c.res == (float) res && c.folded == WorldStrata.folded() && c.sea == HeightConverter.seaLevel()) return h;
        h.of[0] = null;   // (nothing half made is left behind if a tile cannot be read)
        h.sloped = false;
        for (int q = h.of.length - 1; q >= 0; q--) {
            h.of[q] = column(block(x0 + ((q & 15) + 0.5) * step, res), block(z0 + ((q >> 4) + 0.5) * step, res));
        }
        h.field = this;
        h.x0 = x0;
        h.z0 = z0;
        h.step = step;
        return h;
    }

    @Override
    public List<RockFault> faults(double x0, double z0, double x1, double z1) {
        return List.of();
    }

    private static final double[] FLAT = new double[8];

    private static double between(double[] of, int o, double tx, double tz) {
        double a = of[o] + tx * (of[2 + o] - of[o]), b = of[4 + o] + tx * (of[6 + o] - of[4 + o]);
        return a + tz * (b - a);
    }

    /** The block that holds a place (m); a place on the edge of two, a hair short of it by rounding, is of the second. */
    private static int block(double m, double res) {
        return (int) Math.floor(m / res + 1e-6);
    }

    /** Elevation (m) of the middle of a block, as {@link Column} reckons it. */
    private static double middle(Column c, int by) {
        return (by - c.sea + 0.5) * c.res;
    }

    private static int body(Column c, int by) {
        if (c.inPipe) return PIPE;
        if (by < c.deepTop) return DEEP;
        double mid = middle(c, by);
        if (mid < (c.folded ? c.plutonTop : c.datum + (double) c.plutonRoof)) return PLUTON;
        if (mid < c.coverBaseElevation()) return c.seq.oceanic() ? OCEAN : BASEMENT;
        return BEDS;
    }

    /** One number for one formation of one cycle of one pile. */
    private static int number(Column c, int formation, double cycle) {
        int pile = c.seq.formations()[0].name().hashCode() * 31 + c.seq.formations().length;
        return (pile * 31 + (int) cycle) * 31 + formation | Integer.MIN_VALUE;
    }

    private static RockKind kind(Column c, int body, int formation) {
        return switch (body) {
            case DEEP, BASEMENT -> RockKind.GNEISS;
            case PLUTON -> !c.folded || c.plutonFam < 0.35f ? RockKind.GRANITE : c.plutonFam < 0.70f ? RockKind.GRANODIORITE : RockKind.DIORITE;
            case PIPE -> RockKind.KIMBERLITE;
            case OCEAN -> RockKind.BASALT;
            default -> kind(c.seq.formations()[formation].name());
        };
    }

    /** By name, as {@link RockFaces} takes their strength: the blocks do not tell. */
    static RockKind kind(String formation) {
        return switch (formation) {
            case "massive limestone", "cap limestone", "grey limestone", "limestone", "valley limestone" -> RockKind.LIMESTONE;
            case "chalk" -> RockKind.CHALK;
            case "marl" -> RockKind.MARL;
            case "dolomite" -> RockKind.DOLOMITE;
            case "marble" -> RockKind.MARBLE;
            case "white sandstone", "red sandstone", "brown sandstone", "sandstone", "ridge sandstone" -> RockKind.SANDSTONE;
            case "ridge quartzite" -> RockKind.QUARTZITE;
            case "red shale", "green shale", "shale", "grey shale" -> RockKind.SHALE;
            case "coal shale", "coal measures" -> RockKind.COAL_MEASURES;
            case "red beds" -> RockKind.RED_BEDS;
            case "siltstone" -> RockKind.SILTSTONE;
            case "mudstone" -> RockKind.MUDSTONE;
            case "arkose" -> RockKind.ARKOSE;
            case "pelagic clay" -> RockKind.CLAY;
            case "basalt flow" -> RockKind.BASALT;
            case "andesite" -> RockKind.ANDESITE;
            case "tuff" -> RockKind.TUFF;
            case "breccia", "flow top" -> RockKind.VOLCANIC_BRECCIA;
            default -> throw new IllegalArgumentException("no kind of rock for the formation " + formation);
        };
    }

    /** How fast the beds of the cover rise towards the east and the south (m per m). */
    private void slope(int bx, int bz, double res, double[] up) {
        int r = Math.max(REACH_BLOCKS, (int) Math.round(REACH / res));
        up[0] = (datum(bx + r, bz) - datum(bx - r, bz)) / (2 * r * res);
        up[1] = (datum(bx, bz + r) - datum(bx, bz - r)) / (2 * r * res);
    }

    /** Height of the layers without the small wobble of their edges and the lobes of lava flows, which are no dip. */
    private double datum(int bx, int bz) {
        Column c = column(bx, bz);
        return c.datum - (c.folded ? (double) StrataStyle.WOBBLE_2D * c.res * c.wobble : 0.0);
    }

    /** The same for the steep bands of the basement, which keep {@code 0.94 along + 0.34 elevation} ({@link StrataStyle#metamorphic}). */
    private static void steep(long seed, double x, double z, double[] up) {
        double[] g = new double[4];
        turns(seed, x, z, g);
        up[0] = -0.94 / 0.34 * g[0];
        up[1] = -0.94 / 0.34 * g[1];
    }

    /** Change of the coordinates along and across the foliation per metre to the east and to the south. */
    private static void turns(long seed, double x, double z, double[] g) {
        double r = 50.0;
        double[] e = Geology.foliation(seed, x + r, z), w = Geology.foliation(seed, x - r, z),
                s = Geology.foliation(seed, x, z + r), n = Geology.foliation(seed, x, z - r);
        for (int k = 0; k < 2; k++) {
            g[2 * k] = (e[k] - w[k]) / (2 * r);
            g[2 * k + 1] = (s[k] - n[k]) / (2 * r);
        }
    }

    /** Two upright sets, those {@link RockFaces#jointOffset} breaks the faces of cliffs by. */
    private static void joints(double x, double z, Rock out) {
        double[] g = new double[4];
        turns(Geology.rockSeed(), x, z, g);
        out.joints = 2;
        for (int k = 0; k < 2; k++) {
            double l = Math.hypot(g[2 * k], g[2 * k + 1]);
            out.jointNormal[3 * k] = (float) (g[2 * k] / l);
            out.jointNormal[3 * k + 1] = 0f;
            out.jointNormal[3 * k + 2] = (float) (g[2 * k + 1] / l);
            out.jointSpacing[k] = (float) ((k == 0 ? RockFaces.JOINT : RockFaces.JOINT * RockFaces.JOINT_ACROSS) / l);
        }
    }
}
