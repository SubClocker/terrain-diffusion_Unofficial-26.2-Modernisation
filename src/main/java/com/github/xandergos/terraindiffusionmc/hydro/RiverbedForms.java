package com.github.xandergos.terraindiffusionmc.hydro;

/**
 * Riverbed forms: pool-riffle sequences and thalweg development, after the physical relationships
 * in fluvial geomorphology (Keller & Best 2002; Buffington & Montgomery 1999).
 *
 * <p>In a straight or gently wandering channel, the bed develops alternating deep pools and shallow
 * riffles. The spacing and amplitude of these bedforms scale with channel width and slope:
 *
 * <ul>
 *   <li><b>Pool-riffle spacing</b>: approximately 5-7 channel widths (Leopold et al. 1964).
 *   <li><b>Pool depth</b>: scales with channel depth and curvature; pools form on the outside of
 *       bends (thalweg) and at inflection points.
 *   <li><b>Riffle height</b>: coarser sediment accumulates at riffles, raising the bed.
 *   <li><b>Thalweg</b>: the thread of fastest flow, hugging the outer bank on bends and crossing
 *       to the inner bank at riffles.
 * </ul>
 *
 * <p>At the voxel scale of this mod (30 m pixels), individual bedforms are sub-grid, but their
 * cumulative effect on channel cross-section and long-profile can be represented: pools deepen the
 * channel locally, riffles raise it, and the thalweg shifts the deepest part side to side.
 */
public final class RiverbedForms {
    /** Pool-riffle spacing as a multiple of channel width. */
    public double spacingWidths = 6.0;
    /** Maximum pool depth as a multiple of channel depth. */
    public double maxPoolDepthFactor = 1.5;
    /** Maximum riffle height as a fraction of channel depth. */
    public double maxRiffleHeightFactor = 0.3;
    /** Minimum channel width (m) for bedforms to develop. */
    public double minWidth = 20.0;
    /** Minimum channel slope (rise/run) for pool-riffle sequences; below this, the bed is uniform. */
    public double minSlope = 0.001;
    /** Maximum slope (rise/run) for pool-riffle sequences; above this, step-pool or cascade. */
    public double maxSlope = 0.08;

    /**
     * Computes the pool-riffle bed elevation delta along a channel centerline.
     *
     * @param along       distance along the channel at each point (m)
     * @param width       channel width at each point (m)
     * @param depth       channel depth at each point (m)
     * @param slope       channel slope at each point (rise/run)
     * @param curvature   channel curvature at each point (1/m)
     * @return bed elevation delta at each point (m; positive = bed rises, negative = bed deepens)
     */
    public float[] computeBedDelta(float[] along, float[] width, float[] depth,
                                    float[] slope, float[] curvature) {
        int n = along.length;
        float[] delta = new float[n];
        for (int i = 0; i < n; i++) {
            if (width[i] < minWidth) continue;
            float s = slope[i];
            if (s < minSlope || s > maxSlope) continue; // no pool-riffle in this regime
            // pool-riffle phase: sinusoidal with spacing ~6 channel widths
            double wavelength = spacingWidths * width[i];
            double phase = 2.0 * Math.PI * along[i] / wavelength;
            // pools (negative delta) and riffles (positive delta)
            double bedformAmp = Math.min(maxPoolDepthFactor * depth[i],
                    maxRiffleHeightFactor * depth[i] * 3.0);
            double bedform = -bedformAmp * Math.sin(phase) * 0.5;
            // thalweg: pools are deeper on the outside of bends
            double thalwegFactor = 1.0 + 0.5 * Math.min(1.0, Math.abs(curvature[i]) * width[i] * 10.0);
            delta[i] = (float) (bedform * thalwegFactor);
        }
        return delta;
    }

    /**
     * Computes the cross-channel thalweg offset: how far the deepest part of the channel is from
     * the centerline, as a fraction of channel half-width.
     *
     * @param curvature curvature at the channel point (1/m)
     * @param width     channel width (m)
     * @return thalweg offset as a fraction of half-width (-1 to 1; sign indicates side)
     */
    public static float thalwegOffset(float curvature, float width) {
        // on a bend, the thalweg hugs the outer bank; offset scales with curvature * width
        double dimlessCurv = curvature * width;
        double offset = Math.max(-0.8, Math.min(0.8, dimlessCurv * 5.0));
        return (float) offset;
    }

    /**
     * Computes the cross-channel bed profile: a parabolic channel with the thalweg offset to one
     * side and pool-riffle modulation along the channel.
     *
     * @param offsets   cross-channel offsets from centerline, in units of half-width (-1 to 1)
     * @param thalweg   thalweg offset at this cross-section (-1 to 1)
     * @param depth     channel depth at the thalweg (m)
     * @param rifflePhase pool-riffle phase at this along-channel position (0 to 2π)
     * @return bed elevation relative to the channel rim (m; negative = below rim)
     */
    public static float crossSection(float offset, float thalweg, float depth, float rifflePhase) {
        // distance from the thalweg, normalized
        double d = Math.abs(offset - thalweg);
        // parabolic channel cross-section
        double bed = -depth * (1.0 - d * d);
        // pool-riffle modulation: riffles raise the bed uniformly across the channel
        double riffle = 0.15 * depth * Math.sin(rifflePhase);
        return (float) (bed + riffle);
    }
}
