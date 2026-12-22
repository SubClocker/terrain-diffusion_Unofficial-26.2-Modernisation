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
    final double[] sd = new double[BANDS], turn = new double[BANDS];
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

    /** The bands' heights for a sea, seen by pixels of that size (blocks). */
    void prepare(SeaTiles.Sea s, double footprint) {
        double wpWs = s.tpWs() > 0.05 ? 2 * Math.PI / s.tpWs() : 100, wpSw = s.tpSw() > 0.05 ? 2 * Math.PI / s.tpSw() : 100;
        double age = s.wind() / (9.81 / wpWs), eps = 1 - 1 / (1 + 0.225 * 2.3 * Math.max(0, Math.min(1, (age - 0.83) / 2.17)));
        double vWs = s.hsWs() * s.hsWs() / 16, vSw = s.hsSw() * s.hsSw() / 16, us = SeaSpectrum.frictionVelocity(s.wind());
        double belowWs = 0, belowSw = 0, drawn = 0, drawnEq = 0;
        double[] ws = new double[BANDS], sw = new double[BANDS], eq = new double[BANDS];
        for (int b = 0; b < BANDS; b++) {
            if (d(b, 4, 3) < 0.5) continue;
            double upWs = below(d(b, 4, 1) / wpWs, eps), upSw = s.hsSw() > 0 ? below(d(b, 4, 1) / wpSw, 0.474) : 0;
            ws[b] = vWs * Math.max(upWs - belowWs, 0);
            sw[b] = vSw * Math.max(upSw - belowSw, 0);
            belowWs = upWs;
            belowSw = upSw;
            double k2 = d(b, 2, 3) * d(b, 2, 3), mid = Math.sqrt(d(b, 4, 0) * d(b, 4, 1));
            double t = Math.max(0, Math.min(1, (mid / wpWs - 1.5) / 1.5));
            double e = d(b, 3, 3) * us * t * t * (3 - 2 * t), left = kept(b, lod(b, footprint));
            drawn += (ws[b] + sw[b]) * k2 * left;
            drawnEq += e * left;
            eq[b] = e / k2;
        }
        double onset = Math.max(0, Math.min(1, s.wind() - 1));
        onset = onset * onset * (3 - 2 * onset);
        double cap = Math.min(0.008 + 1.56e-3 * s.wind(), 0.003 + 5.12e-3 * s.wind());
        double tail = drawnEq * onset > 1e-9 ? Math.max(0, Math.min(1, (cap - drawn) / (drawnEq * onset))) : 1;
        double tWs = SeaStateMemory.angle(d(0, 5, 0), s.dirWs()), tSw = s.hsSw() > 0 ? SeaStateMemory.angle(d(0, 5, 1), s.dirSw()) : 0;
        double tWind = SeaStateMemory.angle(d(0, 5, 2), s.dirWind());
        for (int b = 0; b < BANDS; b++) {
            double e = eq[b] * onset * tail, all = ws[b] + sw[b] + e;
            sd[b] = Math.sqrt(Math.max(ws[b] + sw[b], e)) / mpb;
            double a = all > 0 ? (tWs * ws[b] + tSw * sw[b] + tWind * e) / all : 0;
            turn[b] = Math.signum(a) * Math.max(Math.abs(a) - 0.02, 0);
        }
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
            sample(b, b > 6 ? px - cx : px, b > 6 ? pz - cz : pz, lod, v);
            double steep = sd[b] * d(b, 2, 3) * mpb, k1 = d(b, 2, 2) * mpb;
            h += sd[b] * v[0];
            gx += steep * v[2];
            gz += steep * v[3];
            if (b <= 6) {
                cx += steep / k1 * v[2];
                cz += steep / k1 * v[3];
            }
        }
        out[0] = h;
        out[1] = gx;
        out[2] = gz;
    }
}
