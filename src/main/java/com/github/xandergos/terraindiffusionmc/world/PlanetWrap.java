package com.github.xandergos.terraindiffusionmc.world;

import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.level.TicketType;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.Leashable;
import net.minecraft.world.entity.PositionMoveRotation;
import net.minecraft.world.entity.Relative;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.portal.TeleportTransition;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * The edge of a planet world ({@link WorldPlanet}), server side.
 *
 * <ul>
 *   <li><b>East and west.</b> An entity that leaves the planet's canonical range {@code [-C/2, C/2)} is moved by one
 *   circumference to the matching place on the other side: a relative teleport, so height, speed, facing and an
 *   elytra flight are kept, and whatever it rides or carries comes along. The ground there is the same ground (the
 *   generator repeats), so nothing jumps.</li>
 *   <li><b>The poles.</b> An entity that walks over a pole comes out on the far side of it: half way round the planet
 *   (longitude + 180), as far from the pole as it went past it, its north-south speed and heading reversed (yaw
 *   mirrored), as walking over a real pole. The polar cap makes both sides the same flat ice or sea.</li>
 *   <li><b>Everything else</b> that crosses an edge wraps by the same rule (items, mobs, boats, arrows). A vehicle with
 *   a player aboard moves at once, like the player; any other entity waits in the margin until its destination is
 *   loaded and entity-ticking, so nothing lands in unloaded ground. Leashed mobs wrap with their holder. What the
 *   generator itself placed in the margin (a structure's mobs, paintings) never crossed, and stays there.</li>
 *   <li>While a player is near an edge, the ground beyond it (where they will land) is loaded ahead at their full
 *   view distance, so the crossing shows terrain at once.</li>
 *   <li>The margin past the edge (a copy of the other side) stays as generated: no natural spawns, no building.</li>
 * </ul>
 */
public final class PlanetWrap {
    private PlanetWrap() {}

    /** Loads the ground a player will land on (loading only; refreshed while they stay near the edge). */
    public static TicketType PRELOAD;
    /** Keeps an entity's destination loaded and ticking while it waits to cross. */
    public static TicketType CROSSING;

    /** Ticks after a wrap during which a player may step back into the margin without being wrapped again. */
    private static final int HYSTERESIS_TICKS = 40;
    private static final double HYSTERESIS_BLOCKS = 16;
    private static final Map<UUID, Long> LAST_WRAP = new ConcurrentHashMap<>();

    public static void register() {
        PRELOAD = Registry.register(BuiltInRegistries.TICKET_TYPE,
                Identifier.fromNamespaceAndPath("terrain-diffusion-mc", "planet_preload"),
                new TicketType(60L, TicketType.FLAG_LOADING));
        CROSSING = Registry.register(BuiltInRegistries.TICKET_TYPE,
                Identifier.fromNamespaceAndPath("terrain-diffusion-mc", "planet_crossing"),
                new TicketType(60L, TicketType.FLAG_LOADING | TicketType.FLAG_SIMULATION));
        // the margin beyond an edge stays as generated
        net.fabricmc.fabric.api.event.player.UseBlockCallback.EVENT.register((player, level, hand, hit) -> {
            if (level.isClientSide()) return InteractionResult.PASS;
            if (inMargin(level, hit.getBlockPos())) return InteractionResult.FAIL;
            // a block or fluid placed against the outer face of the last block lands in the margin
            net.minecraft.world.item.Item item = player.getItemInHand(hand).getItem();
            boolean places = item instanceof net.minecraft.world.item.BlockItem
                    || item instanceof net.minecraft.world.item.BucketItem;
            return places && inMargin(level, hit.getBlockPos().relative(hit.getDirection()))
                    ? InteractionResult.FAIL : InteractionResult.PASS;
        });
        net.fabricmc.fabric.api.event.player.AttackBlockCallback.EVENT.register((player, level, hand, pos, dir) ->
                !level.isClientSide() && inMargin(level, pos) ? InteractionResult.FAIL : InteractionResult.PASS);
        net.fabricmc.fabric.api.event.player.PlayerBlockBreakEvents.BEFORE.register((level, player, pos, state, be) ->
                !inMargin(level, pos));
        net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents.DISCONNECT.register((handler, server) ->
                LAST_WRAP.remove(handler.getPlayer().getUUID()));
    }

    /** Tells a joining player whether this world is a planet (its sun, seasons and edges follow). */
    public static void sendTo(ServerPlayer player) {
        if (!ServerPlayNetworking.canSend(player, PlanetPayload.TYPE)) return;
        ServerPlayNetworking.send(player, new PlanetPayload(WorldPlanet.version(), ContinentSize.current().ordinal(),
                WorldPlanet.scale()));
    }

    /** Whether a block is in the margin past an edge of a planet's overworld. */
    public static boolean inMargin(Level level, BlockPos pos) {
        if (!WorldPlanet.active() || level.dimension() != Level.OVERWORLD) return false;
        int half = WorldPlanet.periodBlocks() / 2;
        int zp = WorldPlanet.poleBlocks();
        return pos.getX() < -half || pos.getX() >= half || pos.getZ() < -zp || pos.getZ() >= zp;
    }

    /** Whether chunk (cx, cz) lies wholly or partly in the margin. */
    public static boolean chunkInMargin(Level level, int cx, int cz) {
        if (!WorldPlanet.active() || level.dimension() != Level.OVERWORLD) return false;
        int half = WorldPlanet.periodBlocks() / 2, zp = WorldPlanet.poleBlocks();
        int x0 = cx << 4, z0 = cz << 4;
        return x0 + 15 >= half || x0 < -half || z0 + 15 >= zp || z0 < -zp;
    }

    /** Entity tag (saved with the entity) of a non-player that crossed an edge and waits to be moved over. */
    static final String CROSSING_TAG = "terrain_diffusion_planet_crossing";
    /**
     * Radius of the ticket that keeps a waiting entity's destination ticking: 2 gives ticket level 31 (33 - 2) at its
     * centre, which is entity-ticking (level 32, radius 1, would never be).
     */
    static final int CROSSING_RADIUS = 2;

    /** Whether an entity is a player or carries one (a vehicle with a player aboard moves as the player does). */
    static boolean carriesPlayer(Entity e) {
        return e instanceof ServerPlayer || e.countPlayerPassengers() > 0;
    }

    /** After a root entity's tick (players and vehicles included): wrap it when it has left the planet. */
    public static void afterTick(ServerLevel level, Entity e) {
        if (!WorldPlanet.active() || level.dimension() != Level.OVERWORLD || e.isRemoved() || e.isPassenger()) return;
        double x = e.getX(), z = e.getZ();
        double half = WorldPlanet.periodBlocks() / 2.0, zp = WorldPlanet.poleBlocks();
        boolean out = x < -half || x >= half || Math.abs(z) > zp;
        boolean player = carriesPlayer(e);
        if (!out) {
            if (player && level.getGameTime() % 20 == 0) preload(level, e);
            return;
        }
        double[] c = WorldPlanet.canonical(x, z);
        boolean mirrored = c[2] != 0;
        if (player) {
            // just wrapped and stepping back over the line (an edge or a pole): let them, briefly, so standing on
            // the line does not throw them to and fro
            Long last = LAST_WRAP.get(e.getUUID());
            double over = Math.max(Math.max(-half - x, x - half), Math.abs(z) - zp);
            if (last != null && level.getGameTime() - last < HYSTERESIS_TICKS && over < HYSTERESIS_BLOCKS) return;
        } else {
            // only what crossed the line moves over; what the generator put in the margin (a structure's villagers,
            // paintings, item frames) stays in it, a copy that is never brought into the world
            if (!e.entityTags().contains(CROSSING_TAG)) {
                if (inside(e.xo, e.zo, half, zp)) e.addTag(CROSSING_TAG);
                else return;
            }
            // it waits in the margin until the ground it lands on is loaded and ticking
            BlockPos dest = BlockPos.containing(c[0], e.getY(), c[1]);
            level.getChunkSource().addTicketWithRadius(CROSSING, ChunkPos.containing(dest), CROSSING_RADIUS);
            if (!level.isPositionEntityTicking(dest)) return;
            e.removeTag(CROSSING_TAG);
        }
        wrap(level, e, c[0] - x, c[1], mirrored);
    }

    /**
     * An entity added while the world runs (not by the generator): an item, experience or a projectile that appears
     * already in the margin (dropped on death or thrown just after a wrap, shot from the margin) is marked as crossing,
     * so it moves over to the real place rather than staying in the copy.
     */
    public static void onFreshEntity(ServerLevel level, Entity e) {
        if (!WorldPlanet.active() || level.dimension() != Level.OVERWORLD || e instanceof ServerPlayer) return;
        if (!(e instanceof net.minecraft.world.entity.item.ItemEntity
                || e instanceof net.minecraft.world.entity.ExperienceOrb
                || e instanceof net.minecraft.world.entity.projectile.Projectile)) return;
        double half = WorldPlanet.periodBlocks() / 2.0, zp = WorldPlanet.poleBlocks();
        if (!inside(e.getX(), e.getZ(), half, zp)) e.addTag(CROSSING_TAG);
    }

    /**
     * A Nether portal's overworld target ({@code x, z} from the Nether's times 8) folded back onto the planet, so the
     * exit portal is found or built in the real world and not in the margin copy (which the player would be wrapped
     * away from, breaking the way back).
     */
    public static BlockPos canonicalPortalTarget(ServerLevel destination, BlockPos target) {
        if (!WorldPlanet.active() || destination.dimension() != Level.OVERWORLD) return target;
        double half = WorldPlanet.periodBlocks() / 2.0, zp = WorldPlanet.poleBlocks();
        double x = target.getX() + 0.5, z = target.getZ() + 0.5;
        if (inside(x, z, half, zp)) return target;
        double[] c = WorldPlanet.canonical(x, z);
        // a few blocks inside the edge, so the portal's frame and the search round it stay in the world
        double cx = Math.max(-half + 8, Math.min(half - 9, c[0])), cz = Math.max(-zp + 8, Math.min(zp - 9, c[1]));
        return BlockPos.containing(cx, target.getY(), cz);
    }

    private static boolean inside(double x, double z, double half, double zp) {
        return x >= -half && x < half && Math.abs(z) <= zp;
    }

    private static void wrap(ServerLevel level, Entity e, double dx, double zc, boolean mirrored) {
        ServerPlayer player = e instanceof ServerPlayer p ? p : null;
        List<Entity> riders = new java.util.ArrayList<>();
        for (Entity r : e.getIndirectPassengers()) riders.add(r);
        // leashed mobs come along (a leash breaks past 12 blocks)
        List<Entity> leashed = new java.util.ArrayList<>();
        java.util.Set<Entity> holders = new java.util.HashSet<>();
        if (player != null) holders.add(player);
        for (Entity r : riders) if (r instanceof ServerPlayer) holders.add(r);
        if (!holders.isEmpty()) {
            for (Entity m : level.getEntities(e, new AABB(e.blockPosition()).inflate(14), m -> m instanceof Leashable l
                    && l.isLeashed() && holders.contains(l.getLeashHolder()) && !riders.contains(m))) {
                leashed.add(m);
            }
        }
        Vec3 before = e.position();
        float yaw = e.getYRot();
        float[] riderYaw = new float[riders.size()];
        for (int i = 0; i < riderYaw.length; i++) riderYaw[i] = riders.get(i).getYRot();
        if (player != null || carriesPlayer(e)) LAST_WRAP.put(e.getUUID(), level.getGameTime());
        if (player != null) {
            if (ServerPlayNetworking.canSend(player, PlanetWrapPayload.TYPE)) {
                ServerPlayNetworking.send(player, new PlanetWrapPayload(dx, mirrored));
            }
        }
        for (Entity r : riders) {
            if (r instanceof ServerPlayer rp && ServerPlayNetworking.canSend(rp, PlanetWrapPayload.TYPE)) {
                ServerPlayNetworking.send(rp, new PlanetWrapPayload(dx, mirrored));
            }
        }
        if (!mirrored) {
            // one circumference east or west; everything else kept (relative)
            e.teleport(new TeleportTransition(level, new Vec3(dx, 0, 0), Vec3.ZERO, 0f, 0f, Relative.ALL,
                    TeleportTransition.DO_NOTHING));
        } else {
            Vec3 v = e.getDeltaMovement();
            e.teleport(new TeleportTransition(level, new Vec3(before.x + dx, before.y, zc), new Vec3(v.x, v.y, -v.z),
                    180f - yaw, e.getXRot(), Set.of(), TeleportTransition.DO_NOTHING));
            // riders face the mirrored way too (the vehicle's turn alone would rotate them)
            for (int i = 0; i < riders.size(); i++) {
                Entity r = riders.get(i);
                float ry = 180f - riderYaw[i];
                r.setYRot(ry);
                r.setYHeadRot(ry);
                if (r instanceof ServerPlayer rp) {
                    rp.connection.teleport(new PositionMoveRotation(Vec3.ZERO, Vec3.ZERO, ry, rp.getXRot()),
                            EnumSet.of(Relative.X, Relative.Y, Relative.Z, Relative.X_ROT,
                                    Relative.DELTA_X, Relative.DELTA_Y, Relative.DELTA_Z));
                }
            }
        }
        Vec3 after = e.position();
        for (Entity m : leashed) {
            Vec3 off = m.position().subtract(before);
            if (mirrored) off = new Vec3(off.x, off.y, -off.z);
            m.teleport(new TeleportTransition(level, after.add(off), m.getDeltaMovement(),
                    mirrored ? 180f - m.getYRot() : m.getYRot(), m.getXRot(), Set.of(), TeleportTransition.DO_NOTHING));
        }
        List<ServerPlayer> aboard = new java.util.ArrayList<>();
        if (player != null) aboard.add(player);
        for (Entity r : riders) if (r instanceof ServerPlayer rp) aboard.add(rp);
        for (ServerPlayer sp : aboard) {
            sp.resetFallDistance();
            var flight = (com.github.xandergos.terraindiffusionmc.mixin.ServerGamePacketListenerFlightAccessor) sp.connection;
            flight.terrainDiffusion$setAboveGroundTickCount(0);
            flight.terrainDiffusion$setAboveGroundVehicleTickCount(0);
        }
    }

    /**
     * Keeps the ground beyond the nearby edges loaded while a player (or a vehicle carrying one) is near them: over
     * the east or west edge, over the pole, and at a corner of the map both.
     */
    private static void preload(ServerLevel level, Entity p) {
        int view = level.getServer().getPlayerList().getViewDistance();
        double reach = (view + 8) * 16.0;
        double half = WorldPlanet.periodBlocks() / 2.0, zp = WorldPlanet.poleBlocks();
        double x = p.getX(), z = p.getZ();
        boolean nearEW = half - Math.abs(x) < reach, nearPole = zp - Math.abs(z) < reach;
        if (!nearEW && !nearPole) return;
        // where they would land if they went straight over each edge near them
        List<double[]> dests = new java.util.ArrayList<>(2);
        if (nearEW) dests.add(new double[]{x - Math.signum(x) * 2 * half, z});
        if (nearPole) dests.add(WorldPlanet.canonical(x, Math.signum(z) * (2 * zp) - z));
        for (double[] d : dests) {
            ChunkPos dest = ChunkPos.containing(BlockPos.containing(d[0], p.getY(), d[1]));
            level.getChunkSource().addTicketWithRadius(PRELOAD, dest, Math.min(view, 16));
            level.getChunkSource().addTicketWithRadius(CROSSING, dest, CROSSING_RADIUS);
        }
    }

    /** The world border of a new planet world: beyond the margin, so it never shows, but it still bounds strays. */
    public static void setBorder(ServerLevel level) {
        var border = level.getWorldBorder();
        double size = Math.min(5.9999968E7, WorldPlanet.periodBlocks() + 65_536.0);
        if (border.getSize() >= 5.9e7 && border.getCenterX() == 0) {
            border.setCenter(0, 0);
            border.setSize(size);
        }
    }

    /** Whether a move packet's position jumps by more than half the planet from where the server has the entity. */
    public static boolean staleMove(double packetX, double packetZ, Entity e) {
        if (!WorldPlanet.active() || e.level().dimension() != Level.OVERWORLD) return false;
        return Math.abs(packetX - e.getX()) > WorldPlanet.periodBlocks() / 4.0
                || Math.abs(packetZ - e.getZ()) > WorldPlanet.poleBlocks() / 2.0;
    }
}
