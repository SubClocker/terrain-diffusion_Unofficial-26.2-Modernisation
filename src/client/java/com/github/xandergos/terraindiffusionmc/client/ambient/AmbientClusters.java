package com.github.xandergos.terraindiffusionmc.client.ambient;

import java.util.ArrayList;
import java.util.List;

/**
 * Groups the cells of the sea's shore in the chunk summaries into sound sources ({@link NatureSpot} does so for all
 * else): the cell
 * that matters most (its mass, weighted by nearness) seeds a cluster that takes in every cell of
 * the same kind within {@link #MERGE} blocks; then the next, and so on. Pure: no game classes.
 */
public final class AmbientClusters {
    /** Cells within this many blocks of a seed join its cluster. */
    public static final float MERGE = 12f;

    private AmbientClusters() {
    }

    /** A group of cells of one kind of sound: its centroid, its mass and what the kind needs. */
    public static final class Cluster {
        public final AmbientMix.Cat cat;
        /** Key of the seed cell. */
        public final long key;
        public double x, y, z;
        /** Its weight: shore edges. */
        public float mass;
        /** Cells taken in. */
        public int cells;
        /** Sea: sum of water-to-land vectors of the edges. */
        public float nx, nz;
        /** Seed score. */
        public float score;
        /** The middles of its cells. */
        public final List<double[]> spots = new ArrayList<>();

        Cluster(AmbientMix.Cat cat, long key) {
            this.cat = cat;
            this.key = key;
        }

        /** Radius of the area (blocks). */
        public float radius() {
            return (float) Math.sqrt(cells * 64.0) / 2f;
        }
    }

    /** Collected per cell before clustering. */
    private record Cell(long key, double x, double y, double z, float mass, float score, ChunkSummary s, int c) {
    }

    /** Search radius (blocks) per kind. */
    public static float radius(AmbientMix.Cat cat) {
        return cat == AmbientMix.Cat.SURF ? 64f : 0f;
    }

    /** Clusters of one kind around the ear, best first, at most max. */
    public static List<Cluster> build(Iterable<ChunkSummary> summaries, AmbientMix.Cat cat, double ex, double ey, double ez, int max) {
        float radius = radius(cat);
        List<Cell> cells = new ArrayList<>();
        for (ChunkSummary s : summaries) {
            if (s.scannedAt < 0) continue;
            for (int c = 0; c < ChunkSummary.CELLS; c++) {
                Cell cell = cell(s, c, cat, ex, ey, ez, radius);
                if (cell != null) cells.add(cell);
            }
        }
        cells.sort((a, b) -> Float.compare(b.score, a.score));
        boolean[] used = new boolean[cells.size()];
        List<Cluster> out = new ArrayList<>();
        for (int i = 0; i < cells.size() && out.size() < max; i++) {
            if (used[i]) continue;
            Cell seed = cells.get(i);
            Cluster k = new Cluster(cat, seed.key);
            k.score = seed.score;
            double sx = 0, sy = 0, sz = 0;
            for (int j = i; j < cells.size(); j++) {
                if (used[j]) continue;
                Cell o = cells.get(j);
                double dx = o.x - seed.x, dz = o.z - seed.z;
                if (dx * dx + dz * dz > MERGE * MERGE) continue;
                used[j] = true;
                k.cells++;
                k.mass += o.mass;
                k.spots.add(new double[]{o.x, o.y, o.z});
                sx += o.x * o.mass;
                sy += o.y * o.mass;
                sz += o.z * o.mass;
                absorb(k, o.s, o.c);
            }
            if (k.mass <= 0f) continue;
            k.x = sx / k.mass;
            k.y = sy / k.mass;
            k.z = sz / k.mass;
            out.add(k);
        }
        return out;
    }

    private static Cell cell(ChunkSummary s, int c, AmbientMix.Cat cat, double ex, double ey, double ez, float radius) {
        float mass;
        double x, y, z;
        if (cat != AmbientMix.Cat.SURF) return null;
        mass = s.get(c, ChunkSummary.SEA);
        if (mass <= 0f) return null;
        x = (s.cx << 4) + (double) s.get(c, ChunkSummary.SEA_X) / mass;
        y = s.get(c, ChunkSummary.SEA_Y) / mass;
        z = (s.cz << 4) + (double) s.get(c, ChunkSummary.SEA_Z) / mass;
        double dx = x - ex, dy = y - ey, dz = z - ez;
        float d = (float) Math.sqrt(dx * dx + dy * dy + dz * dz);
        if (d > radius) return null;
        float score = mass * AmbientMix.clamp01(1f - d / radius);
        return new Cell(s.cellKey(c), x, y, z, mass, score, s, c);
    }

    private static void absorb(Cluster k, ChunkSummary s, int c) {
        k.nx += s.get(c, ChunkSummary.SEA_NX);
        k.nz += s.get(c, ChunkSummary.SEA_NZ);
    }

    /**
     * Where to put the sound of a cluster: its centroid pulled towards the ear by up to half the
     * way (an area source should not sound like a far point), and at least 2 blocks from the ear.
     *
     * @param out x, y, z
     */
    public static void place(Cluster k, double ex, double ey, double ez, double[] out) {
        double dx = ex - k.x, dy = ey - k.y, dz = ez - k.z;
        double d = Math.sqrt(dx * dx + dy * dy + dz * dz);
        double pull = Math.min(0.5, k.radius() / Math.max(d, 1.0));
        double px = k.x + dx * pull, py = k.y + dy * pull, pz = k.z + dz * pull;
        double rx = px - ex, ry = py - ey, rz = pz - ez;
        double r = Math.sqrt(rx * rx + ry * ry + rz * rz);
        if (r < 2.0) {
            if (r < 1e-3) {
                rx = 0;
                ry = 1;
                rz = 0;
                r = 1;
            }
            px = ex + rx / r * 2.0;
            py = ey + ry / r * 2.0;
            pz = ez + rz / r * 2.0;
        }
        out[0] = px;
        out[1] = py;
        out[2] = pz;
    }
}
