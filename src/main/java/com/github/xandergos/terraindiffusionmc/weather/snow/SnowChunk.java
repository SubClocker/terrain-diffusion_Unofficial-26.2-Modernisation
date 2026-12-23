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
    /** Plants under the snow by {@link #cell}. */
    final Int2ObjectOpenHashMap<BlockState> under = new Int2ObjectOpenHashMap<>();

    SnowChunk() {
    }

    boolean trod(int dx, int dz) {
        return trod != null && (trod[dz >> 1] >>> (dx | (dz & 1) << 4) & 1) != 0;
    }

    static int part(int dx, int dz) {
        return dx & 1 | (dz & 1) << 1;
    }

    static int cell(int dx, int y, int dz) {
        return dx | dz << 4 | y << 8;
    }

    private static final Codec<int[]> INTS = Codec.INT_STREAM.xmap(IntStream::toArray, IntStream::of);

    private static final Codec<SnowChunk> CODEC = RecordCodecBuilder.create(i -> i.group(
            INTS.listOf().optionalFieldOf("laid", List.of()).forGetter(SnowChunk::fields),
            INTS.optionalFieldOf("lie", new int[0]).forGetter(c -> c.lie == null ? new int[0]
                    : IntStream.range(0, c.lie.g.length).map(k -> c.lie.g[k]).toArray()),
            BlockState.CODEC.listOf().optionalFieldOf("plants", List.of()).forGetter(c -> c.kinds()),
            INTS.optionalFieldOf("under", new int[0]).forGetter(SnowChunk::cells),
            INTS.optionalFieldOf("trod", new int[0]).forGetter(c -> c.trod == null ? new int[0] : c.trod)
    ).apply(i, SnowChunk::read));

    static final AttachmentType<SnowChunk> TYPE = AttachmentRegistry.create(
            Identifier.fromNamespaceAndPath(TerrainDiffusionMc.MOD_ID, "snow"), b -> b.persistent(CODEC));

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

    private static SnowChunk read(List<int[]> laid, int[] g, List<BlockState> kinds, int[] at, int[] trod) {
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
        for (int k = 0; k + 1 < at.length; k += 2) {
            if (at[k + 1] >= 0 && at[k + 1] < kinds.size()) c.under.put(at[k], kinds.get(at[k + 1]));
        }
        return c;
    }
}
