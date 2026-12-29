package com.github.xandergos.terraindiffusionmc.worldgen.cave;

import com.github.xandergos.terraindiffusionmc.hydro.HydroNetwork;
import com.github.xandergos.terraindiffusionmc.pipeline.LocalTerrainProvider;
import com.github.xandergos.terraindiffusionmc.pipeline.WorldCaches;
import com.github.xandergos.terraindiffusionmc.world.WorldRock;
import com.github.xandergos.terraindiffusionmc.world.WorldScaleManager;
import com.github.xandergos.terraindiffusionmc.worldgen.RockToday;
import com.github.xandergos.terraindiffusionmc.worldgen.rock.Rocks;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.CancellationException;

/**
 * The caves of the world that is open, region by region ({@link CaveWork}): each region once, on a thread of its own, from the
 * seed and the place alone. So it is the same whether it was made ahead of time or for a chunk that waits.
 */
public final class CaveBook {
    private record Place(int row, int column, int region) {
    }

    private record Cell(CavePlan plan, int world) {
    }

    private static final CaveWork<Place, CaveBlocks> WORK = new CaveWork<>("terrain-diffusion-caves", 48, 200, CaveBook::forWorld);
    /** The land of the last cells, which takes longest. For the thread that makes them alone. */
    private static final Map<Long, Cell> CELLS = WorldCaches.kept(new LinkedHashMap<>());

    static {
        WorldCaches.also(CaveBook.class, "WORK", WORK::clear);
    }

    private CaveBook() {
    }

    private static int size() {
        return HydroNetwork.CELL * WorldScaleManager.getCurrentScale();
    }

    private static Place place(int x, int z) {
        int size = size(), n = CavePlan.along(size), side = size / n, cx = x - corner(x), cz = z - corner(z);
        return new Place(Math.floorDiv(z, size), Math.floorDiv(x, size), cz / side * n + cx / side);
    }

    /**
     * The caves of the region with block column (x, z) of the world, counted from the corner of its cell. Waits until they are
     * made, never makes them on the thread that asks. Not for the thread of the terrain models, which this waits for.
     *
     * @return null if the server stopped, or the world was closed, while waiting
     */
    public static CaveBlocks at(int x, int z) {
        int world = WorldCaches.number();
        return WORK.get(place(x, z), () -> WorldCaches.open(world) && !LocalTerrainProvider.worldDropped());
    }

    /** What keeps off the ways into a region's caves, and the corner of the cell that it counts from. */
    record Ways(CaveWays ways, int x0, int z0) {
    }

    /** As {@link #at}: that of the region with block column (x, z); none where its caves could not be worked out, which is in the log. */
    static Ways ways(int x, int z) {
        CaveBlocks b;
        try {
            b = at(x, z);
        } catch (IllegalStateException e) {
            return new Ways(CaveWays.NOTHING, 0, 0);
        }
        return b == null ? null : new Ways(b.ways(place(x, z).region), corner(x), corner(z));
    }

    /** The caves of the region with block column (x, z) if they are made, else null. Never waits. */
    public static CaveBlocks known(int x, int z) {
        return WORK.known(place(x, z));
    }

    /** Has the caves of the region with block column (x, z) made when nothing more urgent waits. From any thread, never waits. */
    public static void ahead(int x, int z) {
        WORK.ahead(place(x, z));
    }

    /** Along x or z: the block at the corner of the cell that a block of the world lies in. */
    public static int corner(int block) {
        return Math.floorDiv(block, size()) * size();
    }

    /** The land it takes is not made any more once the server stops. */
    private static CaveBlocks forWorld(Place p) {
        CaveBlocks[] out = new CaveBlocks[1];
        LocalTerrainProvider.forWorld(() -> {
            try {
                out[0] = make(p);
            } catch (RuntimeException e) {
                throw e;
            } catch (Exception e) {
                throw new IllegalStateException(e);
            }
        });
        return out[0];
    }

    private static CaveBlocks make(Place p) throws Exception {
        int world = WorldCaches.number(), size = size();
        long key = (long) p.row << 32 | p.column & 0xffffffffL;
        Cell cell;
        synchronized (CELLS) {
            cell = CELLS.remove(key);
            if (cell != null) CELLS.put(key, cell);
        }
        if (cell == null) {
            CaveLand land = CaveLand.of(p.row, p.column);
            long seed = LocalTerrainProvider.getSeed() ^ p.row * 341873128712L ^ p.column * 132897987541L;
            cell = new Cell(new CavePlan(land, CaveRock.of(WorldRock.history() ? Rocks.history() : RockToday.under(land.heights())), CavePlan.mix(seed), CavePlan.MANY), world);
            WorldCaches.put(CELLS, key, cell, world);
            synchronized (CELLS) {
                while (CELLS.size() > 4) CELLS.remove(CELLS.keySet().iterator().next());
            }
        }
        CaveNet net = cell.plan.solve(p.region);
        CaveBlocks blocks = new CaveBlocks(cell.plan, r -> net, new CaveFinished(p.column * size, p.row * size));
        blocks.ready(p.region);
        if (!WorldCaches.open(world)) throw new CancellationException();   // (half of it may be another world's)
        return blocks;
    }
}
