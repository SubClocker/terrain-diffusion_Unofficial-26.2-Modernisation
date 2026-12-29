package com.github.xandergos.terraindiffusionmc.worldgen.cave;

import com.github.xandergos.terraindiffusionmc.worldgen.rock.TiltedRock;

import java.util.ArrayList;
import java.util.List;

/**
 * A made-up land over made-up rock, to try the caves on: a river in a valley between hills, limestone beds with shale between
 * them, tilted and cut by faults; or a plain a few blocks over its river. {@code far} moves all of it by so many blocks, with nothing else changed.
 */
final class PlantedLand implements CaveGround, CaveRock {
    enum Look { KARST, BEDS, NO_RIVER, TILTED, PLAIN, HARD }

    final int size;
    final double mpb, far;
    final Look look;

    PlantedLand(int size, double mpb, double far, Look look) {
        this.size = size;
        this.mpb = mpb;
        this.far = far;
        this.look = look;
    }

    @Override public int size() { return size; }
    @Override public double metresPerBlock() { return mpb; }
    @Override public double originX() { return far * mpb; }
    @Override public double originZ() { return -far * mpb; }

    private double river(double z) {
        return size * 0.27 + 0.05 * size * Math.sin(z / 170) + 30 * Math.sin(z / 61);
    }

    private double level(double z) {
        return 14 + Math.floor(z / 256);
    }

    @Override
    public double top(double x, double z) {
        double d = Math.max(0, Math.abs(x - river(z)) - 8);
        if (look == Look.PLAIN) return Math.floor(level(z) + 1 + 5 * Math.min(1, d / 30) + 2 * Math.sin(x / 41) * Math.sin(z / 53) * Math.min(1, d / 30));
        // (a valley between walls with spurs and side valleys, in rock that does not dissolve)
        if (look == Look.HARD) {
            double u = Math.max(0, Math.min(1, (d - 25 - 18 * Math.sin(z / 47) - 9 * Math.sin(z / 19)) / 75));
            return Math.floor(level(z) + 1 + 0.06 * d + 105 * u * u * (3 - 2 * u) + 3 * Math.sin(x / 23) * Math.sin(z / 31) * Math.min(1, d / 60));
        }
        double hills = 150 * (1 - Math.exp(-d / 260)) + 16 * Math.sin(x / 83 + 1) * Math.cos(z / 97) * Math.min(1, d / 120) + 7 * Math.sin(x / 29) * Math.sin(z / 37) * Math.min(1, d / 60);
        return Math.floor(level(z) + 1 + hills);
    }

    @Override
    public List<double[]> water() {
        List<double[]> out = new ArrayList<>();
        if (look == Look.NO_RIVER) {
            for (double z = 4; z < Math.min(size, 900); z += 8) out.add(new double[]{river(z), z, level(z)});
        } else for (double z = 4; z < size; z += 8) out.add(new double[]{river(z), z, level(z)});
        return out;
    }

    private static final double DIP = 0.035;
    /** Limestone, shale and sandstone in turn, 100 m each, that dip by 7 degrees, cut by a fault that dropped them by 60 m. */
    private final CaveRock tilted = CaveRock.of(new TiltedRock(7, 75, 65, 200, 60));

    /** Metres of rock moved along the planted faults left of a place. */
    private double thrown(double x, double z) {
        double s = 0;
        for (int k = 0; k < 3; k++) if (across(k, x, z) > 0) s += k == 1 ? -70 : 55;
        return s;
    }

    private double across(int k, double x, double z) {
        double a = 0.5 + 0.9 * k, w = size * mpb;
        return (x - w * (0.3 + 0.22 * k)) * Math.cos(a) + (z - w * 0.5) * Math.sin(a);
    }

    @Override
    public void at(double x, double y, double z, Point out) {
        x -= originX();
        z -= originZ();
        if (look == Look.TILTED) {
            tilted.at(x - 1500, y, z - 1500, out);
            return;
        }
        if (look == Look.HARD) {
            // shale over 60 m of the wall, hard rock over and under it
            boolean shale = y > 180 && y < 240;
            out.layer = shale ? 1 : y > 200 ? 2 : 0;
            out.above = Float.NaN;
            out.dissolves = 0;
            out.hard = shale ? -0.7f : 0.7f;
            out.faultDistance = Float.POSITIVE_INFINITY;
            return;
        }
        boolean thick = look == Look.KARST || look == Look.PLAIN;
        double h = y - DIP * x + 0.012 * z - thrown(x, z);
        double cycle = thick ? 640 : 170, stone = thick ? 560 : 80;
        double n = Math.floor((h + 60) / cycle), in = h + 60 - n * cycle;
        boolean lime = in < stone;
        out.layer = (int) (2 * n + (lime ? 0 : 1));
        out.above = (float) (lime ? in : in - stone);
        out.dissolves = lime ? 1 : 0;
        double f = Double.POSITIVE_INFINITY;
        for (int k = 0; k < 3; k++) f = Math.min(f, Math.abs(across(k, x, z)));
        out.faultDistance = (float) f;
    }

    /** Two sets that swing to and fro, 46 and 61 m apart, in hard rock alone. */
    @Override
    public boolean joint(double x, double z, int set, Joint out) {
        if (look != Look.HARD) return false;
        x -= originX();
        z -= originZ();
        double a = set == 0 ? 0.4 : 1.95, c = Math.cos(a), s = Math.sin(a), apart = set == 0 ? 46 : 61, along = z * c - x * s;
        double u = (x * c + z * s + 9 * Math.sin(along / 60)) / apart, lean = 9 / 60.0 * Math.cos(along / 60), l = Math.sqrt(1 + lean * lean);
        out.nx = (c - s * lean) / l;
        out.nz = (s + c * lean) / l;
        out.distance = (Math.rint(u) - u) * apart / l;
        out.number = (int) Math.rint(u) * 2 + set;
        return true;
    }

    @Override
    public double[] joints(double x, double z) {
        return new double[]{Math.cos(0.4), Math.sin(0.4), 3, Math.cos(1.95), Math.sin(1.95), 5};
    }
}
