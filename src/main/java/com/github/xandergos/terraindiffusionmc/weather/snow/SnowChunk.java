package com.github.xandergos.terraindiffusionmc.weather.snow;

import com.github.xandergos.terraindiffusionmc.TerrainDiffusionMc;
import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap;
import net.fabricmc.fabric.api.attachment.v1.AttachmentRegistry;
import net.fabricmc.fabric.api.attachment.v1.AttachmentType;
import net.minecraft.resources.Identifier;
import net.minecraft.world.level.block.state.BlockState;

import java.util.ArrayList;
import java.util.List;
import java.util.stream.IntStream;

/**
 * What a chunk remembers of its snow, saved with it: the {@link SnowField} its blocks were last laid by (one for each
 * quarter of its columns), how its ground lies ({@link SnowLie}), where people walk, and the small plants under the snow,
 * which come back when it melts. World generation makes it, afterwards only the server thread touches it.
 */
public final class SnowChunk {
    /** The columns are laid in this many interleaved parts, so a chunk changes a little at a time and evenly. */
    static final int PARTS = 4;

    /** The field each part was laid by; null: not known (a chunk from before, or one just made). */
    final SnowField[] laid = new SnowField[PARTS];
    /** Null until worked out. */
    SnowLie lie;
    /** Columns people walk (streets, squares, yards, roads), a bit each ({@code dx | dz << 4}); null: none that the world knows of. */
    int[] trod;
    /**
     * The layers each column was left with ({@code dx | dz << 4}), so that snow somebody dug away or piled up can be told
     * from snow that lies as it fell: (layers + 1) << 3, plus the last three bits of the ground's height, which only say
     * whether it is still the same ground. 0: not known. Null: none is.
     */
    byte[] left;
    /** Plants under the snow by {@link #cell}. */
    final Int2ObjectOpenHashMap<BlockState> under = new Int2ObjectOpenHashMap<>();

    SnowChunk() {
    }

    boolean trod(int dx, int dz) {
        return trod != null && (trod[dz >> 1] >>> (dx | (dz & 1) << 4) & 1) != 0;
    }

    /** The layers a column with its first free block at {@code y} was left with; -1: not known, or the ground is another now. */
    int left(int dx, int dz, int y) {
        int v = left == null ? 0 : left[dx | dz << 4] & 0xff;
        return v == 0 || (v & 7) != (y & 7) ? -1 : (v >> 3) - 1;
    }

    void leave(int dx, int dz, int y, int layers) {
        if (left == null) left = new byte[256];
        left[dx | dz << 4] = (byte) (layers + 1 << 3 | y & 7);
    }

    static int part(int dx, int dz) {
        return dx & 1 | (dz & 1) << 1;
    }

    static int cell(int dx, int y, int dz) {
        return dx | dz << 4 | y << 8;
    }

    /** The one empty list, so that it is not written. */
    private static final int[] NONE = {};
    private static final Codec<int[]> INTS = Codec.INT_STREAM.xmap(IntStream::toArray, IntStream::of);

    static final Codec<SnowChunk> CODEC = RecordCodecBuilder.create(i -> i.group(
            INTS.listOf().optionalFieldOf("laid", List.of()).forGetter(SnowChunk::fields),
            INTS.optionalFieldOf("lie", NONE).forGetter(c -> c.lie == null ? NONE
                    : IntStream.range(0, c.lie.g.length).map(k -> c.lie.g[k]).toArray()),
            BlockState.CODEC.listOf().optionalFieldOf("plants", List.of()).forGetter(c -> c.kinds()),
            INTS.optionalFieldOf("under", NONE).forGetter(SnowChunk::cells),
            INTS.optionalFieldOf("trod", NONE).forGetter(c -> c.trod == null ? NONE : c.trod),
            INTS.optionalFieldOf("left", NONE).forGetter(SnowChunk::packed)
    ).apply(i, SnowChunk::read));

    /** How it hangs on a chunk; apart, so that the rest can be used without the game running. */
    static final class Attached {
        static final AttachmentType<SnowChunk> TYPE = AttachmentRegistry.create(
                Identifier.fromNamespaceAndPath(TerrainDiffusionMc.MOD_ID, "snow"), b -> b.persistent(CODEC));

        private Attached() {
        }
    }

    private List<int[]> fields() {
        List<int[]> l = new ArrayList<>();
        boolean one = true;
        for (SnowField f : laid) {
            if (f == null) return List.of();   // half known is not known
            one &= f.equals(laid[0]);
        }
        for (int k = 0; k < (one ? 1 : PARTS); k++) l.add(laid[k].pack());
        return l;
    }

    /** {@link #left}, four columns a number; nothing where no snow lies (what was not saved is worked out as before). */
    private int[] packed() {
        boolean any = false;
        for (int k = 0; left != null && k < 256 && !any; k++) any = (left[k] & 0xff) >> 3 > 1;
        if (!any) return NONE;
        int[] v = new int[64];
        for (int k = 0; k < 256; k++) v[k >> 2] |= (left[k] & 0xff) << 8 * (k & 3);
        return v;
    }

    private List<BlockState> kinds() {
        return under.values().stream().distinct().toList();
    }

    private int[] cells() {
        List<BlockState> kinds = kinds();
        IntStream.Builder b = IntStream.builder();
        under.int2ObjectEntrySet().fastForEach(e -> {
            b.add(e.getIntKey());
            b.add(kinds.indexOf(e.getValue()));
        });
        return b.build().toArray();
    }

    private static SnowChunk read(List<int[]> laid, int[] g, List<BlockState> kinds, int[] at, int[] trod, int[] left) {
        SnowChunk c = new SnowChunk();
        if (laid.size() == 1 || laid.size() == PARTS) {
            for (int k = 0; k < laid.size(); k++) c.laid[k] = SnowField.unpack(laid.get(k));
            if (laid.size() == 1) java.util.Arrays.fill(c.laid, c.laid[0]);
        }
        if (g.length == SnowLie.BYTES) {
            byte[] b = new byte[g.length];
            for (int k = 0; k < b.length; k++) b[k] = (byte) g[k];
            c.lie = new SnowLie(b);
        }
        if (trod.length == 8) c.trod = trod;
        if (left.length == 64) {
            c.left = new byte[256];
            for (int k = 0; k < 256; k++) c.left[k] = (byte) (left[k >> 2] >>> 8 * (k & 3));
        }
        for (int k = 0; k + 1 < at.length; k += 2) {
            if (at[k + 1] >= 0 && at[k + 1] < kinds.size()) c.under.put(at[k], kinds.get(at[k + 1]));
        }
        return c;
    }
}
