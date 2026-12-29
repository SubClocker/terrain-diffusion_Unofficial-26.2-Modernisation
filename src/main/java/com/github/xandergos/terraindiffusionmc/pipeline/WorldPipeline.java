package com.github.xandergos.terraindiffusionmc.pipeline;

import com.github.xandergos.terraindiffusionmc.hydro.HydroNetwork;
import com.github.xandergos.terraindiffusionmc.infinitetensor.*;
import com.github.xandergos.terraindiffusionmc.world.ContinentSize;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.List;
import java.util.stream.Collectors;

/**
 * Java port of terrain_diffusion/inference/world_pipeline.py WorldPipeline.
 *
 * <p>Three stages: coarse (20-step DPM-Solver++), latent (2 flow-matching steps),
 * decoder (1 flow-matching step).  All pixel coordinates are native-resolution space.
 */
public final class WorldPipeline implements AutoCloseable {

    private static final Logger LOG = LoggerFactory.getLogger(WorldPipeline.class);

    static final int LATENT_COMPRESSION = WorldPipelineModelConfig.latentCompression();
    static final float SIGMA_DATA = EDMScheduler.SIGMA_DATA;

    static final int COARSE_TILE_SIZE   = 64;
    static final int COARSE_TILE_STRIDE = 48;
    static final int LATENT_TILE_SIZE   = 64;
    static final int LATENT_TILE_STRIDE = 32;
    static final int DECODER_TILE_SIZE  = 256;
    static final int DECODER_TILE_STRIDE = 192;

    static final float[] MODEL_MEANS = WorldPipelineModelConfig.coarseMeans();
    static final float[] MODEL_STDS = WorldPipelineModelConfig.coarseStds();

    static final float[] COND_MEANS = {14.99f, 11.65f, 15.87f, 619.26f, 833.12f, 69.40f, 0.66f};
    static final float[] COND_STDS  = {21.72f, 21.78f, 10.40f, 452.29f, 738.09f, 34.59f, 0.47f};

    static final float LOWFREQ_MEAN  = -31.4f;
    static final float LOWFREQ_STD   = 38.6f;
    static final float RESIDUAL_MEAN = WorldPipelineModelConfig.residualMean();
    static final float RESIDUAL_STD  = WorldPipelineModelConfig.residualStd();

    /**
     * Configured noise in the hints (the configuration calls it {@code cond_snr}, but larger is looser: see
     * {@link ContinentSize}); a world's own follows from its {@link ContinentSize}.
     */
    static final float[] CONFIG_COND_NOISE = WorldPipelineModelConfig.conditioningNoise();
    static final float[] CONFIG_FREQUENCY_MULT = WorldPipelineModelConfig.frequencyMultipliers();
    static final int COARSE_POOLING = WorldPipelineModelConfig.coarsePooling();
    static {
        if (COARSE_POOLING != 1) {
            throw new IllegalStateException("coarse_pooling=" + COARSE_POOLING + " is not supported in the Java pipeline yet");
        }
    }

    /**
     * What the coarse model is conditioned on in one world: the synthetic hint map, how much noise
     * is mixed into each hint channel (more noise: followed less) and the matching model input
     * log(noise / 8), as in training. Replaced as a whole, between tiles.
     */
    private record Conditioning(HintMap map, float[] noise, float[] vals, ContinentSize size, PlanetMap planet, int plates, PlateHistory history) {
        static Conditioning of(long seed, ContinentSize size, boolean planet) {
            float[] noise = size.condNoise(CONFIG_COND_NOISE);
            float[] vals = new float[noise.length];
            for (int i = 0; i < noise.length; i++) vals[i] = (float) Math.log(noise[i] / 8.0);
            if (planet) {
                int plates = com.github.xandergos.terraindiffusionmc.world.WorldTectonics.version();
                KeptPlanet.Planet kept = KeptPlanet.of(seed, size, com.github.xandergos.terraindiffusionmc.world.WorldTectonics.version(),
                        com.github.xandergos.terraindiffusionmc.world.WorldRock.history());
                PlanetMap pm = kept.map();
                Reefs.prepare(pm);
                LOG.info("Planet world (seed {}, {}, relief {}): {}", seed, size, plates > 0 ? "from plates, version " + plates : "placed", pm.polarSummary());
                return new Conditioning(pm, noise, vals, size, pm, plates, kept.plates());
            }
            return new Conditioning(new SyntheticMapFactory(seed, size.frequencyMult(CONFIG_FREQUENCY_MULT), size.seaShift, size.continentCells), noise, vals, size, null, 0, null);
        }
    }

    // mp_concat scales for 6 tensors of sizes [16, 16, 4, 16, 5, 1] → 58 total
    static final int[] COND_DIMS = {16, 16, 4, 16, 5, 1};
    static final float[] MP_CONCAT_SCALES;
    static final float[] HISTOGRAM_RAW;
    static {
        int sumN = 0; for (int n : COND_DIMS) sumN += n;
        int k = COND_DIMS.length;
        float C = (float) Math.sqrt((double) sumN * k);
        MP_CONCAT_SCALES = new float[k];
        for (int i = 0; i < k; i++) MP_CONCAT_SCALES[i] = C / (float) Math.sqrt(COND_DIMS[i]) / k;
        float[] configuredHistogramRaw = WorldPipelineModelConfig.histogramRaw();
        HISTOGRAM_RAW = configuredHistogramRaw != null ? configuredHistogramRaw : new float[]{0f, 0f, 0f, 0f, 0f};
    }

    private final OnnxModel coarseModel;
    private final OnnxModel baseModel;
    private final OnnxModel decoderModel;
    private final boolean ownModels;
    private volatile Conditioning conditioning;
    private volatile long seed;

    private final MemoryTileStore tileStore;
    private final long cacheLimitBytes = 100L * 1024 * 1024;

    final InfiniteTensor coarse;
    private InfiniteTensor initLatent;
    final InfiniteTensor latents;
    final InfiniteTensor residual;

    /** Continental drainage on the coarse grid; reads coarse slices through this pipeline. */
    private volatile HydroNetwork hydro;
    /** River courses inside the coarse cells of {@link #hydro}. */
    private volatile com.github.xandergos.terraindiffusionmc.hydro.RiverRouter rivers;
    private RiverDeltas deltas;

    /** Uses shared models from PipelineModels (e.g. from mod init). Does not close models on close(). Seed is 64-bit (Python: seed & 0xFFFFFFFFFFFFFFFF). */
    public WorldPipeline(long seed, PipelineModels models) {
        this(seed, ContinentSize.DEFAULT, models);
    }

    /** As {@link #WorldPipeline(long, PipelineModels)}, for a world with the given continent size. */
    public WorldPipeline(long seed, ContinentSize continents, PipelineModels models) {
        this(seed, continents, false, models);
    }

    /** As {@link #WorldPipeline(long, ContinentSize, PipelineModels)}, a planet world when {@code planet}. */
    public WorldPipeline(long seed, ContinentSize continents, boolean planet, PipelineModels models) {
        this.seed = seed & 0xFFFFFFFFFFFFFFFFL;
        this.coarseModel = models.getCoarseModel();
        this.baseModel = models.getBaseModel();
        this.decoderModel = models.getDecoderModel();
        this.ownModels = false;
        this.conditioning = Conditioning.of(this.seed, continents, planet);
        this.tileStore = new MemoryTileStore();
        this.coarse = buildCoarseStage();
        this.latents = buildLatentStage();
        this.residual = buildDecoderStage();
        applyPeriods();
        this.hydro = new HydroNetwork(this::getHydroCoarse, this.seed);
        this.rivers = new com.github.xandergos.terraindiffusionmc.hydro.RiverRouter(hydro, this::getLowfreqElevation, this::getElevationBeforeDeltas, this.seed);
        this.deltas = new RiverDeltas(this, hydro, rivers, this.seed);
        if (RiverDeltas.on()) rivers.setDeltas(deltas);
    }

    /** Loads its own models (e.g. for tests). Caller must close. */
    public WorldPipeline(long seed) {
        this(seed, ContinentSize.DEFAULT);
    }

    /** Loads its own models (e.g. for tests), for a world with the given continent size. Caller must close. */
    public WorldPipeline(long seed, ContinentSize continents) {
        this.seed = seed & 0xFFFFFFFFFFFFFFFFL;
        ModelAssetManager.ensureAssetsReady();
        this.coarseModel = new OnnxModel(ModelAssetManager.resolveAssetPath("coarse_model.onnx"), "coarse");
        this.baseModel = new OnnxModel(ModelAssetManager.resolveAssetPath("base_model.onnx"), "base");
        this.decoderModel = new OnnxModel(ModelAssetManager.resolveAssetPath("decoder_model.onnx"), "decoder");
        this.ownModels = true;
        this.conditioning = Conditioning.of(this.seed, continents, false);
        this.tileStore = new MemoryTileStore();
        this.coarse = buildCoarseStage();
        this.latents = buildLatentStage();
        this.residual = buildDecoderStage();
        applyPeriods();
        this.hydro = new HydroNetwork(this::getHydroCoarse, this.seed);
        this.rivers = new com.github.xandergos.terraindiffusionmc.hydro.RiverRouter(hydro, this::getLowfreqElevation, this::getElevationBeforeDeltas, this.seed);
        this.deltas = new RiverDeltas(this, hydro, rivers, this.seed);
        if (RiverDeltas.on()) rivers.setDeltas(deltas);
    }

    /** Lightweight seed change (Python change_seed): update seed and synthetic map, clear tile caches. Models stay loaded. */
    public void setSeed(long newSeed) {
        setWorld(newSeed, conditioning.size(), conditioning.planet() != null);
    }

    /**
     * Switches to another world (seed and continent size): new synthetic map, tile caches and
     * drainage, and everything else worked out for the last one goes ({@link WorldCaches}). Models stay loaded.
     * All of it also when both are unchanged: other settings of the world may not be.
     */
    public void setWorld(long newSeed, ContinentSize continents) {
        setWorld(newSeed, continents, false);
    }

    /** {@link #setWorld(long, ContinentSize)} for a planet world when {@code planet}. */
    public void setWorld(long newSeed, ContinentSize continents, boolean planet) {
        long s = newSeed & 0xFFFFFFFFFFFFFFFFL;
        this.seed = s;
        // what is kept of the last world goes first: a planet's map takes much memory while it is made
        tileStore.clearAllCaches();
        detailCondCache.clear();
        WorldCaches.empty();
        this.conditioning = Conditioning.of(s, continents, planet);
        applyPeriods();
        this.hydro = new HydroNetwork(this::getHydroCoarse, s);
        this.rivers = new com.github.xandergos.terraindiffusionmc.hydro.RiverRouter(hydro, this::getLowfreqElevation, this::getElevationBeforeDeltas, s);
        this.deltas = new RiverDeltas(this, hydro, rivers, s);
        if (RiverDeltas.on()) rivers.setDeltas(deltas);
    }

    /**
     * Planet worlds repeat every {@link com.github.xandergos.terraindiffusionmc.world.WorldPlanet#PERIOD_CELLS}
     * coarse cells in x: each stage's windows then repeat too (the same window computed once, from its canonical
     * index). Other worlds: no period, every code path as before.
     */
    private void applyPeriods() {
        boolean p = conditioning.planet() != null;
        int nc = com.github.xandergos.terraindiffusionmc.world.WorldPlanet.PERIOD_CELLS;
        coarse.setPeriod(p ? new int[]{0, 0, nc / COARSE_TILE_STRIDE} : null);
        int latentPeriod = nc * (256 / LATENT_COMPRESSION) / LATENT_TILE_STRIDE;
        initLatent.setPeriod(p ? new int[]{0, 0, latentPeriod} : null);
        latents.setPeriod(p ? new int[]{0, 0, latentPeriod} : null);
        residual.setPeriod(p ? new int[]{0, 0, nc * 256 / DECODER_TILE_STRIDE} : null);
    }

    /** The planet hint of this world, or null when it is not a planet. */
    public PlanetMap planet() {
        return conditioning.planet();
    }

    /** What this planet's plates did to each country, or null when its rock does not ask for it or it has none. */
    public PlateHistory plateHistory() {
        return conditioning.history();
    }

    /**
     * Coarse slices for the drainage network: in a planet world with the temperature and temperature SD put back
     * that the relief was made with (the model saw them compressed), so runoff and evaporation see the real cold.
     * The rivers cut the ground, so they keep to the climate that carves it ({@link PlanetMap#reliefCorrection}).
     */
    FloatTensor getHydroCoarse(int ci0, int cj0, int ci1, int cj1) {
        return coarseClimate(ci0, cj0, ci1, cj1, true);
    }

    /** {@link #getHydroCoarse} with the climate of the world itself ({@link PlanetMap#correction}): sea ice, polynyas. */
    FloatTensor getClimateCoarse(int ci0, int cj0, int ci1, int cj1) {
        return coarseClimate(ci0, cj0, ci1, cj1, false);
    }

    private FloatTensor coarseClimate(int ci0, int cj0, int ci1, int cj1, boolean relief) {
        FloatTensor t = getCoarseSlice(ci0, cj0, ci1, cj1);
        PlanetMap pm = conditioning.planet();
        if (pm == null) return t;
        int h = ci1 - ci0, w = cj1 - cj0, n = h * w;
        FloatTensor out = new FloatTensor(t.shape);
        System.arraycopy(t.data, 0, out.data, 0, t.data.length);
        for (int r = 0; r < h; r++)
            for (int c = 0; c < w; c++) {
                int px = r * w + c;
                float wt = out.data[6 * n + px];
                float[] corr = relief ? pm.reliefCorrection(ci0 + r, cj0 + c) : pm.correction(ci0 + r, cj0 + c);
                out.data[2 * n + px] += corr[0] * wt;
                out.data[3 * n + px] += corr[1] * wt;
            }
        return out;
    }

    /** Drainage network of this world. Call only on the inference thread. */
    public HydroNetwork hydro() {
        return hydro;
    }

    /** River courses of this world. Call only on the inference thread. */
    public com.github.xandergos.terraindiffusionmc.hydro.RiverRouter rivers() {
        return rivers;
    }

    /**
     * The finished 30 m elevation (m) for native rows {@code i1..i2} and columns {@code j1..j2},
     * row-major, as tiles get it. Call only on the inference thread.
     */
    public float[] getFineElevation(int i1, int j1, int i2, int j2) {
        return computeElev(i1, j1, i2, j2);
    }

    /** {@link #getFineElevation} before the rivers built their deltas ({@link RiverDeltas}): what rivers are laid on. */
    public float[] getElevationBeforeDeltas(int i1, int j1, int i2, int j2) {
        return elevBeforeDeltas(i1, j1, i2, j2);
    }

    /** The deltas of this world. Call only on the inference thread. */
    RiverDeltas deltas() {
        return deltas;
    }

    /**
     * Low-frequency elevation (m) at latent resolution (one sample per
     * {@code LATENT_COMPRESSION} native pixels) for latent rows {@code li0..li1} and columns {@code lj0..lj1}: the
     * elevation the decoder adds detail to. Cheap once the latents of the area exist.
     */
    public float[] getLowfreqElevation(int li0, int lj0, int li1, int lj1) {
        float[] out = lowfreq(latents, li0, lj0, li1 - li0, lj1 - lj0);
        for (int i = 0; i < out.length; i++) out[i] = Math.signum(out[i]) * out[i] * out[i];
        return out;
    }

    /** The low-frequency channel (signed square root of metres) of {@code lH x lW} latent pixels from (li, lj): channel 4 over the weight. */
    private static float[] lowfreq(InfiniteTensor latents, int li, int lj, int lH, int lW) {
        int n = lH * lW;
        // the channel and the weight alone: the other four are the decoder's
        float[] v = latents.getSlice(new int[]{4, li, lj}, new int[]{6, li + lH, lj + lW}).data;
        float[] out = new float[n];
        for (int p = 0; p < n; p++) {
            float w = v[n + p];
            out[p] = ((w > 1e-6f) ? v[p] / w : 0f) * LOWFREQ_STD + LOWFREQ_MEAN;
        }
        return out;
    }

    // =========================================================================
    // Coarse Stage
    // =========================================================================

    private InfiniteTensor buildCoarseStage() {
        int S = COARSE_TILE_SIZE, ST = COARSE_TILE_STRIDE;
        float[] ww = linearWeightWindow(S);
        TensorWindow outWin = new TensorWindow(new int[]{7, S, S}, new int[]{7, ST, ST});
        return tileStore.getOrCreate("base_coarse_map", new Integer[]{7, null, null},
                (wi, args) -> coarseTile(wi, ww), outWin,
                new InfiniteTensor[]{}, new TensorWindow[]{}, cacheLimitBytes);
    }

    private FloatTensor coarseTile(int[] wi, float[] ww) {
        int S = COARSE_TILE_SIZE, ST = COARSE_TILE_STRIDE;
        int i = wi[1], j = wi[2];
        int i1 = i * ST, j1 = j * ST;

        // Synthetic map conditioning: channels [elev_sqrt, temp, tempStd, precip, precipStd]
        // Python call: synthetic_map_factory(j1, i1, j2, i2)
        // Coordinates are intentionally swapped
        Conditioning cond = conditioning;
        float[][][] syn = cond.map().sample(j1, i1, j1 + S, i1 + S);

        // Modify temp channel (index 1): where <= 20, scale toward 20
        for (int r = 0; r < S; r++)
            for (int c = 0; c < S; c++) {
                float v = syn[1][r][c];
                if (v <= 20f) syn[1][r][c] = (v - 20f) * 1.25f + 20f;
            }

        // Normalize with MODEL_MEANS/STDS indices [0,2,3,4,5]
        int[] meanIdx = {0, 2, 3, 4, 5};
        float[] condImg = new float[5 * S * S];
        for (int ch = 0; ch < 5; ch++) {
            float mean = MODEL_MEANS[meanIdx[ch]], std = MODEL_STDS[meanIdx[ch]];
            for (int px = 0; px < S * S; px++)
                condImg[ch * S * S + px] = (syn[ch][px / S][px % S] - mean) / std;
        }

        // Conditioning noise: Gaussian noise (5, S, S)
        float[] condNoise = flatten3D(GaussianNoisePatch.generate(seed, i1, j1, S, S, 5, S, S));

        // cond_img_mixed = cos(t_cond) * normalized + sin(t_cond) * noise
        float[] condMixed = new float[5 * S * S];
        for (int ch = 0; ch < 5; ch++) {
            float cosT = (float) Math.cos(Math.atan(cond.noise()[ch]));
            float sinT = (float) Math.sin(Math.atan(cond.noise()[ch]));
            for (int px = 0; px < S * S; px++) {
                condMixed[ch * S * S + px] = cosT * condImg[ch * S * S + px]
                        + sinT * condNoise[ch * S * S + px];
            }
        }

        // Initial sample: (6, S, S) noise * sigma_max
        EDMScheduler sched = new EDMScheduler(20);
        float[] sample = flatten3D(GaussianNoisePatch.generate(seed + 1, i1, j1, S, S, 6, S, S));
        for (int k = 0; k < sample.length; k++) sample[k] *= sched.sigmas[0];

        // Ground that is known (the plates' eroded relief): not drawn but given. At every noise level the elevation
        // channel holds the known ground plus that level's share of the starting noise, which is where the solver's path
        // to that ground runs, and the model draws the other channels (valley floors, climate) to match: imputation with
        // a diffusion model (Song et al. 2021; Lugmayr et al. 2022, RePaint, without its resampling)
        float[] known = cond.planet() == null || cond.plates() < com.github.xandergos.terraindiffusionmc.world.WorldTectonics.MARGINS ? null : cond.planet().knownGround(j1, i1, S, S);
        float[] eps = known == null ? null : new float[S * S];
        if (known != null)
            for (int px = 0; px < S * S; px++) {
                eps[px] = sample[px] / sched.sigmas[0];
                if (known[px] == known[px])
                    known[px] = ((float) (Math.signum(known[px]) * Math.sqrt(Math.abs(known[px]))) - MODEL_MEANS[0]) / MODEL_STDS[0] * SIGMA_DATA;
            }

        // 20-step DPM-Solver++
        float[][] condInputs = new float[5][1];
        long[][] condShapes  = new long[5][1];
        for (int ci = 0; ci < 5; ci++) { condInputs[ci] = new float[]{cond.vals()[ci]}; condShapes[ci] = new long[]{1}; }

        LOG.debug("Coarse model called for chunk ({}, {}) tile pixels [{}, {}]-[{}, {}] (20 steps)", i, j, i1, j1, i1 + S, j1 + S);
        for (int step = 0; step < 20; step++) {
            float sigma  = sched.sigmas[step];
            float cnoise = EDMScheduler.trigflowPreconditionNoise(sigma);
            float[] scaledIn = EDMScheduler.preconditionInputs(sample, sigma);

            float[] xIn = new float[11 * S * S];
            System.arraycopy(scaledIn, 0, xIn, 0, 6 * S * S);
            System.arraycopy(condMixed, 0, xIn, 6 * S * S, 5 * S * S);

            float[] modelOut = coarseModel.runModel(
                    xIn, new long[]{1, 11, S, S}, new float[]{cnoise}, condInputs, condShapes);
            sample = sched.step(modelOut, sample);
            if (known != null)
                for (int px = 0; px < S * S; px++)
                    if (known[px] == known[px]) sample[px] = known[px] + sched.sigmas[step + 1] * eps[px];
        }

        // Denormalize: sample / sigma_data → raw, then * STDS + MEANS
        float[] out = new float[6 * S * S];
        for (int ch = 0; ch < 6; ch++)
            for (int px = 0; px < S * S; px++)
                out[ch * S * S + px] = (sample[ch * S * S + px] / SIGMA_DATA) * MODEL_STDS[ch] + MODEL_MEANS[ch];

        // ch1 = ch0 - ch1 (convert to p5)
        for (int px = 0; px < S * S; px++)
            out[S * S + px] = out[px] - out[S * S + px];

        // Output: (7, S, S) = [6 channels * weight | weight]
        FloatTensor result = new FloatTensor(new int[]{7, S, S});
        for (int ch = 0; ch < 6; ch++)
            for (int px = 0; px < S * S; px++)
                result.data[ch * S * S + px] = out[ch * S * S + px] * ww[px];
        System.arraycopy(ww, 0, result.data, 6 * S * S, S * S);
        return result;
    }

    // =========================================================================
    // Latent Stage
    // =========================================================================

    private InfiniteTensor buildLatentStage() {
        int S = LATENT_TILE_SIZE, ST = LATENT_TILE_STRIDE;
        TensorWindow outWin = new TensorWindow(new int[]{6, S, S}, new int[]{6, ST, ST});
        TensorWindow coarseWin = new TensorWindow(new int[]{7, 4, 4}, new int[]{7, 1, 1}, new int[]{0, -1, -1});
        float[] ww = linearWeightWindow(S);
        float tInit = (float) Math.atan(EDMScheduler.SIGMA_MAX / SIGMA_DATA);

        initLatent = tileStore.getOrCreateBatched(
                "init_latent_map", new Integer[]{6, null, null},
                (wis, args) -> latentBatch(wis, null, args.get(0), tInit, 5819, ww),
                outWin, new InfiniteTensor[]{coarse}, new TensorWindow[]{coarseWin},
                cacheLimitBytes, 4);

        float interT = (float) Math.atan(0.35f / SIGMA_DATA);
        return tileStore.getOrCreateBatched(
                "step_latent_map_0", new Integer[]{6, null, null},
                (wis, args) -> latentBatch(wis, args.get(0), args.get(1), interT, 5820, ww),
                outWin, new InfiniteTensor[]{initLatent, coarse}, new TensorWindow[]{outWin, coarseWin},
                cacheLimitBytes, 4);
    }

    private List<FloatTensor> latentBatch(List<int[]> wis, List<FloatTensor> prevSamples,
                                           List<FloatTensor> coarseSlices, float t,
                                           int seedOffset, float[] ww) {
        int S = LATENT_TILE_SIZE, ST = LATENT_TILE_STRIDE;
        int batch = wis.size();
        float cosT = (float) Math.cos(t), sinT = (float) Math.sin(t);

        // Intermediate storage: xT per batch element (needed for output step)
        float[][] xTArr = new float[batch][5 * S * S];

        float[] modelInBatch   = new float[batch * 5 * S * S];
        float[] condInputBatch = new float[batch * 58];

        for (int b = 0; b < batch; b++) {
            int[] ctx = wis.get(b);
            int i1 = ctx[1] * ST, j1 = ctx[2] * ST;

            // Build conditioning from coarse slice (7, 4, 4)
            float[] cond58 = buildLatentConditioning(coarseSlices.get(b));
            System.arraycopy(cond58, 0, condInputBatch, b * 58, 58);

            // Build sample (unnormalized prev output or zeros)
            float[] sample = new float[5 * S * S];
            if (prevSamples != null) {
                FloatTensor ps = prevSamples.get(b);
                for (int ch = 0; ch < 5; ch++)
                    for (int px = 0; px < S * S; px++) {
                        float w = ps.data[5 * S * S + px];
                        sample[ch * S * S + px] = (w > 1e-6f) ? ps.data[ch * S * S + px] / w * SIGMA_DATA : 0f;
                    }
            }

            // z = noise * sigma_data; x_t = cos(t)*sample + sin(t)*z
            float[] noise = flatten3D(GaussianNoisePatch.generate(seed + seedOffset, i1, j1, S, S, 5, S, S));
            float[] xT = new float[5 * S * S];
            for (int k = 0; k < 5 * S * S; k++) {
                float z = noise[k] * SIGMA_DATA;
                xT[k] = cosT * sample[k] + sinT * z;
            }
            xTArr[b] = xT;

            // model_in = xT / sigma_data
            for (int k = 0; k < 5 * S * S; k++)
                modelInBatch[b * 5 * S * S + k] = xT[k] / SIGMA_DATA;
        }

        String chunkList = wis.stream().map(w -> "(" + w[1] + "," + w[2] + ")").collect(Collectors.joining(", "));
        LOG.debug("Base model called for {} chunks: {}", batch, chunkList);

        float[] noiseLabels = new float[batch];
        for (int b = 0; b < batch; b++) noiseLabels[b] = t;

        float[] predBatch = baseModel.runModel(
                modelInBatch, new long[]{batch, 5, S, S},
                noiseLabels, new float[][]{condInputBatch}, new long[][]{{batch, 58}});

        // Build outputs: pred = -raw_model_out; sample = cos(t)*xT - sin(t)*sigma_data*pred
        List<FloatTensor> results = new ArrayList<>(batch);
        for (int b = 0; b < batch; b++) {
            float[] xT = xTArr[b];
            float[] newSample = new float[5 * S * S];
            for (int k = 0; k < 5 * S * S; k++) {
                float pred = -predBatch[b * 5 * S * S + k];  // base model output is negated
                newSample[k] = (cosT * xT[k] - sinT * SIGMA_DATA * pred) / SIGMA_DATA;
            }

            FloatTensor out = new FloatTensor(new int[]{6, S, S});
            for (int ch = 0; ch < 5; ch++)
                for (int px = 0; px < S * S; px++)
                    out.data[ch * S * S + px] = newSample[ch * S * S + px] * ww[px];
            System.arraycopy(ww, 0, out.data, 5 * S * S, S * S);
            results.add(out);
        }
        return results;
    }

    /** Build 58-dim conditioning vector from a (7,4,4) coarse tile slice. */
    private float[] buildLatentConditioning(FloatTensor coarseSlice) {
        int N = 4 * 4;
        // Unnormalize: cond[:-1] / cond[-1] for each pixel
        float[] condFlat = new float[6 * N];
        for (int ch = 0; ch < 6; ch++)
            for (int px = 0; px < N; px++) {
                float w = coarseSlice.data[6 * N + px];
                condFlat[ch * N + px] = (w > 1e-6f) ? coarseSlice.data[ch * N + px] / w : 0f;
            }

        // Append mask channel (all ones = (1 - mean) / std normalized)
        float[] condImg7 = new float[7 * N];
        System.arraycopy(condFlat, 0, condImg7, 0, 6 * N);
        float maskNorm = (1.0f - COND_MEANS[6]) / COND_STDS[6];
        for (int px = 0; px < N; px++) condImg7[6 * N + px] = maskNorm;

        // Normalize all 7 channels
        for (int ch = 0; ch < 6; ch++)
            for (int px = 0; px < N; px++) {
                float v = (condFlat[ch * N + px] - COND_MEANS[ch]) / COND_STDS[ch];
                condImg7[ch * N + px] = Float.isNaN(v) ? 0f : v;
            }

        // Extract components
        float[] meansCrop    = new float[16]; System.arraycopy(condImg7, 0,      meansCrop, 0, 16);
        float[] p5Crop       = new float[16]; System.arraycopy(condImg7, 16,     p5Crop,    0, 16);
        float[] maskCrop     = new float[16]; System.arraycopy(condImg7, 6 * 16, maskCrop,  0, 16);
        float[] climateMeans = new float[4];
        for (int ch = 0; ch < 4; ch++) {
            float sum = 0;
            for (int r = 1; r < 3; r++) for (int c = 1; c < 3; c++)
                sum += condImg7[(2 + ch) * 16 + r * 4 + c];
            climateMeans[ch] = sum / 4f;
            if (Float.isNaN(climateMeans[ch])) climateMeans[ch] = 0f;
        }

        float noiseLevelNorm = (0f - 0.5f) * (float) Math.sqrt(12.0);
        float[] histRaw = HISTOGRAM_RAW;

        // mp_concat
        float[] out = new float[58];
        int off = 0;
        off = appendScaled(out, off, meansCrop,    MP_CONCAT_SCALES[0]);
        off = appendScaled(out, off, p5Crop,       MP_CONCAT_SCALES[1]);
        off = appendScaled(out, off, climateMeans, MP_CONCAT_SCALES[2]);
        off = appendScaled(out, off, maskCrop,     MP_CONCAT_SCALES[3]);
        off = appendScaled(out, off, histRaw,      MP_CONCAT_SCALES[4]);
        out[off] = noiseLevelNorm * MP_CONCAT_SCALES[5];
        return out;
    }

    // =========================================================================
    // Decoder Stage
    // =========================================================================

    private InfiniteTensor buildDecoderStage() {
        int S = DECODER_TILE_SIZE, ST = DECODER_TILE_STRIDE, lc = LATENT_COMPRESSION;
        TensorWindow outWin  = new TensorWindow(new int[]{2, S, S},  new int[]{2, ST, ST});
        TensorWindow inpWin  = new TensorWindow(new int[]{6, S/lc, S/lc}, new int[]{6, ST/lc, ST/lc});
        float[] ww = linearWeightWindow(S);
        float t = (float) Math.atan(EDMScheduler.SIGMA_MAX / SIGMA_DATA);

        return tileStore.getOrCreate("init_residual_map", new Integer[]{2, null, null},
                (wi, args) -> decoderTile(wi, args.get(0), t, ww),
                outWin, new InfiniteTensor[]{latents}, new TensorWindow[]{inpWin}, cacheLimitBytes);
    }

    private FloatTensor decoderTile(int[] wi, FloatTensor latentSlice, float t, float[] ww) {
        int S = DECODER_TILE_SIZE, ST = DECODER_TILE_STRIDE, lc = LATENT_COMPRESSION;
        int Slc = S / lc;
        int i1 = wi[1] * ST, j1 = wi[2] * ST;
        float cosT = (float) Math.cos(t), sinT = (float) Math.sin(t);

        // Unnormalize latents channels 0..3 (4 channels)
        float[] latFlat = new float[4 * Slc * Slc];
        for (int ch = 0; ch < 4; ch++)
            for (int px = 0; px < Slc * Slc; px++) {
                float w = latentSlice.data[5 * Slc * Slc + px];
                latFlat[ch * Slc * Slc + px] = (w > 1e-6f) ? latentSlice.data[ch * Slc * Slc + px] / w : 0f;
            }

        // Nearest-neighbor upsample (4, Slc, Slc) → (4, S, S)
        float[] upsampled = nearestUpsample(latFlat, 4, Slc, Slc, S, S);

        // One flow-matching step (sample starts at zero)
        float[] noise = flatten3D(GaussianNoisePatch.generate(seed + 5819, i1, j1, S, S, 1, S, S));
        float[] xT = new float[S * S];
        for (int k = 0; k < S * S; k++) xT[k] = sinT * noise[k] * SIGMA_DATA;  // sample=0

        // model_in = concat([xT/sigma_data (1,S,S), upsampled (4,S,S)]) → (5,S,S)
        float[] modelIn = new float[5 * S * S];
        for (int k = 0; k < S * S; k++) modelIn[k] = xT[k] / SIGMA_DATA;
        System.arraycopy(upsampled, 0, modelIn, S * S, 4 * S * S);

        LOG.debug("Decoder model called for chunk ({}, {}) tile pixels [{}, {}]-[{}, {}]", wi[1], wi[2], i1, j1, i1 + S, j1 + S);
        float[] rawPred = decoderModel.runModel(modelIn, new long[]{1, 5, S, S}, new float[]{t}, null, null);

        // sample = cos(t)*xT - sin(t)*sigma_data*(-rawPred); then / sigma_data
        float[] newSample = new float[S * S];
        for (int k = 0; k < S * S; k++) {
            float pred = -rawPred[k];  // decoder model output is negated
            newSample[k] = (cosT * xT[k] - sinT * SIGMA_DATA * pred) / SIGMA_DATA;
        }
        FloatTensor result = new FloatTensor(new int[]{2, S, S});
        for (int px = 0; px < S * S; px++) result.data[px] = newSample[px] * ww[px];
        System.arraycopy(ww, 0, result.data, S * S, S * S);
        return result;
    }

    // =========================================================================
    // Model detail (experimental): the latent and decoder stages run once more, one pixel per block
    // =========================================================================

    /** Blocks per conditioning cell of the detail stages: what one latent tile stride covers. */
    static final int DETAIL_CELL = LATENT_TILE_STRIDE * LATENT_COMPRESSION;
    /** Highest elevation (m) the stretched conditioning may reach. */
    static final float DETAIL_MAX_ELEV = 6500f;
    /** The highest elevation (m) the lowest ground of a conditioning window is told as. */
    static final float DETAIL_MAX_BASE = 2500f;
    /**
     * Share of the model's fine relief that is kept once it is as rough as the real ground at 150-500 m: real
     * ground is smoother below the length of a hillside than the straight continuation of its spectrum (soil
     * creep rounds it), where the model, drawing 30 m pixels, keeps the roughness of whole valleys. Measured:
     * at 1 the slopes of hills came out about 15 degrees too steep, at 0.5 the relief is as strong as the
     * rule-based one.
     */
    static final float DETAIL_ROLLOFF = 0.5f;
    /** Blocks per cell of the strength of the detail (see {@link #detailStrength}). */
    static final int DETAIL_GAIN_CELL = 128;
    /** The detail kept is what a blur of this many 30 m pixels removes (its wavelengths are below about 5 times that). */
    static final float DETAIL_SIGMA_NATIVE = 0.6f;

    private record DetailStage(int scale, InfiniteTensor latents, InfiniteTensor residual) {
    }

    private final java.util.concurrent.ConcurrentHashMap<Integer, DetailStage> detailStages =
            new java.util.concurrent.ConcurrentHashMap<>();
    private final java.util.LinkedHashMap<Long, FloatTensor> detailCondCache = new java.util.LinkedHashMap<>(64, 0.75f, true);

    private DetailStage detailStage(int scale) {
        return detailStages.computeIfAbsent(scale, s -> {
            int S = LATENT_TILE_SIZE, ST = LATENT_TILE_STRIDE;
            TensorWindow outWin = new TensorWindow(new int[]{6, S, S}, new int[]{6, ST, ST});
            float[] ww = linearWeightWindow(S);
            float tInit = (float) Math.atan(EDMScheduler.SIGMA_MAX / SIGMA_DATA);
            InfiniteTensor init = tileStore.getOrCreateBatched(
                    "detail" + s + "_init_latent", new Integer[]{6, null, null},
                    (wis, args) -> latentBatch(wis, null, detailConditioning(wis, s), tInit, 9341, ww),
                    outWin, new InfiniteTensor[]{}, new TensorWindow[]{}, cacheLimitBytes, 4);
            float interT = (float) Math.atan(0.35f / SIGMA_DATA);
            InfiniteTensor lat = tileStore.getOrCreateBatched(
                    "detail" + s + "_step_latent", new Integer[]{6, null, null},
                    (wis, args) -> latentBatch(wis, args.get(0), detailConditioning(wis, s), interT, 9342, ww),
                    outWin, new InfiniteTensor[]{init}, new TensorWindow[]{outWin}, cacheLimitBytes, 4);
            int D = DECODER_TILE_SIZE, DT = DECODER_TILE_STRIDE, lc = LATENT_COMPRESSION;
            TensorWindow dOut = new TensorWindow(new int[]{2, D, D}, new int[]{2, DT, DT});
            TensorWindow dIn = new TensorWindow(new int[]{6, D / lc, D / lc}, new int[]{6, DT / lc, DT / lc});
            float[] dw = linearWeightWindow(D);
            InfiniteTensor res = tileStore.getOrCreate("detail" + s + "_residual", new Integer[]{2, null, null},
                    (wi, args) -> decoderTile(wi, args.get(0), tInit, dw),
                    dOut, new InfiniteTensor[]{lat}, new TensorWindow[]{dIn}, cacheLimitBytes);
            return new DetailStage(s, lat, res);
        });
    }

    private List<FloatTensor> detailConditioning(List<int[]> wis, int scale) {
        List<FloatTensor> out = new ArrayList<>(wis.size());
        for (int[] wi : wis) out.add(detailConditioning(wi[1], wi[2], scale));
        return out;
    }

    /**
     * What the latent model is told about detail tile (a, b): the real 30 m ground of the 4x4 cells of
     * {@link #DETAIL_CELL} blocks around it, as a (7, 4, 4) coarse slice (mean and 5th percentile of the signed
     * square root of the elevation, the climate of the place, weight 1). The relief is stretched by the scale
     * (a pixel stands for {@code 30 / scale} m instead of 30 m, so heights must grow alike for the slopes the
     * model sees to be the real ones), about the lowest ground of the window (sea level when it holds sea; told
     * as no higher than {@link #DETAIL_MAX_BASE}), and by less where that would reach above
     * {@link #DETAIL_MAX_ELEV}.
     */
    private FloatTensor detailConditioning(int a, int b, int scale) {
        long key = ((long) scale << 56) ^ ((a & 0xFFFFFFFL) << 28) ^ (b & 0xFFFFFFFL);
        FloatTensor hit = detailCondCache.get(key);
        if (hit != null) return hit;
        int[] ri = new int[5], rj = new int[5];
        for (int k = 0; k <= 4; k++) {
            ri[k] = Math.floorDiv((a - 1 + k) * DETAIL_CELL, scale);
            rj[k] = Math.floorDiv((b - 1 + k) * DETAIL_CELL, scale);
        }
        int H = ri[4] - ri[0], W = rj[4] - rj[0];
        float[] e = computeElev(ri[0], rj[0], ri[4], rj[4]);
        float lo = Float.MAX_VALUE, hi = -Float.MAX_VALUE;
        for (float v : e) {
            lo = Math.min(lo, v);
            hi = Math.max(hi, v);
        }
        float base = Math.max(0f, lo);
        float span = Math.max(hi - base, base - lo);
        // high ground is told as lower ground, so there is room left to stretch its relief
        float told = Math.min(base, DETAIL_MAX_BASE);
        float gain = Math.max(1f, Math.min(scale, (DETAIL_MAX_ELEV - told) / Math.max(1f, span)));
        FloatTensor t = new FloatTensor(new int[]{7, 4, 4});
        int native256 = DECODER_TILE_SIZE;
        for (int ci = 0; ci < 4; ci++)
            for (int cj = 0; cj < 4; cj++) {
                int n = (ri[ci + 1] - ri[ci]) * (rj[cj + 1] - rj[cj]);
                float[] v = new float[n];
                int q = 0;
                double sum = 0;
                for (int r = ri[ci]; r < ri[ci + 1]; r++)
                    for (int c = rj[cj]; c < rj[cj + 1]; c++) {
                        float h = told + gain * (e[(r - ri[0]) * W + (c - rj[0])] - base);
                        float sq = Math.signum(h) * (float) Math.sqrt(Math.abs(h));
                        v[q++] = sq;
                        sum += sq;
                    }
                java.util.Arrays.sort(v);
                int px = ci * 4 + cj;
                t.data[px] = (float) (sum / n);
                t.data[16 + px] = v[Math.min(n - 1, (int) (0.05f * n))];
                // the climate of the coarse pixel the cell's middle lies in
                int mi = Math.floorDiv((ri[ci] + ri[ci + 1]) / 2, native256), mj = Math.floorDiv((rj[cj] + rj[cj + 1]) / 2, native256);
                FloatTensor cs = coarse.getSlice(new int[]{0, mi, mj}, new int[]{7, mi + 1, mj + 1});
                float w = cs.data[6];
                for (int ch = 2; ch < 6; ch++) t.data[ch * 16 + px] = w > 1e-6f ? cs.data[ch] / w : 0f;
                t.data[6 * 16 + px] = 1f;
            }
        detailCondCache.put(key, t);
        if (detailCondCache.size() > 256) {
            var it = detailCondCache.keySet().iterator();
            it.next();
            it.remove();
        }
        return t;
    }

    /**
     * Experimental: relief below the 30 m pixel made by the models themselves. The latent and decoder stages are
     * run once more with one pixel per block ({@code 30 / scale} m), told about the real ground around (see
     * {@link #detailConditioning}); of the terrain they make, only what is finer than the real 30 m ground can
     * show is kept, scaled so that the model's terrain is as rough as the real ground where the two can be
     * compared (see {@link #detailStrength}). Fixed windows on the block grid with their own noise, as for the
     * terrain itself: the same blocks get the same detail whatever is asked.
     *
     * @return metres to add to the upsampled ground of block rows {@code i1..i2}, columns {@code j1..j2}, row-major
     */
    public float[] modelDetail(int i1, int j1, int i2, int j2, int scale) {
        DetailStage st = detailStage(scale);
        float sigma = DETAIL_SIGMA_NATIVE * scale;
        int m = (int) Math.ceil(3 * sigma);
        int H = i2 - i1, W = j2 - j1, bH = H + 2 * m, bW = W + 2 * m;
        float[][] e = detailElev(st, i1 - m, j1 - m, i2 + m, j2 + m);
        float[] k = new float[2 * m + 1];
        double ks = 0;
        for (int x = -m; x <= m; x++) ks += k[x + m] = (float) Math.exp(-0.5 * x * x / (sigma * sigma));
        for (int x = 0; x < k.length; x++) k[x] /= (float) ks;
        float[][] tmp = new float[bH][W];
        for (int r = 0; r < bH; r++)
            for (int c = 0; c < W; c++) {
                float acc = 0;
                for (int x = 0; x <= 2 * m; x++) acc += k[x] * e[r][c + x];
                tmp[r][c] = acc;
            }
        int G = DETAIL_GAIN_CELL;
        int ci0 = Math.floorDiv(i1 - G / 2, G), cj0 = Math.floorDiv(j1 - G / 2, G);
        int ci1 = Math.floorDiv(i2 - 1 - G / 2, G) + 2, cj1 = Math.floorDiv(j2 - 1 - G / 2, G) + 2;
        float[] gain = detailStrength(st, ci0, cj0, ci1, cj1);
        int gW = cj1 - cj0;
        float[] out = new float[H * W];
        for (int r = 0; r < H; r++) {
            double u = (i1 + r + 0.5 - G / 2.0) / G - ci0;
            int u0 = (int) Math.floor(u);
            float fu = (float) (u - u0);
            for (int c = 0; c < W; c++) {
                float acc = 0;
                for (int x = 0; x <= 2 * m; x++) acc += k[x] * tmp[r + x][c];
                double v = (j1 + c + 0.5 - G / 2.0) / G - cj0;
                int v0 = (int) Math.floor(v);
                float fv = (float) (v - v0);
                float g = (gain[u0 * gW + v0] * (1 - fv) + gain[u0 * gW + v0 + 1] * fv) * (1 - fu)
                        + (gain[(u0 + 1) * gW + v0] * (1 - fv) + gain[(u0 + 1) * gW + v0 + 1] * fv) * fu;
                out[r * W + c] = (e[r + m][c + m] - acc) * g * DETAIL_ROLLOFF;
            }
        }
        return out;
    }

    /**
     * By how much the detail stages' terrain is shrunk, per cell of {@link #DETAIL_GAIN_CELL} blocks (cells
     * {@code ci0..ci1}, {@code cj0..cj1}, row-major): the ratio of the real ground's roughness to the model
     * terrain's roughness in the cell, both measured alike at the wavelengths the real 30 m ground still shows
     * (about 150 to 500 m at scale 8), on the grid of the detail latents. The model's finer relief then carries
     * the real ground's spectrum on downwards: faint on smooth plains, strong on rough mountainsides. Never
     * above 1 (the model's relief is never enlarged).
     */
    private float[] detailStrength(DetailStage st, int ci0, int cj0, int ci1, int cj1) {
        int lc = LATENT_COMPRESSION, scale = st.scale(), cl = DETAIL_GAIN_CELL / lc;
        float s1 = Math.max(1f, scale / (float) lc), s2 = 3 * s1;
        int m = (int) Math.ceil(3 * s2);
        int l0 = ci0 * cl - m, l1 = ci1 * cl + m, k0 = cj0 * cl - m, k1 = cj1 * cl + m;
        int lH = l1 - l0, lW = k1 - k0;
        // the model's terrain on the latent grid
        FloatTensor ls = st.latents().getSlice(new int[]{0, l0, k0}, new int[]{6, l1, k1});
        float[] model = new float[lH * lW], real = new float[lH * lW];
        for (int p = 0; p < lH * lW; p++) {
            float w = ls.data[5 * lH * lW + p];
            float v = (w > 1e-6f ? ls.data[4 * lH * lW + p] / w : 0f) * LOWFREQ_STD + LOWFREQ_MEAN;
            model[p] = Math.signum(v) * v * v;
        }
        // the real ground at the same places: latent pixel p is centred on native (p + 0.5) * lc / scale - 0.5
        float step = lc / (float) scale;
        int n0 = (int) Math.floor((l0 + 0.5f) * step - 0.5f), n1 = (int) Math.floor((l1 - 0.5f) * step - 0.5f) + 2;
        int q0 = (int) Math.floor((k0 + 0.5f) * step - 0.5f), q1 = (int) Math.floor((k1 - 0.5f) * step - 0.5f) + 2;
        float[] nat = computeElev(n0, q0, n1, q1);
        int nW = q1 - q0;
        for (int r = 0; r < lH; r++) {
            float y = (l0 + r + 0.5f) * step - 0.5f;
            int y0 = (int) Math.floor(y);
            float fy = y - y0;
            for (int c = 0; c < lW; c++) {
                float x = (k0 + c + 0.5f) * step - 0.5f;
                int x0 = (int) Math.floor(x);
                float fx = x - x0;
                int b = (y0 - n0) * nW + (x0 - q0);
                real[r * lW + c] = (nat[b] * (1 - fx) + nat[b + 1] * fx) * (1 - fy)
                        + (nat[b + nW] * (1 - fx) + nat[b + nW + 1] * fx) * fy;
            }
        }
        float[] bm = bandPass(model, lH, lW, s1, s2, m), br = bandPass(real, lH, lW, s1, s2, m);
        int gH = ci1 - ci0, gW = cj1 - cj0;
        float[] out = new float[gH * gW];
        for (int a = 0; a < gH; a++)
            for (int b = 0; b < gW; b++) {
                double sm = 0, sr = 0;
                for (int r = 0; r < cl; r++)
                    for (int c = 0; c < cl; c++) {
                        int p = (a * cl + m + r) * lW + (b * cl + m + c);
                        sm += bm[p] * bm[p];
                        sr += br[p] * br[p];
                    }
                // 0.01 m2: a model terrain as flat as that has no relief to scale
                out[a * gW + b] = (float) Math.min(1.0, Math.sqrt(sr / (sm + 0.01 * cl * cl)));
            }
        return out;
    }

    /** Difference of two Gaussian blurs (sigmas {@code s1 < s2}, kernels cut at {@code m}); zero within {@code m} of the edge. */
    private static float[] bandPass(float[] src, int H, int W, float s1, float s2, int m) {
        float[] b1 = blur(src, H, W, s1, m), b2 = blur(src, H, W, s2, m);
        for (int p = 0; p < b1.length; p++) b1[p] -= b2[p];
        return b1;
    }

    private static float[] blur(float[] src, int H, int W, float sigma, int m) {
        float[] k = new float[2 * m + 1];
        double sum = 0;
        for (int x = -m; x <= m; x++) sum += k[x + m] = (float) Math.exp(-0.5 * x * x / (sigma * sigma));
        for (int x = 0; x < k.length; x++) k[x] /= (float) sum;
        float[] t = new float[H * W], o = new float[H * W];
        for (int r = 0; r < H; r++)
            for (int c = m; c < W - m; c++) {
                float acc = 0;
                for (int x = -m; x <= m; x++) acc += k[x + m] * src[r * W + c + x];
                t[r * W + c] = acc;
            }
        for (int r = m; r < H - m; r++)
            for (int c = m; c < W - m; c++) {
                float acc = 0;
                for (int x = -m; x <= m; x++) acc += k[x + m] * t[(r + x) * W + c];
                o[r * W + c] = acc;
            }
        return o;
    }

    /** The detail stages' own terrain (m), decoded as {@link #computeElevRaw} decodes the real one. */
    private float[][] detailElev(DetailStage st, int i1, int j1, int i2, int j2) {
        int lc = LATENT_COMPRESSION;
        float sigma = 5.0f;
        int ks = ((int) (sigma * 2) / 2) * 2 + 1;
        int padHr = (ks / 2 + 1) * lc;
        int pi1 = Math.floorDiv(i1 - padHr, lc) * lc, pj1 = Math.floorDiv(j1 - padHr, lc) * lc;
        int pi2 = -Math.floorDiv(-(i2 + padHr), lc) * lc, pj2 = -Math.floorDiv(-(j2 + padHr), lc) * lc;
        int pH = pi2 - pi1, pW = pj2 - pj1;
        FloatTensor resSlice = st.residual().getSlice(new int[]{0, pi1, pj1}, new int[]{2, pi2, pj2});
        float[][] residualP = new float[pH][pW];
        for (int r = 0; r < pH; r++)
            for (int c = 0; c < pW; c++) {
                float w = resSlice.data[pH * pW + r * pW + c];
                residualP[r][c] = (w > 1e-6f ? resSlice.data[r * pW + c] / w : 0f) * RESIDUAL_STD + RESIDUAL_MEAN;
            }
        int lH = pH / lc, lW = pW / lc;
        FloatTensor latSlice = st.latents().getSlice(new int[]{0, pi1 / lc, pj1 / lc}, new int[]{6, pi2 / lc, pj2 / lc});
        float[][] lowfreqP = new float[lH][lW];
        for (int r = 0; r < lH; r++)
            for (int c = 0; c < lW; c++) {
                float w = latSlice.data[5 * lH * lW + r * lW + c];
                lowfreqP[r][c] = (w > 1e-6f ? latSlice.data[4 * lH * lW + r * lW + c] / w : 0f) * LOWFREQ_STD + LOWFREQ_MEAN;
            }
        float[][] elevP = LaplacianUtils.laplacianDecode(residualP, LaplacianUtils.laplacianDenoise(residualP, lowfreqP, sigma));
        int oi = i1 - pi1, oj = j1 - pj1, H = i2 - i1, W = j2 - j1;
        float[][] out = new float[H][W];
        for (int r = 0; r < H; r++)
            for (int c = 0; c < W; c++) {
                float es = elevP[oi + r][oj + c];
                out[r][c] = Math.signum(es) * es * es;
            }
        return out;
    }

    // =========================================================================
    // Public API
    // =========================================================================

    /** Returns the current world seed. */
    public long getSeed() {
        return seed;
    }

    /** Returns the current world's continent size. */
    public ContinentSize getContinentSize() {
        return conditioning.size();
    }

    /** Returns the total count of newly computed tensor windows since startup. */
    public long getTotalComputedWindowCount() {
        return tileStore.getTotalComputedWindowCount();
    }

    /** Returns how many cached windows were dropped since startup to stay under the cache limits. */
    public long getTotalEvictedWindowCount() {
        return tileStore.getTotalEvictedWindowCount();
    }

    /**
     * The large-scale climate the coarse model is conditioned on (the world's synthetic hint map), for coarse rows
     * {@code ci0..ci1} (z) and columns {@code cj0..cj1} (x): {@code [elevation m, temperature degC as conditioned,
     * BIO4 x100, precipitation mm, BIO15 %]}, each row-major. Pure, deterministic per seed and cheap (no model): safe
     * from any thread. The climate sun's effective latitude ({@code SunField}) is built from it.
     */
    public float[][] conditioningClimate(int ci0, int cj0, int ci1, int cj1) {
        Conditioning cond = conditioning;
        if (cond.planet() != null) return cond.planet().trueClimate(ci0, cj0, ci1, cj1);
        int h = ci1 - ci0, w = cj1 - cj0;
        float[][][] syn = cond.map().sample(cj0, ci0, cj1, ci1);   // (x, y) = (column, row), as coarseTile
        float[][] out = new float[5][h * w];
        for (int r = 0; r < h; r++)
            for (int c = 0; c < w; c++) {
                int k = r * w + c;
                float e = syn[0][r][c];
                out[0][k] = Math.signum(e) * e * e;
                float t = syn[1][r][c];
                out[1][k] = t <= 20f ? (t - 20f) * 1.25f + 20f : t;
                out[2][k] = syn[2][r][c];
                out[3][k] = syn[3][r][c];
                out[4][k] = syn[4][r][c];
            }
        return out;
    }

    /**
     * Returns a coarse tensor slice with shape [7, ci1-ci0, cj1-cj0].
     * Coordinates are in coarse index units (1 unit = 256 native pixels).
     * Channel 6 is the blend weight; channels 0–5 are weighted sums.
     */
    public FloatTensor getCoarseSlice(int ci0, int cj0, int ci1, int cj1) {
        return coarse.getSlice(new int[]{0, ci0, cj0}, new int[]{7, ci1, cj1});
    }

    /**
     * Get elevation and climate for a bounding box.
     *
     * @return float[2]: [0] = elev (H*W flat), [1] = climate (5*H*W flat, or null)
     */
    public float[][] get(int i1, int j1, int i2, int j2, boolean withClimate) {
        float[] elevFlat = computeElev(i1, j1, i2, j2);
        int H = i2 - i1, W = j2 - j1;
        float[] climate = withClimate ? computeClimate(i1, j1, i2, j2, elevFlat, H, W, false) : null;
        return new float[][]{elevFlat, climate};
    }

    /**
     * {@link #get} for what shapes the ground (hills, rock faces, gullies): the climate is the one the relief was made with
     * ({@link PlanetMap#reliefCorrection}). What lives on the ground reads {@link #get}.
     */
    float[][] getRelief(int i1, int j1, int i2, int j2) {
        float[] elev = computeElev(i1, j1, i2, j2);
        return new float[][]{elev, computeClimate(i1, j1, i2, j2, elev, i2 - i1, j2 - j1, true)};
    }

    /**
     * The climate of a bounding box without the local elevation term, from the coarse model alone (no
     * diffusion inference): {@code (5, H, W)} flat, channels sea-level temperature {@code tBase},
     * temperature SD, precipitation, precipitation CV and the lapse rate {@code beta}, such that the
     * temperature {@link #get} gives is {@code tBase + beta * max(0, elev)}.
     */
    public float[] getClimateBase(int i1, int j1, int i2, int j2) {
        int H = i2 - i1, W = j2 - j1;
        return computeClimate(i1, j1, i2, j2, new float[H * W], H, W, false);
    }

    /**
     * {@link #getClimateBase} for what carves the ground (glaciers, rivers, coasts): on a planet the climate its relief
     * was made with ({@link PlanetMap#reliefCorrection}); everywhere else the same.
     */
    float[] getReliefClimateBase(int i1, int j1, int i2, int j2) {
        int H = i2 - i1, W = j2 - j1;
        return computeClimate(i1, j1, i2, j2, new float[H * W], H, W, true);
    }

    /**
     * The climate {@code climate} of a window ({@link #get}) as the passes that shape the ground must read it: the same
     * array where the two do not differ.
     */
    float[] reliefClimate(int i1, int j1, int i2, int j2, float[] elev, float[] climate) {
        if (conditioning.planet() == null || climate == null) return climate;
        double cell = 32.0 * LATENT_COMPRESSION;
        // (the regression of the lapse rate reads eight cells round the window)
        if (!PlanetMap.yearShifts(com.github.xandergos.terraindiffusionmc.world.WorldPlanet.latitudeOfRow(i1 / cell - 9),
                com.github.xandergos.terraindiffusionmc.world.WorldPlanet.latitudeOfRow(i2 / cell + 9))) return climate;
        return computeClimate(i1, j1, i2, j2, elev, i2 - i1, j2 - j1, true);
    }

    // =========================================================================
    // Elevation
    // =========================================================================

    // --- glacial (feat-glacial) ---
    private float[] computeElev(int i1, int j1, int i2, int j2) {
        float[] flat = elevBeforeDeltas(i1, j1, i2, j2);
        // the land the larger rivers have built at their mouths
        return com.github.xandergos.terraindiffusionmc.world.WorldRivers.enabled() ? deltas.apply(i1, j1, i2, j2, flat) : flat;
    }

    private float[] elevBeforeDeltas(int i1, int j1, int i2, int j2) {
        float[] flat = groundBeforeCoast(i1, j1, i2, j2);
        // wave-driven sandy coastlines (CoastEvolution)
        if (CoastEvolution.on()) flat = CoastEvolution.apply(this, i1, j1, i2, j2, flat);
        // barrier islands, lagoons and inlets on gentle sandy coasts (BarrierIslands, after BRIE)
        if (BarrierIslands.on()) flat = BarrierIslands.apply(this, i1, j1, i2, j2, flat);
        // atolls on drowned volcanoes
        return Reefs.apply(this, i1, j1, i2, j2, flat);
    }

    /** The elevation with every landform pass but those of the coast, which start from it. */
    float[] groundBeforeCoast(int i1, int j1, int i2, int j2) {
        float[] flat = computeElevRaw(i1, j1, i2, j2);
        // planet worlds: the plates' structure below the model's reach (valley and ridge, young folds, volcanic fields)
        if (conditioning.planet() != null) flat = TectonicRelief.apply(this, i1, j1, i2, j2, flat);
        if (com.github.xandergos.terraindiffusionmc.world.WorldGlacial.on())
            flat = GlacialSculpt.apply(this, i1, j1, i2, j2, flat);
        return LandscapeEvolutionPass.on() ? LandscapeEvolutionPass.apply(this, i1, j1, i2, j2, flat) : flat;
    }

    long glacialSeed() {
        return seed;
    }

    int glacialContinents() {
        return conditioning.size().ordinal();
    }
    // --- end glacial ---

    /** The model's elevation before any landform pass (see {@link #computeElev}). */
    float[] computeElevRaw(int i1, int j1, int i2, int j2) {
        int lc = LATENT_COMPRESSION;
        float sigma = 5.0f;
        int ks = ((int) (sigma * 2) / 2) * 2 + 1;
        int padLr = ks / 2 + 1;
        int padHr = padLr * lc;

        // Align padding to lc-pixel grid
        int pi1 = Math.floorDiv(i1 - padHr, lc) * lc;
        int pj1 = Math.floorDiv(j1 - padHr, lc) * lc;
        int pi2 = -Math.floorDiv(-(i2 + padHr), lc) * lc;
        int pj2 = -Math.floorDiv(-(j2 + padHr), lc) * lc;
        int pH = pi2 - pi1, pW = pj2 - pj1;

        // Residual slice (2, pH, pW)
        float[] residualP = residual.getSlice(new int[]{0, pi1, pj1}, new int[]{2, pi2, pj2}).data;
        for (int p = 0, n = pH * pW; p < n; p++) {
            float w = residualP[n + p];
            float v = (w > 1e-6f) ? residualP[p] / w : 0f;
            residualP[p] = v * RESIDUAL_STD + RESIDUAL_MEAN;
        }

        // Low frequencies from the latent slice (6, lH, lW)
        int lH = pH / lc, lW = pW / lc;
        float[] lowfreqP = lowfreq(latents, pi1 / lc, pj1 / lc, lH, lW);

        // laplacian_denoise, then laplacian_decode of the finished window alone (the padding only feeds the blur)
        float[] newLowres = LaplacianUtils.laplacianDenoise(residualP, pH, pW, lowfreqP, lH, lW, sigma);
        int oi = i1 - pi1, oj = j1 - pj1, H = i2 - i1, W = j2 - j1;
        Resample.Bilinear up = new Resample.Bilinear(newLowres, 0, lW,
                Resample.Axis.resize(lH, pH, oi, H), Resample.Axis.resize(lW, pW, oj, W));
        float[] flat = new float[H * W], lowUp = new float[W];
        PlanetMap pm = conditioning.planet();
        // the square roots of the ground and the residual in them, which the polar ice needs
        float[] elevS = pm != null ? new float[H * W] : null, fine = pm != null ? new float[H * W] : null;
        for (int r = 0; r < H; r++) {
            up.row(r, lowUp, 0);
            int o = (oi + r) * pW + oj, q = r * W;
            for (int c = 0; c < W; c++) {
                float es = residualP[o + c] + lowUp[c];
                flat[q + c] = Math.signum(es) * es * es;
            }
            if (pm != null) {
                for (int c = 0; c < W; c++) elevS[q + c] = residualP[o + c] + lowUp[c];
                System.arraycopy(residualP, o, fine, q, W);
            }
        }
        if (pm != null) {
            polarCap(pm, flat, i1, H, W);
            polarIce(pm, flat, elevS, fine, i1, j1, H, W);
        }
        return flat;
    }

    /** Native pixels from the pole line that are flat polar cap, and the width of the fade into the terrain. */
    static final int CAP_PX = 3333, CAP_FADE_PX = 2000;
    /** Height (m) of the ice plateau at the land pole. */
    static final float CAP_ICE_M = 2700f;

    /**
     * The poles: a planet's pole is a line along the whole width of the world, and no model output can be the same
     * all along it, so within {@link #CAP_PX} (100 km) of it on both sides the ground is a flat cap: an ice plateau
     * at the land pole, a polar sea at the other, fading into the terrain over {@link #CAP_FADE_PX} (60 km). Crossing
     * the pole (to the far side of it) is then seamless.
     */
    private static void polarCap(PlanetMap pm, float[] flat, int i1, int H, int W) {
        int pole = com.github.xandergos.terraindiffusionmc.world.WorldPlanet.POLE_PX;
        for (int r = 0; r < H; r++) {
            int i = i1 + r;
            double d = Math.abs(pole - Math.abs((double) i));
            if (d >= CAP_PX + CAP_FADE_PX) continue;
            double t = Math.max(0, Math.min(1, (CAP_PX + CAP_FADE_PX - d) / CAP_FADE_PX));
            double w = t * t * (3 - 2 * t);
            boolean north = i < 0;
            // a pole with a polar continent has its ice sheet instead (polarIce)
            if (pm.polarAt(north) != null) continue;
            float target = -oceanPoleDepth();
            for (int c = 0; c < W; c++) flat[r * W + c] = (float) (w * target + (1 - w) * flat[r * W + c]);
        }
    }

    /**
     * The land pole's ice (planet worlds): the polar continent's ice surface replaces the model's ground inland (with a
     * gentle undulation from the model's fine relief), the ranges' bed shows through it with the model's relief,
     * the model's own coast is kept within 15 km of the margin, and the sea under the ice shelves is 300-650 m deep.
     * The model's relief fades out within 6 cells of the pole line, so the pole line is the ice surface at the pole
     * for every column (and the ground runs on unchanged over it).
     */
    private static void polarIce(PlanetMap pm, float[] flat, float[] elevS, float[] residualS, int i1, int j1, int H, int W) {
        int pole = com.github.xandergos.terraindiffusionmc.world.WorldPlanet.POLE_PX;
        int period = com.github.xandergos.terraindiffusionmc.world.WorldPlanet.PERIOD_PX;
        int cell = pole / PlanetMap.ZP;
        double minRow = Math.abs(PlanetMap.rowOf(50));
        for (int r = 0; r < H; r++) {
            int i = i1 + r;
            boolean mirrored = false;
            int ii = i;
            if (i > pole) { ii = 2 * pole - i; mirrored = true; }
            else if (i < -pole) { ii = -2 * pole - i; mirrored = true; }
            double row = ii / (double) cell;
            if (Math.abs(row) < minRow) continue;
            final PolarContinent pc = pm.polarOf(row);
            if (pc == null) continue;
            double rho = pc.rhoOfRow(row);
            double delta = PlanetMap.ZP - Math.abs(row);
            double wr = smoothstep(2, 6, delta);
            for (int c = 0; c < W; c++) {
                int j = j1 + c;
                long jj = mirrored ? (long) j + period / 2 : j;
                double col = Math.floorMod(jj, (long) period) / (double) cell + pm.shift;
                double th = pc.thetaOf(col);
                double x = rho * Math.cos(th), y = rho * Math.sin(th);
                if (!PolarContinent.inside(x, y)) continue;
                int k = r * W + c;
                double e = flat[k];
                double lo = elevS[k] - residualS[k];
                double fine = e - Math.signum(lo) * lo * lo;
                double out = e;
                double wi = smoothstep(15, 50, pc.iceDistance(x, y)) * (1 - pc.iceFree(x, y));
                if (wi > 0) {
                    double hs = pc.iceSurface(x, y), bed = pc.rangeBed(x, y);
                    double ice = hs + Math.max(-40, Math.min(40, 0.08 * fine)) * wr;
                    double rock = bed > hs ? bed + 0.9 * fine * wr * smoothstep(0, 150, bed - hs) : Double.NEGATIVE_INFINITY;
                    out = wi * Math.max(ice, rock) + (1 - wi) * e;
                }
                double dIce = pc.iceDistance(x, y);
                if (pc.shelf(x, y) >= 0.5) {
                    if (out < 0) out = Math.min(out, -pc.shelfDepth(x, y));
                } else if (dIce > 0.3 && wi < 1) {
                    // the ice reaches the template's coast: an ice front 25 m high rising inland, never sea
                    double front = Math.min(pc.iceSurface(x, y), 25 + 6 * dIce) * (1 - pc.iceFree(x, y));
                    if (front > 1) out = Math.max(out, front);
                }
                flat[k] = (float) out;
            }
        }
    }

    private static double smoothstep(double e0, double e1, double x) {
        double t = Math.max(0, Math.min(1, (x - e0) / (e1 - e0)));
        return t * t * (3 - 2 * t);
    }

    /** Depth (m) of the sea at the ocean pole: 1,000 m, and at most 100 blocks in worlds of scale 1 to 8, whose sea is not deep enough. */
    static float oceanPoleDepth() {
        return com.github.xandergos.terraindiffusionmc.world.ExactPlaces.on() ? 1000f : (float) Math.min(1000.0, 100 * com.github.xandergos.terraindiffusionmc.world.WorldPlanet.metresPerBlock());
    }

    // =========================================================================
    // Climate
    // =========================================================================

    private float[] computeClimate(int i1, int j1, int i2, int j2,
                                    float[] elevFlat, int H, int W, boolean relief) {
        int lc = LATENT_COMPRESSION;
        int S = 32 * lc;  // native pixels per coarse pixel in stride sense

        int ci1 = Math.floorDiv(i1, S);
        int cj1 = Math.floorDiv(j1, S);
        int ci2 = -Math.floorDiv(-i2, S);
        int cj2 = -Math.floorDiv(-j2, S);

        int win = 15, pad = (win - 1) / 2 + 1;

        FloatTensor coarseSlice = coarse.getSlice(
                new int[]{0, ci1 - pad, cj1 - pad}, new int[]{7, ci2 + pad, cj2 + pad});
        int cH = ci2 + pad - (ci1 - pad);
        int cW = cj2 + pad - (cj1 - pad);

        // Unnormalize all 6 coarse channels
        float[][] coarseMap = new float[6][cH * cW];
        for (int ch = 0; ch < 6; ch++)
            for (int px = 0; px < cH * cW; px++) {
                float w = coarseSlice.data[6 * cH * cW + px];
                coarseMap[ch][px] = (w > 1e-6f) ? coarseSlice.data[ch * cH * cW + px] / w : 0f;
            }

        // Planet worlds: the model saw a temperature compressed towards 20 degC; put the planet's back
        PlanetMap pm = conditioning.planet();
        if (pm != null) {
            for (int r = 0; r < cH; r++)
                for (int c = 0; c < cW; c++) {
                    float[] corr = relief ? pm.reliefCorrection(ci1 - pad + r, cj1 - pad + c) : pm.correction(ci1 - pad + r, cj1 - pad + c);
                    coarseMap[2][r * cW + c] += corr[0];
                    coarseMap[3][r * cW + c] += corr[1];
                }
        }

        // Coarse elevation (undo sqrt): max(0, v)^2  — ocean pixels clamp to 0, matching Python
        float[] coarseElev = new float[cH * cW];
        for (int px = 0; px < cH * cW; px++) {
            float v = Math.max(0f, coarseMap[0][px]);
            coarseElev[px] = v * v;
        }

        // Windowed lapse-rate regression
        float[][][] lbt = LaplacianUtils.localBaselineTemperature(
                to2D(coarseMap[2], cH, cW), to2D(coarseElev, cH, cW), win, 0.02f);

        // Central coarse (crop pad pixels from each side)
        int cenPad = win / 2;
        int cenH = cH - 2 * cenPad, cenW = cW - 2 * cenPad;
        float[][][] centralCoarse = new float[6][cenH][cenW];
        for (int ch = 0; ch < 6; ch++) {
            float[][] full = to2D(coarseMap[ch], cH, cW);
            centralCoarse[ch] = cropArray(full, cenPad, cenPad, cenH, cenW);
        }

        // Bilinear upsample to native resolution, plane by plane
        // fractional index into lbt/centralCoarse arrays (matches Python's u = (ii+0.5)/S - ci1 + 0.5)
        float[] gridY = new float[H], gridX = new float[W];
        for (int r = 0; r < H; r++) gridY[r] = (i1 + r + 0.5f) / S - ci1 + 0.5f;
        for (int c = 0; c < W; c++) gridX[c] = (j1 + c + 0.5f) / S - cj1 + 0.5f;
        float[] climate = new float[5 * H * W];
        float[][][] planes = {lbt[0], centralCoarse[3], centralCoarse[4], centralCoarse[5], lbt[1]};
        for (int k = 0; k < 5; k++) {
            float[][] g = planes[k];
            int gW = g[0].length;
            Resample.Bilinear up = new Resample.Bilinear(LaplacianUtils.flat(g), 0, gW, Resample.Axis.at(gridY, g.length), Resample.Axis.at(gridX, gW));
            for (int r = 0; r < H; r++) up.row(r, climate, (k * H + r) * W);
        }
        // the temperature at the ground: at sea level, plus the lapse rate times the height
        for (int p = 0, n = H * W; p < n; p++) climate[p] = climate[p] + climate[4 * n + p] * Math.max(0f, elevFlat[p]);
        return climate;
    }

    // =========================================================================
    // Static helpers
    // =========================================================================

    static float[] linearWeightWindow(int size) {
        float[] w = new float[size * size];
        float mid = (size - 1) / 2.0f, eps = 1e-3f;
        for (int r = 0; r < size; r++) {
            float wy = 1f - (1f - eps) * Math.min(1f, Math.abs(r - mid) / mid);
            for (int c = 0; c < size; c++) {
                float wx = 1f - (1f - eps) * Math.min(1f, Math.abs(c - mid) / mid);
                w[r * size + c] = wy * wx;
            }
        }
        return w;
    }

    static float[] flatten3D(float[][][] arr) {
        int C = arr.length, H = arr[0].length, W = arr[0][0].length;
        float[] out = new float[C * H * W];
        for (int c = 0; c < C; c++)
            for (int r = 0; r < H; r++)
                System.arraycopy(arr[c][r], 0, out, c * H * W + r * W, W);
        return out;
    }

    static int appendScaled(float[] out, int off, float[] arr, float scale) {
        for (float v : arr) out[off++] = v * scale;
        return off;
    }

    static float[] nearestUpsample(float[] src, int C, int sH, int sW, int dH, int dW) {
        float[] dst = new float[C * dH * dW];
        for (int c = 0; c < C; c++)
            for (int r = 0; r < dH; r++) {
                int sr = r * sH / dH;
                for (int col = 0; col < dW; col++)
                    dst[c * dH * dW + r * dW + col] = src[c * sH * sW + sr * sW + col * sW / dW];
            }
        return dst;
    }

    static float[][] to2D(float[] flat, int H, int W) {
        float[][] a = new float[H][W];
        for (int r = 0; r < H; r++) System.arraycopy(flat, r * W, a[r], 0, W);
        return a;
    }

    static float[][] cropArray(float[][] src, int r0, int c0, int H, int W) {
        float[][] out = new float[H][W];
        for (int r = 0; r < H; r++) System.arraycopy(src[r + r0], c0, out[r], 0, W);
        return out;
    }

    @Override
    public void close() {
        if (ownModels) {
            coarseModel.close();
            baseModel.close();
            decoderModel.close();
        }
    }
}
