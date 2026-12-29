package cubicproof;

import com.github.xandergos.terraindiffusionmc.cubic.SharedSection;
import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtIo;
import net.minecraft.nbt.NbtOps;
import net.minecraft.nbt.Tag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.level.chunk.storage.RegionFile;
import net.minecraft.world.level.chunk.storage.RegionStorageInfo;
import net.minecraft.world.level.levelgen.Heightmap;

import java.io.DataInputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * What the files of a saved world say about its columns, read without the game's own loading, against the columns as they stand in a game: a
 * number for every section's blocks and biomes and for the four height lists. The files leave out air, and the inside of a run of equal
 * sections: this reads them by the rule in words, not with the code that writes them.
 */
final class SavedColumns {
    private static final String[] HEIGHTS = {"MOTION_BLOCKING", "MOTION_BLOCKING_NO_LEAVES", "OCEAN_FLOOR", "WORLD_SURFACE"};
    /**
     * Blocks and biomes of section i at 2 i and 2 i + 1, then the four height lists.
     *
     * @param open why the column is not done with yet, as its file says; empty when it is
     */
    record Column(long[] of, int own, String open) {
    }

    private static long uniform(int id) {
        long h = 17;
        for (int k = 0; k < 4096; k++) h = h * 31 + id;
        return h;
    }

    private static long number(int[] ids) {
        long h = 17;
        for (int k = 0; k < 4096; k++) h = h * 31 + ids[k];
        return h;
    }

    /**
     * All finished columns of a saved world. The game goes on with some of them after loading: those at the edge, whose neighbours are made
     * only then, and those whose file has blocks that wait for a look at their neighbours (a mushroom in the light goes then) or ticks.
     */
    static Map<Long, Column> read(Path save, int bottom, int count) {
        Map<Long, Column> all = new HashMap<>();
        java.util.Set<Long> done = new java.util.HashSet<>();
        each(save, tag -> {
            if (!tag.getStringOr("Status", "").endsWith("full")) return;
            long at = ChunkPos.pack(tag.getIntOr("xPos", 0), tag.getIntOr("zPos", 0));
            done.add(at);
            all.put(at, column(tag, bottom, count));
        });
        all.replaceAll((at, c) -> {
            int n = 0;
            for (int i = -1; i <= 1; i++) for (int j = -1; j <= 1; j++) if (!done.contains(ChunkPos.pack(ChunkPos.getX(at) + i, ChunkPos.getZ(at) + j))) n++;
            return n == 0 ? c : new Column(c.of, c.own, n + " neighbours not finished" + (c.open.isEmpty() ? "" : ", " + c.open));
        });
        return all;
    }

    private static String open(CompoundTag tag) {
        int marked = 0;
        for (Tag t : tag.getListOrEmpty("PostProcessing")) marked += ((net.minecraft.nbt.ListTag) t).size();
        int ticks = tag.getListOrEmpty("block_ticks").size() + tag.getListOrEmpty("fluid_ticks").size();
        return (marked == 0 ? "" : marked + " blocks wait for their neighbours") + (ticks == 0 ? "" : (marked == 0 ? "" : ", ") + ticks + " ticks wait");
    }

    static void each(Path save, java.util.function.Consumer<CompoundTag> to) {
        Path dir = save.resolve("dimensions/minecraft/overworld/region");
        try (var list = Files.list(dir)) {
            for (Path f : list.filter(p -> p.toString().endsWith(".mca")).sorted().toList()) {
                String[] n = f.getFileName().toString().split("\\.");
                int rx = Integer.parseInt(n[1]), rz = Integer.parseInt(n[2]);
                try (RegionFile r = new RegionFile(new RegionStorageInfo("check", Level.OVERWORLD, "chunk"), f, dir, false)) {
                    for (int k = 0; k < 1024; k++) {
                        ChunkPos at = new ChunkPos((rx << 5) + (k & 31), (rz << 5) + (k >> 5));
                        try (DataInputStream in = r.hasChunk(at) ? r.getChunkDataInputStream(at) : null) {
                            if (in != null) to.accept(NbtIo.read(in));
                        }
                    }
                }
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static int[] unpack(long[] data, int size, int values) {
        int[] out = new int[size];
        if (data == null || values < 2) return out;
        int bits = size == 4096 ? 4 : 1;
        while (1 << bits < values || (size + 64 / bits - 1) / (64 / bits) != data.length) if (++bits > 32) throw new IllegalStateException(size + " values in " + data.length + " longs");
        int per = 64 / bits;
        for (int k = 0; k < size; k++) out[k] = (int) (data[k / per] >>> k % per * bits & (1L << bits) - 1);
        return out;
    }

    /** The blocks of one saved section as the game's numbers. */
    static int[] blocks(CompoundTag section) {
        return blocks(section, t -> BlockState.CODEC.parse(NbtOps.INSTANCE, t).getOrThrow());
    }

    static int[] blocks(CompoundTag section, java.util.function.Function<Tag, BlockState> state) {
        CompoundTag c = section.getCompoundOrEmpty("block_states");
        List<Integer> names = c.getListOrEmpty("palette").stream().map(t -> Block.getId(state.apply(t))).toList();
        int[] ids = unpack(c.getLongArray("data").orElse(null), 4096, names.size());
        for (int k = 0; k < 4096; k++) ids[k] = names.get(ids[k]);
        return ids;
    }

    private static long biomes(CompoundTag section) {
        CompoundTag c = section.getCompoundOrEmpty("biomes");
        List<String> names = c.getListOrEmpty("palette").stream().map(t -> t.asString().orElseThrow()).toList();
        int[] ids = unpack(c.getLongArray("data").orElse(null), 64, names.size());
        long h = 17;
        for (int k = 0; k < 64; k++) h = h * 31 + names.get(ids[k]).hashCode();
        return h;
    }

    private static Column column(CompoundTag tag, int bottom, int count) {
        long[] of = new long[2 * count + HEIGHTS.length];
        long air = uniform(Block.getId(net.minecraft.world.level.block.Blocks.AIR.defaultBlockState())), plains = 17;
        for (int k = 0; k < 64; k++) plains = plains * 31 + "minecraft:plains".hashCode();
        TreeMap<Integer, CompoundTag> here = new TreeMap<>();
        for (Tag t : tag.getListOrEmpty("sections")) here.put(((CompoundTag) t).getIntOr("Y", 0), (CompoundTag) t);
        int last = -1, own = 0;
        boolean lastOne = false;
        for (var e : here.entrySet()) {
            int i = e.getKey() - bottom;
            if (i < 0 || i >= count || !e.getValue().contains("block_states")) continue; // (light above and below the world)
            boolean one = e.getValue().getCompoundOrEmpty("block_states").getListOrEmpty("palette").size() == 1;
            if (!one) own++;
            of[2 * i] = number(blocks(e.getValue()));
            of[2 * i + 1] = biomes(e.getValue());
            // between two sections that are one and the same block with the same biomes the run was left out, everywhere else air
            boolean run = last >= 0 && lastOne && one && of[2 * last] == of[2 * i] && of[2 * last + 1] == of[2 * i + 1];
            for (int k = last + 1; k < i; k++) {
                of[2 * k] = run ? of[2 * i] : air;
                of[2 * k + 1] = run ? of[2 * i + 1] : plains;
            }
            last = i;
            lastOne = one;
        }
        for (int k = last + 1; k < count; k++) {
            of[2 * k] = air;
            of[2 * k + 1] = plains;
        }
        CompoundTag heights = tag.getCompoundOrEmpty("Heightmaps");
        for (int k = 0; k < HEIGHTS.length; k++) of[2 * count + k] = Arrays.hashCode(heights.getLongArray(HEIGHTS[k]).orElse(null));
        return new Column(of, own, open(tag));
    }

    /** The finished columns that the server holds now, out of those named; all it holds round its players when none are. */
    static Map<Long, Column> live(ServerLevel level, java.util.Set<Long> which) {
        Map<Long, Column> all = new HashMap<>();
        Map<LevelChunkSection, long[]> shared = new IdentityHashMap<>();
        for (long at : which) {
            LevelChunk c = level.getChunkSource().getChunkNow(ChunkPos.getX(at), ChunkPos.getZ(at));
            if (c == null) continue;
            LevelChunkSection[] q = c.getSections();
            long[] of = new long[2 * q.length + HEIGHTS.length];
            int own = 0;
            for (int i = 0; i < q.length; i++) {
                LevelChunkSection s = q[i];
                long[] two = s instanceof SharedSection ? shared.get(s) : null;
                if (two == null) {
                    long biome = 17;
                    for (int k = 0; k < 64; k++) biome = biome * 31 + s.getNoiseBiome(k & 3, k >> 4, k >> 2 & 3).unwrapKey().orElseThrow().identifier().toString().hashCode();
                    two = new long[]{number(ids(s)), biome};
                    if (s instanceof SharedSection) shared.put(s, two);
                    else own++;
                }
                of[2 * i] = two[0];
                of[2 * i + 1] = two[1];
            }
            for (int k = 0; k < HEIGHTS.length; k++) of[2 * q.length + k] = Arrays.hashCode(c.getOrCreateHeightmapUnprimed(Heightmap.Types.valueOf(HEIGHTS[k])).getRawData());
            all.put(at, new Column(of, own, ""));
        }
        return all;
    }

    private static int[] ids(LevelChunkSection s) {
        int[] ids = new int[4096];
        for (int k = 0; k < 4096; k++) ids[k] = Block.getId(s.getBlockState(k & 15, k >> 8, k >> 4 & 15));
        return ids;
    }

    /** What differs in the columns that both have: how many sections and height lists, and the first few by name. */
    static int differ(Map<Long, Column> one, Map<Long, Column> two, int bottom, StringBuilder names) {
        int wrong = 0;
        for (var e : one.entrySet()) {
            Column b = two.get(e.getKey());
            if (b == null) continue;
            long[] p = e.getValue().of, q = b.of;
            int n = p.length - HEIGHTS.length;
            for (int i = 0; i < p.length; i++) if (p[i] != q[i] && wrong++ < 6)
                names.append("; column ").append(ChunkPos.getX(e.getKey())).append(',').append(ChunkPos.getZ(e.getKey())).append(i < n ? (i % 2 == 0 ? ": blocks" : ": biomes") + " of section " + (bottom + i / 2) : ": heights " + HEIGHTS[i - n]);
        }
        return wrong;
    }

    /** The first blocks that differ between a saved column and the one that stands, section by section. */
    static String blocks(Path save, ServerLevel level, long at) {
        StringBuilder b = new StringBuilder();
        each(save, tag -> {
            if (ChunkPos.pack(tag.getIntOr("xPos", 0), tag.getIntOr("zPos", 0)) != at) return;
            LevelChunk c = level.getChunk(ChunkPos.getX(at), ChunkPos.getZ(at));
            int n = 0;
            for (Tag t : tag.getListOrEmpty("sections")) {
                CompoundTag s = (CompoundTag) t;
                int y = s.getIntOr("Y", 0), i = c.getSectionIndexFromSectionY(y);
                if (!s.contains("block_states") || i < 0 || i >= c.getSectionsCount()) continue;
                int[] was = blocks(s), is = ids(c.getSection(i));
                for (int k = 0; k < 4096; k++) if (was[k] != is[k] && n++ < 8)
                    b.append("; ").append(c.getPos().getMinBlockX() + (k & 15)).append(' ').append(SectionPos.sectionToBlockCoord(y) + (k >> 8)).append(' ').append(c.getPos().getMinBlockZ() + (k >> 4 & 15)).append(" was ").append(Block.stateById(was[k])).append(", is ").append(Block.stateById(is[k]));
            }
            b.insert(0, n + " blocks in what the file has of it");
        });
        return b.toString();
    }

    /** The light the files have of the named columns against the light that stands: layers compared, layers that differ. */
    static String light(Path save, ServerLevel level, java.util.Set<Long> which) {
        int[] n = new int[3];
        StringBuilder b = new StringBuilder();
        each(save, tag -> {
            int cx = tag.getIntOr("xPos", 0), cz = tag.getIntOr("zPos", 0);
            if (!which.contains(ChunkPos.pack(cx, cz)) || !tag.getStringOr("Status", "").endsWith("full")) return;
            for (Tag t : tag.getListOrEmpty("sections")) for (LightLayer l : LightLayer.values()) {
                CompoundTag s = (CompoundTag) t;
                byte[] was = s.getByteArray(l == LightLayer.SKY ? "SkyLight" : "BlockLight").orElse(null);
                if (was == null) continue;
                n[0]++;
                var is = level.getLightEngine().getLayerListener(l).getDataLayerData(SectionPos.of(cx, s.getIntOr("Y", 0), cz));
                if (is == null) n[2]++;
                else if (!Arrays.equals(was, is.getData()) && n[1]++ < 3) b.append("; ").append(l).append(" at ").append(cx).append(',').append(s.getIntOr("Y", 0)).append(',').append(cz);
            }
        });
        return n[0] + " layers of light in the files, " + n[1] + " of them other in the game, " + n[2] + " not there" + b;
    }

    /** What a saved column has at section i, by the rule in {@link #column}: the section itself, one of an equal run, or null for air. */
    private static CompoundTag saved(TreeMap<Integer, CompoundTag> here, int y) {
        CompoundTag s = here.get(y);
        if (s != null) return s;
        var a = here.lowerEntry(y);
        var b = here.higherEntry(y);
        if (a == null || b == null) return null;
        return one(a.getValue()) && one(b.getValue()) && a.getValue().getCompoundOrEmpty("block_states").equals(b.getValue().getCompoundOrEmpty("block_states"))
                && biomes(a.getValue()) == biomes(b.getValue()) ? a.getValue() : null;
    }

    private static boolean one(CompoundTag section) {
        return section.getCompoundOrEmpty("block_states").getListOrEmpty("palette").size() == 1;
    }

    /**
     * Everything that is other in the game than in the files of the named columns, one line each: every block, biome, height and value of light with
     * its place and both values. Written to {@code to} up to 200,000 lines; returns how many there are and the first few.
     */
    static String all(Path save, ServerLevel level, java.util.Set<Long> which, int bottom, int count, Path to) {
        List<String> lines = new java.util.ArrayList<>();
        int[] n = new int[4];
        each(save, tag -> {
            long at = ChunkPos.pack(tag.getIntOr("xPos", 0), tag.getIntOr("zPos", 0));
            if (!which.contains(at) || !tag.getStringOr("Status", "").endsWith("full")) return;
            LevelChunk c = level.getChunkSource().getChunkNow(ChunkPos.getX(at), ChunkPos.getZ(at));
            if (c == null) return;
            int x = c.getPos().getMinBlockX(), z = c.getPos().getMinBlockZ();
            String open = open(tag), in = " (column " + ChunkPos.getX(at) + ',' + ChunkPos.getZ(at) + (open.isEmpty() ? "" : ": " + open) + ")";
            TreeMap<Integer, CompoundTag> here = new TreeMap<>();
            for (Tag t : tag.getListOrEmpty("sections")) if (((CompoundTag) t).contains("block_states")) here.put(((CompoundTag) t).getIntOr("Y", 0), (CompoundTag) t);
            for (int i = 0; i < count; i++) {
                CompoundTag s = saved(here, bottom + i);
                LevelChunkSection q = c.getSection(i);
                if (s == null && q.hasOnlyAir()) continue;
                int[] was = s == null ? new int[4096] : blocks(s), is = ids(q);
                for (int k = 0; k < 4096; k++) if (was[k] != is[k] && n[0]++ < 200_000)
                    lines.add("block " + (x + (k & 15)) + ' ' + ((bottom + i) * 16 + (k >> 8)) + ' ' + (z + (k >> 4 & 15)) + " was " + Block.stateById(was[k]) + ", is " + Block.stateById(is[k]) + in);
                if (s == null) continue;
                CompoundTag b = s.getCompoundOrEmpty("biomes");
                List<String> names = b.getListOrEmpty("palette").stream().map(t -> t.asString().orElseThrow()).toList();
                int[] of = unpack(b.getLongArray("data").orElse(null), 64, names.size());
                for (int k = 0; k < 64; k++) {
                    String now = q.getNoiseBiome(k & 3, k >> 4, k >> 2 & 3).unwrapKey().orElseThrow().identifier().toString();
                    if (!names.isEmpty() && !names.get(of[k]).equals(now) && n[1]++ < 20_000)
                        lines.add("biome " + (x + 4 * (k & 3)) + ' ' + ((bottom + i) * 16 + 4 * (k >> 4)) + ' ' + (z + 4 * (k >> 2 & 3)) + " was " + names.get(of[k]) + ", is " + now + in);
                }
            }
            CompoundTag heights = tag.getCompoundOrEmpty("Heightmaps");
            for (String h : HEIGHTS) {
                long[] was = heights.getLongArray(h).orElse(new long[0]), is = c.getOrCreateHeightmapUnprimed(Heightmap.Types.valueOf(h)).getRawData();
                if (Arrays.equals(was, is) || n[2]++ >= 20_000) continue;
                int bits = net.minecraft.util.Mth.ceillog2(count * 16 + 1);
                for (int k = 0; k < 256 && was.length == is.length; k++) {
                    int per = 64 / bits;
                    long a = was[k / per] >>> k % per * bits & (1L << bits) - 1, b = is[k / per] >>> k % per * bits & (1L << bits) - 1;
                    if (a != b) lines.add("height " + h + " at " + (x + (k & 15)) + ' ' + (z + (k >> 4)) + " was " + (a + bottom * 16) + ", is " + (b + bottom * 16) + in);
                }
            }
            for (Tag t : tag.getListOrEmpty("sections")) for (LightLayer l : LightLayer.values()) {
                CompoundTag s = (CompoundTag) t;
                byte[] was = s.getByteArray(l == LightLayer.SKY ? "SkyLight" : "BlockLight").orElse(null);
                int y = s.getIntOr("Y", 0);
                var is = was == null ? null : level.getLightEngine().getLayerListener(l).getDataLayerData(SectionPos.of(c.getPos(), y));
                if (is == null) continue;
                byte[] now = is.getData();
                for (int k = 0; k < 4096; k++) {
                    int a = was[k >> 1] >> 4 * (k & 1) & 15, b = now[k >> 1] >> 4 * (k & 1) & 15;
                    if (a != b && n[3]++ < 200_000) lines.add("light " + l + ' ' + (x + (k & 15)) + ' ' + (y * 16 + (k >> 8)) + ' ' + (z + (k >> 4 & 15)) + " was " + a + ", is " + b + in);
                }
            }
        });
        String sum = n[0] + " blocks, " + n[1] + " biomes, " + n[2] + " height lists, " + n[3] + " values of light";
        if (lines.isEmpty()) return sum;
        try {
            Files.write(to, lines);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return sum + "; every one with its place and both values in " + to + "; the first: " + String.join("; ", lines.subList(0, Math.min(8, lines.size())));
    }

    private SavedColumns() {
    }
}
