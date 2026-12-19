package com.github.xandergos.terraindiffusionmc.pipeline;

import com.github.xandergos.terraindiffusionmc.tectonic.PlateTectonics;

/**
 * Kinematic plate tectonics of a planet world (see {@link PlateTectonics}): plates with rotation
 * poles and angular velocities, convergent belts with trenches, divergent ridges, transform
 * scarps and hotspot chains, isostatically adjusted by Airy thickening with elastic flexure. The
 * field is computed once per world on its own equirectangular grid and sampled bilinearly, so it
 * is a pure function of the world seed and every map and tile sees the same ground.
 *
 * <p>Off by default ({@link com.github.xandergos.terraindiffusionmc.world.WorldTectonics#CLASSIC});
 * when on, the first construction of a planet's hint costs about a second of computation.
 */
final class PlanetTectonics {
    private final PlateTectonics.Result result;

    PlanetTectonics(long seed) {
        PlateTectonics.Params p = new PlateTectonics.Params();
        p.gridW = 720;
        p.gridH = 360;
        this.result = PlateTectonics.compute(seed, p);
    }

    /** Adds the tectonic elevation delta (m) at a unit-vector position to the elevation e. */
    float apply(float e, double[] u) {
        return e + (float) sample(result.delta, u);
    }

    /** Boundary type at a position: 0 none, 1 convergent, 2 divergent, 3 transform. */
    byte boundaryAt(double[] u) {
        return result.boundary[cell(u)];
    }

    /** Plate id at a position, for maps and mineral deposits. */
    int plateAt(double[] u) {
        return result.plate[cell(u)];
    }

    /** The underlying field, for maps and tests. */
    PlateTectonics.Result result() {
        return result;
    }

    private int cell(double[] u) {
        double lon = Math.atan2(u[1], u[0]);
        double lat = Math.asin(Math.max(-1, Math.min(1, u[2])));
        int c = (int) Math.floor((lon + Math.PI) / (2 * Math.PI) * result.width);
        int r = (int) Math.floor((0.5 - lat / Math.PI) * result.height);
        c = Math.floorMod(c, result.width);
        r = Math.max(0, Math.min(result.height - 1, r));
        return r * result.width + c;
    }

    /** Bilinear sample of a field at a unit-vector position (longitude wraps, latitude clamps). */
    private double sample(float[] f, double[] u) {
        int W = result.width, H = result.height;
        double lon = Math.atan2(u[1], u[0]);
        double lat = Math.asin(Math.max(-1, Math.min(1, u[2])));
        double gx = (lon + Math.PI) / (2 * Math.PI) * W - 0.5;
        double gy = (0.5 - lat / Math.PI) * H - 0.5;
        int x0 = (int) Math.floor(gx), y0 = (int) Math.floor(gy);
        double fx = gx - x0, fy = gy - y0;
        int x1 = x0 + 1;
        x0 = Math.floorMod(x0, W);
        x1 = Math.floorMod(x1, W);
        int y1 = Math.min(H - 1, y0 + 1);
        y0 = Math.max(0, Math.min(H - 1, y0));
        double a = f[y0 * W + x0] + fx * (f[y0 * W + x1] - f[y0 * W + x0]);
        double b = f[y1 * W + x0] + fx * (f[y1 * W + x1] - f[y1 * W + x0]);
        return a + fy * (b - a);
    }
}
