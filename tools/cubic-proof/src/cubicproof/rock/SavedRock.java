package cubicproof.rock;

import com.github.xandergos.terraindiffusionmc.cubic.SharedSection;
import com.github.xandergos.terraindiffusionmc.cubic.WidePos;
import cubicproof.LightCheck;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.LongArrayTag;
import net.minecraft.nbt.NbtIo;
import net.minecraft.nbt.NumericTag;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LevelHeightAccessor;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.PalettedContainer;
import net.minecraft.world.level.chunk.PalettedContainerFactory;
import net.minecraft.world.level.chunk.storage.RegionFile;
import net.minecraft.world.level.chunk.storage.RegionStorageInfo;
import net.minecraft.world.level.chunk.storage.SerializableChunkData;

import java.nio.file.Path;
import java.util.BitSet;
import java.util.TreeMap;

/** -Dtd.check=savedrock -Dworld=folder: the rock of the second proof as it lies on the disk: is every kept section that nobody changed what belongs there, and what would belong there if the mod took the world for one of another size? */
public final class SavedRock {
    public static void main(String[] a) throws Exception {
        WidePos.on = true;
        LevelHeightAccessor tall = LevelHeightAccessor.create(WidePos.MIN_Y, WidePos.HEIGHT);
        PalettedContainerFactory f = LightCheck.FACTORY;
        var disk = new PalettedContainerFactory(f.blockStatesStrategy(), f.defaultBlockState(), PalettedContainer.codecRW(BlockState.CODEC, f.blockStatesStrategy(), f.defaultBlockState()),
                f.biomeStrategy(), f.defaultBiome(), com.mojang.serialization.MapCodec.<net.minecraft.world.level.chunk.PalettedContainerRO<net.minecraft.core.Holder<net.minecraft.world.level.biome.Biome>>>unit(f::createForBiomes).codec());
        Path folder = Path.of(System.getProperty("world"), "dimensions/minecraft/overworld/region");
        for (String way : System.getProperty("worlds", "30 0").split(";")) {
            Stone.world(Integer.parseInt(way.split(" ")[0]), Integer.parseInt(way.split(" ")[1]));
            int columns = 0, looked = 0, bad = 0;
            TreeMap<Integer, Integer> by = new TreeMap<>();
            for (String s : System.getProperty("columns", "0 0;-4 -4;2 2").split(";")) {
                int x = Integer.parseInt(s.split(" ")[0]), z = Integer.parseInt(s.split(" ")[1]);
                ChunkPos pos = new ChunkPos(x, z);
                CompoundTag t;
                try (RegionFile r = new RegionFile(new RegionStorageInfo("saved", Level.OVERWORLD, "chunk"), folder.resolve("r." + (x >> 5) + "." + (z >> 5) + ".mca"), folder, false); var in = r.getChunkDataInputStream(pos)) {
                    t = NbtIo.read(in);
                }
                var marks = t.getCompoundOrEmpty("fabric:attachments").get("cubicproof:rock");
                long[] m = marks instanceof LongArrayTag l ? l.getAsLongArray() : marks instanceof ListTag l ? l.stream().mapToLong(q -> ((NumericTag) q).longValue()).toArray() : new long[]{0};
                BitSet changed = BitSet.valueOf(java.util.Arrays.copyOfRange(m, 1, 1 + (int) m[0])), kept = BitSet.valueOf(java.util.Arrays.copyOfRange(m, 1 + (int) m[0], m.length));
                columns++;
                for (var d : SerializableChunkData.parse(tall, disk, t).sectionData()) {
                    int i = tall.getSectionIndexFromSectionY(d.y());
                    if (i < 0 || d.chunkSection() == null || !kept.get(i) || changed.get(i)) continue;
                    looked++;
                    if (Stone.is(d.chunkSection(), x, d.y(), z)) continue;
                    bad++;
                    if (Boolean.getBoolean("loud") && bad <= 6) {
                        MadeRock right = Stone.make(f, d.chunkSection(), x, d.y(), z);
                        TreeMap<String, Integer> kinds = new TreeMap<>();
                        String at = null;
                        for (int k = 0; k < 4096; k++) {
                            BlockState o = d.chunkSection().getBlockState(k & 15, k >> 8, k >> 4 & 15), w = right.getBlockState(k & 15, k >> 8, k >> 4 & 15);
                            if (o != w) kinds.merge(o + " for " + w, 1, Integer::sum);
                            if (o != w && at == null) at = (k & 15) + " " + (k >> 8) + " " + (k >> 4 & 15);
                        }
                        System.out.println("[rock]   section " + x + " " + d.y() + " " + z + " (" + d.chunkSection().getClass().getSimpleName() + ", first at " + at + "): " + kinds);
                    }
                    by.merge(Math.floorDiv(d.y(), 10) * 160, 1, Integer::sum);
                }
            }
            System.out.printf("[rock] with scale and sea level %s: %d columns, %d kept sections nobody changed, %d are not what belongs there; by height %s%n", way, columns, looked, bad, by);
        }
    }
}
