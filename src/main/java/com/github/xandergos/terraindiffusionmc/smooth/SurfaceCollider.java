package com.github.xandergos.terraindiffusionmc.smooth;

import org.joml.Vector3f;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.state.BlockState;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;

/**
 * The smooth ground near a moving box: its faces, and how far the box can go before it meets them.
 *
 * <p>The game moves boxes along one axis at a time. For one axis the first contact of a box and a
 * triangle is exact and cheap: cut the triangle to the box's cross-section and take its nearest point.
 *
 * <p>Near the ground a box counts as narrower: half its width at the bottom (the foot), all of it from a
 * little higher up. A player then stands close to a slope in place of floating on the box's uphill edge.
 */
public final class SurfaceCollider {
    /** Slack for boxes that touch the ground. */
    static final double SLACK = 1.0e-6;
    /** The steepest ground to walk up: this much up per block along. */
    public static final double STEEPEST = 1.75;
    /** How high those step who can step at all, on the surface: the steps that rock keeps are higher than the game's own. */
    public static final float STEP = 0.8f;
    /** How far ahead to look whether a steep face is only a low ledge. */
    private static final double LEDGE = 0.5;
    /** How far ahead to look whether it is one step of a slope of rock, which keeps its steps, and how high the ground may be there. */
    private static final double STAIR = 1, STAIR_HIGH = 1.25;
    /** The same as the upward part of the ground's direction. */
    private static final double FLATTEST = 1 / Math.sqrt(1 + STEEPEST * STEEPEST);
    /** Corners of the faces down, up, north, south, west, east, seen from outside against the clock. */
    static final byte[][] FACES = {
            {0, 0, 1, 0, 0, 0, 1, 0, 0, 1, 0, 1}, {0, 1, 0, 0, 1, 1, 1, 1, 1, 1, 1, 0}, {1, 1, 0, 1, 0, 0, 0, 0, 0, 0, 1, 0},
            {0, 1, 1, 0, 0, 1, 1, 0, 1, 1, 1, 1}, {0, 1, 0, 0, 0, 0, 0, 0, 1, 0, 1, 1}, {1, 1, 1, 1, 0, 1, 1, 0, 0, 1, 1, 0}};
    static final int[] SX = {0, 0, 0, 0, -1, 1}, SY = {-1, 1, 0, 0, 0, 0}, SZ = {0, 0, -1, 1, 0, 0};

    /** Where the coordinates of the faces start: whole blocks, so that they are exact as floats. */
    private final int ox, oy, oz;
    /** Twelve coordinates per face. The two triangles are 0 1 2 and 0 2 3. */
    private float[] at = new float[12 * 16];
    /** The block of a face, from the origin: x, y, z in 8 bits each, then the side. */
    private int[] owner = new int[16];
    private int count;

    // results of the last cut
    private final double[] poly = new double[3 * 10], next = new double[3 * 10];
    private double low, high;
    private double riseNormal;
    private double sunk;
    private int hit;

    /** For one that is kept: what it holds the faces of, and since when. */
    private @Nullable SurfaceStore store;
    private int version;
    private boolean any;
    /** Whether the ground is another one than at the last look, so that the box may be in it. */
    boolean changed;
    /** What is left of the way out of the ground for the one whose surroundings these are. */
    final double[] rest = new double[3];
    /** Whether nothing else is there to bump into: 1 yes, -1 no, 0 not known yet. */
    private int alone;
    private double fromX, fromY, fromZ, toX, toY, toZ;

    private SurfaceCollider(int x, int y, int z) {
        ox = x;
        oy = y;
        oz = z;
    }

    /**
     * Collects the faces of the ground that a box within these bounds can touch, of all blocks that are
     * no longer cubes. Null if there are none.
     */
    public static SurfaceCollider near(SurfaceView view, double minX, double minY, double minZ, double maxX, double maxY, double maxZ) {
        return near(view, minX, minY, minZ, maxX, maxY, maxZ, false);
    }

    /** @param snow whether the snow on the ground lifts its faces */
    public static SurfaceCollider near(SurfaceView view, double minX, double minY, double minZ, double maxX, double maxY, double maxZ, boolean snow) {
        // faces reach half a block out of their block, and up to two blocks more with snow on them
        int x0 = floor(minX - 0.5), y0 = floor(minY - (snow ? 2.4 : 0.5)), z0 = floor(minZ - 0.5);
        int x1 = floor(maxX + 0.5), y1 = floor(maxY + 0.5), z1 = floor(maxZ + 0.5);
        if (view instanceof SurfaceStore store && !store.anyShaped(x0, y0, z0, x1, y1, z1)) {
            return null;
        }
        SurfaceCollider c = gather(view, x0, y0, z0, x1, y1, z1, minX, minY, minZ, maxX, maxY, maxZ, snow);
        return c.count == 0 ? null : c;
    }

    private static SurfaceCollider gather(SurfaceView view, int x0, int y0, int z0, int x1, int y1, int z1,
                                          double minX, double minY, double minZ, double maxX, double maxY, double maxZ, boolean snow) {
        SurfaceCollider c = new SurfaceCollider(x0, y0, z0);
        float ax = (float) (minX - x0 - SLACK), ay = (float) (minY - y0 - SLACK), az = (float) (minZ - z0 - SLACK);
        float bx = (float) (maxX - x0 + SLACK), by = (float) (maxY - y0 + SLACK), bz = (float) (maxZ - z0 + SLACK);
        view.each(x0, y0, z0, x1, y1, z1, (x, y, z, open) -> {
            for (; open != 0; open &= open - 1) {
                int side = Integer.numberOfTrailingZeros(open);
                c.add(view, x, y, z, side, snow && side != 0 && view.snowy(x, y, z));
                int o = 12 * (c.count - 1);
                if (c.outside(o, ax, bx) || c.outside(o + 1, ay, by) || c.outside(o + 2, az, bz)) {
                    c.count--;
                }
            }
        });
        return c;
    }

    /** The ground with its snow within these bounds, to be kept as long as {@link #holds} says so. */
    static SurfaceCollider keep(SurfaceStore store, double minX, double minY, double minZ, double maxX, double maxY, double maxZ) {
        int x0 = floor(minX - 0.5), y0 = floor(minY - store.reach(minX, minY, minZ, maxX, maxZ)), z0 = floor(minZ - 0.5);
        int x1 = floor(maxX + 0.5), y1 = floor(maxY + 0.5), z1 = floor(maxZ + 0.5);
        boolean any = store.anyShaped(x0, y0, z0, x1, y1, z1);
        SurfaceCollider c = any ? gather(store, x0, y0, z0, x1, y1, z1, minX, minY, minZ, maxX, maxY, maxZ, true) : new SurfaceCollider(0, 0, 0);
        c.any = any;
        c.store = store;
        c.version = store.version();
        c.fromX = minX;
        c.fromY = minY;
        c.fromZ = minZ;
        c.toX = maxX;
        c.toY = maxY;
        c.toZ = maxZ;
        return c;
    }

    /** Whether the ground may have changed since that one was gathered. */
    boolean newer(@Nullable SurfaceCollider than) {
        return than == null || than.version != version || than.store != store;
    }

    /** Whether there is ground here that is no longer a cube, be its faces near enough or not. */
    boolean any() {
        return any;
    }

    /**
     * Whether the surface is all that a block can put in the way here: no cubes but those it covers, no fence, no crown.
     * Looked up once, for one that is kept.
     */
    boolean alone(BlockGetter level) {
        if (alone == 0) {
            alone = store != null && onlySurface(level) ? 1 : -1;
        }
        return alone > 0;
    }

    private boolean onlySurface(BlockGetter level) {
        BlockPos.MutableBlockPos at = new BlockPos.MutableBlockPos();
        // a fence reaches half a block out of its own
        for (int y = floor(fromY) - 1, y1 = floor(toY); y <= y1; y++) {
            for (int z = floor(fromZ), z1 = floor(toZ); z <= z1; z++) {
                for (int x = floor(fromX), x1 = floor(toX); x <= x1; x++) {
                    BlockState state = level.getBlockState(at.set(x, y, z));
                    if (state.isAir()) {
                        continue;
                    }
                    int bits = SmoothRules.bits(state);
                    if ((bits & SmoothCells.SOLID) != 0) {
                        if ((bits & SmoothCells.SOFT) != 0 || store.open(x, y, z) < 0 && shows(x, y, z)) {
                            return false;
                        }
                    } else if ((bits & (SmoothCells.PINS | SmoothCells.LEAF)) != 0
                            || !SmoothWalk.gone(store, state, at) && !state.getCollisionShape(level, at).isEmpty()) {
                        return false;
                    }
                }
            }
        }
        return true;
    }

    /** Whether a full block has a side that no other full block covers. */
    private boolean shows(int x, int y, int z) {
        for (int side = 0; side < 6; side++) {
            if ((store.cell(x + SX[side], y + SY[side], z + SZ[side]) & (SmoothCells.SOLID | SmoothCells.SOFT)) != SmoothCells.SOLID) {
                return true;
            }
        }
        return false;
    }

    /** Whether these are still all faces within a box. */
    boolean holds(SurfaceStore of, double minX, double minY, double minZ, double maxX, double maxY, double maxZ) {
        return store == of && version == of.version() && minX >= fromX && minY >= fromY && minZ >= fromZ && maxX <= toX && maxY <= toY && maxZ <= toZ;
    }

    /**
     * @param snow whether the snow lifts the corners. With a side it lifts the upper edge as high as what lies on the block, the
     *             lower one as high as what lies in front of it; where that is more, the side is upside down and faces the block,
     *             as the rim of the deeper snow does
     */
    private void add(SurfaceView view, int x, int y, int z, int side, boolean snow) {
        if (count == owner.length) {
            owner = Arrays.copyOf(owner, 2 * count);
            at = Arrays.copyOf(at, 24 * count);
        }
        byte[] f = FACES[side];
        int o = 12 * count;
        for (int i = 0; i < 12; i += 3) {
            int cx = x + f[i], cy = y + f[i + 1], cz = z + f[i + 2], move = view.corner(cx, cy, cz);
            at[o + i] = cx - ox + SurfaceView.moveX(move);
            at[o + i + 1] = cy - oy + SurfaceView.moveY(move) + (snow ? view.snow(cx, cy, cz) : 0);
            at[o + i + 2] = cz - oz + SurfaceView.moveZ(move);
        }
        if (span(o, 3, 9) < span(o, 0, 6)) {
            // folded along the shorter diagonal, as it is drawn
            float a = at[o], b = at[o + 1], c = at[o + 2];
            System.arraycopy(at, o + 3, at, o, 9);
            at[o + 9] = a;
            at[o + 10] = b;
            at[o + 11] = c;
        }
        owner[count++] = x - ox | y - oy << 8 | z - oz << 16 | side << 24;
    }

    private float span(int o, int a, int b) {
        float x = at[o + a] - at[o + b], y = at[o + a + 1] - at[o + b + 1], z = at[o + a + 2] - at[o + b + 2];
        return x * x + y * y + z * z;
    }

    /** How deep the box was in the ground at the last {@link #slide} towards it. */
    double sunk() {
        return sunk;
    }

    /** Takes a block. */
    @FunctionalInterface
    interface Block {
        void at(int x, int y, int z);
    }

    /** Hands over the blocks that the faces belong to, each once. */
    void blocks(Block to) {
        for (int f = 0; f < count; f++) {
            // the faces of a block follow each other
            if (f == 0 || (owner[f] & 0xFFFFFF) != (owner[f - 1] & 0xFFFFFF)) {
                to.at(ownerX(f), ownerY(f), ownerZ(f));
            }
        }
    }

    int ownerX(int f) {
        return ox + (owner[f] & 255);
    }

    int ownerY(int f) {
        return oy + (owner[f] >> 8 & 255);
    }

    int ownerZ(int f) {
        return oz + (owner[f] >> 16 & 255);
    }

    /** The side of its block that a face is, by the ordinal of the direction. */
    int side(int f) {
        return owner[f] >>> 24;
    }

    /** The face that carries what stands at (x, y, z): the one facing up there nearest to y, or else one of the nearest block. */
    int under(double x, double y, double z) {
        if (!Double.isNaN(top(x, y, z, 1, null))) {
            return hit;
        }
        int best = 0;
        double away = Double.POSITIVE_INFINITY;
        for (int f = 0; f < count; f++) {
            double a = ownerX(f) + 0.5 - x, b = ownerY(f) + 1 - y, c = ownerZ(f) + 0.5 - z, d = a * a + b * b + c * c;
            if (d < away) {
                away = d;
                best = f;
            }
        }
        return best;
    }

    /** The block of that face. */
    public BlockPos carrier(double x, double y, double z) {
        int f = under(x, y, z);
        return new BlockPos(ownerX(f), ownerY(f), ownerZ(f));
    }

    /**
     * Where a ray meets the ground from outside: the part of the way from the first point to the second, above 1 if it does not.
     * The face is then {@link #hit}.
     */
    double ray(double fx, double fy, double fz, double tx, double ty, double tz) {
        double px = fx - ox, py = fy - oy, pz = fz - oz, dx = tx - fx, dy = ty - fy, dz = tz - fz, best = 2;
        for (int f = 0; f < count; f++) {
            int o = 12 * f;
            for (int t = 3; t < 9; t += 3) {
                double ux = at[o + t] - at[o], uy = at[o + t + 1] - at[o + 1], uz = at[o + t + 2] - at[o + 2];
                double vx = at[o + t + 3] - at[o], vy = at[o + t + 4] - at[o + 1], vz = at[o + t + 5] - at[o + 2];
                double nx = uy * vz - uz * vy, ny = uz * vx - ux * vz, nz = ux * vy - uy * vx, against = nx * dx + ny * dy + nz * dz;
                if (against >= -1.0e-12) {
                    continue;
                }
                double qx = px - at[o], qy = py - at[o + 1], qz = pz - at[o + 2];
                double way = -(nx * qx + ny * qy + nz * qz) / against;
                if (way < 0 || way > 1 || way >= best) {
                    continue;
                }
                double cx = qx + way * dx, cy = qy + way * dy, cz = qz + way * dz, n = nx * nx + ny * ny + nz * nz;
                // the parts of u and v that lead to the point in the triangle's plane
                double a = (nx * (cy * vz - cz * vy) + ny * (cz * vx - cx * vz) + nz * (cx * vy - cy * vx)) / n;
                double b = (nx * (uy * cz - uz * cy) + ny * (uz * cx - ux * cz) + nz * (ux * cy - uy * cx)) / n;
                if (a >= -SLACK && b >= -SLACK && a + b <= 1 + SLACK) {
                    best = way;
                    hit = f;
                }
            }
        }
        return best;
    }

    /** The face found last by {@link #under}, {@link #ray} or {@link #top}. */
    int hit() {
        return hit;
    }

    /** How many faces there are. */
    public int faces() {
        return count;
    }

    /** How high up a box is narrower. */
    static double lift(double width, double height) {
        return Math.min(height / 4, width / 2);
    }

    /**
     * How far a box gets along an axis (0 to 2) of the way {@code by}. A box that already is in the
     * ground does not sink deeper.
     */
    public double slide(int axis, double minX, double minY, double minZ, double maxX, double maxY, double maxZ, double by) {
        sunk = 0;
        if (count == 0 || Math.abs(by) < 1.0e-7) {
            return count == 0 ? by : 0;
        }
        double x0 = minX - ox, y0 = minY - oy, z0 = minZ - oz, x1 = maxX - ox, y1 = maxY - oy, z1 = maxZ - oz;
        double wx = (x1 - x0) / 4, wz = (z1 - z0) / 4, lift = lift(Math.min(x1 - x0, z1 - z0), y1 - y0);
        if (axis != 1) {
            by = slideBox(axis, x0 + wx, y0, z0 + wz, x1 - wx, y0 + lift, z1 - wz, by);
        } else if (by < 0) {
            by = slideBox(axis, x0 + wx, y0, z0 + wz, x1 - wx, y1, z1 - wz, by);
        }
        return slideBox(axis, x0, y0 + lift, z0, x1, y1, z1, by);
    }

    private double slideBox(int axis, double x0, double y0, double z0, double x1, double y1, double z1, double by) {
        double b0, b1, c0, c1, back, front;
        int b, c;
        if (axis == 0) {
            b = 1;
            c = 2;
            b0 = y0;
            b1 = y1;
            c0 = z0;
            c1 = z1;
            back = x0;
            front = x1;
        } else if (axis == 1) {
            b = 2;
            c = 0;
            b0 = z0;
            b1 = z1;
            c0 = x0;
            c1 = x1;
            back = y0;
            front = y1;
        } else {
            b = 0;
            c = 1;
            b0 = x0;
            b1 = x1;
            c0 = y0;
            c1 = y1;
            back = z0;
            front = z1;
        }
        b0 += SLACK;
        b1 -= SLACK;
        c0 += SLACK;
        c1 -= SLACK;
        if (b0 >= b1 || c0 >= c1) {
            return by;
        }
        boolean up = by > 0;
        for (int f = 0; f < count; f++) {
            int o = 12 * f;
            if (outside(o + b, b0, b1) || outside(o + c, c0, c1) || (up ? outside(o + axis, back, front + by) : outside(o + axis, back + by, front))) {
                continue;
            }
            for (int t = 3; t < 9; t += 3) {
                double facing = facing(o, t, b, c);
                // only faces that look towards the box
                if ((up ? facing < 0 : facing > 0) && cut(o, t, axis, b, c, b0, b1, c0, c1)) {
                    if (up) {
                        if (high > back + SLACK) {
                            by = Math.min(by, Math.max(0, low - front));
                        }
                    } else if (low < front - SLACK) {
                        by = Math.max(by, Math.min(0, high - back));
                        sunk = Math.max(sunk, high - back);
                    }
                }
            }
        }
        return by;
    }

    private boolean outside(int o, double lo, double hi) {
        float p = at[o], q = at[o + 3], r = at[o + 6], s = at[o + 9];
        return p < lo && q < lo && r < lo && s < lo || p > hi && q > hi && r > hi && s > hi;
    }

    /** The part along the third axis of the direction out of the triangle 0, t, t + 3; not of length 1. */
    private double facing(int o, int t, int b, int c) {
        double ub = at[o + t + b] - at[o + b], uc = at[o + t + c] - at[o + c];
        double vb = at[o + t + 3 + b] - at[o + b], vc = at[o + t + 3 + c] - at[o + c];
        return ub * vc - uc * vb;
    }

    /** Cuts a triangle to a rectangle across the axis a; its extent along a is then in low and high. */
    private boolean cut(int o, int t, int a, int b, int c, double b0, double b1, double c0, double c1) {
        double[] p = poly, q = next;
        for (int i = 0; i < 3; i++) {
            int v = o + (i == 0 ? 0 : i == 1 ? t : t + 3);
            p[3 * i] = at[v + a];
            p[3 * i + 1] = at[v + b];
            p[3 * i + 2] = at[v + c];
        }
        int n = 3;
        for (int side = 0; side < 4 && n > 0; side++) {
            int k = side < 2 ? 1 : 2, m = 0;
            double edge = side == 0 ? b0 : side == 1 ? b1 : side == 2 ? c0 : c1, sign = (side & 1) == 0 ? 1 : -1;
            for (int i = 0; i < n; i++) {
                int u = 3 * i, v = 3 * (i + 1 == n ? 0 : i + 1);
                double du = sign * (p[u + k] - edge), dv = sign * (p[v + k] - edge);
                if (du >= 0) {
                    q[m++] = p[u];
                    q[m++] = p[u + 1];
                    q[m++] = p[u + 2];
                }
                if (du > 0 && dv < 0 || du < 0 && dv > 0) {
                    double w = du / (du - dv);
                    q[m++] = p[u] + (p[v] - p[u]) * w;
                    q[m++] = p[u + 1] + (p[v + 1] - p[u + 1]) * w;
                    q[m++] = p[u + 2] + (p[v + 2] - p[u + 2]) * w;
                }
            }
            n = m / 3;
            double[] s = p;
            p = q;
            q = s;
        }
        if (n == 0) {
            return false;
        }
        low = Double.POSITIVE_INFINITY;
        high = Double.NEGATIVE_INFINITY;
        for (int i = 0; i < n; i++) {
            low = Math.min(low, p[3 * i]);
            high = Math.max(high, p[3 * i]);
        }
        return true;
    }

    /**
     * How far a box has to be lifted to stand on the ground after going (dx, dz), at most {@code most}.
     * Below 0 when there is nothing to step on, or when the ground is too steep to walk up; a low ledge may be steep.
     *
     * @param view where these faces are from
     */
    public double rise(SurfaceView view, double minX, double minY, double minZ, double maxX, double maxY, double maxZ, double dx, double dz, double most) {
        double x0 = minX - ox + Math.min(0, dx), y0 = minY - oy, z0 = minZ - oz + Math.min(0, dz);
        double x1 = maxX - ox + Math.max(0, dx), z1 = maxZ - oz + Math.max(0, dz);
        double wx = (maxX - minX) / 4, wz = (maxZ - minZ) / 4, lift = lift(Math.min(maxX - minX, maxZ - minZ), maxY - minY);
        riseNormal = 1;
        double up = top(x0 + wx, z0 + wz, x1 - wx, z1 - wz, y0, y0 + most) - y0, normal = riseNormal;
        double body = top(x0, z0, x1, z1, y0 + lift, y0 + lift + most) - y0 - lift;
        if (body > up) {
            up = body;
            normal = riseNormal;
        }
        if (up <= 0 || up > most) {
            return -1;
        }
        double way = Math.sqrt(dx * dx + dz * dz);
        if (normal < FLATTEST && up > STEEPEST * way + 0.01) {
            // is that all of it, or the foot of a wall?
            if (way < 1.0e-6) {
                return -1;
            }
            double ax = dx / way, az = dz / way;
            double lx = minX + wx, lz = minZ + wz, hx = maxX - wx, hz = maxZ - wz;
            if (!lower(view, lx, lz, hx, hz, ax * LEDGE, az * LEDGE, minY, most) && !lower(view, lx, lz, hx, hz, ax * STAIR, az * STAIR, minY, STAIR_HIGH)) {
                return -1;
            }
        }
        return up + SLACK;
    }

    /** Whether the ground on a way is there, and nowhere higher than {@code most} over y. */
    private boolean lower(SurfaceView view, double x0, double z0, double x1, double z1, double dx, double dz, double y, double most) {
        x0 += Math.min(0, dx);
        z0 += Math.min(0, dz);
        x1 += Math.max(0, dx);
        z1 += Math.max(0, dz);
        SurfaceCollider c = store != null && holds(store, x0, y, z0, x1, y + most + 1, z1) ? this : near(view, x0, y, z0, x1, y + most + 1, z1, true);
        return c != null && c.top(x0 - c.ox, z0 - c.oz, x1 - c.ox, z1 - c.oz, y - c.oy, y - c.oy + most + 1) + c.oy <= y + most;
    }

    /** The highest ground facing up within a rectangle, of the faces that reach into the heights between. */
    private double top(double x0, double z0, double x1, double z1, double from, double to) {
        double best = Double.NEGATIVE_INFINITY;
        for (int f = 0; f < count; f++) {
            int o = 12 * f;
            if (outside(o, x0, x1) || outside(o + 2, z0, z1) || outside(o + 1, from, to)) {
                continue;
            }
            for (int t = 3; t < 9; t += 3) {
                double up = facing(o, t, 2, 0);
                if (up > 0 && cut(o, t, 1, 2, 0, z0 + SLACK, z1 - SLACK, x0 + SLACK, x1 - SLACK) && high > best) {
                    best = high;
                    double nx = facing(o, t, 1, 2), nz = facing(o, t, 0, 1);
                    riseNormal = up / Math.sqrt(up * up + nx * nx + nz * nz);
                }
            }
        }
        return best;
    }

    /**
     * The height of the ground facing up at (x, z) that is nearest to y; NaN if there is none within {@code away}.
     *
     * @param normal if not null, gets the direction straight out of it
     */
    double top(double x, double y, double z, double away, @Nullable Vector3f normal) {
        double best = Double.NaN, px = x - ox, py = y - oy, pz = z - oz;
        for (int f = 0; f < count; f++) {
            int o = 12 * f;
            for (int t = 3; t < 9; t += 3) {
                double ux = at[o + t] - at[o], uy = at[o + t + 1] - at[o + 1], uz = at[o + t + 2] - at[o + 2];
                double vx = at[o + t + 3] - at[o], vy = at[o + t + 4] - at[o + 1], vz = at[o + t + 5] - at[o + 2];
                double up = uz * vx - ux * vz;
                if (up <= 1.0e-9) {
                    continue;
                }
                double dx = px - at[o], dz = pz - at[o + 2];
                double a = (dz * vx - dx * vz) / up, b = (uz * dx - ux * dz) / up;
                if (a < -SLACK || b < -SLACK || a + b > 1 + SLACK) {
                    continue;
                }
                double h = at[o + 1] + a * uy + b * vy;
                if (Math.abs(h - py) <= away) {
                    away = Math.abs(h - py);
                    best = h + oy;
                    hit = f;
                    if (normal != null) {
                        normal.set((float) (uy * vz - uz * vy), (float) up, (float) (ux * vy - uy * vx)).normalize();
                    }
                }
            }
        }
        return best;
    }

    /** Whether the surface passes through a box (narrower at the bottom, as for moving). */
    public boolean meets(double minX, double minY, double minZ, double maxX, double maxY, double maxZ) {
        return depth(minX, minY, minZ, maxX, maxY, maxZ) > SLACK;
    }

    /** How far the ground reaches up into a box, at most; 0 if it does not. Ground that passes all of it counts as 1. */
    public double depth(double minX, double minY, double minZ, double maxX, double maxY, double maxZ) {
        double x0 = minX - ox, y0 = minY - oy, z0 = minZ - oz, x1 = maxX - ox, y1 = maxY - oy, z1 = maxZ - oz;
        double wx = (x1 - x0) / 4, wz = (z1 - z0) / 4, lift = lift(Math.min(x1 - x0, z1 - z0), y1 - y0);
        return Math.max(depthBox(x0 + wx, y0, z0 + wz, x1 - wx, y0 + lift, z1 - wz), depthBox(x0, y0 + lift, z0, x1, y1, z1));
    }

    /** How far to look for a way out: too short to get through a wall. */
    static final double WAY_ASIDE = 0.65, WAY_UP = 1;
    /** Ways out of the ground, x, y and z of each, the shortest first; those aside count half as much again. */
    private static final float[] WAYS = ways();

    private static float[] ways() {
        double[] far = {0, 0.05, 0.12, 0.2, 0.3, 0.4, 0.5, WAY_ASIDE};
        List<float[]> all = new ArrayList<>();
        for (int up = 0; up <= 10; up++) {
            for (double way : far) {
                for (int i = 0; i < 16 && (way > 0 || i == 0 && up > 0); i++) {
                    all.add(new float[]{(float) (Math.cos(i * Math.PI / 8) * way), (float) (up * WAY_UP / 10), (float) (Math.sin(i * Math.PI / 8) * way)});
                }
            }
        }
        all.sort(Comparator.comparingDouble(w -> 2.25 * (w[0] * w[0] + w[2] * w[2]) + w[1] * w[1]));
        float[] ways = new float[3 * all.size()];
        for (int i = 0; i < ways.length; i++) {
            ways[i] = all.get(i / 3)[i % 3];
        }
        return ways;
    }

    /** Whether one could be at a place so far from where he is, by what is not this surface. */
    interface Place {
        boolean free(double x, double y, double z);
    }

    /**
     * The nearest place out of the ground for a box that is in it.
     *
     * @param out gets how far to go; holds what is left of the way found before, or nothing but zeros
     * @return whether there is one near enough
     */
    boolean out(double minX, double minY, double minZ, double maxX, double maxY, double maxZ, Place other, double[] out) {
        // the rest of a way found before comes first: from halfway there the places looked at below can all miss a tight spot
        if ((out[0] != 0 || out[1] != 0 || out[2] != 0) && !meets(minX + out[0], minY + out[1], minZ + out[2], maxX + out[0], maxY + out[1], maxZ + out[2])
                && other.free(out[0], out[1], out[2])) {
            return true;
        }
        for (int i = 0; i < WAYS.length; i += 3) {
            double x = WAYS[i], y = WAYS[i + 1], z = WAYS[i + 2];
            if (!meets(minX + x, minY + y, minZ + z, maxX + x, maxY + y, maxZ + z) && other.free(x, y, z)) {
                out[0] = x;
                out[1] = y;
                out[2] = z;
                return true;
            }
        }
        return false;
    }

    private double depthBox(double x0, double y0, double z0, double x1, double y1, double z1) {
        double best = 0;
        for (int f = 0; f < count; f++) {
            int o = 12 * f;
            if (outside(o, x0, x1) || outside(o + 2, z0, z1) || outside(o + 1, y0, y1)) {
                continue;
            }
            for (int t = 3; t < 9; t += 3) {
                if (cut(o, t, 1, 2, 0, z0 + SLACK, z1 - SLACK, x0 + SLACK, x1 - SLACK) && high > y0 + SLACK && low < y1 - SLACK) {
                    best = Math.max(best, high < y1 ? high - y0 : 1);
                }
            }
        }
        return best;
    }

    private static int floor(double v) {
        return (int) Math.floor(v);
    }
}
