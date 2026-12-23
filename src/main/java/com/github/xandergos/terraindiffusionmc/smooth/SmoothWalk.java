package com.github.xandergos.terraindiffusionmc.smooth;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.item.FallingBlockEntity;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.EntityCollisionContext;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;
import org.jspecify.annotations.Nullable;

import java.util.Arrays;
import java.util.List;

/** What moves on the smooth ground, and how. Everything here is for the level's own thread. */
public final class SmoothWalk {
    /** Out of the ground by at most this much per tick, for one that a changed block has put into it, or that has just appeared in a cave. */
    private static final double LIFT = 0.12;
    /** Ground that reaches less far into someone is no reason to look for a way out. */
    private static final double IN = 0.01;
    /** Plants of several blocks: how far down to look for their ground. */
    private static final int TALLEST = 26;

    private SmoothWalk() {
    }

    /** The surface that someone walks on; null for one that keeps to the cubes. */
    public static @Nullable SurfaceStore of(BlockGetter level, @Nullable Entity who) {
        if (SmoothTerrain.mode() != SmoothTerrain.Mode.SOLID || who == null || !(level instanceof SmoothLevel l)
                // it becomes a block of the grid where it lands
                || who instanceof FallingBlockEntity || !SmoothTerrain.takesPart(who)) {
            return null;
        }
        SurfaceStore store = l.terrainDiffusion$surface();
        return store == null || store.planning() ? null : store;
    }

    public static @Nullable Entity who(CollisionContext context) {
        return context instanceof EntityCollisionContext e ? e.getEntity() : null;
    }

    /** How far beyond what is asked for the ground around someone is gathered: the way of a few ticks. */
    private static final double MARGIN = 0.4;

    /** The surface within a box and around it, for one that moves there. Null where all ground is cubes. */
    public static @Nullable SurfaceCollider ground(SurfaceStore store, Entity who, AABB box) {
        SmoothWalker walker = (SmoothWalker) who;
        SurfaceCollider known = walker.terrainDiffusion$ground();
        if (known == null || !known.holds(store, box.minX, box.minY, box.minZ, box.maxX, box.maxY, box.maxZ)) {
            AABB own = who.getBoundingBox();
            boolean slow = box.getXsize() < own.getXsize() + 1 && box.getYsize() < own.getYsize() + 1.5 && box.getZsize() < own.getZsize() + 1
                    && own.getXsize() < 3 && box.intersects(own.inflate(0.5));
            if (slow) {
                own = box.minmax(own);
                SurfaceCollider last = known;
                known = SurfaceCollider.keep(store, own.minX - MARGIN, own.minY - MARGIN, own.minZ - MARGIN,
                        own.maxX + MARGIN, own.maxY + who.maxUpStep() + 0.1, own.maxZ + MARGIN);
                known.changed = known.newer(last) || last.changed;
                if (last != null) {
                    System.arraycopy(last.rest, 0, known.rest, 0, 3);
                }
                walker.terrainDiffusion$ground(known);
            } else {
                known = SurfaceCollider.keep(store, box.minX, box.minY, box.minZ, box.maxX, box.maxY, box.maxZ);
            }
        }
        return known.any() ? known : null;
    }

    /**
     * The surface within a box, if it is all that is there to bump into; null if there may be something else: then the game
     * has to look for itself.
     */
    public static @Nullable SurfaceCollider alone(@Nullable SurfaceStore store, @Nullable Entity who, AABB box) {
        SurfaceCollider ground = store == null || who == null || who.noPhysics ? null : ground(store, who, box);
        return ground != null && ground.alone(who.level()) && !who.level().getWorldBorder().isInsideCloseToBorder(who, box) ? ground : null;
    }

    /** A move against the surface alone, as the game does it: along one axis after the other. */
    public static Vec3 move(SurfaceStore store, SurfaceCollider ground, Vec3 by, AABB box) {
        double x = 0, y = 0, z = 0;
        if (by.y != 0) {
            y = ground.slide(1, box.minX, box.minY, box.minZ, box.maxX, box.maxY, box.maxZ, by.y);
            if (by.y < 0) {
                store.sunk = Math.max(store.sunk, ground.sunk());
            }
        }
        boolean last = Math.abs(by.x) < Math.abs(by.z);
        for (int i = 0; i < 2; i++) {
            if (last == (i == 1)) {
                x = by.x == 0 ? 0 : ground.slide(0, box.minX, box.minY + y, box.minZ + z, box.maxX, box.maxY + y, box.maxZ + z, by.x);
            } else {
                z = by.z == 0 ? 0 : ground.slide(2, box.minX + x, box.minY + y, box.minZ, box.maxX + x, box.maxY + y, box.maxZ, by.z);
            }
        }
        return new Vec3(x, y, z);
    }

    /** Whether there is ground that is no longer a cube within reach of a box. */
    public static boolean near(SurfaceStore store, AABB box) {
        // with snow on it the surface reaches higher
        return store.anyShaped(floor(box.minX - 0.5), floor(box.minY - store.reach(box.minX, box.minY, box.minZ, box.maxX, box.maxZ)), floor(box.minZ - 0.5),
                floor(box.maxX + 0.5), floor(box.maxY + 0.5), floor(box.maxZ + 0.5));
    }

    /** Whether a block is ground that is no longer a cube. */
    public static boolean shaped(SurfaceStore store, BlockState state, BlockPos pos) {
        return (SmoothRules.bits(state) & SmoothCells.GROUND) != 0 && store.open(pos.getX(), pos.getY(), pos.getZ()) >= 0;
    }

    /** Whether a block is part of the surface now, so that its own shape is nothing to bump into: that ground, and snow and carpets on it. */
    public static boolean gone(SurfaceStore store, BlockState state, BlockPos pos) {
        return shaped(store, state, pos)
                || SmoothRules.lies(state) && store.open(pos.getX(), pos.getY() - (SmoothRules.piled(state, store.cell(pos.getX(), pos.getY() - 1, pos.getZ())) ? 2 : 1), pos.getZ()) >= 0;
    }

    /** The surface within a box as something to bump into; null where all ground is cubes. */
    public static @Nullable SmoothShape shape(SurfaceStore store, Entity who, AABB box) {
        SurfaceCollider ground = ground(store, who, box);
        return ground == null ? null : new SmoothShape(ground, store, box);
    }

    /** The block that carries one who stands within a box. */
    public static void under(SmoothShape shape, AABB box, BlockPos.MutableBlockPos out) {
        SurfaceCollider g = shape.ground();
        int f = g.under((box.minX + box.maxX) / 2, box.minY, (box.minZ + box.maxZ) / 2);
        out.set(g.ownerX(f), g.ownerY(f), g.ownerZ(f));
    }

    /**
     * What is left to do after a move: one who walks down a slope stays on it, and one in the ground comes out of it.
     *
     * @param wanted the move that was asked for
     * @param got    the move the game allows
     */
    public static Vec3 settle(SurfaceStore store, Entity who, Vec3 wanted, Vec3 got) {
        SurfaceCollider here = ((SmoothWalker) who).terrainDiffusion$ground();
        if (here != null && (here.changed || store.sunk > 0.001 && (who.tickCount + who.getId()) % 10 == 0)) {
            Vec3 out = out(store, who, got);
            if (out != null) {
                return out;
            }
        }
        if (store.sunk > 0.001) {
            if (got.y > 0 || store.sunk > 1.5) {
                return got;
            }
            double up = free(who, got, Math.min(store.sunk, LIFT));
            return up > 0 ? new Vec3(got.x, got.y + up, got.z) : got;
        }
        if (!who.onGround() || wanted.y > 0 || got.y != wanted.y || who.maxUpStep() <= 0 || got.x == 0 && got.z == 0) {
            return got;
        }
        double down = SurfaceCollider.STEEPEST * Math.sqrt(got.x * got.x + got.z * got.z) + 0.05;
        AABB there = who.getBoundingBox().move(got);
        SurfaceCollider ground = ground(store, who, there.expandTowards(0, -down, 0));
        if (ground == null) {
            return got;
        }
        double fall = ground.alone(who.level()) ? ground.slide(1, there.minX, there.minY, there.minZ, there.maxX, there.maxY, there.maxZ, -down)
                : free(who, got, -down);
        return fall > -down ? new Vec3(got.x, got.y + fall, got.z) : got;
    }

    /**
     * A move with a step towards the nearest place out of the ground that reaches into someone where it ends; null if he is in none,
     * or no such place is near. The ground does not stop him on the way: he is in it.
     */
    private static @Nullable Vec3 out(SurfaceStore store, Entity who, Vec3 got) {
        AABB box = who.getBoundingBox().move(got);
        SurfaceCollider ground = ground(store, who, box);
        SurfaceCollider here = ((SmoothWalker) who).terrainDiffusion$ground();
        double[] way = here != null ? here.rest : new double[3];
        boolean in = ground != null && ground.depth(box.minX, box.minY, box.minZ, box.maxX, box.maxY, box.maxZ) > IN && way(store, who.level(), who, box, way);
        if (here != null) {
            here.changed = in;
        }
        if (!in) {
            Arrays.fill(way, 0);
            return null;
        }
        double part = Math.min(1, LIFT / Math.sqrt(way[0] * way[0] + way[1] * way[1] + way[2] * way[2]));
        Vec3 all = got.add(way[0] * part, way[1] * part, way[2] * part);
        for (int i = 0; i < 3; i++) {
            way[i] *= 1 - part;
        }
        return all;
    }

    /**
     * Whether a body that is to appear fits in here, or at least close by, so that he gets out of the ground by himself. Only
     * bodies over two blocks high are ever refused: the others find room nearly everywhere, and the search takes its time.
     */
    public static boolean fits(Level level, AABB box) {
        if (box.getYsize() <= 2) {
            return true;
        }
        SurfaceStore store = SmoothTerrain.mode() == SmoothTerrain.Mode.SOLID && level instanceof SmoothLevel l ? l.terrainDiffusion$surface() : null;
        if (store == null) {
            return true;
        }
        SurfaceCollider ground = SurfaceCollider.near(store, box.minX, box.minY, box.minZ, box.maxX, box.maxY, box.maxZ, true);
        return ground == null || !ground.meets(box.minX, box.minY, box.minZ, box.maxX, box.maxY, box.maxZ) || way(store, level, null, box, new double[3]);
    }

    /** The nearest place out of the ground for one who is in it. */
    private static boolean way(SurfaceStore store, Level level, @Nullable Entity who, AABB box, double[] out) {
        double a = SurfaceCollider.WAY_ASIDE + 0.05;
        SurfaceCollider around = SurfaceCollider.near(store, box.minX - a, box.minY - 0.05, box.minZ - a, box.maxX + a, box.maxY + SurfaceCollider.WAY_UP + 0.05, box.maxZ + a, true);
        return around != null && around.out(box.minX, box.minY, box.minZ, box.maxX, box.maxY, box.maxZ, (x, y, z) -> level.noCollision(who, box.move(x, y, z)), out);
    }

    /** How far up or down it gets from where a move ends. */
    private static double free(Entity who, Vec3 from, double by) {
        return Entity.collideBoundingBox(who, new Vec3(0, by, 0), who.getBoundingBox().move(from), who.level(), List.of()).y;
    }

    /** Whether the ground from here towards a place is a slope to walk up, so that there is no need to jump. */
    public static boolean slope(SurfaceStore store, Entity who, double toX, double toZ) {
        double x = who.getX(), y = who.getY(), z = who.getZ(), dx = toX - x, dz = toZ - z, away = Math.sqrt(dx * dx + dz * dz);
        if (away < 1.0e-3 || !near(store, who.getBoundingBox())) {
            return false;
        }
        double step = 0.35, reach = Math.max(away, 0.7);
        for (double at = step; at < reach + step; at += step) {
            double h = SmoothGround.height(who.level(), x + dx / away * at, y + 0.2, z + dz / away * at);
            if (Double.isNaN(h) || h - y > SurfaceCollider.STEEPEST * step + 0.1) {
                return false;
            }
            y = h;
        }
        return true;
    }

    /** Whether a point is under the surface; for one in a ground block that is no longer a cube. */
    public static boolean under(BlockGetter level, double x, double y, double z) {
        double h = SmoothGround.height(level, x, y, z);
        return Double.isNaN(h) || y < h - 0.01;
    }

    /** Whether the eyes of someone are in a wall, after the game found them in a full block. */
    public static boolean buried(SurfaceStore store, Entity who, AABB eyes) {
        VoxelShape shape = Shapes.create(eyes);
        for (BlockPos pos : BlockPos.betweenClosed(eyes)) {
            BlockState state = who.level().getBlockState(pos);
            if (state.isAir() || !state.isSuffocating(who.level(), pos)) {
                continue;
            }
            if (shaped(store, state, pos)
                    ? under(who.level(), Math.clamp(who.getX(), pos.getX(), pos.getX() + 1), eyes.minY, Math.clamp(who.getZ(), pos.getZ(), pos.getZ() + 1))
                    : Shapes.joinIsNotEmpty(state.getCollisionShape(who.level(), pos).move(pos), shape, net.minecraft.world.phys.shapes.BooleanOp.AND)) {
                return true;
            }
        }
        return false;
    }

    /**
     * How far a plant, a torch or the like is moved up or down with the ground it stands on; 0 for one that does not stand on
     * ground that is no longer a cube.
     */
    public static double standing(SurfaceStore store, BlockGetter level, BlockState state, BlockPos pos) {
        BlockPos.MutableBlockPos at = pos.mutable().move(0, -1, 0);
        BlockState below = level.getBlockState(at);
        for (int i = 1; i < TALLEST && SmoothRules.stands(below); i++) {
            below = level.getBlockState(at.move(0, -1, 0));
        }
        if (SmoothRules.piled(state, SmoothRules.bits(below))) {
            below = level.getBlockState(at.move(0, -1, 0));
        }
        if (!shaped(store, below, at) || !SmoothRules.stands(state) && !SmoothRules.lies(state)) {
            return 0;
        }
        Vec3 off = state.getOffset(pos);
        double top = at.getY() + 1, h = SmoothGround.height(level, pos.getX() + 0.5 + off.x, top, pos.getZ() + 0.5 + off.z);
        return Double.isNaN(h) || Math.abs(h - top) > 1 ? 0 : h - top;
    }

    /** How far something without a body is moved with the ground that carries or holds it, or that it hangs on. */
    public static Vec3 carried(SurfaceStore store, BlockGetter level, BlockState state, BlockPos pos) {
        if (!SmoothRules.clings(state)) {
            double up = standing(store, level, state, pos);
            return up == 0 ? Vec3.ZERO : new Vec3(0, up, 0);
        }
        double x = 0, y = 0, z = 0;
        int n = 0;
        for (Direction d : Direction.values()) {
            if (!SmoothRules.holds(state, d)) {
                continue;
            }
            int side = d.getAxisDirection() == Direction.AxisDirection.POSITIVE ? 1 : 0;
            for (int i = 0; i < 4; i++, n++) {
                int a = i & 1, b = i >> 1;
                int move = store.corner(pos.getX() + (d.getAxis() == Direction.Axis.X ? side : a),
                        pos.getY() + (d.getAxis() == Direction.Axis.Y ? side : d.getAxis() == Direction.Axis.X ? a : b),
                        pos.getZ() + (d.getAxis() == Direction.Axis.Z ? side : b));
                x += SurfaceView.moveX(move);
                y += SurfaceView.moveY(move);
                z += SurfaceView.moveZ(move);
            }
        }
        return n == 0 || x == 0 && y == 0 && z == 0 ? Vec3.ZERO : new Vec3(x / n, y / n, z / n);
    }

    private static int floor(double v) {
        return (int) Math.floor(v);
    }
}
