package com.github.xandergos.terraindiffusionmc.trees.core;

/**
 * Builds the round surface of branches and trunks from their cells ({@link Wood}).
 *
 * <p>Every branch cell has a node: a point near the middle of the cell, pulled towards its parent and its main child
 * so that limbs bend smoothly instead of stepping from cell to cell, and a ring round that point, tilted halfway
 * between the piece of branch below and the piece above. A cell draws the tapering tube from its own ring to its
 * parent's ring; both cells work out the same ring, so tubes join without a gap. A side branch starts inside its
 * parent. A cell reads at most two cells away, which every chunk builder provides.
 *
 * <p>Trunks wider than a block are drawn layer by layer as one tapering prism; each of its sides belongs to the cell
 * its middle lies in, so light and culling are those of the place where the bark is.
 *
 * <p>Not thread safe; use one per thread.
 */
public final class BranchMesh {
    /** The cells round the one being drawn. */
    public interface View {
        /** The wood in a cell ({@link Wood}), 0 for anything else. */
        int wood(int x, int y, int z);

        /** Whether a cell is firm ground (full block that is no wood). */
        boolean solid(int x, int y, int z);

        /** Whether a cell is filled with leaves. */
        default boolean leafy(int x, int y, int z) {
            return false;
        }

        /**
         * Height of the ground's surface over the floor of the cell (x, y, z), under the point (px, pz) of it (blocks; px and
         * pz may lie outside 0..1). This is the only place that says where trunks, roots and shrubs meet the ground: 0 on the
         * game's cubes; a ground drawn in another shape answers here.
         */
        default float ground(int x, int y, int z, float px, float pz) {
            return 0f;
        }

        /** Whether wood is a ribbed cactus stem. */
        default boolean ribbed(int wood) {
            return false;
        }
    }

    /** Receives quads: 4 corners (x, y, z in blocks relative to the cell), texture (0..16), normal, texture kind. */
    public interface Sink {
        void quad(float[] xyz, float[] uv, float nx, float ny, float nz, int texture);
    }

    public static final int BARK = 0, END = 1;
    /** How far trunk bases and roots reach below the top of the ground (blocks). */
    public static final float BURY = 0.5f;

    private static final int MAX_SIDES = 20;
    private static final float[][] COS = new float[MAX_SIDES + 1][], SIN = new float[MAX_SIDES + 1][];

    static {
        for (int n = 3; n <= MAX_SIDES; n++) {
            COS[n] = new float[n];
            SIN[n] = new float[n];
            for (int i = 0; i < n; i++) {
                double a = 2 * Math.PI * (i + 0.5) / n;
                COS[n][i] = (float) Math.cos(a);
                SIN[n][i] = (float) Math.sin(a);
            }
        }
    }

    private static final class Ring {
        float x, y, z, nx, ny, nz, r;
        /** Main child cell. */
        boolean hasMain;
        int mx, my, mz;
        final float[] p = new float[MAX_SIDES * 3];

        void normal(float a, float b, float c) {
            float l = (float) Math.sqrt(a * a + b * b + c * c);
            if (l < 1e-6f) {
                nx = 0;
                ny = 1;
                nz = 0;
            } else {
                nx = a / l;
                ny = b / l;
                nz = c / l;
            }
        }

        /** Corner points of the ring. The start of the ring follows the normal, so neighbours agree on it. */
        void build(int n) {
            build(n, false);
        }

        void build(int n, boolean ribs) {
            // reference: the horizontal x axis for upright pieces, the vertical for lying ones
            float ax, ay, az;
            if (Math.abs(ny) > 0.75f) {
                ax = 1;
                ay = 0;
                az = 0;
            } else {
                ax = 0;
                ay = 1;
                az = 0;
            }
            float d = ax * nx + ay * ny + az * nz;
            float ux = ax - d * nx, uy = ay - d * ny, uz = az - d * nz;
            float l = (float) Math.sqrt(ux * ux + uy * uy + uz * uz);
            ux /= l;
            uy /= l;
            uz /= l;
            float vx = ny * uz - nz * uy, vy = nz * ux - nx * uz, vz = nx * uy - ny * ux;
            float[] c = COS[n], s = SIN[n];
            for (int i = 0; i < n; i++) {
                float rr = ribs && (i & 1) == 1 ? r * 0.8f : r;
                float a = c[i] * rr, b = s[i] * rr;
                p[i * 3] = x + ux * a + vx * b;
                p[i * 3 + 1] = y + uy * a + vy * b;
                p[i * 3 + 2] = z + uz * a + vz * b;
            }
        }
    }

    private final Ring a = new Ring(), b = new Ring(), c = new Ring();
    private final float[] q = new float[12], t = new float[8];
    private boolean ribs;
    private View v;
    private Sink out;
    /**
     * The world with the cell being drawn at (0, 0, 0). All places are worked out from there: floats step by an eighth of a block
     * two million blocks out and by two blocks at the world's border, and stems would come out crooked or torn.
     */
    private static final class Moved implements View {
        View of;
        int x, y, z;

        View to(View view, int cx, int cy, int cz) {
            of = view;
            x = cx;
            y = cy;
            z = cz;
            return this;
        }

        @Override
        public int wood(int px, int py, int pz) {
            return of.wood(x + px, y + py, z + pz);
        }

        @Override
        public boolean solid(int px, int py, int pz) {
            return of.solid(x + px, y + py, z + pz);
        }

        @Override
        public boolean leafy(int px, int py, int pz) {
            return of.leafy(x + px, y + py, z + pz);
        }

        @Override
        public float ground(int cx, int cy, int cz, float px, float pz) {
            return of.ground(x + cx, y + cy, z + cz, px, pz);
        }

        @Override
        public boolean ribbed(int wood) {
            return of.ribbed(wood);
        }
    }

    private final Moved moved = new Moved();

    /** Draws the cell at (x, y, z), which holds wood {@code w}. */
    public void emit(View view, int x, int y, int z, int w, Sink sink) {
        v = moved.to(view, x, y, z);
        out = sink;
        draw(0, 0, 0, w);
    }

    private void draw(int x, int y, int z, int w) {
        switch (Wood.kind(w)) {
            case Wood.BRANCH -> {
                if (Wood.isPalm(w)) palm(x, y, z, w);
                else if (!Wood.isCrown(w) && !buried(x, y, z)) branch(x, y, z, w);
            }
            case Wood.CORE -> trunk(x, y, z, 0, 0, Wood.radius(w));
            case Wood.SHELL -> {
                int dx = Wood.toCoreX(w), dz = Wood.toCoreZ(w);
                int core = v.wood(x + dx, y, z + dz);
                // a shell without its core (seen out of its place): as if it stood at the rim of a middling trunk
                trunk(x + dx, y, z + dz, -dx, -dz, Wood.kind(core) == Wood.CORE ? Wood.radius(core)
                        : Math.max(Math.abs(dx), Math.abs(dz)) > 1 ? 30 : 19);
            }
            default -> {
            }
        }
    }

    /** Sides of a trunk wider than a block. One number for all, or the layers would not meet where the thickness changes. */
    private static final int TRUNK = 16;

    static int sides(int radius) {
        return radius <= 1 ? 3 : radius == 2 ? 4 : radius <= 4 ? 6 : radius <= 6 ? 8 : 10;
    }

    /** Whether leaves and wood close a cell in on all sides, so that nothing of its limb would be seen. */
    private boolean buried(int x, int y, int z) {
        int leaves = 0;
        for (int d = 0; d < 6; d++) {
            int qx = x + (d == 0 ? 1 : d == 1 ? -1 : 0), qy = y + (d == 2 ? 1 : d == 3 ? -1 : 0), qz = z + (d == 4 ? 1 : d == 5 ? -1 : 0);
            if (v.leafy(qx, qy, qz)) leaves++;
            else if (v.wood(qx, qy, qz) == 0) return false;
        }
        return leaves >= 3;
    }

    private int sidesOf(int radius) {
        return !ribs ? sides(radius) : radius >= 5 ? 20 : radius >= 3 ? 16 : 12;
    }

    // ------------------------------------------------------------------ branches

    /** The child that carries the branch on: the thickest, then the straightest. Sets the ring's main child. */
    private void mainChild(int x, int y, int z, int dir, Ring o) {
        int best = main(x, y, z, dir);
        o.hasMain = best >= 0;
        if (best >= 0) {
            o.mx = x + Dirs.DX[best];
            o.my = y + Dirs.DY[best];
            o.mz = z + Dirs.DZ[best];
        }
    }

    /** The step to that child; -1: none. */
    private int main(int x, int y, int z, int dir) {
        int best = -1;
        float bestScore = -1f;
        for (int d = 0; d < Dirs.COUNT; d++) {
            int w = v.wood(x + Dirs.DX[d], y + Dirs.DY[d], z + Dirs.DZ[d]);
            if (w == 0 || Wood.kind(w) != Wood.BRANCH || Wood.isCrown(w) || Dirs.opposite(d) != Wood.dir(w)) continue;
            float straight = -(Dirs.DX[d] * Dirs.DX[dir] + Dirs.DY[d] * Dirs.DY[dir] + Dirs.DZ[d] * Dirs.DZ[dir])
                    / (float) Math.sqrt(len2(d) * len2(dir));
            float score = Wood.radius(w) * 4 + straight + 2f;
            if (score > bestScore) {
                bestScore = score;
                best = d;
            }
        }
        return best;
    }

    private static int len2(int d) {
        return Dirs.DX[d] * Dirs.DX[d] + Dirs.DY[d] * Dirs.DY[d] + Dirs.DZ[d] * Dirs.DZ[d];
    }

    /** Whether a cell is so thick and lies so flat that it can be a fallen stem ({@link FallenStem#THIN}). */
    private static boolean stem(int w) {
        int d = Wood.dir(w);
        return Wood.kind(w) == Wood.BRANCH && Wood.radius(w) >= FallenStem.THIN && !Wood.isPalm(w) && !Wood.isCrown(w) && d >= 0 && (Dirs.DX[d] | Dirs.DZ[d]) != 0;
    }

    private void node(int x, int y, int z, int w, Ring o) {
        int dir = Wood.dir(w);
        int px = x + Dirs.DX[dir], py = y + Dirs.DY[dir], pz = z + Dirs.DZ[dir];
        mainChild(x, y, z, dir, o);
        int pw = v.wood(px, py, pz);
        float cx = x + 0.5f, cy = y + 0.5f, cz = z + 0.5f;
        int r = Wood.radius(w);
        if (o.hasMain) {
            o.normal(o.mx - px, o.my - py, o.mz - pz);
            if (pw != 0) {
                cx = 0.5f * cx + 0.25f * (px + o.mx + 1f);
                cy = 0.5f * cy + 0.25f * (py + o.my + 1f);
                cz = 0.5f * cz + 0.25f * (pz + o.mz + 1f);
            }
        } else {
            o.normal(x - px, y - py, z - pz);
        }
        if (stem(w)) {
            // a lying stem is straight to its very ends: they go on in the line of the two cells before them
            int bx, by, bz;
            if (o.hasMain && pw == 0) {
                int m = v.wood(o.mx, o.my, o.mz), k = main(o.mx, o.my, o.mz, Wood.dir(m));
                if (stem(m) && k >= 0) {
                    bx = o.mx + Dirs.DX[k];
                    by = o.my + Dirs.DY[k];
                    bz = o.mz + Dirs.DZ[k];
                    cx = 0.75f * x + 0.5f * o.mx - 0.25f * bx + 0.5f;
                    cy = 0.75f * y + 0.5f * o.my - 0.25f * by + 0.5f;
                    cz = 0.75f * z + 0.5f * o.mz - 0.25f * bz + 0.5f;
                    o.normal(bx - x, by - y, bz - z);
                }
            } else if (!o.hasMain && stem(pw)) {
                int d = Wood.dir(pw);
                bx = px + Dirs.DX[d];
                by = py + Dirs.DY[d];
                bz = pz + Dirs.DZ[d];
                if (v.wood(bx, by, bz) != 0) {
                    cx = 0.75f * x + 0.5f * px - 0.25f * bx + 0.5f;
                    cy = 0.75f * y + 0.5f * py - 0.25f * by + 0.5f;
                    cz = 0.75f * z + 0.5f * pz - 0.25f * bz + 0.5f;
                    o.normal(x - bx, y - by, z - bz);
                }
            }
        } else if (Dirs.DY[dir] >= 0 && (Dirs.DX[dir] | Dirs.DZ[dir]) != 0 && v.solid(x, y - 1, z)) {
            // roots lie on the ground, not half a block above it
            float up = Math.max(0.35f, Math.min(0.9f, 0.35f + (r - 3) * 0.2f));
            float g = v.ground(x, y, z, cx - x, cz - z);
            cy = g + Math.max(y + r * (0.35f / 16f), cy - 0.5f + r * up / 16f);
        }
        o.x = cx;
        o.y = cy;
        o.z = cz;
        o.r = r / 16f;
    }

    private void branch(int x, int y, int z, int w) {
        int dir = Wood.dir(w), r = Wood.radius(w);
        ribs = v.ribbed(w);
        int n = sidesOf(r), from = n;
        int px = x + Dirs.DX[dir], py = y + Dirs.DY[dir], pz = z + Dirs.DZ[dir];
        node(x, y, z, w, a);
        boolean tip = !a.hasMain;
        float ax = a.x, ay = a.y, az = a.z;
        int pw = v.wood(px, py, pz);
        int pk = Wood.kind(pw);
        if (pw == 0) {
            // the foot: stands on (and a little in) the ground, or is a loose end
            b.x = 0.5f + 0.5f * Dirs.DX[dir];
            b.z = 0.5f + 0.5f * Dirs.DZ[dir];
            b.normal(-Dirs.DX[dir], -Dirs.DY[dir], -Dirs.DZ[dir]);
            if (dir == Dirs.DOWN && v.solid(x, y - 1, z)) {
                b.y = ground(b.x, b.z);
                b.r = a.r * (r >= 3 ? 1.35f : 1.1f);
                // the part in the ground
                c.x = b.x;
                c.z = b.z;
                c.r = b.r * 1.15f;
                c.y = below(b, c.r);
                c.normal(0, 1, 0);
                tube(c, b, n);
            } else {
                b.y = 0.5f + 0.5f * Dirs.DY[dir];
                b.r = a.r;
                if (stem(w)) {
                    float e = 0.5f / Math.max(Math.abs(a.nx), Math.max(Math.abs(a.ny), Math.abs(a.nz)));
                    b.x = a.x - a.nx * e;
                    b.y = a.y - a.ny * e;
                    b.z = a.z - a.nz * e;
                    b.nx = a.nx;
                    b.ny = a.ny;
                    b.nz = a.nz;
                }
                if (dir != Dirs.DOWN && r >= 3) cap(b, n, true);
            }
        } else if (pk == Wood.BRANCH) {
            node(px, py, pz, pw, b);
            int pd = Wood.dir(pw);
            boolean board = Dirs.DY[dir] == 1 || Dirs.DY[dir] == 0 && Wood.kind(v.wood(px + Dirs.DX[pd], py + Dirs.DY[pd], pz + Dirs.DZ[pd])) >= Wood.CORE;
            if (board && r >= 3 && !ribs) plate(x, y, z, px, py, pz, dir, r);
            if (!(b.hasMain && b.mx == x && b.my == y && b.mz == z)) side(ax, ay, az, r);
            else from = sidesOf(Wood.radius(pw));
        } else {
            int cx = px, cz = pz, cw = pw;
            if (pk == Wood.SHELL) {
                cx += Wood.toCoreX(pw);
                cz += Wood.toCoreZ(pw);
                cw = v.wood(cx, py, cz);
            }
            if (pk == Wood.CORE && py == y - 1 && coreNear(px, py + 1, pz) == 0) {
                trunkTop(px, py, pz, Wood.radius(pw), b);
                from = ribs ? n : TRUNK;
            } else {
                b.x = 0.5f * (px + cx) + 0.5f;
                b.z = 0.5f * (pz + cz) + 0.5f;
                b.y = py + 0.5f;
                if (Dirs.DY[dir] >= 0 && r >= 3 && !ribs) plate(x, y, z, px, py, pz, dir, r);
                side(ax, ay, az, r);
            }
        }
        if (tip && !stem(w) && Dirs.DY[dir] >= 0 && (Dirs.DX[dir] | Dirs.DZ[dir]) != 0 && v.solid(x, y - 1, z)) {
            // a root dives into the ground
            tube(b, from, a, n);
            c.x = a.x + a.nx * 0.45f;
            c.z = a.z + a.nz * 0.45f;
            c.y = y + v.ground(x, y, z, c.x - x, c.z - z) - 0.35f;
            c.normal(a.nx, -0.8f, a.nz);
            c.r = a.r * 0.6f;
            tube(a, c, n);
        } else if (tip && ribs) {
            // a cactus ends in a dome
            tube(b, from, a, n);
            float x0 = a.x, y0 = a.y, z0 = a.z, r0 = a.r;
            c.nx = a.nx;
            c.ny = a.ny;
            c.nz = a.nz;
            for (int k = 0; k < 3; k++) {
                float f = k == 0 ? 0.25f : k == 1 ? 0.4f : 0.47f;
                c.x = x0 + a.nx * f;
                c.y = y0 + a.ny * f;
                c.z = z0 + a.nz * f;
                c.r = r0 * (k == 0 ? 0.9f : k == 1 ? 0.62f : 0.28f);
                tube(a, c, n);
                a.x = c.x;
                a.y = c.y;
                a.z = c.z;
                a.r = c.r;
            }
            cap(c, n, false);
        } else if (tip && r >= 3) {
            // a cut or dead end: the tube goes on to the end of its cell and shows the end grain
            tube(b, from, a, n);
            float e = 0.5f / Math.max(Math.abs(a.nx), Math.max(Math.abs(a.ny), Math.abs(a.nz)));
            c.x = a.x + a.nx * e;
            c.y = a.y + a.ny * e;
            c.z = a.z + a.nz * e;
            c.nx = a.nx;
            c.ny = a.ny;
            c.nz = a.nz;
            c.r = a.r;
            if (Wood.isCrown(v.wood(x, y + 1, z))) {
                // the arm of a dragon tree or an aloe reaches up into its rosette
                c.x = lerpTo(a.x, 0.5f + x);
                c.y = y + 0.97f;
                c.z = lerpTo(a.z, 0.5f + z);
                c.normal(a.nx * 0.5f, a.ny + 0.5f, a.nz * 0.5f);
                c.r = a.r * 0.86f;
            }
            tube(a, c, n);
            cap(c, n, false);
        } else if (tip) {
            // a twig runs out thin to the end of its cell, where its leaves begin
            float e = 0.52f / Math.max(Math.abs(a.nx), Math.max(Math.abs(a.ny), Math.abs(a.nz)));
            c.x = a.x + a.nx * e;
            c.y = a.y + a.ny * e;
            c.z = a.z + a.nz * e;
            c.nx = a.nx;
            c.ny = a.ny;
            c.nz = a.nz;
            c.r = a.r * 0.5f;
            tube(b, from, c, n);
        } else {
            tube(b, from, a, n);
        }
    }

    /** Ribs of a root plate that lie over each other: the board between this one and the next below. */
    private void plate(int x, int y, int z, int px, int py, int pz, int dir, int r) {
        int w = v.wood(x, y - 1, z), pw = v.wood(px, py - 1, pz);
        // the outermost ribs stand on the ground: there the board goes down to it, and over a ledge as well
        boolean ends = v.solid(x, y - 1, z);
        if (pw == 0 && !(ends && v.solid(px, py - 1, pz))) return;
        if (ends ? Wood.kind(pw) == Wood.BRANCH && !along(pw, dir) : !along(w, dir)) return;
        float l = (float) Math.sqrt(Dirs.DX[dir] * Dirs.DX[dir] + Dirs.DZ[dir] * Dirs.DZ[dir]);
        if (l < 0.5f) return;
        float sx = Dirs.DZ[dir] / l, sz = -Dirs.DX[dir] / l, h = 0.96f * r / 16f;
        // where the plate bends its boards meet in one edge: across the way it runs at that cell
        float la = (float) Math.sqrt(a.nx * a.nx + a.nz * a.nz), lb = Wood.kind(v.wood(px, py, pz)) == Wood.BRANCH ? (float) Math.sqrt(b.nx * b.nx + b.nz * b.nz) : 0f;
        float ax = la > 0.3f ? -a.nz / la : sx, az = la > 0.3f ? a.nx / la : sz, bx = lb > 0.3f ? -b.nz / lb : sx, bz = lb > 0.3f ? b.nx / lb : sz;
        if (ax * sx + az * sz < 0.5f) {
            ax = sx;
            az = sz;
        }
        if (bx * sx + bz * sz < 0.5f) {
            bx = sx;
            bz = sz;
        }
        for (int side = -1; side <= 1; side += 2) {
            for (int k = 0; k < 4; k++) {
                // out-up, in-up, in-down, out-down, or the other way round
                int c0 = side > 0 ? k : 3 - k;
                boolean in = c0 == 1 || c0 == 2, down = c0 >= 2;
                // the lower edge reaches a little behind the board below, or into the ground
                float back = down && !ends ? 0.95f : 1f;
                q[k * 3] = (in ? b.x + bx * h * side * back : a.x + ax * h * side * back);
                q[k * 3 + 1] = (in ? b.y : a.y) - (!down ? 0f : !ends ? 1.15f : (in ? 1.65f : 0.65f) - Math.min(0f, ground(in ? b.x : a.x, in ? b.z : a.z)));
                q[k * 3 + 2] = (in ? b.z + bz * h * side * back : a.z + az * h * side * back);
                t[k * 2] = in ? 0 : 16;
                t[k * 2 + 1] = down ? 16 : 0;
            }
            float e1x = q[3] - q[0], e1y = q[4] - q[1], e1z = q[5] - q[2], e2x = q[6] - q[3], e2y = q[7] - q[4], e2z = q[8] - q[5];
            float n1x = e1y * e2z - e1z * e2y, n1z = e1x * e2y - e1y * e2x;
            if (n1x * sx * side + n1z * sz * side < 0) {
                // turn the corners round
                for (int c1 = 0; c1 < 3; c1++) {
                    float s1 = q[3 + c1];
                    q[3 + c1] = q[9 + c1];
                    q[9 + c1] = s1;
                }
                float s1 = t[2], s2 = t[3];
                t[2] = t[6];
                t[3] = t[7];
                t[6] = s1;
                t[7] = s2;
            }
            out.quad(q, t, sx * side, 0, sz * side, BARK);
        }
    }

    /** Whether a rib runs about the same way out as the direction given. */
    private static boolean along(int w, int dir) {
        return Wood.kind(w) == Wood.BRANCH && Wood.radius(w) >= 3
                && Dirs.DX[Wood.dir(w)] * Dirs.DX[dir] + Dirs.DZ[Wood.dir(w)] * Dirs.DZ[dir] > 0;
    }

    /** Turns ring b (already at a point inside the parent) into the start of a side branch towards (ax, ay, az). */
    private void side(float ax, float ay, float az, int r) {
        b.normal(ax - b.x, ay - b.y, az - b.z);
        b.r = Math.min(b.r > 0 ? Math.max(b.r, r / 16f) : 1f, r * 1.2f / 16f);
    }

    // ------------------------------------------------------------------ palm stems

    /** The ring in the middle of a cell of a palm stem; its place is smoothed with the cells before and after. */
    private void palmNode(int x, int y, int z, int w, Ring o) {
        int dir = Wood.dir(w), px = x + Dirs.DX[dir], py = y + Dirs.DY[dir], pz = z + Dirs.DZ[dir], pw = v.wood(px, py, pz);
        float cx = x + 0.5f + Wood.offX(w), cz = z + 0.5f + Wood.offZ(w), cy = y + 0.5f;
        float ax = cx, az = cz, bx = cx, bz = cz;
        boolean below = Wood.isPalm(pw);
        if (below) {
            ax = px + 0.5f + Wood.offX(pw);
            az = pz + 0.5f + Wood.offZ(pw);
        }
        o.hasMain = false;
        int most = 0;
        for (int d = 0; d < Dirs.COUNT; d++) {
            if (Dirs.DY[d] != 1) continue;
            int c = v.wood(x + Dirs.DX[d], y + 1, z + Dirs.DZ[d]);
            if (!Wood.isPalm(c) || Dirs.opposite(d) != Wood.dir(c) || Wood.radius(c) <= most) continue;
            most = Wood.radius(c);
            o.hasMain = true;
            o.mx = x + Dirs.DX[d];
            o.my = y + 1;
            o.mz = z + Dirs.DZ[d];
            bx = o.mx + 0.5f + Wood.offX(c);
            bz = o.mz + 0.5f + Wood.offZ(c);
        }
        o.normal(bx - ax, (o.hasMain ? 1 : 0) + (below ? 1 : 0), bz - az);
        o.x = (below && o.hasMain ? 0.5f * cx + 0.25f * (ax + bx) : cx);
        o.z = (below && o.hasMain ? 0.5f * cz + 0.25f * (az + bz) : cz);
        o.y = cy;
        o.r = Wood.radius(w) / 16f;
    }

    private void palm(int x, int y, int z, int w) {
        ribs = false;
        int n = sides(Math.max(3, Wood.radius(w)));
        palmNode(x, y, z, w, a);
        boolean top = !a.hasMain;
        int dir = Wood.dir(w), px = x + Dirs.DX[dir], py = y + Dirs.DY[dir], pz = z + Dirs.DZ[dir], pw = v.wood(px, py, pz);
        if (Wood.isPalm(pw)) {
            palmNode(px, py, pz, pw, b);
            boolean arm = b.hasMain && (b.mx != x || b.my != y || b.mz != z);
            if (arm) b.r = Math.min(b.r, a.r * 1.15f);
            tube(b, arm ? n : sides(Math.max(3, Wood.radius(pw))), a, n);
        } else {
            b.x = a.x - a.nx / Math.max(0.3f, a.ny) * 0.5f;
            b.z = a.z - a.nz / Math.max(0.3f, a.ny) * 0.5f;
            b.y = v.solid(x, y - 1, z) ? ground(b.x, b.z) : 0;
            b.nx = 0;
            b.ny = 1;
            b.nz = 0;
            b.r = a.r * 1.18f;
            tube(b, a, n);
            if (v.solid(x, y - 1, z)) {
                c.x = b.x;
                c.z = b.z;
                c.r = b.r * 1.12f;
                c.y = below(b, c.r);
                c.normal(0, 1, 0);
                tube(c, b, n);
            }
        }
        if (top) {
            // the growing point: hidden in the crown, or the end of a dead stem
            boolean crown = Wood.isCrown(v.wood(x, y + 1, z));
            c.x = a.x + a.nx * 0.45f;
            c.y = a.y + a.ny * 0.45f;
            c.z = a.z + a.nz * 0.45f;
            c.nx = a.nx;
            c.ny = a.ny;
            c.nz = a.nz;
            c.r = a.r * (crown ? 0.8f : 0.95f);
            tube(a, c, n);
            if (!crown) cap(c, n, false);
        }
    }

    /** The ground's surface under a point of the cell being drawn. */
    private float ground(float px, float pz) {
        return v.ground(0, 0, 0, px, pz);
    }

    /** The lower end of a foot of radius r: in the ground, on a slope also at its lower side. */
    private float below(Ring foot, float r) {
        float x = foot.x, z = foot.z;
        float dx = Math.max(0f, foot.y - Math.min(ground(x - r, z), ground(x + r, z)));
        float dz = Math.max(0f, foot.y - Math.min(ground(x, z - r), ground(x, z + r)));
        return foot.y - Math.max(BURY, (float) Math.sqrt(dx * dx + dz * dz) + 0.1f);
    }

    private static float lerpTo(float from, float to) {
        return from + 0.5f * (to - from);
    }

    /**
     * Where the leaves of the crown in the cell at (x, y, z) spring from: the end of the stem below, or the ground.
     * Fills {x, y, z, radius of the stem} relative to the cell.
     */
    public void heart(View view, int cx, int cy, int cz, float[] at) {
        v = moved.to(view, cx, cy, cz);
        int x = 0, y = 0, z = 0;
        int w = v.wood(x, y - 1, z);
        if (Wood.isPalm(w)) {
            palmNode(x, y - 1, z, w, a);
            at[0] = a.x + a.nx * 0.35f;
            at[1] = a.y + a.ny * 0.35f;
            at[2] = a.z + a.nz * 0.35f;
            at[3] = a.r;
        } else if (Wood.kind(w) == Wood.BRANCH && !Wood.isCrown(w)) {
            node(x, y - 1, z, w, a);
            at[0] = lerpTo(a.x, 0.5f);
            at[1] = -0.05f;
            at[2] = lerpTo(a.z, 0.5f);
            at[3] = a.r * 0.86f;
        } else {
            at[0] = at[2] = 0.5f;
            at[1] = 0.02f + ground(0.5f, 0.5f);
            at[3] = 0;
        }
    }

    // ------------------------------------------------------------------ trunks wider than a block

    /** The core one layer away: straight, or shifted by one cell for trunks thin enough to lean. Sets {@link #fx}. */
    private int coreNear(int x, int y, int z) {
        int w = v.wood(x, y, z);
        if (Wood.kind(w) == Wood.CORE) {
            fx = x;
            fz = z;
            return w;
        }
        for (int dz = -1; dz <= 1; dz++) {
            for (int dx = -1; dx <= 1; dx++) {
                w = v.wood(x + dx, y, z + dz);
                if (Wood.kind(w) == Wood.CORE && Wood.radius(w) <= Wood.MAX_LEANING) {
                    fx = x + dx;
                    fz = z + dz;
                    return w;
                }
            }
        }
        return 0;
    }

    private int fx, fz;

    /**
     * The middle of the trunk between the layer at y with its core at (x, z) and the next with its core at (ux, uz):
     * the mean of the two layers below and the two above, so that a leaning trunk bends without steps.
     */
    private void middle(int x, int y, int z, int ux, int uz, Ring o) {
        float sx = x + ux, sz = z + uz;
        int keepX = fx, keepZ = fz, k = 2;
        if (coreNear(x, y - 1, z) != 0) {
            float lx = fx, lz = fz;
            if (coreNear(ux, y + 2, uz) != 0) {
                sx += lx + fx;
                sz += lz + fz;
                k = 4;
            }
        }
        fx = keepX;
        fz = keepZ;
        o.x = sx / k + 0.5f;
        o.z = sz / k + 0.5f;
    }

    /** The ring at the top of a trunk layer whose core is at (x, y, z). Returns false where the trunk ends there. */
    private boolean trunkTop(int x, int y, int z, int r, Ring o) {
        int up = coreNear(x, y + 1, z);
        o.y = y + 1f;
        o.nx = 0;
        o.ny = 1;
        o.nz = 0;
        if (up != 0) {
            middle(x, y, z, fx, fz, o);
            o.r = 0.5f * (r + Wood.radius(up)) / 16f;
            return true;
        }
        mainChild(x, y, z, Dirs.DOWN, c);
        if (c.hasMain && c.my == y + 1) {
            o.x = 0.5f * (x + c.mx) + 0.5f;
            o.z = 0.5f * (z + c.mz) + 0.5f;
            o.r = 0.5f * (r + Wood.radius(v.wood(c.mx, c.my, c.mz))) / 16f;
            return true;
        }
        o.x = x + 0.5f;
        o.z = z + 0.5f;
        o.r = r / 16f;
        return false;
    }

    /** The share of the trunk layer with core (cx, y, cz) that belongs to its cell at (dx, dz). */
    private void trunk(int cx, int y, int cz, int dx, int dz, int r) {
        int n = TRUNK;
        boolean goesOn = trunkTop(cx, y, cz, r, a);
        int below = coreNear(cx, y - 1, cz);
        b.nx = 0;
        b.ny = 1;
        b.nz = 0;
        b.y = 0;
        boolean foot = false;
        if (below != 0) {
            middle(fx, y - 1, fz, cx, cz, b);
            b.r = 0.5f * (r + Wood.radius(below)) / 16f;
        } else {
            b.x = cx + 0.5f;
            b.z = cz + 0.5f;
            foot = v.solid(cx, y - 1, cz);
            b.r = r * (foot ? 1.12f : 1f) / 16f;
        }
        a.build(n);
        b.build(n);
        if (foot) {
            c.x = b.x;
            c.z = b.z;
            c.nx = 0;
            c.ny = 1;
            c.nz = 0;
            c.y = -BURY;
            c.r = b.r * 1.08f;
            c.build(n);
            for (int i = 0; i < n; i++) c.p[i * 3 + 1] += ground(c.p[i * 3], c.p[i * 3 + 2]);
        }
        float midX = cx + 0.5f, midZ = cz + 0.5f;
        for (int i = 0; i < n; i++) {
            int j = (i + 1) % n;
            float mx = (a.p[i * 3] + a.p[j * 3] + b.p[i * 3] + b.p[j * 3]) * 0.25f - midX;
            float mz = (a.p[i * 3 + 2] + a.p[j * 3 + 2] + b.p[i * 3 + 2] + b.p[j * 3 + 2]) * 0.25f - midZ;
            if (!owns(r, mx, mz, dx, dz)) continue;
            sideQuad(b, i, j, a, i, j, i, n, b.r * 16f);
            if (foot) sideQuad(c, i, j, b, i, j, i, n, b.r * 16f);
        }
        if (!goesOn) {
            for (int i = 0; i < n; i += 2) {
                int j = (i + 1) % n, k = (i + 2) % n;
                float mx = (a.p[i * 3] + a.p[k * 3]) * 0.4f - 0.8f * a.x + a.x - midX, mz = (a.p[i * 3 + 2] + a.p[k * 3 + 2]) * 0.4f - 0.8f * a.z + a.z - midZ;
                if (!owns(r, mx, mz, dx, dz)) continue;
                capQuad(a, i, j, k, false);
            }
        }
    }

    /** Whether the piece of trunk surface at (x, z) from the core belongs to the cell (dx, dz) of the disc. */
    private static boolean owns(int r, float x, float z, int dx, int dz) {
        // the cells round a core see it from different origins: ties must fall the same way for all of them
        int ix = (int) Math.floor(x + 0.503f), iz = (int) Math.floor(z + 0.503f);
        ix = Math.max(-2, Math.min(2, ix));
        iz = Math.max(-2, Math.min(2, iz));
        while (!Wood.inDisc(r, ix, iz)) {
            if (Math.abs(ix) > Math.abs(iz) || (Math.abs(ix) == Math.abs(iz) && Math.abs(x) < Math.abs(z) - 0.003f)) ix -= Integer.signum(ix);
            else iz -= Integer.signum(iz);
        }
        return ix == dx && iz == dz;
    }

    // ------------------------------------------------------------------ surfaces

    private void tube(Ring s, Ring e, int n) {
        tube(s, n, e, n);
    }

    /**
     * The tube between two rings, start and end turned against each other as little as possible. The rings may have
     * different numbers of corners: then some of the sides are triangles, and the tube still ends exactly on both.
     */
    private void tube(Ring s, int ns, Ring e, int ne) {
        s.build(ns, ribs);
        e.build(ne, ribs);
        int n = Math.max(ns, ne), shift = 0;
        float best = -Float.MAX_VALUE;
        for (int k = 0; k < ne; k += ribs ? 2 : 1) {
            float dot = 0;
            for (int i = 0; i < n; i += Math.max(1, n / 4)) {
                int g = i * ns / n * 3, j = (i * ne / n + k) % ne * 3;
                dot += (s.p[g] - s.x) * (e.p[j] - e.x) + (s.p[g + 1] - s.y) * (e.p[j + 1] - e.y) + (s.p[g + 2] - s.z) * (e.p[j + 2] - e.z);
            }
            if (dot > best + 1e-6f) {
                best = dot;
                shift = k;
            }
        }
        float w = Math.max(s.r, e.r) * 16f;
        for (int i = 0; i < n; i++) {
            int k = i + 1;
            sideQuad(s, i * ns / n % ns, k * ns / n % ns, e, (i * ne / n + shift) % ne, (k * ne / n + shift) % ne, i, n, w);
        }
    }

    /** Side number {@code side} of {@code n}, between the corners i and j of the start and ei and ej of the end. */
    private void sideQuad(Ring s, int i, int j, Ring e, int ei, int ej, int side, int n, float radius) {
        i *= 3;
        j *= 3;
        ei *= 3;
        ej *= 3;
        // bark: as many sides to one width of the texture as keeps its texels square
        float width = 2f * radius * (float) Math.sin(Math.PI / n);
        int per = Math.max(1, Math.round(16f / Math.max(1f, width)));
        int col = side % per;
        float u0 = 16f * col / per, u1 = 16f * (col + 1) / per;
        float dx = 0.5f * (e.p[ei] + e.p[ej] - s.p[i] - s.p[j]), dy = 0.5f * (e.p[ei + 1] + e.p[ej + 1] - s.p[i + 1] - s.p[j + 1]),
                dz = 0.5f * (e.p[ei + 2] + e.p[ej + 2] - s.p[i + 2] - s.p[j + 2]);
        float v1 = Math.min(16f, 16f * (float) Math.sqrt(dx * dx + dy * dy + dz * dz));
        float wx = 0.5f * (s.p[j] + e.p[ej] - s.p[i] - e.p[ei]), wy = 0.5f * (s.p[j + 1] + e.p[ej + 1] - s.p[i + 1] - e.p[ei + 1]),
                wz = 0.5f * (s.p[j + 2] + e.p[ej + 2] - s.p[i + 2] - e.p[ei + 2]);
        float nx = wy * dz - wz * dy, ny = wz * dx - wx * dz, nz = wx * dy - wy * dx;
        float mx = s.p[i] + s.p[j] + e.p[ei] + e.p[ej] - 2 * (s.x + e.x), my = s.p[i + 1] + s.p[j + 1] + e.p[ei + 1] + e.p[ej + 1] - 2 * (s.y + e.y),
                mz = s.p[i + 2] + s.p[j + 2] + e.p[ei + 2] + e.p[ej + 2] - 2 * (s.z + e.z);
        boolean flip = nx * mx + ny * my + nz * mz < 0;
        float l = (float) Math.sqrt(nx * nx + ny * ny + nz * nz);
        if (l < 1e-9f) return;
        if (flip) l = -l;
        // corners counter-clockwise seen from outside
        if (!flip) {
            put(0, s, i, u0, 16f);
            put(1, s, j, u1, 16f);
            put(2, e, ej, u1, 16f - v1);
            put(3, e, ei, u0, 16f - v1);
        } else {
            put(0, s, j, u1, 16f);
            put(1, s, i, u0, 16f);
            put(2, e, ei, u0, 16f - v1);
            put(3, e, ej, u1, 16f - v1);
        }
        out.quad(q, t, nx / l, ny / l, nz / l, BARK);
    }

    private void put(int k, Ring r, int i, float u, float vv) {
        q[k * 3] = r.p[i];
        q[k * 3 + 1] = r.p[i + 1];
        q[k * 3 + 2] = r.p[i + 2];
        t[k * 2] = u;
        t[k * 2 + 1] = vv;
    }

    private void cap(Ring o, int n, boolean back) {
        o.build(n, ribs);
        for (int i = 0; i < n; i += 2) capQuad(o, i, (i + 1) % n, (i + 2) % n, back);
    }

    /** A piece of end grain: middle and three corners. The texture's rings are fitted to the trunk. */
    private void capQuad(Ring o, int i, int j, int k, boolean back) {
        float s = Math.min(1f, Math.max(0.45f, o.r * 2f));
        int[] ix = back ? new int[]{-1, k, j, i} : new int[]{-1, i, j, k};
        // which way round: the ring runs counter-clockwise about its normal
        for (int c = 0; c < 4; c++) {
            int m = ix[c];
            if (m < 0) {
                q[0] = o.x;
                q[1] = o.y;
                q[2] = o.z;
                t[0] = 8;
                t[1] = 8;
            } else {
                int n = m * 3;
                q[c * 3] = o.p[n];
                q[c * 3 + 1] = o.p[n + 1];
                q[c * 3 + 2] = o.p[n + 2];
                float a = o.r <= 0 ? 0 : 8f * s / o.r;
                // two axes of the ring's own plane
                float dx = o.p[n] - o.x, dy = o.p[n + 1] - o.y, dz = o.p[n + 2] - o.z;
                float uu, vv;
                if (Math.abs(o.ny) > 0.75f) {
                    uu = dx;
                    vv = dz;
                } else if (Math.abs(o.nx) > Math.abs(o.nz)) {
                    uu = dz;
                    vv = dy;
                } else {
                    uu = dx;
                    vv = dy;
                }
                t[c * 2] = clamp(8f + uu * a);
                t[c * 2 + 1] = clamp(8f + vv * a);
            }
        }
        float f = back ? -1 : 1;
        out.quad(q, t, o.nx * f, o.ny * f, o.nz * f, END);
    }

    private static float clamp(float f) {
        return f < 0 ? 0 : Math.min(f, 16f);
    }
}
