package com.github.xandergos.terraindiffusionmc.world;

import com.github.xandergos.terraindiffusionmc.config.TerrainDiffusionConfig;
import com.github.xandergos.terraindiffusionmc.pipeline.LocalTerrainProvider;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import it.unimi.dsi.fastutil.longs.LongSet;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.dimension.DimensionType;
import net.minecraft.world.level.storage.LevelResource;

import java.util.function.BooleanSupplier;
import java.util.function.Supplier;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The game's searches for a structure that nobody asked for by a command: a cartographer's maps, a dolphin on its way to a
 * wreck, the map in a wreck's chest. They look through up to a hundred rings of places, and at every place of a chunk that is
 * not stored yet they ask our terrain what stands there. The server's thread waited for the terrain models at each of them.
 * While such a search runs, only places are looked at whose chunk is stored or whose terrain is at hand. Where all of it is,
 * the search finds what the game finds. A search may be allowed some new tiles of terrain: it spends them on the nearest
 * places it doesn't know, as the game goes through them from near to far, and passes the rest by.
 *
 * <p>Before the terrain, the game asks the disk for the chunk of every place, and each look at a region file that isn't there
 * makes an empty one. A search that passes most places by would go through all of them, 40,000 for a cartographer's map: it
 * only asks the region files there are.
 */
public final class KnownSearch {
    /** Whoever asks whether a structure can stand in a chunk looks no farther than this many blocks from its middle. */
    private static final int REACH = 64;
    private static final Pattern REGION = Pattern.compile("r\\.(-?\\d{1,8})\\.(-?\\d{1,8})\\.\\w+");
    /** The search that runs on the thread. */
    private static final ThreadLocal<KnownSearch> RUNNING = new ThreadLocal<>();

    /** How many tiles it may still have made. */
    private int newTiles;
    /** The region files of the level, as chunk positions. */
    private final LongSet regions;

    private KnownSearch(int newTiles, LongSet regions) {
        this.newTiles = newTiles;
        this.regions = regions;
    }

    /** What {@code search} finds on known ground; in worlds that are not this mod's, what it finds. */
    public static BlockPos of(ServerLevel level, Supplier<BlockPos> search) {
        return of(level, 0, search);
    }

    /** As {@link #of(ServerLevel, Supplier)}, but the search may have up to {@code newTiles} tiles of terrain made. */
    public static BlockPos of(ServerLevel level, int newTiles, Supplier<BlockPos> search) {
        if (RUNNING.get() != null || !SeaLevelShift.isOurs(level.getChunkSource().getGenerator())) return search.get();
        RUNNING.set(new KnownSearch(newTiles, regionFiles(level)));
        try {
            return search.get();
        } finally {
            RUNNING.remove();
        }
    }

    /**
     * Whether a search is running on this thread and the chunk can't be stored, because the region file it would be in isn't
     * there. (If it is only waiting to be written, the terrain gives the same answer.)
     */
    public static boolean neverStored(ChunkPos chunk) {
        KnownSearch search = RUNNING.get();
        return search != null && !search.regions.contains(ChunkPos.pack(chunk.getRegionX(), chunk.getRegionZ()));
    }

    /**
     * What {@code ask} says of a chunk, or false without asking if the search that is running on this thread passes the
     * chunk by, because more terrain would have to be made for it than the search has left.
     */
    public static boolean ask(int chunkX, int chunkZ, BooleanSupplier ask) {
        KnownSearch search = RUNNING.get();
        int missing = search == null ? 0 : missing(chunkX, chunkZ);
        if (missing == 0) return ask.getAsBoolean();
        if (missing > search.newTiles) return false;
        boolean can = ask.getAsBoolean();
        search.newTiles -= missing - missing(chunkX, chunkZ);   // (most questions need only the tile in the middle)
        return can;
    }

    /** How many tiles that could be asked for a structure in this chunk are not at hand. */
    private static int missing(int chunkX, int chunkZ) {
        int size = TerrainDiffusionConfig.tileSize(), x = (chunkX << 4) + 8, z = (chunkZ << 4) + 8, n = 0;
        for (int tz = Math.floorDiv(z - REACH, size); tz <= Math.floorDiv(z + REACH, size); tz++)
            for (int tx = Math.floorDiv(x - REACH, size); tx <= Math.floorDiv(x + REACH, size); tx++)
                if (LocalTerrainProvider.peekTile(tx * size, tz * size) == null) n++;
        return n;
    }

    /** The regions of the level that have a file ("r.-3.12.mca"; other mods have other endings). */
    private static LongSet regionFiles(ServerLevel level) {
        LongSet found = new LongOpenHashSet();
        String[] names = DimensionType.getStorageFolder(level.dimension(), level.getServer().getWorldPath(LevelResource.ROOT)).resolve("region").toFile().list();
        if (names == null) return found;   // (nothing stored yet)
        for (String name : names) {
            Matcher m = REGION.matcher(name);
            if (m.matches()) found.add(ChunkPos.pack(Integer.parseInt(m.group(1)), Integer.parseInt(m.group(2))));
        }
        return found;
    }
}
