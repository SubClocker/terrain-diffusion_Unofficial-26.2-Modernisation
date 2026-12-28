package com.github.xandergos.terraindiffusionmc.client.ambient;

import java.util.ArrayList;
import java.util.List;

/**
 * A place that can sound: some neighbouring cells of the summaries ({@link ChunkSummary}) of one {@link NatureGroup} taken
 * together. No game classes.
 */
public final class NatureSpot {
    /** Cells whose middles lie this close (blocks) make one place. */
    static final float MERGE = 11f;

    public final NatureGroup group;
    public final long key;
    /** Where it is heard, its middle weighed by what sounds, drawn towards the ear for something wide. */
    public double x, y, z;
    /** Leaf mass, stand of grass, loose ground; for water its sound power ({@link NatureMix#runPower} and so on). */
    public float mass;
    /** Of water, weighed by its power: speed and depth of a river, drop and flow over the lip of a fall, speed and width at a boulder. */
    public float a, b;
    /** The middle itself, and the middles of its cells (blocks). */
    public double midX, midY, midZ;
    public final List<double[]> spots = new ArrayList<>();
    /** About how wide it is (blocks). */
    public float size;

    public NatureSpot(NatureGroup group, long key, double x, double y, double z, float mass) {
        this.group = group;
        this.key = key;
        this.x = midX = x;
        this.y = midY = y;
        this.z = midZ = z;
        this.mass = mass;
    }

    private record Cell(ChunkSummary s, int c, float mass, double x, double y, double z, float score) {
    }

    /** All places around the ear, for each group its best few. */
    public static List<NatureSpot> find(Iterable<ChunkSummary> summaries, double ex, double ey, double ez) {
        List<List<Cell>> cells = new ArrayList<>(NatureGroup.SCANNED);
        for (int g = 0; g < NatureGroup.SCANNED; g++) cells.add(null);
        NatureGroup[] groups = NatureGroup.values();
        for (ChunkSummary s : summaries) {
            if (s.scannedAt < 0) continue;
            for (int c = 0; c < ChunkSummary.CELLS; c++) {
                double nx = Math.max(0, Math.abs(s.cellX(c) + 4 - ex) - 4), nz = Math.max(0, Math.abs(s.cellZ(c) + 4 - ez) - 4), near = nx * nx + nz * nz;
                for (int g = 0; g < NatureGroup.SCANNED; g++) {
                    float w = s.weight(c, g);
                    if (w <= 0f || near > groups[g].reach * groups[g].reach) continue;
                    double x = (s.cx << 4) + (double) s.of(c, g, 1) / w, y = s.of(c, g, 2) / w, z = (s.cz << 4) + (double) s.of(c, g, 3) / w;
                    float d = (float) Math.sqrt((x - ex) * (x - ex) + (y - ey) * (y - ey) + (z - ez) * (z - ez)), reach = groups[g].reach + 6;
                    if (d > reach) continue;
                    if (cells.get(g) == null) cells.set(g, new ArrayList<>());
                    cells.get(g).add(new Cell(s, c, w, x, y, z, w * (1 - d / reach) / (9 + d * d)));
                }
            }
        }
        List<NatureSpot> out = new ArrayList<>();
        for (int g = 0; g < NatureGroup.SCANNED; g++) if (cells.get(g) != null) merge(groups[g], cells.get(g), ex, ey, ez, out);
        return out;
    }

    private static void merge(NatureGroup group, List<Cell> cells, double ex, double ey, double ez, List<NatureSpot> out) {
        cells.sort((p, q) -> Float.compare(q.score, p.score));
        boolean[] used = new boolean[cells.size()];
        int most = group.family.most + 2;
        float merge = group == NatureGroup.BOULDER ? 3f : MERGE;
        for (int i = 0; i < cells.size() && most > 0; i++) {
            if (used[i]) continue;
            Cell seed = cells.get(i);
            double sx = 0, sy = 0, sz = 0, w = 0, a = 0, b = 0;
            int n = 0;
            List<double[]> spots = new ArrayList<>();
            for (int j = i; j < cells.size(); j++) {
                Cell o = cells.get(j);
                if (used[j] || (o.x - seed.x) * (o.x - seed.x) + (o.z - seed.z) * (o.z - seed.z) > merge * merge) continue;
                used[j] = true;
                n++;
                spots.add(new double[]{o.x, o.y, o.z});
                w += o.mass;
                sx += o.x * o.mass;
                sy += o.y * o.mass;
                sz += o.z * o.mass;
                a += o.s.of(o.c, group.ordinal(), 4);
                b += o.s.of(o.c, group.ordinal(), 5);
            }
            NatureSpot k = new NatureSpot(group, seed.s.cellKey(seed.c), sx / w, sy / w, sz / w, (float) w);
            k.a = (float) (a / w);
            k.b = (float) (b / w);
            k.size = group == NatureGroup.BOULDER ? 2f : group == NatureGroup.FALL ? 3f : 6f * (float) Math.sqrt(n);
            k.spots.addAll(spots);
            k.towards(ex, ey, ez);
            out.add(k);
            most--;
        }
    }

    /** Something wide is heard from its near side: by up to half the way nearer, but no nearer than 2 blocks. */
    private void towards(double ex, double ey, double ez) {
        double dx = ex - x, dy = ey - y, dz = ez - z, d = Math.max(1e-3, Math.sqrt(dx * dx + dy * dy + dz * dz));
        double pull = Math.max(0, Math.min(Math.min(0.5, 0.5 * size / d), 1 - 2 / d));
        x += dx * pull;
        y += dy * pull;
        z += dz * pull;
        if (d < 2) {   // right overhead or underfoot
            x = ex - dx / d * 2;
            y = d < 0.1 ? ey + 2 : ey - dy / d * 2;
            z = ez - dz / d * 2;
        }
    }

    public double distance(double ex, double ey, double ez) {
        return Math.sqrt((x - ex) * (x - ex) + (y - ey) * (y - ey) + (z - ez) * (z - ez));
    }
}
