package com.github.xandergos.terraindiffusionmc.world;

import net.minecraft.tags.FluidTags;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.vehicle.boat.AbstractBoat;
import net.minecraft.world.phys.Vec3;

/**
 * What moving water does to a body in it: drag takes it along until it goes at the water's own speed, and what stands on
 * the bed holds its footing only up to a depth and speed people do in floods.
 *
 * <p><b>Speed.</b> A real metre per second is {@link #BLOCKS_PER_METRE} blocks per second. The world's scale (a block is
 * 3.75 m at scale 8) is not used: bodies are of player size, and the current has to stand in the same relation to them
 * as a real one to people. Minecraft's swimmers go 1.96 blocks/s, 3.9 when sprinting (0.02 blocks per tick each tick
 * against a drag of 0.8 and 0.9): twice what people do (about 1 m/s, 2 m/s for the fastest over a short way). At two
 * blocks to the metre a swimmer holds against a river of 1 m/s and is carried off by one of 2 m/s, as a real one is.
 *
 * <p><b>Afloat.</b> The game slows whatever moves in water towards rest (its drag factor f per tick). Here that drag is
 * measured against the water instead: {@code (1 - f) u} is added per tick, so a body drifts at exactly the water's speed
 * u and swims in it as fast as in still water. Things without a motor of their own (items, arrows, falling blocks) take
 * the drag of their size, {@code dv/dt = rho Cd A / (2 m) |u - v| (u - v)}.
 *
 * <p><b>Standing.</b> On the bed, friction holds a body of mass m, its weight less the water it displaces,
 * against the drag on the part under water: it slides from {@code u0 = sqrt(2 mu N / (rho Cd A))}, and at the speed
 * {@code u - u0} beyond. For a player (75 kg, 0.6 wide, 1.8 high) that is a depth times speed of 0.7 to 0.9 m2/s, within
 * the 0.7 to 2.1 m2/s of Abt et al.'s (1989) flume tests and the 0.5 to 1.3 of Jonkman and Penning-Rowsell (2008).
 * Below it the feet hold: nobody is moved sideways, but who walks against the water goes slower and who walks with it
 * faster.
 *
 * <p><b>In a wave.</b> The game's still water does not rise with a wave, so what the wave does upwards is added
 * ({@link #lift}): the body follows the water's own rise and fall, floats up when the crest closes over it, and goes with
 * the water that runs up over a step of the bed. Between the waves it sinks as the game has it.
 */
public final class WaterDrag {
    /** Blocks per second for a real metre per second. */
    public static final double BLOCKS_PER_METRE = 2.0;
    private static final double TICK = 0.05, RHO = 1000, CD = 1.1, MU = 0.5, G = 9.81;
    /** Mass of a body over that of its box of water (a player of 75 kg in 0.6 x 0.6 x 1.8 m). */
    private static final double FILL = 0.116;
    /** Drag factor per tick the game slows a swimmer, a sprinting swimmer and a boat with. */
    private static final double SWIM = 0.8, SPRINT = 0.9, BOAT = 0.9;

    private WaterDrag() {
    }

    /** The speed (m/s) from which a body {@code w} wide and {@code h} high slides on the bed in water {@code d} deep. */
    public static double holdSpeed(double w, double h, double d) {
        double under = Math.min(d, h);
        double m = 1000 * FILL * w * w * h;
        double weight = G * m * (1 - 0.93 * under / h);   // (all but afloat when under)
        double area = 0.75 * w * under;
        return Math.sqrt(2 * MU * Math.max(weight, 0) / (RHO * CD * Math.max(area, 1e-4)));
    }

    /**
     * The push of water running at {@code speed} (m/s, averaged over the depth) along (dx, dz) on an entity, once a tick.
     *
     * @param depth the water's depth (blocks), above the entity's feet {@code feet} blocks over the bed
     */
    static void push(Entity e, float dx, float dz, double speed, double depth, double feet) {
        double under = e.getFluidHeight(FluidTags.WATER);
        if (under <= 0.02 || speed <= 0) return;
        double h = e.getBbHeight(), w = e.getBbWidth();
        // the speed at the middle of the part under water
        double mid = Math.max(0.05, feet) + 0.5 * Math.min(under, h);
        double u = speed * com.github.xandergos.terraindiffusionmc.hydro.RiverHydraulics.atHeight(mid, depth);
        push(e, dx * u, dz * u, under);
    }

    /** Rise of a body that floats, let go under water (blocks/s): 7 % lighter than its water, against the drag on its width and depth. */
    private static final double FLOATS = BLOCKS_PER_METRE * Math.sqrt(2 * 0.07 * G * 1.8 / CD);

    /**
     * The upward part of a wave, once a tick.
     *
     * @param ux    the water's velocity (blocks/s; x, z)
     * @param rise  how fast its surface rises there (blocks/s, negative behind the crest)
     * @param wave  the surface's height over the still level (blocks)
     * @param under how much of the body is under the wave's surface (blocks)
     * @param feet  the feet's height over the bed
     */
    public static void lift(LivingEntity e, double ux, double uz, double rise, double wave, double under, double feet) {
        double h = e.getBbHeight(), wet = under / h, u = Math.hypot(ux, uz);
        if (wet < 0.45) return;
        // the water's vertical speed falls from the surface's to none at the bed: the body goes at its middle's
        double up = rise * (feet + 0.5 * under) / Math.max(0.1, feet + under);
        // the crest over his head: he floats up to it
        double by = Math.min(1, wave / 0.3);
        up += by * FLOATS * Math.max(0, Math.min(1, (wet - 0.86) / 0.14));
        // pressed against a step of the bed with water running over it: the flow there goes up as fast as it comes
        if (e.horizontalCollision && u > 0.5) {
            double dx = ux / u, dz = uz / u;
            net.minecraft.world.phys.AABB box = e.getBoundingBox();
            if (!e.level().noCollision(e, box.move(0.1 * dx, 0, 0.1 * dz)) && e.level().noCollision(e, box.move(0.1 * dx, 1.05, 0.1 * dz))) {
                up += u * Math.min(1, (wet - 0.45) / 0.25);
            }
        }
        Vec3 v = e.getDeltaMovement();
        // (and against the slow sinking the game gives a swimmer)
        e.setDeltaMovement(v.x, v.y + (1 - SWIM) * up * TICK + 0.005 * by, v.z);
    }

    /** The push of water moving at (ux, uz) (real m/s) around an entity standing {@code under} blocks deep in it. */
    public static void push(Entity e, double ux, double uz, double under) {
        double u = Math.hypot(ux, uz);
        if (u < 1e-3) return;
        double h = e.getBbHeight(), w = e.getBbWidth();
        double k = BLOCKS_PER_METRE * TICK;   // blocks per tick for a m/s
        Vec3 v = e.getDeltaMovement();
        if (e instanceof LivingEntity l) {
            double f = l.isSprinting() ? SPRINT : SWIM, share = 1, along = 0;
            if (e.onGround()) {
                double u0 = holdSpeed(w, h, under), t = Math.min(1, u / u0);
                share = Math.max(0, u - u0) / u;
                // the drag a walker works against or is helped by, only along his own way: the grip takes the rest
                double go = Math.hypot(l.xxa, l.zza);
                if (go > 1e-3) {
                    double sin = Math.sin(Math.toRadians(l.getYRot())), cos = Math.cos(Math.toRadians(l.getYRot()));
                    double mx = (l.xxa * cos - l.zza * sin) / go, mz = (l.zza * cos + l.xxa * sin) / go;
                    along = Math.max(0, 0.35 * t * t - share) * (ux * mx + uz * mz);
                    v = v.add(mx * along * (1 - f) * k, 0, mz * along * (1 - f) * k);
                }
                if (share <= 0 && along == 0) return;
            }
            double p = (1 - f) * share * k;
            e.setDeltaMovement(v.x + ux * p, v.y, v.z + uz * p);
        } else if (e instanceof AbstractBoat) {
            // (its drag is applied after the push and before the move)
            double p = (1 - BOAT) / BOAT * k;
            e.setDeltaMovement(v.x + ux * p, v.y, v.z + uz * p);
        } else {
            // drag of a floating thing: mass and area from its box
            double m = Math.max(0.05, 1000 * 0.4 * w * w * h), area = Math.max(1e-3, w * Math.min(under, h));
            double rx = ux - v.x / k, rz = uz - v.z / k, r = Math.hypot(rx, rz);
            double rate = RHO * CD * area / (2 * m) * r * TICK;
            double share = rate / (1 + rate);
            if (e.onGround()) share *= 0.5;   // (scraping along the bed)
            e.setDeltaMovement(v.x + rx * k * share, v.y, v.z + rz * k * share);
        }
    }
}
