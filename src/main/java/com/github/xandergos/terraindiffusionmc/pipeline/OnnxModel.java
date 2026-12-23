package com.github.xandergos.terraindiffusionmc.pipeline;

import ai.onnxruntime.*;
import ai.onnxruntime.providers.CoreMLFlags;
import ai.onnxruntime.providers.OrtCUDAProviderOptions;
import com.github.xandergos.terraindiffusionmc.config.TerrainDiffusionConfig;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.FloatBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Thin wrapper around ONNX Runtime with aggressive VRAM optimization.
 *
 * <p>With {@code inference.offload_models}, only one model is resident in GPU VRAM at a time (GPU-slot swapping): the
 * model weights are then kept in CPU RAM between inference calls and uploaded to the GPU on demand, which keeps peak VRAM
 * to a single model's footprint instead of all three simultaneously. Otherwise every model has a session of its own from
 * the start, made by ONNX Runtime from the file itself, and the Java heap never holds a model: reading them into arrays
 * took 3 GB of heap while starting up and 1.1 GB of it for good.
 */
public final class OnnxModel implements AutoCloseable {

    private static final Logger LOG = LoggerFactory.getLogger(OnnxModel.class);
    private static final String OPTIMIZED_MODELS_DIR_NAME = "onnx-cache";

    private static volatile String resolvedInferenceProvider = null;
    private static final AtomicBoolean providerLoggedOnce = new AtomicBoolean(false);
    private static final AtomicBoolean coremlWarnLoggedOnce = new AtomicBoolean(false);
    private static final AtomicBoolean cudaWarnLoggedOnce = new AtomicBoolean(false);
    private static final AtomicBoolean dmlWarnLoggedOnce = new AtomicBoolean(false);
    private static final AtomicBoolean noGpuWarnLoggedOnce = new AtomicBoolean(false);

    // GPU slot: when offload_models=true, only one session is alive at a time.
    private static final Object GPU_SLOT_LOCK = new Object();
    private static OnnxModel gpuSlotHolder = null;
    private static OrtSession activeGpuSession = null;

    /** Model runs since start-up, their wall time (ns) and how often the one GPU slot changed hands. */
    private static final java.util.concurrent.atomic.AtomicLong RUNS = new java.util.concurrent.atomic.AtomicLong();
    private static final java.util.concurrent.atomic.AtomicLong RUN_NANOS = new java.util.concurrent.atomic.AtomicLong();
    private static final java.util.concurrent.atomic.AtomicLong SLOT_SWAPS = new java.util.concurrent.atomic.AtomicLong();
    private final java.util.concurrent.atomic.AtomicLong runs = new java.util.concurrent.atomic.AtomicLong();
    /** For {@link #timed}, by model: its windows and their time (ns); its runs that had to load the model first, and their time. */
    private static final java.util.Map<String, long[]> SPEED = new java.util.TreeMap<>();
    private static volatile boolean speedTold;

    /**
     * One line in the log a session, as soon as a few windows have been made: how long a window of each model takes on this
     * machine. A run that loaded its model first (or is the model's first) counts apart, it takes many times longer.
     */
    private static void timed(String model, long windows, long nanos, boolean loaded) {
        if (speedTold) return;
        synchronized (SPEED) {
            long[] s = SPEED.computeIfAbsent(model, m -> new long[4]);
            s[loaded ? 2 : 0] += loaded ? 1 : windows;
            s[loaded ? 3 : 1] += nanos;
            for (String m : new String[]{"base", "decoder"}) if (SPEED.getOrDefault(m, new long[4])[0] < 6) return;
            if (speedTold) return;
            speedTold = true;
            StringBuilder line = new StringBuilder();
            SPEED.forEach((m, v) -> {
                line.append(line.isEmpty() ? "" : "; ").append(m);
                if (v[0] > 0) line.append(String.format(java.util.Locale.ROOT, " %.0f ms", v[1] / 1e6 / v[0]));
                if (v[2] > 0) line.append(String.format(java.util.Locale.ROOT, " (%.0f ms when loaded first, %d times)", v[3] / 1e6 / v[2], v[2]));
            });
            LOG.info("Model window times ({}): {} [coarse: per step, 20 a window]", getResolvedInferenceProvider(), line);
        }
    }

    /** Model runs (of all models) since start-up: one per batch handed to a model. */
    public static long totalRuns() {
        return RUNS.get();
    }

    /** Wall time (ns) spent in model runs since start-up, session changes included. */
    public static long totalRunNanos() {
        return RUN_NANOS.get();
    }

    /** How often a model had to be loaded onto the GPU in place of another ({@code inference.offload_models}). */
    public static long totalSlotSwaps() {
        return SLOT_SWAPS.get();
    }

    /** Runs of this model since start-up. */
    public long runs() {
        return runs.get();
    }

    /**
     * Answers model runs in place of the models: the golden check ({@code GoldenCheck}, in the test sources) plays recorded
     * runs back through it, so the code around the models can be compared bit by bit and timed without them. Null in the game.
     */
    interface Stand {
        float[] run(String model, Object[][] inputs);
    }

    static volatile Stand stand;

    private final OrtEnvironment env;
    /** The model the sessions are made from: the optimized one, or the source where optimizing failed. */
    private Path modelPath;
    /** Its bytes, kept only where sessions are made over and over (GPU-slot swapping); else null. */
    private byte[] modelBytes;
    private final String name;
    private OrtSession cpuSession;    // non-null in CPU-only mode
    private OrtSession gpuSession;    // non-null when offload_models=false

    public OnnxModel(Path modelFilePath, String name) {
        this.name = name;
        if (stand != null) {
            this.env = null;
            return;
        }
        try {
            long start = System.currentTimeMillis();
            this.env = OrtEnvironment.getEnvironment(OrtLoggingLevel.ORT_LOGGING_LEVEL_ERROR);
            Path optimizedModelPath = resolveOptimizedModelPath(modelFilePath);
            boolean cached = Files.exists(optimizedModelPath);
            try {
                initializeModelSession(cached ? optimizedModelPath : optimizeModelAtRuntime(modelFilePath, optimizedModelPath), start);
            } catch (Exception initialLoadException) {
                if (!cached) {
                    throw initialLoadException;
                }
                closeLoadedSessions();
                LOG.warn("Cached optimized ONNX model '{}' failed to load. Rebuilding cache: {}",
                        name, initialLoadException.getMessage());
                deleteOptimizedCacheFile(optimizedModelPath);
                initializeModelSession(optimizeModelAtRuntime(modelFilePath, optimizedModelPath), start);
            }
        } catch (Exception e) {
            throw new RuntimeException("Failed to load ONNX model: " + modelFilePath, e);
        }
    }

    /**
     * Optimizes a model and caches the optimized file in the config directory.
     * Falls back to the source model if optimization or cache I/O fails.
     *
     * @return the file to load the model from
     */
    private Path optimizeModelAtRuntime(Path sourceModelPath, Path optimizedModelPath) {
        try {
            Files.createDirectories(optimizedModelPath.getParent());
            Path temporaryOptimizedModelPath = optimizedModelPath.resolveSibling(optimizedModelPath.getFileName() + ".tmp");
            Files.deleteIfExists(temporaryOptimizedModelPath);
            OrtSession.SessionOptions optimizationOptions = sessionOptions();
            optimizationOptions.setOptimizationLevel(OrtSession.SessionOptions.OptLevel.EXTENDED_OPT);
            optimizationOptions.setOptimizedModelFilePath(temporaryOptimizedModelPath.toAbsolutePath().toString());
            try (OrtSession ignored = createSession(sourceModelPath, optimizationOptions)) {
                // Session creation materializes the optimized model on disk.
            }
            Files.move(
                    temporaryOptimizedModelPath,
                    optimizedModelPath,
                    StandardCopyOption.REPLACE_EXISTING,
                    StandardCopyOption.ATOMIC_MOVE
            );
            LOG.info("Optimized ONNX model '{}' at runtime ({} KB -> {} KB)",
                    name, Files.size(sourceModelPath) / 1024, Files.size(optimizedModelPath) / 1024);
            return optimizedModelPath;
        } catch (Exception optimizationException) {
            LOG.warn("Runtime ONNX optimization failed for '{}', using the source model: {}",
                    name, optimizationException.getMessage());
            return sourceModelPath;
        }
    }

    /** Returns the resolved inference provider name, or {@code "unknown"} if not yet determined. */
    public static String getResolvedInferenceProvider() {
        String provider = resolvedInferenceProvider;
        return provider != null ? provider : "unknown";
    }

    private static void setResolvedProviderOnce(String provider) {
        if (resolvedInferenceProvider == null) {
            resolvedInferenceProvider = provider;
        }
        if (providerLoggedOnce.compareAndSet(false, true)) {
            LOG.info("Terrain diffusion inference: {}", provider);
        }
    }

    /**
     * Loads model sessions for the active inference device configuration.
     */
    private void initializeModelSession(Path path, long startMillis) throws OrtException, IOException {
        this.modelPath = path;
        long kilobytes = Files.size(path) / 1024;
        if ("cpu".equals(TerrainDiffusionConfig.inferenceDevice())) {
            OrtSession.SessionOptions sessionOptions = sessionOptions();
            sessionOptions.setOptimizationLevel(OrtSession.SessionOptions.OptLevel.ALL_OPT);
            this.cpuSession = createSession(path, sessionOptions);
            this.gpuSession = null;
            setResolvedProviderOnce("CPU");
            LOG.info("ONNX model '{}' loaded on CPU ({} KB) in {} ms",
                    name, kilobytes, System.currentTimeMillis() - startMillis);
            return;
        }
        if (!TerrainDiffusionConfig.offloadModels()) {
            OrtSession.SessionOptions sessionOptions = sessionOptions();
            sessionOptions.setOptimizationLevel(OrtSession.SessionOptions.OptLevel.ALL_OPT);
            addGpuProvider(sessionOptions);
            if ("CoreML".equals(resolvedInferenceProvider)) {
                throw new OrtException(
                        "inference.offload_models=false is not supported with CoreML. " +
                        "Set inference.offload_models=true in terrain-diffusion-mc.properties.");
            }
            this.gpuSession = createSession(path, sessionOptions);
            this.cpuSession = null;
            LOG.info("ONNX model '{}' loaded on GPU ({} KB) in {} ms",
                    name, kilobytes, System.currentTimeMillis() - startMillis);
            return;
        }
        this.cpuSession = null;
        this.gpuSession = null;
        this.modelBytes = Files.readAllBytes(path);
        LOG.info("ONNX model '{}' bytes cached in CPU RAM ({} KB) in {} ms",
                name, kilobytes, System.currentTimeMillis() - startMillis);
    }

    /**
     * Options of a session that writes no messages of its own; what goes wrong in a run still arrives as an exception with the
     * same text. ONNX Runtime closes itself in a shutdown hook of its own while a model may still run. A run that then needs
     * more memory fails for want of the runtime's log, and reporting that to the log that is gone took the program down.
     */
    private static OrtSession.SessionOptions sessionOptions() throws OrtException {
        OrtSession.SessionOptions options = new OrtSession.SessionOptions();
        options.setSessionLogLevel(OrtLoggingLevel.ORT_LOGGING_LEVEL_FATAL);
        return options;
    }

    /**
     * A session made from a model file, which ONNX Runtime opens and closes itself. Where it does not find a file that is
     * there (on Windows a path of more than 260 characters, which Java can open), the file is read here instead.
     */
    private OrtSession createSession(Path path, OrtSession.SessionOptions options) throws OrtException, IOException {
        try {
            return env.createSession(path.toAbsolutePath().toString(), options);
        } catch (OrtException e) {
            if (e.getCode() != OrtException.OrtErrorCode.ORT_NO_SUCHFILE || !Files.exists(path)) throw e;
            LOG.warn("ONNX Runtime cannot open {}; reading it into memory instead", path);
            return env.createSession(Files.readAllBytes(path), options);
        }
    }

    private void closeLoadedSessions() {
        if (cpuSession != null) {
            try { cpuSession.close(); } catch (OrtException ignored) {}
            cpuSession = null;
        }
        if (gpuSession != null) {
            try { gpuSession.close(); } catch (OrtException ignored) {}
            gpuSession = null;
        }
    }

    private void deleteOptimizedCacheFile(Path optimizedModelPath) {
        try {
            Files.deleteIfExists(optimizedModelPath);
        } catch (Exception deleteException) {
            LOG.warn("Failed to delete optimized cache '{}' for '{}': {}",
                    optimizedModelPath, name, deleteException.getMessage());
        }
    }

    /**
     * Resolves a deterministic cache file path for an optimized model.
     */
    private Path resolveOptimizedModelPath(Path sourceModelPath) throws IOException {
        String sourceModelHashPrefix = ModelAssetManager.sha256Of(sourceModelPath).substring(0, 16);
        String runtimeVersionTag = resolveOnnxRuntimeVersionTag();
        String optimizedFileName = name + "-" + runtimeVersionTag + "-" + sourceModelHashPrefix + ".onnx";
        return ModelAssetManager.resolveAssetPath(OPTIMIZED_MODELS_DIR_NAME)
                .resolve(optimizedFileName);
    }

    /**
     * Returns the ONNX Runtime version used as part of the optimization cache key.
     */
    private static String resolveOnnxRuntimeVersionTag() {
        Package onnxRuntimePackage = OrtEnvironment.class.getPackage();
        String implementationVersion = onnxRuntimePackage == null ? null : onnxRuntimePackage.getImplementationVersion();
        return implementationVersion == null ? "unknown" : implementationVersion;
    }

    /**
     * Run the model with a flat float array for each named input.
     * Each entry in {@code inputs} is (name, float[] data, long[] shape).
     *
     * @return the output tensor as a flat float array
     */
    public float[] run(Object[][] inputs) {
        long t0 = System.nanoTime(), swaps = SLOT_SWAPS.get();
        try {
            return runCounted(inputs);
        } finally {
            long nanos = System.nanoTime() - t0;
            RUNS.incrementAndGet();
            boolean first = runs.getAndIncrement() == 0;
            RUN_NANOS.addAndGet(nanos);
            timed(name, ((long[]) inputs[0][2])[0], nanos, first || SLOT_SWAPS.get() != swaps);
        }
    }

    private float[] runCounted(Object[][] inputs) {
        Stand s = stand;
        if (s != null) return s.run(name, inputs);
        if (cpuSession != null) {
            return runWithSession(cpuSession, inputs);
        }
        if (gpuSession != null) {
            try {
                return runWithSession(gpuSession, inputs);
            } catch (RuntimeException e) {
                LOG.warn("GPU session for '{}' failed ({}); falling back to CPU.", name, e.getMessage());
                try { gpuSession.close(); } catch (OrtException ignored) {}
                gpuSession = null;
                cpuSession = createFallbackCpuSession();
                return runWithSession(cpuSession, inputs);
            }
        }
        synchronized (GPU_SLOT_LOCK) {
            try {
                claimGpuSlot();
                return runWithSession(activeGpuSession, inputs);
            } catch (RuntimeException e) {
                LOG.warn("GPU slot claim for '{}' failed ({}); falling back to CPU.", name, e.getMessage());
                cpuSession = createFallbackCpuSession();
                return runWithSession(cpuSession, inputs);
            }
        }
    }

    private OrtSession createFallbackCpuSession() {
        try {
            OrtSession.SessionOptions opts = sessionOptions();
            opts.setOptimizationLevel(OrtSession.SessionOptions.OptLevel.ALL_OPT);
            return modelBytes != null ? env.createSession(modelBytes, opts) : createSession(modelPath, opts);
        } catch (OrtException | IOException e) {
            throw new RuntimeException("Failed to create fallback CPU session for: " + name, e);
        }
    }

    /** Convenience: run with x, noise_labels, and optional cond tensors. */
    public float[] runModel(float[] x, long[] xShape,
                            float[] noiseLabels,
                            float[][] condInputs, long[][] condShapes) {
        int nCond = condInputs == null ? 0 : condInputs.length;
        Object[][] inputs = new Object[2 + nCond][3];
        inputs[0] = new Object[]{"x", x, xShape};
        inputs[1] = new Object[]{"noise_labels", noiseLabels, new long[]{noiseLabels.length}};
        for (int i = 0; i < nCond; i++)
            inputs[2 + i] = new Object[]{"cond_" + i, condInputs[i], condShapes[i]};
        return run(inputs);
    }

    /**
     * Evicts the current GPU session if this model doesn't hold the slot,
     * then creates a fresh GPU session from CPU-cached weights.
     * Must be called under GPU_SLOT_LOCK.
     */
    private void claimGpuSlot() {
        if (gpuSlotHolder == this) return;
        SLOT_SWAPS.incrementAndGet();

        if (activeGpuSession != null) {
            LOG.debug("Evicting '{}' from GPU, loading '{}'",
                    gpuSlotHolder != null ? gpuSlotHolder.name : "?", name);
            try { activeGpuSession.close(); } catch (OrtException ignored) {}
            activeGpuSession = null;
            gpuSlotHolder = null;
        }

        try {
            OrtSession.SessionOptions opts = sessionOptions();
            opts.setOptimizationLevel(OrtSession.SessionOptions.OptLevel.ALL_OPT);
            addGpuProvider(opts);
            activeGpuSession = env.createSession(modelBytes, opts);
            gpuSlotHolder = this;
            LOG.debug("GPU session ready for '{}'", name);
        } catch (OrtException e) {
            throw new RuntimeException("Failed to create GPU session for: " + name, e);
        }
    }

    private static void addGpuProvider(OrtSession.SessionOptions opts) throws OrtException {
        boolean gpuRequired = "gpu".equals(TerrainDiffusionConfig.inferenceDevice());
        boolean added = false;

        try {
            OrtCUDAProviderOptions cudaOpts = new OrtCUDAProviderOptions(0);
            // Only grow the BFC arena by exactly what is needed, never pre-allocate.
            cudaOpts.add("arena_extend_strategy", "kSameAsRequested");
            // Heuristic: fast startup, no exhaustive benchmarking, workspace-efficient.
            cudaOpts.add("cudnn_conv_algo_search", "HEURISTIC");
            cudaOpts.add("do_copy_in_default_stream", "1");
            opts.addCUDA(cudaOpts);
            cudaOpts.close();
            added = true;
            setResolvedProviderOnce("CUDA");
        } catch (Throwable t) {
            if (cudaWarnLoggedOnce.compareAndSet(false, true)) {
                LOG.warn("CUDA not available: {} - {}. This is expected if you are not using a CUDA build.",
                        t.getClass().getSimpleName(), t.getMessage());
            }
        }

        if (!added) {
            try {
                opts.addDirectML(0);
                added = true;
                setResolvedProviderOnce("DirectML");
            } catch (Throwable t) {
                if (dmlWarnLoggedOnce.compareAndSet(false, true)) {
                    LOG.warn("DirectML not available: {} - {}. This is expected if you are not using a DirectML build.",
                            t.getClass().getSimpleName(), t.getMessage());
                }
            }
        }

        if (!added) {
            try {
                // ENABLE_ON_SUBGRAPH: allow CoreML to handle partial graphs with CPU fallback
                // for unsupported ops, maximising GPU utilisation without requiring full-graph support.
                opts.addCoreML(EnumSet.of(CoreMLFlags.ENABLE_ON_SUBGRAPH));
                added = true;
                setResolvedProviderOnce("CoreML");
            } catch (Throwable t) {
                if (coremlWarnLoggedOnce.compareAndSet(false, true)) {
                    LOG.warn("CoreML not available: {} - {}. This is expected on non-macOS platforms.",
                            t.getClass().getSimpleName(), t.getMessage());
                }
            }
        }
        if (gpuRequired && !added) {
            throw new OrtException(
                    "inference.device=gpu but no GPU provider (CUDA, DirectML, CoreML) is available. " +
                    "Use the appropriate build for your platform or set inference.device=cpu.");
        }
        if (!added) {
            setResolvedProviderOnce("CPU");
            if (noGpuWarnLoggedOnce.compareAndSet(false, true)) {
                LOG.warn("No GPU provider loaded. Check drivers and that the mod jar is the GPU build.");
            }
        }
    }

    private static float[] runWithSession(OrtSession session, Object[][] inputs) {
        Map<String, OnnxTensor> feed = new LinkedHashMap<>();
        OrtEnvironment env = OrtEnvironment.getEnvironment();
        try {
            for (Object[] inp : inputs) {
                feed.put((String) inp[0],
                        OnnxTensor.createTensor(env, FloatBuffer.wrap((float[]) inp[1]), (long[]) inp[2]));
            }
            try (OrtSession.Result result = session.run(feed)) {
                OnnxTensor output = (OnnxTensor) result.get(0);
                FloatBuffer buf = output.getFloatBuffer();   // a copy of the output, on the heap
                if (buf.hasArray() && buf.arrayOffset() == 0 && buf.remaining() == buf.array().length) return buf.array();
                float[] out = new float[buf.remaining()];
                buf.get(out);
                return out;
            }
        } catch (OrtException e) {
            throw new RuntimeException("ONNX inference failed", e);
        } finally {
            for (OnnxTensor t : feed.values()) t.close();
        }
    }

    @Override
    public void close() {
        synchronized (GPU_SLOT_LOCK) {
            if (gpuSlotHolder == this && activeGpuSession != null) {
                try { activeGpuSession.close(); } catch (OrtException ignored) {}
                activeGpuSession = null;
                gpuSlotHolder = null;
            }
        }
        if (cpuSession != null) {
            try { cpuSession.close(); } catch (OrtException ignored) {}
            cpuSession = null;
        }
        if (gpuSession != null) {
            try { gpuSession.close(); } catch (OrtException ignored) {}
            gpuSession = null;
        }
    }
}
