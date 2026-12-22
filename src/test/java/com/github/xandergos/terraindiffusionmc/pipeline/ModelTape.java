package com.github.xandergos.terraindiffusionmc.pipeline;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Records the runs of the three diffusion models in one file and plays them back, keyed by a 128-bit sum of the model's name
 * and every bit of its inputs. A played-back pipeline runs without loading the models, gives the very numbers of the
 * recorded run, and fails at once when the code asks for a run that was never recorded, which is itself a check: the inputs
 * and the grouping of the model runs are unchanged as long as every run is found.
 */
public final class ModelTape implements OnnxModel.Stand {
    private record Entry(long at, int floats) {
    }

    private record Key(long a, long b) {
    }

    private final Map<Key, Entry> index = new HashMap<>();
    private final FileChannel file;
    /** The real models while recording, else null. */
    private final Map<String, OnnxModel> models;
    /** Runs played back and runs made for real. */
    public final AtomicLong hits = new AtomicLong(), misses = new AtomicLong();
    /** Sum of the keys asked for, whatever their order: equal for two programs that asked for the same model runs. */
    public final AtomicLong asked = new AtomicLong();

    private ModelTape(Path path, Map<String, OnnxModel> models) throws IOException {
        this.models = models;
        file = FileChannel.open(path, StandardOpenOption.CREATE, StandardOpenOption.READ, StandardOpenOption.WRITE);
        ByteBuffer head = ByteBuffer.allocate(20);
        long at = 0, end = file.size();
        while (at + 20 <= end) {
            head.clear();
            readFully(head, at);
            head.flip();
            Key k = new Key(head.getLong(), head.getLong());
            int n = head.getInt();
            if (at + 20 + 4L * n > end) break;   // cut short while recording
            index.put(k, new Entry(at + 20, n));
            at += 20 + 4L * n;
        }
        file.truncate(at);
    }

    /** Plays the tape back; runs that are not on it are made with the real models and added when {@code record}. */
    public static ModelTape open(Path path, boolean record) throws IOException {
        Map<String, OnnxModel> models = null;
        if (record) {
            ModelAssetManager.ensureAssetsReady();
            models = new HashMap<>();
            for (String n : new String[]{"coarse", "base", "decoder"})
                models.put(n, new OnnxModel(ModelAssetManager.resolveAssetPath(n + "_model.onnx"), n));
        }
        ModelTape t = new ModelTape(path, models);
        t.use();
        return t;
    }

    private void use() {
        OnnxModel.stand = (name, inputs) -> StandInModels.metered(this, name, inputs);
    }

    private void readFully(ByteBuffer b, long at) throws IOException {
        for (long p = at; b.hasRemaining(); ) {
            int n = file.read(b, p);
            if (n < 0) throw new IOException("the tape ends early");
            p += n;
        }
    }

    private static Key key(String model, Object[][] inputs) {
        long a = model.hashCode() * 0x9E3779B97F4A7C15L, b = model.length() * 0xC2B2AE3D27D4EB4FL;
        for (Object[] in : inputs) {
            for (long s : (long[]) in[2]) a = (a ^ s) * 0xBF58476D1CE4E5B9L;
            for (float v : (float[]) in[1]) {
                int x = Float.floatToRawIntBits(v);
                a = (a ^ x) * 0x9E3779B97F4A7C15L;
                a ^= a >>> 31;
                b = (b + x) * 0xD6E8FEB86659FD93L;
                b ^= b >>> 27;
            }
        }
        return new Key(a, b);
    }

    @Override
    public synchronized float[] run(String model, Object[][] inputs) {
        Key k = key(model, inputs);
        asked.addAndGet(k.a ^ k.b);
        try {
            Entry e = index.get(k);
            if (e != null) {
                hits.incrementAndGet();
                ByteBuffer b = ByteBuffer.allocate(4 * e.floats);
                readFully(b, e.at);
                float[] out = new float[e.floats];
                b.flip().asFloatBuffer().get(out);
                return out;
            }
            if (models == null) throw new IllegalStateException("a run of the " + model + " model that is not on the tape: "
                    + "the inputs or the grouping of the model runs changed");
            misses.incrementAndGet();
            float[] out = real(model, inputs);
            ByteBuffer b = ByteBuffer.allocate(20 + 4 * out.length);
            b.putLong(k.a).putLong(k.b).putInt(out.length);
            b.slice().asFloatBuffer().put(out);
            b.clear();
            long at = file.size();
            for (long p = at; b.hasRemaining(); ) p += file.write(b, p);
            index.put(k, new Entry(at + 20, out.length));
            return out;
        } catch (IOException e) {
            throw new RuntimeException(e);
        }
    }

    /** Runs a model for real, past the tape. Recording only, one thread at a time. */
    public float[] real(String model, Object[][] inputs) {
        OnnxModel.stand = null;
        try {
            return models.get(model).run(inputs);
        } finally {
            use();
        }
    }
}
