package com.github.xandergos.terraindiffusionmc.erosion;

/**
 * Parameters of the landscape evolution model in {@link LandscapeEvolution}, a Java port of the
 * Landlab/Fastscape-style erosion cycle: priority-flood flow routing, detachment-limited stream
 * power incision solved implicitly (Braun and Willett 2013), linear hillslope diffusion, and
 * transport-limited sediment deposition.
 *
 * <p>Model time is in arbitrary iterations, not years: the terrain models supply a finished landscape,
 * and erosion reworks it a few steps, it does not simulate geologic time. Lengths are metres,
 * areas square metres, volumes cubic metres.
 */
public final class ErosionParams {
    /** Stream power erodibility K in E = K A^m S^n. Tuned for 30 m pixels and a few iterations. */
    public double erodibility = 0.05;
    /** Drainage area exponent m (standard 0.5). */
    public double m = 0.5;
    /** Slope exponent n (standard 1; the implicit solver handles any n >= 1). */
    public double n = 1.0;
    /** Linear hillslope diffusivity D in d h/d t = D laplacian(h). */
    public double diffusivity = 20.0;
    /** Time step of one iteration; the implicit incision is stable for any dt, diffusion is substepped. */
    public double dt = 1.0;
    /** Number of erosion iterations applied to the ground. */
    public int iterations = 12;
    /**
     * Smallest drainage area (in cells) that incision acts on. Smaller headwater cells keep their
     * shape: only hillslope diffusion touches them, so small streams are not wiped out. Used when
     * {@link #thresholdSmooth} is false.
     */
    public int criticalAreaCells = 8;
    /**
     * Whether incision uses the smoothed erosion threshold of Shobe et al. 2017 instead of the hard
     * area cutoff: every cell follows the law with F(x; Ec), so erosion fades out gradually below
     * the threshold rather than switching off. Channels (for alluviation and the sea-level guard)
     * are then where K Omega > Ec.
     */
    public boolean thresholdSmooth = false;
    /** Threshold erosion rate Ec (m per iteration) of the smoothed law; 0 disables the threshold. */
    public double criticalErosionRate = 0.05;
    /** Largest incision (m) one cell may lose in one iteration. Keeps a step stable and local. */
    public double maxIncisionPerIteration = 2.0;
    /** Largest deposition (m) one cell may gain in one iteration. */
    public double maxDepositionPerIteration = 2.0;
    /**
     * Erodibility multiplier of fresh rock (steep, freshly exposed faces) over weathered mantle.
     * Fresh rock stands in jointed, unrelieved faces and weathers faster along its fractures.
     */
    public double freshRockFactor = 1.69;
    /** Slope (rise/run) at or above which rock counts as fresh rather than weathered. */
    public double freshRockMinSlope = 0.35;
    /** Filled depth (m) above which a depression counts as a lake: lake beds are not incised. */
    public double lakeMinDepth = 0.5;
    /** Sediment transport capacity coefficient Kt; capacity = Kt A^m S dx^2 per cell and iteration. */
    public double capacityK = 5.0;
    /** Fraction of the supply above capacity that drops out of the flow at a cell. */
    public double depositFraction = 1.0;
    /** Channel slopes below this (rise/run) count as valley floor: alluviation flattens them. */
    public double valleyFloorSlope = 0.02;
    /** Rate of valley floor alluviation, as a fraction of the remaining slope per iteration. */
    public double flattenFactor = 0.1;
    /** Sea level (m). Cells at or below it are fixed base level; no dry channel is left below it. */
    public double seaLevel = 0.0;
    /**
     * Optional per-cell erodibility multiplier (lithology), row-major H*W, or null. Multiplies K on
     * top of the freshness factor; the mod can feed its geological provinces here.
     */
    public float[] erodibilityField = null;
    // --- SPACE sediment model (Shobe et al. 2017; Yuan et al. 2019), used by SpaceEvolution
    /** Effective settling velocity Vs (m per iteration): deposition D = Vs Qs / Q. */
    public double settlingVelocity = 0.5;
    /** Bed roughness length scale H* (m): cover reduces bedrock erosion by exp(-H/H*). */
    public double bedRoughness = 2.0;
    /** Sediment porosity phi: solid volume = bulk thickness x (1 - phi) x area. */
    public double porosity = 0.4;
    /** Fraction Ff of eroded bedrock that becomes wash load and leaves the model. */
    public double washLoadFraction = 0.1;
    /** Sediment erodibility Ks (entrainment of the sediment cover). */
    public double sedimentErodibility = 0.05;
    /** Threshold erosion rate Ecs (m per iteration) of sediment entrainment. */
    public double sedimentThreshold = 0.1;

    /**
     * Optional per-cell effective runoff (m of water per year), row-major H*W, or null. When given,
     * discharge (runoff x drainage area) stands for stream power instead of drainage area alone, so
     * wet climates erode more and arid ones less; the reference runoff is the land mean, so uniform
     * runoff reproduces the uniform-runoff behaviour exactly. The mod fills it from its climate maps
     * with the Budyko water balance ({@code HydroNetwork.runoff}).
     */
    public double[] runoff = null;

    public ErosionParams validate(int cellCount) {
        if (erodibility < 0 || diffusivity < 0 || capacityK < 0) throw new IllegalArgumentException("negative rate");
        if (m <= 0 || n < 1) throw new IllegalArgumentException("need m > 0 and n >= 1");
        if (dt <= 0 || iterations < 1) throw new IllegalArgumentException("need dt > 0 and iterations >= 1");
        if (criticalAreaCells < 1) throw new IllegalArgumentException("criticalAreaCells >= 1");
        if (maxIncisionPerIteration <= 0 || maxDepositionPerIteration <= 0) throw new IllegalArgumentException("positive caps");
        if (freshRockFactor <= 0 || freshRockMinSlope < 0) throw new IllegalArgumentException("bad freshness");
        if (lakeMinDepth < 0 || valleyFloorSlope < 0 || flattenFactor < 0) throw new IllegalArgumentException("bad thresholds");
        if (depositFraction < 0 || depositFraction > 1) throw new IllegalArgumentException("depositFraction in [0,1]");
        if (erodibilityField != null && erodibilityField.length != cellCount) throw new IllegalArgumentException("erodibilityField must be H*W");
        if (runoff != null && runoff.length != cellCount) throw new IllegalArgumentException("runoff must be H*W");
        return this;
    }
}
