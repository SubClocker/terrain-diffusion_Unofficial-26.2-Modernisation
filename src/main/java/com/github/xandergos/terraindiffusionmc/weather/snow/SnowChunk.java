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
 * quarter of its columns), how its ground lies ({@link SnowLie}) and the small plants under the snow, which come back when
 * it melts. World generation makes it, afterwards only the server thread touches it.
 */
public final class SnowChunk {
    /** The columns are laid in this many interleaved parts, so a chunk changes a little at a time and evenly. */
    static final int PARTS = 4;

    /** The field each part was laid by; null: not known (a chunk from before, or one just made). */
    final SnowField[] laid = new SnowField[PARTS];
    /** Null until worked out. */
    SnowLie lie;
    /** Plants under the snow by {@link #cell}. */
    final Int2ObjectOpenHashMap<BlockState> under = new Int2ObjectOpenHashMap<>();

    SnowChunk() {
    }

    static int part(int dx, int dz) {
        return dx & 1 | (dz & 1) << 1;
    }

    static int cell(int dx, int y, int dz) {
        return dx | dz << 4 | y << 8;
    }

    private static final Codec<SnowChunk> CODEC = RecordCodecBuilder.create(i -> i.group(
            Codec.INT_STREAM.listOf().optionalFieldOf("laid", List.of()).forGetter(SnowChunk::fields),
            Codec.INT_STREAM.optionalFieldOf("lie", IntStream.empty()).forGetter(c -> c.lie == null ? IntStream.empty()
                    : IntStream.range(0, c.lie.g.length).map(k -> c.lie.g[k])),
            BlockState.CODEC.listOf().optionalFieldOf("plants", List.of()).forGetter(c -> c.kinds()),
            Codec.INT_STREAM.optionalFieldOf("under", IntStream.empty()).forGetter(SnowChunk::cells)
    ).apply(i, SnowChunk::read));

    static final AttachmentType<SnowChunk> TYPE = AttachmentRegistry.create(
            Identifier.fromNamespaceAndPath(TerrainDiffusionMc.MOD_ID, "snow"), b -> b.persistent(CODEC));

    private List<IntStream> fields() {
        List<IntStream> l = new ArrayList<>();
        boolean one = true;
        for (SnowField f : laid) {
            if (f == null) return List.of();   // half known is not known
            one &= f.equals(laid[0]);
        }
        for (int k = 0; k < (one ? 1 : PARTS); k++) l.add(IntStream.of(laid[k].pack()));
        return l;
    }

    private List<BlockState> kinds() {
        return under.values().stream().distinct().toList();
    }

    private IntStream cells() {
        List<BlockState> kinds = kinds();
        IntStream.Builder b = IntStream.builder();
        under.int2ObjectEntrySet().fastForEach(e -> {
            b.add(e.getIntKey());
            b.add(kinds.indexOf(e.getValue()));
        });
        return b.build();
    }

    private static SnowChunk read(List<IntStream> laid, IntStream lie, List<BlockState> kinds, IntStream cells) {
        SnowChunk c = new SnowChunk();
        if (laid.size() == 1 || laid.size() == PARTS) {
            for (int k = 0; k < laid.size(); k++) c.laid[k] = SnowField.unpack(laid.get(k).toArray());
            if (laid.size() == 1) java.util.Arrays.fill(c.laid, c.laid[0]);
        }
        int[] g = lie.toArray();
        if (g.length == SnowLie.BYTES) {
            byte[] b = new byte[g.length];
            for (int k = 0; k < b.length; k++) b[k] = (byte) g[k];
            c.lie = new SnowLie(b);
        }
        int[] at = cells.toArray();
        for (int k = 0; k + 1 < at.length; k += 2) {
            if (at[k + 1] >= 0 && at[k + 1] < kinds.size()) c.under.put(at[k], kinds.get(at[k + 1]));
        }
        return c;
    }
}
