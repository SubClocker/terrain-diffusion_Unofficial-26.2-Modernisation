package com.github.xandergos.terraindiffusionmc.village.building;

import net.minecraft.core.Direction;
import net.minecraft.world.level.block.state.BlockState;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;

import static com.github.xandergos.terraindiffusionmc.village.building.Kit.B;

/**
 * The floor of one room while it is being furnished: which cells are taken, which must stay open (before doors, at the
 * foot and head of stairs), and the rule that everything stays reachable: a piece is only set down when the free cells
 * still hang together and still touch every door, bed and workplace.
 */
final class Room {
    final Kit k;
    final int x0, z0, nx, nz, y, ceiling;
    /** 0 free, 1 taken, 2 must stay free. */
    final byte[][] cell;
    /** Cells that must have a free neighbour (beds, workplaces). */
    private final List<int[]> served = new ArrayList<>();

    /** @param b inner rectangle of the room (floor cells), {@code y} its walking level, {@code ceiling} the first block overhead */
    Room(Kit k, Frame.Box b, int y, int ceiling) {
        this.k = k;
        this.x0 = b.x0();
        this.z0 = b.z0();
        this.nx = b.w();
        this.nz = b.d();
        this.y = y;
        this.ceiling = ceiling;
        this.cell = new byte[nx][nz];
        for (int x = 0; x < nx; x++) for (int z = 0; z < nz; z++) if (!k.free(x0 + x, y, z0 + z) || Kit.full(k.at(x0 + x, y + 1, z0 + z)) || k.at(x0 + x, y + 1, z0 + z).getBlock() instanceof net.minecraft.world.level.block.StairBlock || y > 0 && k.free(x0 + x, y - 1, z0 + z)) cell[x][z] = 1;
    }

    boolean has(int x, int z) { return x >= x0 && z >= z0 && x < x0 + nx && z < z0 + nz; }

    /** Keeps a cell open (world of the building's frame). */
    Room keep(int x, int z) {
        if (has(x, z) && cell[x - x0][z - z0] == 0) cell[x - x0][z - z0] = 2;
        return this;
    }

    void take(int x, int z) { if (has(x, z)) cell[x - x0][z - z0] = 1; }

    boolean free(int x, int z) { return has(x, z) && cell[x - x0][z - z0] == 0; }

    /** Whether the cells may be taken: free, and the rest of the floor stays in one piece. */
    boolean fits(int... xz) {
        if (!closed) { closed = true; pockets(); }
        for (int i = 0; i < xz.length; i += 2) if (!free(xz[i], xz[i + 1])) return false;
        for (int i = 0; i < xz.length; i += 2) cell[xz[i] - x0][xz[i + 1] - z0] = 1;
        boolean ok = whole();
        for (int i = 0; i < xz.length; i += 2) cell[xz[i] - x0][xz[i + 1] - z0] = 0;
        return ok;
    }

    /** Cubic metres people can use before it is furnished. */
    int volume() {
        if (!closed) { closed = true; pockets(); }
        int n = 0;
        for (byte[] c : cell) for (byte b : c) if (b != 1) n++;
        return n * (ceiling - y);
    }

    private boolean closed;

    /** Takes corners that nobody can get to (beside and under a stair) out of the floor, so that they do not count as cut off later. */
    private void pockets() {
        int[][] part = new int[nx][nz];
        int[] size = new int[nx * nz + 2];
        int n = 0, best = 0;
        ArrayDeque<int[]> q = new ArrayDeque<>();
        for (int x = 0; x < nx; x++) for (int z = 0; z < nz; z++) {
            if (cell[x][z] == 1 || part[x][z] != 0) continue;
            part[x][z] = ++n;
            q.add(new int[]{x, z});
            while (!q.isEmpty()) {
                int[] c = q.poll();
                size[n] += cell[c[0]][c[1]] == 2 ? 100 : 1;
                for (Direction d : Frame.SIDES) {
                    int a = c[0] + d.getStepX(), b = c[1] + d.getStepZ();
                    if (a < 0 || b < 0 || a >= nx || b >= nz || cell[a][b] == 1 || part[a][b] != 0) continue;
                    part[a][b] = n;
                    q.add(new int[]{a, b});
                }
            }
            if (size[n] > size[best]) best = n;
        }
        if (n > 1) for (int x = 0; x < nx; x++) for (int z = 0; z < nz; z++) if (part[x][z] != 0 && part[x][z] != best) cell[x][z] = 1;
    }

    private boolean whole() {
        int n = 0, sx = -1, sz = -1;
        for (int x = 0; x < nx; x++) for (int z = 0; z < nz; z++) if (cell[x][z] != 1) { n++; if (sx < 0 || cell[x][z] == 2) { sx = x; sz = z; } }
        if (n == 0) return false;
        boolean[][] seen = new boolean[nx][nz];
        ArrayDeque<int[]> q = new ArrayDeque<>();
        q.add(new int[]{sx, sz});
        seen[sx][sz] = true;
        int m = 0;
        while (!q.isEmpty()) {
            int[] c = q.poll();
            m++;
            for (Direction d : Frame.SIDES) {
                int a = c[0] + d.getStepX(), b = c[1] + d.getStepZ();
                if (a < 0 || b < 0 || a >= nx || b >= nz || seen[a][b] || cell[a][b] == 1) continue;
                seen[a][b] = true;
                q.add(new int[]{a, b});
            }
        }
        if (m != n) return false;
        for (int[] s : served) if (!open(s)) return false;
        return true;
    }

    /** Whether one side of a thing in use is free. */
    private boolean open(int[] s) {
        for (Direction d : Frame.SIDES) {
            int a = s[0] - x0 + d.getStepX(), b = s[1] - z0 + d.getStepZ();
            if (a >= 0 && b >= 0 && a < nx && b < nz && cell[a][b] != 1) return true;
        }
        return false;
    }

    /** Things people walk up to and use. */
    private static final java.util.Set<net.minecraft.world.level.block.Block> USED = java.util.Set.copyOf(java.util.stream.Stream.of("loom", "composter", "brewing_stand", "smoker", "blast_furnace", "furnace",
            "grindstone", "smithing_table", "cartography_table", "fletching_table", "stonecutter", "lectern", "crafting_table", "chest").map(n -> Kit.B(n).getBlock()).toList());

    /** Sets one block on the floor when the room stays walkable. */
    boolean put(int x, int z, BlockState s) {
        if (!fits(x, z)) return false;
        if (USED.contains(s.getBlock())) {
            boolean side = false;
            for (Direction d : Frame.SIDES) { int a = x + d.getStepX(), b = z + d.getStepZ(); side |= has(a, b) && cell[a - x0][b - z0] != 1; }
            if (!side) return false;
            served.add(new int[]{x, z});
        }
        k.set(x, y, z, s);
        take(x, z);
        return true;
    }

    /** Sets something people walk up to (a vat, a trough): one side of it stays free. */
    boolean use(int x, int z, BlockState s) {
        if (!fits(x, z)) return false;
        for (Direction d : Frame.SIDES) {
            int a = x + d.getStepX(), b = z + d.getStepZ();
            if (!has(a, b) || cell[a - x0][b - z0] == 1) continue;
            served.add(new int[]{x, z});
            k.set(x, y, z, s);
            take(x, z);
            return true;
        }
        return false;
    }

    /** A block on top of something already standing. */
    void on(int x, int z, BlockState s) { if (k.free(x, y + 1, z)) k.set(x, y + 1, z, s); }

    /** A workplace: a villager stands beside it. */
    boolean job(int x, int z, BlockState s, String profession) {
        if (!fits(x, z)) return false;
        for (Direction d : Frame.SIDES) {
            int a = x + d.getStepX(), b = z + d.getStepZ();
            if (has(a, b) && cell[a - x0][b - z0] != 1) {
                take(x, z);
                served.add(new int[]{x, z});
                cell[a - x0][b - z0] = 2;
                k.job(x, y, z, s, profession, a, b);
                return true;
            }
        }
        return false;
    }

    /** A bed, head towards {@code head}. */
    boolean bed(int x, int z, Direction head) { return bed(x, z, head, true); }

    /** The same; {@code foot}: every bed's foot is to be reached as well, not the pillow alone, from beside which a villager lies down. */
    private boolean bed(int x, int z, Direction head, boolean foot) {
        int hx = x + head.getStepX(), hz = z + head.getStepZ();
        List<int[]> before = List.copyOf(served);
        if (!foot) served.removeIf(s -> s.length > 2);
        boolean ok = fits(x, z, hx, hz);
        if (ok) {
            take(x, z);
            take(hx, hz);
            if (foot) served.add(new int[]{x, z, 1});   // (three numbers: a foot)
            served.add(new int[]{hx, hz});
            ok = whole();
            if (!ok) {
                cell[x - x0][z - z0] = 0;
                cell[hx - x0][hz - z0] = 0;
            }
        }
        if (!ok) {
            served.clear();
            served.addAll(before);
            return false;
        }
        if (!foot) for (int[] s : before) if (s.length > 2 && open(s)) served.add(s);
        k.bed(x, y, z, head);
        return true;
    }

    /** Beds along the walls, the corners farthest from the kept cells first; returns how many found room. */
    int beds(int n) {
        int done = 0;
        List<int[]> spots = new ArrayList<>();
        for (int x = x0; x < x0 + nx; x++)
            for (int z = z0; z < z0 + nz; z++)
                for (Direction d : Frame.SIDES) {
                    int hx = x + d.getStepX(), hz = z + d.getStepZ();
                    if (!has(hx, hz)) continue;
                    boolean headWall = !has(hx + d.getStepX(), hz + d.getStepZ());
                    boolean side = !has(x + d.getClockWise().getStepX(), z + d.getClockWise().getStepZ()) || !has(x + d.getCounterClockWise().getStepX(), z + d.getCounterClockWise().getStepZ());
                    int far = 99;
                    for (int a = 0; a < nx; a++) for (int b = 0; b < nz; b++) if (cell[a][b] == 2) far = Math.min(far, Math.abs(a + x0 - x) + Math.abs(b + z0 - z));
                    spots.add(new int[]{x, z, d.get2DDataValue(), Math.min(far, 6) * 2 + (side ? 5 : 0) - (headWall ? 0 : 100)});
                }
        spots.sort((a, b) -> b[3] - a[3]);
        // where the room is too narrow for all: beds foot to foot, or with the pillow towards the room
        for (int pass = 0; pass < 2; pass++) for (int[] s : spots) {
            if (done >= n) break;
            if ((pass > 0 || s[3] > -50) && bed(s[0], s[1], Direction.from2DDataValue(s[2]), pass == 0)) done++;
        }
        return done;
    }

    /** A free cell along a wall ({@code out} = towards the wall), or null; tries them in the building's random order. */
    int[] wallSpot(Direction out) {
        List<int[]> l = new ArrayList<>();
        for (int x = x0; x < x0 + nx; x++)
            for (int z = z0; z < z0 + nz; z++)
                if (free(x, z) && !has(x + out.getStepX(), z + out.getStepZ()) && fits(x, z)) l.add(new int[]{x, z});
        return l.isEmpty() ? null : l.get(k.r.nextInt(l.size()));
    }

    /** Sets a piece against a wall, turned into the room. */
    boolean against(Direction wall, BlockState s) {
        int[] c = wallSpot(wall);
        return c != null && put(c[0], c[1], Kit.facing(s, wall.getOpposite()));
    }

    /** The same against any wall that has room. */
    boolean anywhere(BlockState s) {
        int o = k.r.nextInt(4);
        for (int i = 0; i < 4; i++) if (against(Frame.SIDES[(o + i) & 3], s)) return true;
        return false;
    }

    /** A carpet over the free middle of the room. */
    void rug(BlockState carpet, int margin) {
        for (int x = margin; x < nx - margin; x++)
            for (int z = margin; z < nz - margin; z++) if (cell[x][z] != 1 && k.free(x0 + x, y, z0 + z)) k.set(x0 + x, y, z0 + z, carpet);
    }

    /** Hanging lamp near the middle, on a chain when the room is high. */
    void lamp() {
        lamp(x0 + nx / 2, z0 + nz / 2);
    }

    void lamp(int x, int z) {
        int c = ceiling;
        while (c > y + 3 && !k.free(x, c - 1, z)) c--;   // a loft boarded lower than the walls are high
        if (!k.free(x, y + 2, z)) { anywhere(B("lantern")); return; }   // too low to hang one
        if (!k.free(x, c - 1, z)) return;
        int ly = Math.max(y + 2, c - 1);
        if (!k.free(x, ly, z)) return;
        k.set(x, ly, z, Kit.hanging(B("lantern")));
        for (int yy = ly + 1; yy < c; yy++) k.set(x, yy, z, B("iron_chain"));
        int vault = c;   // no ceiling but a dome or a vault above: a longer chain
        while (vault < c + 9 && k.free(x, vault, z)) vault++;
        if (vault < c + 9) for (int yy = Math.max(c, ly + 1); yy < vault; yy++) k.set(x, yy, z, B("iron_chain"));
    }
}
