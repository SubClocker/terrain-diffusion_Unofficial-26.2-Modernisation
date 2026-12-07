package com.github.xandergos.terraindiffusionmc.weather.core;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInput;
import java.io.DataInputStream;
import java.io.DataOutput;
import java.io.DataOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.zip.DataFormatException;
import java.util.zip.Deflater;
import java.util.zip.Inflater;

/**
 * The self-describing field coding of {@code weather_grid5} (FINAL_ATMOSPHERE §9.4): per field
 * {@code (short id, byte encoding, float scale, float offset, data)} with the encodings of {@link FieldIds}
 * (int8, uint8, int16, uint8-log2 {@code v = 32·log2(1 + x)}, 3-bit packed); XOR delta against the previous page of the
 * same kind and Deflater level 1. Pure. Owner WP3: signatures frozen in B0, bodies are WP3's.
 *
 * <p>Quantisation: a value x is stored as q = round((x − offset)/scale), clamped to the encoding's range, and read back as
 * offset + q·scale (log2: q = round(32·log2(1 + (x − offset)/scale)), x = offset + scale·(2^(q/32) − 1), x below offset
 * stored as 0). The top code of each unsigned encoding and the bottom code of each signed one mean NaN. The data length
 * follows from the encoding and n, so unknown ids are skipped without a length field.
 */
public final class FieldCodec {
    private FieldCodec() {}

    /** A field header as read from a page. */
    public static final class Header {
        public short id;
        public byte encoding;
        public float scale, offset;
    }

    /** Writes one field of n values: header, then the data in {@code encoding}. */
    public static void writeField(DataOutput out, short id, byte encoding, float scale, float offset, float[] values, int n)
            throws IOException {
        out.writeShort(id);
        out.writeByte(encoding);
        out.writeFloat(scale);
        out.writeFloat(offset);
        double inv = 1.0 / scale;
        switch (encoding) {
            case FieldIds.ENC_INT8 -> {
                for (int i = 0; i < n; i++) out.writeByte(quantise(values[i], offset, inv, -127, 127, -128));
            }
            case FieldIds.ENC_UINT8 -> {
                for (int i = 0; i < n; i++) out.writeByte(quantise(values[i], offset, inv, 0, 254, 255));
            }
            case FieldIds.ENC_INT16 -> {
                for (int i = 0; i < n; i++) out.writeShort(quantise(values[i], offset, inv, -32767, 32767, -32768));
            }
            case FieldIds.ENC_LOG2 -> {
                for (int i = 0; i < n; i++) {
                    float x = values[i];
                    int q;
                    if (Float.isNaN(x)) q = 255;
                    else {
                        double r = Math.max(0.0, (x - offset) * inv);
                        q = (int) Math.min(254, Math.round(32.0 * Math.log(1.0 + r) / LN2));
                    }
                    out.writeByte(q);
                }
            }
            case FieldIds.ENC_BITS3 -> {
                int acc = 0, bits = 0;
                for (int i = 0; i < n; i++) {
                    int q = quantise(values[i], offset, inv, 0, 6, 7);
                    acc |= q << bits;
                    bits += 3;
                    while (bits >= 8) {
                        out.writeByte(acc & 0xff);
                        acc >>>= 8;
                        bits -= 8;
                    }
                }
                if (bits > 0) out.writeByte(acc & 0xff);
            }
            default -> throw new IOException("unknown field encoding " + encoding);
        }
    }

    /** Reads a field header. */
    public static void readHeader(DataInput in, Header h) throws IOException {
        h.id = in.readShort();
        h.encoding = in.readByte();
        h.scale = in.readFloat();
        h.offset = in.readFloat();
        if (h.encoding < FieldIds.ENC_INT8 || h.encoding > FieldIds.ENC_BITS3) throw new IOException("unknown field encoding " + h.encoding);
        if (!(h.scale > 0f) || Float.isInfinite(h.scale)) throw new IOException("bad field scale " + h.scale);
    }

    /** Reads the n values of a field whose header was just read. */
    public static void readData(DataInput in, Header h, int n, float[] out) throws IOException {
        float s = h.scale, o = h.offset;
        switch (h.encoding) {
            case FieldIds.ENC_INT8 -> {
                for (int i = 0; i < n; i++) {
                    int q = in.readByte();
                    out[i] = q == -128 ? Float.NaN : o + q * s;
                }
            }
            case FieldIds.ENC_UINT8 -> {
                for (int i = 0; i < n; i++) {
                    int q = in.readUnsignedByte();
                    out[i] = q == 255 ? Float.NaN : o + q * s;
                }
            }
            case FieldIds.ENC_INT16 -> {
                for (int i = 0; i < n; i++) {
                    int q = in.readShort();
                    out[i] = q == -32768 ? Float.NaN : o + q * s;
                }
            }
            case FieldIds.ENC_LOG2 -> {
                for (int i = 0; i < n; i++) {
                    int q = in.readUnsignedByte();
                    out[i] = q == 255 ? Float.NaN : (float) (o + s * LOG2_TABLE[q]);
                }
            }
            case FieldIds.ENC_BITS3 -> {
                int acc = 0, bits = 0;
                for (int i = 0; i < n; i++) {
                    while (bits < 3) {
                        acc |= in.readUnsignedByte() << bits;
                        bits += 8;
                    }
                    int q = acc & 7;
                    acc >>>= 3;
                    bits -= 3;
                    out[i] = q == 7 ? Float.NaN : o + q * s;
                }
            }
            default -> throw new IOException("unknown field encoding " + h.encoding);
        }
    }

    /** Skips the n values of a field whose header was just read (unknown ids). */
    public static void skipData(DataInput in, Header h, int n) throws IOException {
        int len = dataLength(h.encoding, n);
        if (in.skipBytes(len) != len) throw new IOException("truncated field " + h.id);
    }

    /** Bytes of the data of n values in an encoding. */
    public static int dataLength(byte encoding, int n) {
        return switch (encoding) {
            case FieldIds.ENC_INT16 -> 2 * n;
            case FieldIds.ENC_BITS3 -> (3 * n + 7) / 8;
            default -> n;
        };
    }

    /** page XOR base (equal lengths); a copy of page when base is null. */
    public static byte[] xorDelta(byte[] page, byte[] base) {
        byte[] out = page.clone();
        if (base == null) return out;
        if (base.length != page.length) throw new IllegalArgumentException("xor delta of unequal lengths");
        for (int i = 0; i < out.length; i++) out[i] ^= base[i];
        return out;
    }

    /** Deflater level 1. */
    public static byte[] deflate(byte[] raw) {
        Deflater d = new Deflater(1);
        try {
            d.setInput(raw);
            d.finish();
            ByteArrayOutputStream bo = new ByteArrayOutputStream(Math.max(64, raw.length / 4));
            byte[] buf = new byte[8192];
            while (!d.finished()) {
                int k = d.deflate(buf);
                bo.write(buf, 0, k);
            }
            return bo.toByteArray();
        } finally {
            d.end();
        }
    }

    /** Inverse of {@link #deflate}; rawLength is the expected length. */
    public static byte[] inflate(byte[] packed, int rawLength) {
        Inflater f = new Inflater();
        try {
            f.setInput(packed);
            byte[] out = new byte[rawLength];
            int at = 0;
            while (at < rawLength) {
                int k = f.inflate(out, at, rawLength - at);
                if (k == 0 && (f.finished() || f.needsInput() || f.needsDictionary())) break;
                at += k;
            }
            if (at != rawLength || !f.finished()) throw new IllegalArgumentException("inflated " + at + " of " + rawLength + " bytes");
            return out;
        } catch (DataFormatException e) {
            throw new IllegalArgumentException("bad deflate data", e);
        } finally {
            f.end();
        }
    }

    // ------------------------------------------------------------------
    // WP3 additions: one whole page (the raw block that is XOR-deltaed and deflated)
    // ------------------------------------------------------------------

    /**
     * A page of {@code weather_grid5} (§9.4): header (kind, gameTime, weatherTime, generation, originX, originZ,
     * cellBlocks, nx, nz, mpb, seaLevel, source, fieldCount) and fields of nx·nz values (rows along z, i + j·nx).
     * The origin is the block x/z of the north-west corner; cell (i, j) is centred at origin + (i + ½, j + ½)·cellBlocks.
     */
    public static final class Page {
        public byte kind;
        public long gameTime, generation;
        public double weatherTime;
        public int originX, originZ, cellBlocks, nx, nz, seaLevel, source;
        public float mpb;
        public final List<Field> fields = new ArrayList<>();

        /** One field: id, encoding, quantisation, values (read back: the decoded values). */
        public record Field(short id, byte encoding, float scale, float offset, float[] values) {}

        public int size() {
            return nx * nz;
        }

        public Page add(short id, byte encoding, float scale, float offset, float[] values) {
            if (values.length != size()) throw new IllegalArgumentException("field " + id + " has " + values.length + " values");
            fields.add(new Field(id, encoding, scale, offset, values));
            return this;
        }

        /** The values of field {@code id}, or null. */
        public float[] get(short id) {
            for (Field f : fields) if (f.id == id) return f.values;
            return null;
        }

        /** The raw (not deflated) bytes. */
        public byte[] encode() {
            try {
                ByteArrayOutputStream bo = new ByteArrayOutputStream(64 + fields.size() * (size() + 16));
                DataOutputStream out = new DataOutputStream(bo);
                out.writeByte(kind);
                out.writeLong(gameTime);
                out.writeDouble(weatherTime);
                out.writeLong(generation);
                out.writeInt(originX);
                out.writeInt(originZ);
                out.writeInt(cellBlocks);
                out.writeShort(nx);
                out.writeShort(nz);
                out.writeFloat(mpb);
                out.writeInt(seaLevel);
                out.writeByte(source);
                out.writeShort(fields.size());
                for (Field f : fields) writeField(out, f.id, f.encoding, f.scale, f.offset, f.values, size());
                out.flush();
                return bo.toByteArray();
            } catch (IOException e) {
                throw new IllegalStateException(e);
            }
        }

        /**
         * A page from its raw bytes. Fields whose id {@code wanted} rejects are skipped (null = keep all); unknown
         * encodings and sizes above {@code maxCells} cells throw IllegalArgumentException.
         */
        public static Page decode(byte[] raw, java.util.function.IntPredicate wanted, int maxCells) {
            try {
                DataInputStream in = new DataInputStream(new ByteArrayInputStream(raw));
                Page p = new Page();
                p.kind = in.readByte();
                p.gameTime = in.readLong();
                p.weatherTime = in.readDouble();
                p.generation = in.readLong();
                p.originX = in.readInt();
                p.originZ = in.readInt();
                p.cellBlocks = in.readInt();
                p.nx = in.readUnsignedShort();
                p.nz = in.readUnsignedShort();
                p.mpb = in.readFloat();
                p.seaLevel = in.readInt();
                p.source = in.readByte();
                int count = in.readUnsignedShort();
                if (p.nx < 1 || p.nz < 1 || (long) p.nx * p.nz > maxCells || p.cellBlocks < 1 || !(p.mpb > 0f)) {
                    throw new IllegalArgumentException("bad page geometry " + p.nx + "x" + p.nz + " of " + p.cellBlocks);
                }
                int n = p.size();
                Header h = new Header();
                for (int k = 0; k < count; k++) {
                    readHeader(in, h);
                    if (wanted != null && !wanted.test(h.id)) {
                        skipData(in, h, n);
                        continue;
                    }
                    float[] v = new float[n];
                    readData(in, h, n, v);
                    p.fields.add(new Field(h.id, h.encoding, h.scale, h.offset, v));
                }
                return p;
            } catch (IOException e) {
                throw new IllegalArgumentException("bad page", e);
            }
        }
    }

    private static final double LN2 = Math.log(2.0);
    private static final double[] LOG2_TABLE = new double[256];

    static {
        for (int q = 0; q < 256; q++) LOG2_TABLE[q] = Math.pow(2.0, q / 32.0) - 1.0;
    }

    private static int quantise(float x, float offset, double inv, int lo, int hi, int nan) {
        if (Float.isNaN(x)) return nan;
        long q = Math.round((x - offset) * inv);
        return (int) Math.max(lo, Math.min(hi, q));
    }
}
