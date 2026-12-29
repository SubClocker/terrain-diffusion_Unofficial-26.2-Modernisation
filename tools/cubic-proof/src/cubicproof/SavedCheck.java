package cubicproof;

import com.github.xandergos.terraindiffusionmc.cubic.SharedSection;
import com.github.xandergos.terraindiffusionmc.cubic.WidePos;
import io.netty.buffer.Unpooled;
import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.nbt.NbtIo;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LevelHeightAccessor;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.DataLayer;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.level.chunk.LightChunk;
import net.minecraft.world.level.chunk.LightChunkGetter;
import net.minecraft.world.level.chunk.PalettedContainer;
import net.minecraft.world.level.chunk.PalettedContainerFactory;
import net.minecraft.world.level.chunk.ProtoChunk;
import net.minecraft.world.level.chunk.UpgradeData;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.world.level.chunk.storage.RegionFile;
import net.minecraft.world.level.chunk.storage.RegionStorageInfo;
import net.minecraft.world.level.chunk.storage.SerializableChunkData;
import net.minecraft.world.level.lighting.LevelLightEngine;

import java.nio.file.Path;
import java.util.Arrays;
import java.util.HashMap;
import java.util.Map;
import java.util.TreeMap;

/**
 * -Dtd.check=saved -Dworld=folder: the world of the first proof as it lies on the disk, without a game. Are the 10,000 blocks there,
 * and the building? Is the light that was saved, after all those changes, the light the same blocks get when lit from nothing?
 * What is left of the difference at the building when the 10,000 blocks are taken away? How big is a column on its way to the window?
 */
final class SavedCheck implements LightChunkGetter {
    private static final LevelHeightAccessor TALL = LevelHeightAccessor.create(WidePos.MIN_Y, WidePos.HEIGHT);
    private static final int R = Integer.getInteger("r", 3), IN = R - 1;
    private static final LevelChunkSection NONE = new LevelChunkSection(LightCheck.FACTORY);
    /** Only this stretch is lit anew, to save time; where the sun stops in a column is known from its whole height all the same. */
    private static final int FROM = Integer.getInteger("from", -20_000), TO = Integer.getInteger("to", 20_000);
    private final Map<Long, ProtoChunk> chunks = new HashMap<>();
    private final Map<Long, DataLayer[][]> saved = new HashMap<>();

    static void main(String[] a) throws Exception {
        WidePos.on = true;
        SavedCheck w = new SavedCheck();
        w.read(Path.of(System.getProperty("world"), "dimensions/minecraft/overworld/region"));
        boolean scattered = Boolean.parseBoolean(System.getProperty("scattered", "true"));
        Map<BlockPos, BlockState> edits = scattered ? Worlds.scattered() : Map.of();
        if (scattered) {
            int bad = 0;
            TreeMap<String, Integer> per = new TreeMap<>();
            for (var e : edits.entrySet()) {
                if (w.at(e.getKey()) == null) continue;
                if (w.at(e.getKey()).getBlockState(e.getKey()) != e.getValue()) bad++;
                per.merge((e.getKey().getX() >> 4) + " " + (e.getKey().getZ() >> 4), 1, Integer::sum);
            }
            System.out.printf("[saved] %d scattered blocks on the disk: %d wrong; per column %s%n", edits.size(), bad, per);
        }
        // the building, block by block
        Map<BlockPos, BlockState> house = new HashMap<>();
        Worlds.building(new int[]{0, 0, 0}, house::put);
        TreeMap<String, Integer> other = new TreeMap<>();
        for (var e : house.entrySet()) {
            BlockState now = w.at(e.getKey()).getBlockState(e.getKey());
            if (now != e.getValue()) other.merge(e.getValue() + " -> " + now, 1, Integer::sum);
        }
        System.out.printf("[saved] the building at 0 0 0: %d blocks set, different now: %s%n", house.size(), other);
        w.packets();
        LevelLightEngine light = w.lit();
        System.out.println("[saved] memory " + (Runtime.getRuntime().totalMemory() - Runtime.getRuntime().freeMemory() >> 20) + " MB");
        System.out.println("[saved] digest of the building, light worked out from nothing: " + w.digest(light));
        w.compare(light);
        light = null;
        if (scattered) {
            for (BlockPos p : edits.keySet()) if (w.at(p) != null) w.at(p).setBlockState(p, Blocks.AIR.defaultBlockState(), 0);
            for (ProtoChunk c : w.chunks.values()) c.setLightEngine(null);
            System.out.println("[saved] and with the scattered blocks taken away: " + w.digest(w.lit()));
        }
        System.out.println("[saved] over");
    }

    private ProtoChunk at(BlockPos p) {
        return chunks.get(ChunkPos.pack(p.getX() >> 4, p.getZ() >> 4));
    }

    private void read(Path folder) throws Exception {
        PalettedContainerFactory f = LightCheck.FACTORY;
        var disk = new PalettedContainerFactory(f.blockStatesStrategy(), f.defaultBlockState(), PalettedContainer.codecRW(BlockState.CODEC, f.blockStatesStrategy(), f.defaultBlockState()),
                f.biomeStrategy(), f.defaultBiome(), com.mojang.serialization.MapCodec.<net.minecraft.world.level.chunk.PalettedContainerRO<net.minecraft.core.Holder<net.minecraft.world.level.biome.Biome>>>unit(f::createForBiomes).codec());
        for (int x = -R; x <= R; x++) for (int z = -R; z <= R; z++) {
            ChunkPos pos = new ChunkPos(x, z);
            Path file = folder.resolve("r." + (x >> 5) + "." + (z >> 5) + ".mca");
            try (RegionFile r = new RegionFile(new RegionStorageInfo("saved", Level.OVERWORLD, "chunk"), file, folder, false); var in = r.getChunkDataInputStream(pos)) {
                SerializableChunkData d = SerializableChunkData.parse(TALL, disk, NbtIo.read(in));
                ProtoChunk c = new ProtoChunk(pos, UpgradeData.EMPTY, TALL, f, null);
                LevelChunkSection[] back = new LevelChunkSection[c.getSectionsCount()];
                DataLayer[][] lit = new DataLayer[2][back.length + 2];
                for (var s : d.sectionData()) {
                    int i = c.getSectionIndexFromSectionY(s.y());
                    if (i >= 0 && i < back.length && s.chunkSection() != null) back[i] = s.chunkSection() instanceof SharedSection h ? h.own() : s.chunkSection();
                    lit[0][i + 1] = s.skyLight();
                    lit[1][i + 1] = s.blockLight();
                }
                SharedSection.fill(f, back);
                System.arraycopy(back, 0, c.getSections(), 0, back.length);
                chunks.put(ChunkPos.pack(x, z), c);
                if (Math.abs(x) < R && Math.abs(z) < R) saved.put(ChunkPos.pack(x, z), lit);
            }
        }
    }

    private LevelLightEngine lit() {
        LevelLightEngine light = new LevelLightEngine(this, true, true);
        for (ProtoChunk c : chunks.values()) {
            c.initializeLightSources();
            LevelChunkSection[] s = c.getSections();
            for (int i = 0; i < s.length; i++) if (c.getSectionYFromSectionIndex(i) << 4 < FROM || c.getSectionYFromSectionIndex(i) << 4 >= TO) s[i] = NONE;
            for (SectionPos p : com.github.xandergos.terraindiffusionmc.cubic.BuriedRock.column(light, c)) if (p.y() << 4 >= FROM && p.y() << 4 < TO) light.updateSectionStatus(p, false);
        }
        for (ProtoChunk c : chunks.values()) light.setLightEnabled(c.getPos(), true);
        for (ProtoChunk c : chunks.values()) {
            light.propagateLightSources(c.getPos());
            light.runLightUpdates();
        }
        return light;
    }

    /** Every place of the 25 columns whose light lies on the disk: the saved value against the one worked out from nothing. */
    private void compare(LevelLightEngine light) {
        String[] names = {"sky", "block"};
        TreeMap<String, String> places15 = new TreeMap<>();
        for (int k = 0; k < 2; k++) {
            long places = 0, wrong = 0;
            int sections = 0, lowest = Integer.MAX_VALUE, highest = Integer.MIN_VALUE;
            TreeMap<String, Integer> how = new TreeMap<>();
            BlockPos.MutableBlockPos p = new BlockPos.MutableBlockPos();
            var layer = light.getLayerListener(k == 0 ? LightLayer.SKY : LightLayer.BLOCK);
            for (int cx = -IN; cx <= IN; cx++) for (int cz = -IN; cz <= IN; cz++) {
                DataLayer[] s = saved.get(ChunkPos.pack(cx, cz))[k];
                for (int i = 0; i < s.length; i++) {
                    int y0 = (SectionPos.blockToSectionCoord(WidePos.MIN_Y) + i - 1) * 16;
                    if (s[i] == null || y0 < FROM + 16 || y0 >= TO - 32) continue;
                    sections++;
                    for (int q = 0; q < 4096; q++) {
                        p.set(cx * 16 + (q & 15), y0 + (q >> 8), cz * 16 + (q >> 4 & 15));
                        int was = s[i].get(q & 15, q >> 8, q >> 4 & 15), now = layer.getLightValue(p);
                        places++;
                        if (was == now) continue;
                        wrong++;
                        if (k == 0 && now == 15) places15.computeIfAbsent(p.getX() + " " + p.getZ(), n -> column(p.getX(), p.getZ()) + " sunlit from " + chunks.get(ChunkPos.pack(p.getX() >> 4, p.getZ() >> 4)).getSkyLightSources().getLowestSourceY(p.getX() & 15, p.getZ() & 15));
                        lowest = Math.min(lowest, p.getY());
                        highest = Math.max(highest, p.getY());
                        if (how.size() < 40) how.merge(was + ">" + now, 1, Integer::sum);
                    }
                }
            }
            System.out.printf("[saved] %s light on the disk: %,d sections, %,d places, %,d other than worked out from nothing%s%n", names[k], sections, places, wrong,
                    wrong == 0 ? "" : ", from y " + lowest + " to " + highest + ", " + how);
        }
        places15.forEach((q, t) -> System.out.println("[saved] darker on the disk than sunlight, column " + q + ": " + t));
    }

    /** The scattered blocks of one column, from the top down; 0 after the height = on the floor of its section. */
    private static String column(int x, int z) {
        StringBuilder b = new StringBuilder();
        Worlds.scattered().entrySet().stream().filter(e -> e.getKey().getX() == x && e.getKey().getZ() == z).sorted(java.util.Comparator.comparingInt(e -> -e.getKey().getY()))
                .forEach(e -> b.append(e.getValue().getBlock().getName().getString()).append(" at ").append(e.getKey().getY()).append(" (").append(e.getKey().getY() & 15).append(") "));
        return b.toString();
    }

    /** What the server would send for each column. */
    private void packets() {
        int most = 0;
        long sum = 0;
        for (int cx = -IN; cx <= IN; cx++) for (int cz = -IN; cz <= IN; cz++) {
            FriendlyByteBuf buf = new FriendlyByteBuf(Unpooled.buffer());
            for (LevelChunkSection s : chunks.get(ChunkPos.pack(cx, cz)).getSections()) s.write(buf);
            most = Math.max(most, buf.writerIndex());
            sum += buf.writerIndex();
        }
        System.out.printf("[saved] blocks of one column on their way to the window: %,d bytes on average, %,d at most; the game's limit is 2,097,152%n", sum / ((2 * IN + 1) * (2 * IN + 1)), most);
    }

    /** As {@link Worlds#digest}. */
    private String digest(LevelLightEngine light) {
        long[] h = new long[3];
        BlockPos.MutableBlockPos p = new BlockPos.MutableBlockPos();
        for (int y = -4; y <= 18; y++) for (int z = -Worlds.R; z <= Worlds.R; z++) for (int x = -Worlds.R; x <= Worlds.R; x++) {
            BlockState b = at(p.set(x, y, z)).getBlockState(p);
            h[0] = h[0] * 1_000_003 + (y < 0 ? b.isAir() ? 1 : 2 : Block.getId(b));
            h[1] = h[1] * 1_000_003 + light.getLayerListener(LightLayer.SKY).getLightValue(p);
            h[2] = h[2] * 1_000_003 + light.getLayerListener(LightLayer.BLOCK).getLightValue(p);
        }
        return Worlds.text(h);
    }

    @Override
    public LightChunk getChunkForLighting(int x, int z) {
        return chunks.get(ChunkPos.pack(x, z));
    }

    @Override
    public BlockGetter getLevel() {
        return chunks.get(0L);
    }
}
