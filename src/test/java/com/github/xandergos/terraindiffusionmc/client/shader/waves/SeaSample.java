package com.github.xandergos.terraindiffusionmc.client.shader.waves;

import java.nio.ShortBuffer;

/**
 * The shader's reading of the waves' tiles (td_photon_waves.glsl: td_wave_prepare_sea without shoaling, gusts and shelter,
 * td_wave_sample), word for word in Java, so that the sea can be checked without a graphics card.
 */
final class SeaSample {
    static final int BANDS = SeaTiles.BANDS;
    final SeaTiles.Frame f;
    final ShortBuffer[] tiles = new ShortBuffer[BANDS];
    static final int CAP_BANDS = 7;
    final double[] sd = new double[BANDS], turn = new double[BANDS], caps = new double[CAP_BANDS];
    /** The share of the sea under whitecaps, and of that what the wind draws out in lines. */
    double white, lined;
    final double mpb;

    SeaSample(SeaTiles.Frame f, double mpb) {
        this.f = f;
        this.mpb = mpb;
        for (int b = 0; b < BANDS; b++) if (f.active[b]) tiles[b] = f.texels[b].asShortBuffer();
    }

    private double d(int b, int texel, int c) {
        return f.data[(b * SeaTiles.DATA_W + texel) * 4 + c];
    }

    static double below(double x, double eps) {
        double y = 1 / (x * x), t = Math.max(0, Math.min(1, (x - 0.87) / 0.28));
        return (1 - eps) * Math.exp(-1.25 * y * y) + eps * t * t * (3 - 2 * t);
    }

    double lod(int b, double footprint) {
        return Math.max(0, Math.log(1.25 * footprint / d(b, 4, 2)) / Math.log(2));
    }

    double kept(int b, double lod) {
        double l = Math.floor(lod), f = lod - l;
        double a = l < 0.5 ? 1 : l < 3.5 ? d(b, 3, (int) l - 1) : 0, c = l < 2.5 ? d(b, 3, (int) l) : 0;
        return a + (c - a) * f;
    }

    /** The bands' heights for a sea. */
    void prepare(SeaTiles.Sea s) {
        double wpWs = s.tpWs() > 0.05 ? 2 * Math.PI / s.tpWs() : 100, wpSw = s.tpSw() > 0.05 ? 2 * Math.PI / s.tpSw() : 100;
        double age = s.wind() / (9.81 / wpWs), eps = 1 - 1 / (1 + 0.225 * 2.3 * Math.max(0, Math.min(1, (age - 0.83) / 2.17)));
        double vWs = s.hsWs() * s.hsWs() / 16, vSw = s.hsSw() * s.hsSw() / 16, u = Math.max(s.wind(), 0.6);
        double old = SeaSpectrum.inverseAge(u, wpWs), kp = SeaSpectrum.windPeak(u, old), belowWs = 0, belowSw = 0;
        double[] ws = new double[BANDS], sw = new double[BANDS], eq = new double[BANDS];
        for (int b = 0; b < BANDS; b++) {
            if (d(b, 4, 3) < 0.5) continue;
            double upWs = below(d(b, 4, 1) / wpWs, eps), upSw = s.hsSw() > 0 ? below(d(b, 4, 1) / wpSw, 0.474) : 0;
            double wide = d(b, 3, 3), apart = Math.exp(0.288675 * wide), k1 = d(b, 5, 3) / apart, k3 = d(b, 5, 3) * apart;
            double t1 = SeaSpectrum.balanced(k1, kp), t3 = SeaSpectrum.balanced(k3, kp), left = 1 - 0.5 * (t1 + t3);
            ws[b] = left * vWs * Math.max(upWs - belowWs, 0);
            sw[b] = left * vSw * Math.max(upSw - belowSw, 0);
            belowWs = upWs;
            belowSw = upSw;
            eq[b] = 0.5 * wide * SeaSpectrum.onset(s.wind()) * (t1 * SeaSpectrum.balance(k1, u, old) / (k1 * k1) + t3 * SeaSpectrum.balance(k3, u, old) / (k3 * k3));
        }
        double tWs = SeaStateMemory.angle(d(0, 5, 0), s.dirWs()), tSw = s.hsSw() > 0 ? SeaStateMemory.angle(d(0, 5, 1), s.dirSw()) : 0;
        double tWind = SeaStateMemory.angle(d(0, 5, 2), s.dirWind()), breaking = 0;
        for (int b = 0; b < BANDS; b++) {
            double e = eq[b], all = ws[b] + sw[b] + e;
            sd[b] = Math.sqrt(all) / mpb;
            if (b < CAP_BANDS) {
                double ratio = Math.log(d(b, 2, 2) * 9.81 / (wpWs * wpWs) / 3), driven = (ws[b] + e) / Math.max(all, 1e-12);
                caps[b] = d(b, 4, 3) < 0.5 ? 0 : Math.exp(-0.5 * ratio * ratio) * d(b, 3, 3) * driven * driven * Math.max(0, Math.min(1, (2 * Math.PI / d(b, 2, 2) - 0.8) / 0.8));
                breaking += caps[b];
            }
            double a = all > 0 ? (tWs * ws[b] + tSw * sw[b] + tWind * e) / all : 0;
            turn[b] = Math.signum(a) * Math.max(Math.abs(a) - 0.02, 0);
        }
        for (int b = 0; b < CAP_BANDS; b++) caps[b] /= Math.max(breaking, 1e-6);
        double cd = u < 11 ? 1.2e-3 : (0.49 + 0.065 * u) * 1e-3;
        white = s.hsWs() <= 0 ? 0 : Math.min(0.25, Math.min(3.84e-6 * Math.pow(s.wind(), 3.41), 3.88e-7 * Math.pow(cd * u * u / (1.5e-5 * wpWs), 1.09)));
        lined = 0.4 * FoamSample.step(6.5, 15, s.wind());
    }

    static int corner(int x, int y, int salt) {
        int h = x * 0x9e3779b1;
        h = ((h ^ (h >>> 15)) + y) * 0x85ebca77;
        h = ((h ^ (h >>> 13)) + salt) * 0xc2b2ae3d;
        h = (h ^ (h >>> 16)) * 0x27d4eb2f;
        return h ^ (h >>> 15);
    }

    /** Band b at (px, pz) blocks from the anchor: height, a quarter period later, slopes along x and z (standard deviations). */
    void sample(int b, double px, double pz, double lod, double[] out) {
        double gu = d(b, 1, 0) + d(b, 0, 0) * px + d(b, 0, 2) * pz, gv = d(b, 1, 1) + d(b, 0, 1) * px + d(b, 0, 3) * pz;
        double iu = Math.floor(gu), iv = Math.floor(gv), fu = gu - iu, fv = gv - iv;
        int cu = (int) d(b, 2, 0) * 4096 + (int) d(b, 1, 2) + (int) iu, cv = (int) d(b, 2, 1) * 4096 + (int) d(b, 1, 3) + (int) iv;
        boolean upper = fu + fv >= 1;
        double level = Math.min(Math.floor(lod), 3), next = lod < 3 ? lod - level : 0, sumW = 0;
        out[0] = out[1] = out[2] = out[3] = 0;
        double det = d(b, 0, 0) * d(b, 0, 3) - d(b, 0, 1) * d(b, 0, 2), size = 128 * d(b, 4, 2);
        double[] t = new double[4], t2 = new double[4];
        for (int j = 0; j < 3; j++) {
            double w = j == 0 ? (upper ? fu + fv - 1 : 1 - fu - fv) : j == 1 ? (upper ? 1 - fu : fv) : (upper ? 1 - fv : fu);
            sumW += w * w;
            if (w < 0.01) continue;
            int au = j == 0 ? (upper ? 1 : 0) : j == 1 ? 0 : 1, av = j == 0 ? (upper ? 1 : 0) : j == 1 ? 1 : 0;
            int h = corner(cu + au, cv + av, b), m = 6 + (h & 15);
            double qx = px, qz = pz, rc = 1, rs = 0;
            if (turn[b] != 0) {
                double ou = fu - au, ov = fv - av;
                double ox = (d(b, 0, 3) * ou - d(b, 0, 2) * ov) / det, oz = (-d(b, 0, 1) * ou + d(b, 0, 0) * ov) / det;
                rc = Math.cos(turn[b]);
                rs = Math.sin(turn[b]);
                qx = px - ox + rc * ox + rs * oz;
                qz = pz - oz - rs * ox + rc * oz;
            }
            double u = d(b, m, 0) * qx - d(b, m, 1) * qz + d(b, m, 2) + ((h >>> 5) & 8191) / 8192.0;
            double v = d(b, m, 1) * qx + d(b, m, 0) * qz + d(b, m, 3) + ((h >>> 18) & 8191) / 8192.0;
            u = (u - Math.floor(u)) * 128;
            v = (v - Math.floor(v)) * 128;
            texel(b, u, v, (int) level, t);
            if (next > 0) {
                texel(b, u, v, (int) level + 1, t2);
                for (int c = 0; c < 4; c++) t[c] += (t2[c] - t[c]) * next;
            }
            double nx = d(b, m, 0) * size, ny = d(b, m, 1) * size, sx = nx * t[2] + ny * t[3], sz = nx * t[3] - ny * t[2];
            double g = (h & 16) != 0 ? -w : w;
            out[0] += g * t[0];
            out[1] += g * t[1];
            out[2] += g * (rc * sx - rs * sz);
            out[3] += g * (rs * sx + rc * sz);
        }
        double n = 6 * Math.max(0, Math.min(1, 4 - lod)) / Math.sqrt(sumW);
        for (int c = 0; c < 4; c++) out[c] *= n;
    }

    private void texel(int b, double u, double v, int level, double[] out) {
        double s = 1.0 / (1 << level), x = u * s, y = v * s;
        int x0 = (level < 2 ? 0 : level == 2 ? 65 : 98) + (int) x, y0 = (level == 0 ? 0 : 129) + (int) y;
        double fx = x - (int) x, fy = y - (int) y;
        ShortBuffer t = tiles[b];
        int o = (y0 * SeaTiles.CELL_W + x0) * 4, down = SeaTiles.CELL_W * 4;
        for (int c = 0; c < 4; c++) {
            double a = t.get(o + c) * (1 - fx) + t.get(o + 4 + c) * fx, e = t.get(o + down + c) * (1 - fx) + t.get(o + down + 4 + c) * fx;
            out[c] = (a * (1 - fy) + e * fy) / 32767;
        }
    }

    /** The surface at (px, pz) blocks from the anchor: height (blocks), slopes. */
    void surface(double px, double pz, double footprint, double[] out) {
        double h = 0, gx = 0, gz = 0, cx = 0, cz = 0;
        double[] v = new double[4];
        for (int b = 0; b < BANDS; b++) {
            if (sd[b] <= 0) continue;
            double lod = lod(b, footprint);
            if (lod >= 4) break;
            sample(b, b > 5 ? px - cx : px, b > 5 ? pz - cz : pz, lod, v);
            double steep = sd[b] * d(b, 2, 3) * mpb, k1 = d(b, 2, 2) * mpb;
            h += sd[b] * v[0];
            gx += steep * v[2];
            gz += steep * v[3];
            if (b <= 5) {
                cx += steep / k1 * v[2];
                cz += steep / k1 * v[3];
            }
        }
        out[0] = h;
        out[1] = gx;
        out[2] = gz;
    }

    /** td_wave_foam_cover: the whitecaps' cover at (px, pz), without the lines the wind draws. */
    double whitecaps(double px, double pz, double footprint) {
        double[][] crest = new double[CAP_BANDS][];
        double[] v = new double[4];
        double cx = 0, cz = 0, pinch = 0, bare = 1;
        for (int b = 0; b < CAP_BANDS; b++) crest[b] = new double[]{0, 0, 0, 99};
        for (int b = 0; b < CAP_BANDS; b++) {
            if (sd[b] <= 0) continue;
            double lod = lod(b, footprint);
            if (lod >= 4) break;
            sample(b, b > 5 ? px - cx : px, b > 5 ? pz - cz : pz, lod, v);
            double steep = sd[b] * d(b, 2, 3) * mpb, k1 = d(b, 2, 2) * mpb, kept = Math.sqrt(Math.max(kept(b, lod), 0.1));
            crest[b] = new double[]{v[0] / kept, v[1] / kept, pinch, k1 * footprint};
            pinch += k1 * sd[b] * v[0];
            if (b <= 5) {
                cx += steep / k1 * v[2];
                cz += steep / k1 * v[3];
            }
        }
        for (int b = 0; b < CAP_BANDS; b++) {
            double wb = white * (1 - lined) * caps[b];
            if (wb < 1e-6) continue;
            double[] c = crest[b];
            double seen = 1 - FoamSample.step(1.2, 3, c[3]), drawn = 0;
            if (seen > 0) {
                double tear = (b + 1 < CAP_BANDS ? 0.55 * crest[b + 1][0] : 0) + (b + 2 < CAP_BANDS ? 0.45 * crest[b + 2][0] : 0);
                double r = Math.sqrt(Math.max(-2.22 * Math.log(Math.min(wb / 0.24, 0.9)), 0.01));
                double high = Math.hypot(c[0], c[1]) * (1 + Math.max(-0.4, Math.min(0.6, 2 * c[2]))) + 0.45 * tear;
                double since = Math.atan2(c[1], c[0]) + 0.4 * tear, soft = 0.5 * c[3];
                double fresh = FoamSample.step(r - 0.05, r + 0.35, high) * FoamSample.step(-0.8 - soft, -0.55 + soft, since) * (1 - FoamSample.step(0.1 - soft, 0.8 + soft, since));
                double old = FoamSample.step(r - 0.4, r + 0.4, high) * FoamSample.step(-0.4, 0.3, since) * (1 - FoamSample.step(0.5, 2.9, since));
                drawn = Math.max(fresh, 0.6 * old);
            }
            bare *= 1 - (wb + (drawn - wb) * seen);
        }
        return 1 - bare;
    }
}
