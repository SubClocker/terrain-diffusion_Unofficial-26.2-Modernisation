package com.github.xandergos.terraindiffusionmc.village;

import it.unimi.dsi.fastutil.ints.IntArrayFIFOQueue;
import net.minecraft.core.Direction;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.StairBlock;
import net.minecraft.world.level.block.state.BlockState;

/**
 * What the columns of a plan or of a tile of roads are used for: the kind of each column, its walking level in half
 * blocks, its surface and who it belongs to, together with the {@link Overlay} everything is drawn into. Whoever comes
 * first keeps a column, so the more important things are laid out first. Levels are only written into the overlay at the
 * end ({@link #emit}), once every neighbour is known.
 */
final class Layout {
    static final byte NONE = 0, STREET = 1, SQUARE = 2, PLOT = 3, YARD = 4, GARDEN = 5, FENCE = 6, QUAY = 7, QUAY_EDGE = 8,
            BRIDGE = 9, JETTY = 10, KERB = 11, BANK = 12, VERGE = 13, WALL = 14, THING = 15;

    final Terrain t;
    final byte[] kind;
    /** Walking level in half blocks. */
    final short[] lv;
    final short[] owner;
    /**
     * When a column was taken: 0 with the streets and squares that are there before the first house, else the number of the
     * entry in the settlement's history. {@link #now} stamps the claims.
     */
    final short[] age;
    int now;
    /** Ground that a house, lane or yard still to come will take: nothing lasting is put there. */
    final boolean[] reserved;
    /** Surface block, the half step on it where the level is odd, and what the ground is made up with. */
    final BlockState[] top, half, fill;
    /** 0, or 1 + the 2D index of the way up where the surface block is a stair. */
    final byte[] stair;
    /** Where a street column lies on its street: distance along it and signed distance from its middle. */
    final float[] along, off;
    /** A column at an odd level where nothing shows of the half step ({@link Paving#rows}). */
    final boolean[] flat;
    /** Something stands here. */
    final boolean[] taken;
    /** Part of a house, but people walk through under it. */
    final boolean[] pass;
    final Overlay o;
    /** The trees planted so far; they are drawn last ({@link #emit}). */
    java.util.List<Things.Planting> trees = new java.util.ArrayList<>();
    /** Living trees trained against walls. */
    java.util.List<KeptTree> walls = new java.util.ArrayList<>();
    /** What lay where the beds of trees are now, and what the beds are made of, by the foot of the tree. */
    java.util.Map<Long, BlockState[][]> beds = new java.util.HashMap<>();
    /** Half step of earth and gravel roads. */
    BlockState sill = Blocks.COBBLESTONE_SLAB.defaultBlockState();
    /** Whether every half step without a slab of its own gets that one, whatever its ground. */
    boolean alike;

    Layout(Terrain t) {
        this(t, new Overlay(t));
    }

    private Layout(Terrain t, Overlay o) {
        this.t = t;
        this.o = o;
        int n = t.w * t.h;
        kind = new byte[n];
        lv = new short[n];
        owner = new short[n];
        age = new short[n];
        reserved = new boolean[n];
        stair = new byte[n];
        along = new float[n];
        off = new float[n];
        taken = new boolean[n];
        pass = new boolean[n];
        flat = new boolean[n];
        top = new BlockState[n];
        half = new BlockState[n];
        fill = new BlockState[n];
        java.util.Arrays.fill(owner, (short) -1);
    }

    /** The same layout on a wider piece of ground. */
    Layout on(Terrain b) {
        Layout n = new Layout(b, o);
        o.t = b;
        n.now = now;
        n.sill = sill;
        n.alike = alike;
        n.trees = trees;
        n.walls = walls;
        n.beds = beds;
        for (int z = 0; z < t.h; z++) {
            int from = z * t.w, to = b.i(t.x0, t.z0 + z);
            Object[] a = {kind, lv, owner, age, reserved, stair, along, off, taken, flat, pass, top, half, fill}, c = {n.kind, n.lv, n.owner, n.age, n.reserved, n.stair, n.along, n.off, n.taken, n.flat, n.pass, n.top, n.half, n.fill};
            for (int k = 0; k < a.length; k++) System.arraycopy(a[k], from, c[k], to, t.w);
        }
        return n;
    }

    byte at(int x, int z) {
        return t.in(x, z) ? kind[t.i(x, z)] : NONE;
    }

    void take(int x, int z) {
        if (t.in(x, z)) taken[t.i(x, z)] = true;
    }

    /** Gives a column back that a thing stood on. */
    void leave(int x, int z) {
        if (!t.in(x, z)) return;
        taken[t.i(x, z)] = false;
        if (kind[t.i(x, z)] == THING) kind[t.i(x, z)] = NONE;
    }

    /** How far a column keeps from every trunk that people must walk round, read past or sit by: two free blocks at least. */
    static final int CLEAR = 3;

    /** Whether a trunk stands nearer to a column than {@link #CLEAR}. */
    boolean trunk(int x, int z) {
        return trunk(x, z, CLEAR);
    }

    /** Whether a trunk stands fewer than {@code far} columns away. */
    boolean trunk(int x, int z, int far) {
        for (Things.Planting p : trees) {
            int in = p.thick() ? 1 : 0, dx = Math.max(p.x() - x, x - p.x() - in), dz = Math.max(p.z() - z, z - p.z() - in);
            if (Math.max(dx, dz) < far) return true;
        }
        return false;
    }

    /** Whether nothing that was put up stands nearer than that to a column where a tree is to grow; bushes do not count. */
    boolean alone(int x, int z) {
        for (int dz = 1 - CLEAR; dz < CLEAR; dz++)
            for (int dx = 1 - CLEAR; dx < CLEAR; dx++) {
                int cx = x + dx, cz = z + dz;
                if (!t.in(cx, cz) || !taken[t.i(cx, cz)] || kind[t.i(cx, cz)] == PLOT) continue;
                int y = y(cx, cz);
                for (int v = y; v < y + 2; v++) {
                    BlockState s = o.get(cx, v, cz);
                    if (s != null && s.blocksMotion() && !(s.getBlock() instanceof net.minecraft.world.level.block.LeavesBlock)) return false;
                }
            }
        return true;
    }

    boolean taken(int x, int z) {
        return !t.in(x, z) || taken[t.i(x, z)];
    }

    boolean free(int x, int z) {
        if (!t.in(x, z)) return false;
        int i = t.i(x, z);
        return kind[i] == NONE && t.wy[i] == Terrain.DRY && !reserved[i];
    }

    /** Columns of a country road that runs through the plan but is drawn by itself. */
    final java.util.BitSet road = new java.util.BitSet();

    /** Where wagons go: by column the first block over them that may be filled; null: nowhere. */
    short[] cart;
    static final short NO_CART = Short.MIN_VALUE;
    /** How high a loaded wagon stands. */
    private static final int LOAD = 5;

    /** Keeps the outline of a loaded wagon free of boughs over a way: a block wider on both sides than the way itself, two in tight bends. */
    void carts(Route r) {
        if (cart == null) java.util.Arrays.fill(cart = new short[kind.length], NO_CART);
        for (int i = 0; i < r.n; i++) {
            int a = Math.max(0, i - 4), b = Math.min(r.n - 1, i + 4);
            double turn = b - a < 4 ? 0 : Math.abs(Math.IEEEremainder(r.heading(b) - r.heading(a), 2 * Math.PI)) / Math.max(1, r.s[b] - r.s[a]);
            double half = r.halfAt(i) + (turn > 1 / 12.0 ? 2 : 1);
            int up = (int) Math.ceil(r.y[i] - 0.01) + LOAD, reach = (int) Math.ceil(half);
            for (int z = (int) Math.floor(r.z[i]) - reach; z <= r.z[i] + reach; z++)
                for (int x = (int) Math.floor(r.x[i]) - reach; x <= r.x[i] + reach; x++) {
                    if (!t.in(x, z) || Math.hypot(x + 0.5 - r.x[i], z + 0.5 - r.z[i]) > half) continue;
                    int k = t.i(x, z);
                    if (kind[k] != PLOT && up > cart[k]) cart[k] = (short) up;
                }
        }
    }

    /** The layout as it is now; what is drawn already is shared. */
    Layout copy() {
        Layout n = new Layout(t, o);
        n.now = now;
        n.sill = sill;
        n.alike = alike;
        n.trees = trees;
        n.walls = walls;
        n.beds = beds;
        Object[] a = {kind, lv, owner, age, reserved, stair, along, off, taken, flat, pass, top, half, fill}, c = {n.kind, n.lv, n.owner, n.age, n.reserved, n.stair, n.along, n.off, n.taken, n.flat, n.pass, n.top, n.half, n.fill};
        for (int k = 0; k < a.length; k++) System.arraycopy(a[k], 0, c[k], 0, kind.length);
        return n;
    }

    void clear(int i) {
        kind[i] = NONE;
        owner[i] = -1;
        age[i] = 0;
        stair[i] = 0;
        lv[i] = 0;
        pass[i] = false;
        top[i] = half[i] = fill[i] = null;
    }

    void claim(int x, int z, byte k, int level2, int own) {
        if (!t.in(x, z)) return;
        int i = t.i(x, z);
        if (river(i) && (k == KERB || k == YARD || k == GARDEN || k == FENCE || k == VERGE || k == WALL || k == THING)) return;
        kind[i] = k;
        lv[i] = (short) level2;
        owner[i] = (short) own;
        age[i] = (short) now;
    }

    /** Water of a river, a stream or a lake: it stays as wide as it was, and only bridges, stages and fords stand in it. */
    boolean river(int i) {
        return t.wy[i] != Terrain.DRY && !t.sea[i];
    }

    void surface(int x, int z, BlockState top, BlockState half, BlockState fill) {
        if (!t.in(x, z)) return;
        int i = t.i(x, z);
        if (kind[i] == NONE && river(i)) return;
        this.top[i] = top;
        this.half[i] = half;
        this.fill[i] = fill;
        this.stair[i] = 0;
        this.flat[i] = false;
    }

    /** First free block above the walking surface (a slab counts as a block), the natural ground where nothing is laid. */
    int y(int x, int z) {
        int i = t.near(x, z);
        return kind[i] == NONE ? t.g[i] : (lv[i] + 1) >> 1;
    }

    static boolean walk(byte k) {
        return k == STREET || k == SQUARE || k == QUAY || k == QUAY_EDGE || k == BRIDGE || k == KERB || k == JETTY;
    }

    boolean walkable(int x, int z) {
        return walk(at(x, z));
    }

    /** Whether who walks at a column or beside it has two and a half blocks clear below something that hangs there at {@code y}. */
    boolean clears(int x, int z, int y) {
        for (int c = z - 1; c <= z + 1; c++)
            for (int a = x - 1; a <= x + 1; a++) if (t.in(a, c) && walkable(a, c) && 2 * y < lv[t.i(a, c)] + 5) return false;
        return true;
    }

    /** Neighbouring walking columns of one paved surface differ by half a block at most where neither is a stair or a bridge. */
    void smooth(int rounds) {
        int w = t.w;
        int[] ways = walked();
        for (int r = 0; r < rounds; r++) {
            boolean any = false;
            for (int i : ways) {
                byte k = kind[i];
                if (k != STREET && k != SQUARE && k != KERB || stair[i] != 0) continue;
                boolean moved = false;
                for (int d = 0; d < 4; d++) {
                    int j = d == 0 ? i + 1 : d == 1 ? i - 1 : d == 2 ? i + w : i - w;
                    if (!walk(kind[j]) || stair[j] != 0) continue;
                    // the younger way gives way to the older one
                    if (kind[j] != BRIDGE && (age[j] > age[i] || age[j] == age[i] && owner[j] > owner[i])) continue;
                    int df = lv[i] - lv[j];
                    if (df >= -1 && df <= 1) continue;
                    if (!moved && landing(i)) break;   // (few columns have to move, so only they are asked for it)
                    lv[i] = (short) (lv[j] + (df > 0 ? 1 : -1));
                    moved = any = true;
                }
            }
            if (!any) return;
        }
    }

    /** All columns people walk on but those on the rim of the ground, from the first to the last. They are few, and gone through in many rounds. */
    private int[] walked() {
        int w = t.w, n = 0;
        int[] out = new int[1024];
        for (int i = w; i < kind.length - w; i++) {
            if (!walk(kind[i]) || i % w == 0 || i % w == w - 1) continue;
            if (n == out.length) out = java.util.Arrays.copyOf(out, 2 * n);
            out[n++] = i;
        }
        return java.util.Arrays.copyOf(out, n);
    }

    /**
     * Where ways of different heights lie too close together for {@link #smooth}, each comes half the way to meet the
     * other: the mean of the lowest surface over all of them and the highest one under them that rise by half a block a
     * column. Bridges, quays and the ends of stairs stay as they are. What was even before does not change.
     */
    void even() {
        for (int round = 0; round < 8; round++) {
            meet();
            java.util.BitSet idle = new java.util.BitSet();
            for (int i = t.w; i < kind.length - t.w; i++) if (stair[i] != 0 && !climbs(i)) idle.set(i);
            if (idle.isEmpty()) break;
            for (int i = idle.nextSetBit(0); i >= 0; i = idle.nextSetBit(i + 1)) {
                stair[i] = 0;
                if (alone(i)) lv[i]--;
                if (top[i] != null && top[i].getBlock() instanceof StairBlock) top[i] = Things.whole(top[i]);
            }
        }
        heal();
    }

    /** The column a stair leads up to, seen from the stair. */
    private int up(int i) {
        Direction d = Direction.from2DDataValue(stair[i] - 1);
        return i + d.getStepX() + d.getStepZ() * t.w;
    }

    /** Whether a column is the ground at the head or at the foot of a stair, which it may not leave. */
    private boolean landing(int i) {
        for (int e = 0; e < 4; e++) {
            int j = i + (e == 0 ? 1 : e == 1 ? -1 : e == 2 ? t.w : -t.w);
            if (j < t.w || j >= kind.length - t.w || stair[j] == 0) continue;
            int u = up(j);
            if (u == i && lv[i] == lv[j] || 2 * j - u == i && lv[i] == lv[j] - 2) return true;
        }
        return false;
    }

    /** Whether the ground behind a stair lies no higher than its middle: a half step does as well. */
    private boolean alone(int i) {
        int u = up(i), d = 2 * i - u;
        return walk(kind[u]) && walk(kind[d]) && stair[u] == 0 && stair[d] == 0 && lv[u] == lv[i] - 1 && lv[d] >= lv[i] - 2;
    }

    /**
     * What is still a full step after that, mostly where a flight of stairs meets a road at an angle: the upper column
     * becomes a stair where the ground behind it lies as high, or else goes down by half a block. Before a bridge, which
     * stays as it is, the lower one comes up.
     */
    private void heal() {
        int w = t.w;
        int[] by = {1, -1, w, -w}, ways = walked();
        for (int round = 0; round < 12; round++) {
            boolean any = false;
            for (int i : ways) {
                if (stair[i] != 0) continue;
                boolean mine = kind[i] == STREET || kind[i] == SQUARE || kind[i] == KERB;
                for (int d : by) {
                    int j = i + d;
                    if (!walk(kind[j]) || stair[j] != 0 && up(j) != i && 2 * j - up(j) != i) continue;   // beside a stair one half of it always fits
                    int low = stair[j] == 0 ? lv[j] : up(j) == i ? lv[j] : lv[j] - 1;
                    if (lv[i] - low < 2) continue;
                    if (!mine) {
                        if (stair[j] != 0 || kind[j] != STREET && kind[j] != SQUARE && kind[j] != KERB) continue;
                        lv[j] = (short) (lv[i] - 1);
                        any = true;
                        continue;
                    }
                    int b = i - d;
                    if ((lv[i] & 1) == 0 && lv[i] - low == 2 && walk(kind[b]) && (stair[b] == 0 ? Math.abs(lv[b] - lv[i]) < 2 : up(b) != i && lv[b] <= lv[i] + 2 && 2 * b - up(b) == i)) {
                        Direction to = d == 1 ? Direction.WEST : d == -1 ? Direction.EAST : d == w ? Direction.NORTH : Direction.SOUTH;
                        stair[i] = (byte) (1 + to.get2DDataValue());
                        top[i] = steps(owner[i]).setValue(StairBlock.FACING, to);
                        half[i] = null;
                        flat[i] = false;
                    } else lv[i]--;
                    any = true;
                    break;
                }
            }
            if (!any) return;
        }
    }

    /** The stairs a way is built with. */
    private BlockState steps(int way) {
        for (int i = 0; i < kind.length; i++) if (stair[i] != 0 && owner[i] == way && top[i] != null && top[i].getBlock() instanceof StairBlock) return top[i];
        return Things.stairs(sill);
    }

    /** Whether a stair leads up from and to other ways that it touches; one that does not becomes ground. */
    private boolean climbs(int i) {
        Direction d = Direction.from2DDataValue(stair[i] - 1);
        int up = i + d.getStepX() + d.getStepZ() * t.w, down = 2 * i - up;
        return !alone(i) && (!walk(kind[up]) || owner[up] == owner[i] || (stair[up] == stair[i] ? lv[up] == lv[i] + 2 : Math.abs(lv[up] - lv[i]) <= 1)) && (!walk(kind[down]) || owner[down] == owner[i] || lv[down] >= lv[i] - 2 && lv[down] <= lv[i]);
    }

    private void meet() {
        int w = t.w, n = w * t.h;
        int[] by = {1, -1, w, -w}, ways = walked();
        boolean[] on = new boolean[n], hold = new boolean[n];
        for (int i : ways) {
            if (stair[i] != 0) continue;
            on[i] = true;
            hold[i] = kind[i] != STREET && kind[i] != SQUARE && kind[i] != KERB;
            for (int d : by) hold[i] |= stair[i + d] != 0 && (lv[i] == lv[i + d] || lv[i] == lv[i + d] - 2) || kind[i] == KERB && kind[i + d] == PLOT;   // a doorstep keeps to its house
        }
        short[] over = lv.clone(), under = lv.clone();
        IntArrayFIFOQueue q = new IntArrayFIFOQueue();
        for (int s = -1; s < 2; s += 2) {
            short[] c = s > 0 ? over : under;
            for (int i : ways) if (on[i]) for (int d : by) if (on[i + d] && s * (c[i] - c[i + d]) > 1) q.enqueue(i);
            while (!q.isEmpty()) {
                int i = q.dequeueInt();
                for (int d : by)
                    if (on[i + d] && s * (c[i] - c[i + d]) > 1) {
                        c[i + d] = (short) (c[i] - s);
                        q.enqueue(i + d);
                    }
            }
        }
        boolean any = false;
        for (int i : ways) {
            if (!on[i] || hold[i] || over[i] == under[i]) continue;
            lv[i] = (short) (over[i] + under[i] >> 1);
            any = true;
        }
        if (!any) return;
        for (int s = -1; s < 2; s += 2) {   // what stays bounds the rest
            for (int i : ways) if (on[i] && hold[i]) q.enqueue(i);
            while (!q.isEmpty()) {
                int i = q.dequeueInt();
                for (int d : by)
                    if (on[i + d] && !hold[i + d] && s * (lv[i] - lv[i + d]) > 1) {
                        lv[i + d] = (short) (lv[i] - s);
                        q.enqueue(i + d);
                    }
            }
        }
    }

    /** So far round a street tree five blocks stay free over the paving, for its own boughs and for all others there. */
    private static final int HIGH = 7;
    private boolean[] high;

    /** How many blocks stay free of boughs over a column of a way: three over a kerb, five in reach of a street tree, else four. */
    int open(int i) {
        return kind[i] == KERB ? 3 : high != null && high[i] ? 5 : 4;
    }

    /** Writes the levels and surfaces into the overlay. */
    void emit() {
        high = new boolean[kind.length];
        for (Things.Planting p : trees) if (p.use() == Things.Use.STREET && walk(at(p.x(), p.z())))
            for (int dz = -HIGH; dz <= HIGH; dz++) for (int dx = -HIGH; dx <= HIGH; dx++) if (t.in(p.x() + dx, p.z() + dz)) high[t.i(p.x() + dx, p.z() + dz)] = true;
        for (int z = 0; z < t.h; z++)
            for (int x = 0; x < t.w; x++) {
                int i = z * t.w + x;
                byte k = kind[i];
                int wx = t.x0 + x, wz = t.z0 + z, level = lv[i] >> 1;
                int over = walk(k) || k == JETTY ? (lv[i] + 1 >> 1) + open(i) : NO_CART;
                if (cart != null && cart[i] > over) over = cart[i];
                if (over != NO_CART) o.crown(wx, wz, over);
                if (k == NONE || k == PLOT || k == BRIDGE || k == JETTY || fill[i] == null) continue;
                BlockState s = top[i];
                boolean odd = (lv[i] & 1) != 0;
                BlockState slab = half[i];
                if (odd && slab == null && walk(k) && !flat[i]) {
                    // earth and gravel: level ground, with a stone sill only where the next step goes up
                    boolean up = false;
                    for (int d = 0; d < 4 && !up; d++) {
                        int nx = x + (d == 0 ? 1 : d == 1 ? -1 : 0), nz = z + (d == 2 ? 1 : d == 3 ? -1 : 0);
                        if (nx < 0 || nz < 0 || nx >= t.w || nz >= t.h) continue;
                        int j = nz * t.w + nx;
                        up = walk(kind[j]) && lv[j] > lv[i];
                    }
                    // of clay on earth, of stone on gravel; on a country road all of one kind
                    if (up) slab = alike || s != null && (s.is(Blocks.GRAVEL) || s.isSolidRender() && !s.is(Blocks.COARSE_DIRT) && !s.is(Blocks.PACKED_MUD) && !s.is(Blocks.GRASS_BLOCK)) ? sill : Blocks.MUD_BRICK_SLAB.defaultBlockState();
                }
                if (odd && slab != null && s != null && !s.isSolidRender()) s = Blocks.COARSE_DIRT.defaultBlockState();
                if (stair[i] != 0 && s != null) s = s.hasProperty(StairBlock.FACING) ? s.setValue(StairBlock.FACING, Direction.from2DDataValue(stair[i] - 1)) : s;
                o.column(wx, wz, level, s, fill[i], walk(k) ? 4 : 2);
                if (odd && slab != null) o.soft(wx, level, wz, slab);
            }
        for (Things.Planting p : trees) {
            Things.Planting m = measured(p);
            if (KeptTree.living()) o.tree(KeptTree.of(m, this));
            else o.tree(m);
        }
        for (KeptTree k : walls) o.tree(k);
        walls = new java.util.ArrayList<>();
        trees = new java.util.ArrayList<>();
        beds = new java.util.HashMap<>();
        high = null;
    }

    /** A tree with the room it really has: how far off the next house stands, and whether people pass under it. */
    private Things.Planting measured(Things.Planting p) {
        int R = Things.ROOM, crown = Things.crown(p.kind(), p.old()) + 1, room = R * R;
        boolean pass = false;
        for (int dz = -R; dz <= R; dz++)
            for (int dx = -R; dx <= R; dx++) {
                byte k = at(p.x() + dx, p.z() + dz);
                int d = dx * dx + dz * dz;
                if (k == PLOT) room = Math.min(room, d);
                else if (walk(k) && d <= crown * crown) pass = true;
            }
        return new Things.Planting(p.x(), p.y(), p.z(), p.kind(), p.age(), p.use(), Math.max(1, (int) Math.sqrt(room) - 1), p.use() == Things.Use.STREET && !p.old() ? 5 : pass ? 4 : 2, p.seed());
    }

    // ------------------------------------------------------------------------------------------------- noise

    /** Smooth value noise in [0, 1) with the given wave length. */
    static double noise(double x, double z, double wave, long seed) {
        double fx = x / wave, fz = z / wave;
        int ix = (int) Math.floor(fx), iz = (int) Math.floor(fz);
        double u = fx - ix, v = fz - iz;
        u = u * u * (3 - 2 * u);
        v = v * v * (3 - 2 * v);
        double a = SettlementIndex.unit(SettlementIndex.mix(seed, ix, iz)), b = SettlementIndex.unit(SettlementIndex.mix(seed, ix + 1, iz));
        double c = SettlementIndex.unit(SettlementIndex.mix(seed, ix, iz + 1)), d = SettlementIndex.unit(SettlementIndex.mix(seed, ix + 1, iz + 1));
        return (a + (b - a) * u) * (1 - v) + (c + (d - c) * u) * v;
    }
}
