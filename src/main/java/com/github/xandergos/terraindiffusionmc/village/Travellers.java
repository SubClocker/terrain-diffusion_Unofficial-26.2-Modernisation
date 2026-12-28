package com.github.xandergos.terraindiffusionmc.village;

import com.github.xandergos.terraindiffusionmc.config.TerrainDiffusionConfig;
import com.github.xandergos.terraindiffusionmc.world.SeaLevelShift;
import com.github.xandergos.terraindiffusionmc.world.Loaded;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerEntityEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.core.BlockPos;
import net.minecraft.core.GlobalPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.Leashable;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.ai.goal.Goal;
import net.minecraft.world.entity.ai.memory.MemoryModuleType;
import net.minecraft.world.entity.ai.memory.WalkTarget;
import net.minecraft.world.entity.ai.village.poi.PoiManager;
import net.minecraft.world.entity.ai.village.poi.PoiRecord;
import net.minecraft.world.entity.ai.village.poi.PoiTypes;
import net.minecraft.world.entity.animal.equine.AbstractHorse;
import net.minecraft.world.entity.npc.villager.Villager;
import net.minecraft.world.entity.npc.wanderingtrader.WanderingTrader;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.BedBlock;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.pathfinder.Path;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Travellers on the roads between settlements: villagers on foot, a few on horseback, and the odd wandering trader,
 * each walking along a road towards one of its two settlements. A villager who arrives stays as a resident while the
 * place has more beds than villagers; otherwise he rests at the inn or in the middle of it and goes on along the next
 * road. Traders leave in their own time. Of those who set out from a place some are villagers that came to it as
 * travellers before, so that a place where a player sits for hours neither fills up nor empties.
 *
 * <p>Spawned only near players (40-96 blocks away, on a road already generated there, in loaded chunks), at most
 * {@value #PER_PLAYER} within 160 blocks of a player and {@value #GLOBAL} in all. Steering: every second each
 * traveller gets the next point a few blocks ahead along the road (the routed road where its tile is known, else the
 * road's rough line): villagers through their walk target, traders through their wander target, horses through their
 * own navigation with a goal that keeps their idle wandering off (the rider is a passenger that does not steer, see
 * the {@code non_controlling_rider} tag). One that has cut a bend and is beside the road makes for it again;
 * one that makes no progress steps aside, round what is in the way, and is sent farther ahead along the road when that does
 * not help; a mounted one that stays stuck gets off and walks. Travellers that end up more than 160 blocks from every player are
 * removed, some of them rest for a while at an inn they pass, and travellers loaded from a saved world (their trip was not saved) are removed as they load.
 * Whoever goes on or is left over (a horse that is not needed, somebody who can not get any further) is removed as soon as no player sees it.
 */
public final class Travellers {
    public static final String TAG = "td_traveller";
    /** Residents who came as travellers: they may set out again. Never anybody else, who may be a player's. */
    static final String SETTLED = "td_settled";
    static final int PER_PLAYER = 3, GLOBAL = 24;

    /** One traveller's trip. */
    static final class Trip {
        final Entity mover;      // the walker, or the horse
        Entity rider;            // the villager on the horse
        RoadNetwork.Link link;
        final int shift;         // link geometry is at x + shift in the world
        final boolean toB;
        final SettlementIndex.Settlement dest;
        final int destShift;
        double lastX, lastZ;
        int still, stuckTotal, pushes, frozen;
        long started, restUntil, asideUntil;
        boolean rested;
        final String kind;
        /** The place it goes on from, once it has been at one; null for one met on the road. */
        SettlementIndex.Settlement leaves;
        int leavesShift;

        Trip(Entity mover, RoadNetwork.Link link, int shift, boolean toB, String kind) {
            this.mover = mover;
            this.link = link;
            this.shift = shift;
            this.toB = toB;
            this.dest = toB ? link.b : link.a;
            this.destShift = shift + (toB ? link.bShift : 0);
            this.kind = kind;
            this.lastX = mover.getX();
            this.lastZ = mover.getZ();
        }

        double destX() {
            SettlementPlan p = RoadBook.place(dest);
            return p != null && !p.rejected ? p.centreX + destShift : end(link, toB)[0] + shift;
        }

        double destZ() {
            SettlementPlan p = RoadBook.place(dest);
            return p != null && !p.rejected ? p.centreZ : end(link, toB)[1];
        }

        double arriveRadius() {
            SettlementPlan p = RoadBook.place(dest);
            return p != null && !p.rejected ? Math.max(14, p.coreRadius * 0.55) : RoadNetwork.lone(dest) ? 5 : 10;
        }
    }

    /** Where a road leads at one end, {x, z} in the frame of its line: the middle of a settlement, or the gate of a monastery or a castle (whose place in the list may lie hundreds of blocks away). */
    static double[] end(RoadNetwork.Link l, boolean b) {
        if (!b) return new double[]{l.a.x(), l.a.z()};
        if (!RoadNetwork.lone(l.b)) return new double[]{l.bx(), l.b.z()};
        double[][] w = LoneStand.walk(l.b);
        return w == null ? new double[]{l.pbx, l.pbz} : new double[]{w[0][0] + l.bShift, w[1][0]};
    }

    /** Statistics since the server started. */
    public static final class Stats {
        public int spawned, walkers, riders, traders, arrived, joined, wentOn, setOut, ledAway, pushes, dismounts, gaveUp, despawnedFar, removedOnLoad;
    }

    public static final Stats STATS = new Stats();
    private static final Map<java.util.UUID, Trip> TRIPS = new ConcurrentHashMap<>();
    private static final List<Entity> TO_REMOVE = new ArrayList<>();
    /** What is left over from trips and goes as soon as no player sees it. */
    private static final List<Entity> LEFT = new ArrayList<>();
    /** Travellers spawned in this server session (a saved traveller loading from disk is not among them). */
    private static final java.util.Set<java.util.UUID> OWN = ConcurrentHashMap.newKeySet();
    private static final Random RNG = new Random();
    /** A test anchor that counts as a player (console tests); null when off. */
    static volatile int[] anchor;
    private static long tick;

    private Travellers() {
    }

    public static boolean enabled() {
        return RoadNetwork.enabled() && TerrainDiffusionConfig.readBoolean("worldgen.travellers", true);
    }

    public static void register() {
        ServerTickEvents.END_SERVER_TICK.register(Travellers::onTick);
        ServerEntityEvents.ENTITY_LOAD.register((e, level) -> {
            if (e.entityTags().contains(TAG) && !OWN.contains(e.getUUID())) {
                synchronized (TO_REMOVE) {
                    TO_REMOVE.add(e);
                }
            }
        });
        net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents.SERVER_STOPPED.register(s -> {
            TRIPS.clear();
            OWN.clear();
            LEFT.clear();
            synchronized (TO_REMOVE) {
                TO_REMOVE.clear();
            }
        });
    }

    public static int active() {
        return TRIPS.size();
    }

    // ================================================================================================ tick

    private static void onTick(MinecraftServer server) {
        tick++;
        synchronized (TO_REMOVE) {
            for (Entity e : TO_REMOVE) {
                if (e.isRemoved() || OWN.contains(e.getUUID())) continue;
                removeAll(e);
                STATS.removedOnLoad++;
            }
            TO_REMOVE.clear();
        }
        if (tick % 20 != 0) return;
        ServerLevel level = server.overworld();
        if (level == null || !SeaLevelShift.isOurs(level.getChunkSource().getGenerator()) || !enabled()) return;
        List<double[]> anchors = new ArrayList<>();
        for (var p : level.players()) if (!p.isSpectator()) anchors.add(new double[]{p.getX(), p.getZ()});
        int[] a = anchor;
        if (a != null) anchors.add(new double[]{a[0], a[1]});
        steerAll(level, anchors);
        clear(level, anchors);
        if (tick % 400 == 0) {
            for (double[] an : anchors) {
                if (TRIPS.size() >= GLOBAL) break;
                int near = 0;
                for (Trip t : TRIPS.values()) if (Math.hypot(t.mover.getX() - an[0], t.mover.getZ() - an[1]) < 160) near++;
                if (near >= PER_PLAYER || RNG.nextFloat() > 0.6f) continue;
                try {
                    spawnNear(level, an[0], an[1]);
                } catch (RuntimeException e) {
                    // a failed spawn attempt only means no traveller this time
                }
            }
        }
    }

    private static double nearestAnchor(Entity e, List<double[]> anchors) {
        double best = Double.MAX_VALUE;
        for (double[] a : anchors) best = Math.min(best, Math.hypot(e.getX() - a[0], e.getZ() - a[1]));
        return best;
    }

    private static void steerAll(ServerLevel level, List<double[]> anchors) {
        for (Iterator<Map.Entry<java.util.UUID, Trip>> it = TRIPS.entrySet().iterator(); it.hasNext(); ) {
            Map.Entry<java.util.UUID, Trip> e = it.next();
            Trip t = e.getValue();
            Entity m = t.mover;
            if (m.isRemoved() || !m.isAlive()) {
                // unloaded with its chunk (or died): if it loads again it is a stray and is removed then
                OWN.remove(m.getUUID());
                it.remove();
                // whoever has lost his horse walks on
                if (t.rider != null && t.rider.isAlive()) walk(t);
                else if (t.rider != null) OWN.remove(t.rider.getUUID());
                continue;
            }
            double far = nearestAnchor(m, anchors);
            if (far > 160) {
                removeAll(m);
                STATS.despawnedFar++;
                it.remove();
                continue;
            }
            if (t.leaves != null && far > 48 && unseen(level, m)) {
                removeAll(m);
                STATS.ledAway++;
                it.remove();
                continue;
            }
            // out at the edge of the world that lives: he is not stuck, he stands because nothing there moves
            if (!level.isPositionEntityTicking(m.blockPosition())) {
                t.still = 0;
                if (++t.frozen > 60 && far > 48 && unseen(level, m)) {
                    removeAll(m);
                    STATS.despawnedFar++;
                    it.remove();
                }
                continue;
            }
            t.frozen = 0;
            // arrived?
            double dd = Math.hypot(m.getX() - t.destX(), m.getZ() - t.destZ());
            if (dd < t.arriveRadius()) {
                if (RoadNetwork.lone(t.dest)) {   // at the gate of a monastery or a castle: a rest, and back again
                    Trip back = new Trip(m, t.link, t.shift, !t.toB, t.kind);
                    back.rider = t.rider;
                    back.started = tick;
                    back.restUntil = tick + 1200;
                    e.setValue(back);
                    continue;
                }
                if (searched == tick) continue;   // (a way to a bed has been looked for already: the next one a second later)
                it.remove();
                arrive(level, t);
                continue;
            }
            // a rest at an inn on the way
            if (tick < t.restUntil) {
                t.still = 0;
                continue;
            }
            if (!t.rested) {
                BlockPos inn = inn(m.getX(), m.getZ());
                if (inn != null) {
                    t.rested = true;
                    if (RNG.nextFloat() < 0.6f) {
                        t.restUntil = tick + 400 + RNG.nextInt(800);
                        send(m, inn);
                        continue;
                    }
                }
            }
            if (tick < t.asideUntil) continue;
            // progress
            double moved = Math.hypot(m.getX() - t.lastX, m.getZ() - t.lastZ);
            t.lastX = m.getX();
            t.lastZ = m.getZ();
            if (moved < 0.25 && tick - t.started > 60) t.still++;
            else t.still = 0;
            int push = 0;
            if (t.still >= 5) {
                t.still = 0;
                t.stuckTotal++;
                t.pushes++;
                STATS.pushes++;
                push = 10 * t.stuckTotal;
                if (t.rider != null && t.stuckTotal >= 2) {
                    // stuck on horseback: get off and walk; the horse stays behind
                    t.rider.stopRiding();
                    STATS.dismounts++;
                    LEFT.add(m);
                    it.remove();
                    walk(t);
                    continue;
                }
                if (t.stuckTotal >= 8) {
                    STATS.gaveUp++;
                    LEFT.add(m);
                    it.remove();
                    continue;
                }
            }
            Vec3 target = nextTarget(t, m.getX(), m.getZ(), 10 + push);
            if (target == null) continue;
            // (every other time, first on the one side and then on the other)
            if (push > 0 && t.stuckTotal % 2 == 1 && aside(level, t, target, t.stuckTotal % 4 == 1 ? 1 : -1)) continue;
            if (push == 0) {
                // who has cut a bend and is beside the road goes back to it the shortest way: only there is his headroom kept free
                Vec3 road = nextTarget(t, m.getX(), m.getZ(), 2);
                double off = road == null ? 0 : Math.hypot(road.x - m.getX(), road.z - m.getZ());
                if (off > 4 && off < 14) target = road;
            }
            int tx = (int) Math.floor(target.x), tz = (int) Math.floor(target.z);
            if (!Loaded.at(level, tx, tz)) continue;
            int ty = level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, tx, tz);
            send(m, new BlockPos(tx, ty, tz));
        }
    }

    /**
     * Sends somebody who does not get on four blocks to the side and three ahead, for four seconds: a bough over a road with
     * snow on it leaves less room than a way through it seems to have. False where there is no ground to walk on.
     */
    private static boolean aside(ServerLevel level, Trip t, Vec3 ahead, int side) {
        Entity m = t.mover;
        double dx = ahead.x - m.getX(), dz = ahead.z - m.getZ(), d = Math.max(1, Math.hypot(dx, dz));
        int x = (int) Math.floor(m.getX() + (3 * dx - 4 * side * dz) / d), z = (int) Math.floor(m.getZ() + (3 * dz + 4 * side * dx) / d);
        if (!Loaded.at(level, x, z)) return false;
        int y = level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, x, z);
        if (Math.abs(y - m.getY()) > 2.5 || !level.getFluidState(new BlockPos(x, y - 1, z)).isEmpty()) return false;
        t.asideUntil = tick + 80;
        send(m, new BlockPos(x, y, z));
        return true;
    }

    /** Goes on with a trip on foot. */
    private static void walk(Trip t) {
        Trip w = new Trip(t.rider, t.link, t.shift, t.toB, "walker");
        w.started = tick;
        w.leaves = t.leaves;
        w.leavesShift = t.leavesShift;
        TRIPS.put(t.rider.getUUID(), w);
    }

    /** Removes what is left over from trips where nobody sees it go; a horse that a player has taken is his. */
    private static void clear(ServerLevel level, List<double[]> anchors) {
        for (Iterator<Entity> it = LEFT.iterator(); it.hasNext(); ) {
            Entity e = it.next();
            boolean gone = !e.isAlive(), taken = e.getFirstPassenger() instanceof Player || e instanceof Leashable l && l.isLeashed();
            if (!gone && !taken && (nearestAnchor(e, anchors) <= 24 || !unseen(level, e))) continue;
            it.remove();
            if (gone) OWN.remove(e.getUUID());
            else if (taken) {
                OWN.remove(e.getUUID());
                e.removeTag(TAG);
                if (e instanceof Mob mob) mob.setPersistenceRequired();
            } else {
                removeAll(e);
                STATS.ledAway++;
            }
        }
    }

    private static boolean unseen(ServerLevel level, Entity e) {
        for (var p : level.players()) {
            if (p.isSpectator() || p.distanceToSqr(e) > 128 * 128) continue;   // (nobody sees farther)
            // where the land between them is not finished it cannot be asked without waiting for it: he may see it
            if (p.distanceToSqr(e) < 24 * 24 || !Loaded.land(level, Math.min(p.getBlockX(), e.getBlockX()), Math.min(p.getBlockZ(), e.getBlockZ()),
                    Math.max(p.getBlockX(), e.getBlockX()), Math.max(p.getBlockZ(), e.getBlockZ())) || p.hasLineOfSight(e)) return false;
        }
        return true;
    }

    /** The way out of the place it goes on from: down the street that its road becomes there; null once it is on the road. */
    private static Vec3 outward(Trip t, double x, double z, int ahead) {
        SettlementPlan p = t.leaves == null ? null : RoadBook.place(t.leaves);
        if (p == null || p.rejected) return null;
        for (SettlementPlan.Street q : p.streets) {
            if (q.link() != t.link.key) continue;
            Vec3 v = along(q.xs(), q.zs(), t.leavesShift, x, z, ahead, false);
            if (v != null) return v;
            double edge = Math.hypot(q.xs()[0] - p.centreX, q.zs()[0] - p.centreZ);
            if (Math.hypot(q.xs()[0] + t.leavesShift - x, q.zs()[0] - z) < 12 || Math.hypot(x - t.leavesShift - p.centreX, z - p.centreZ) > edge - 4) return null;
            // not on that street yet: to its nearest place
            int best = 0;
            double bd = Double.MAX_VALUE;
            for (int i = 0; i < q.xs().length; i++) {
                double d = Math.hypot(q.xs()[i] + t.leavesShift - x, q.zs()[i] - z);
                if (d < bd) {
                    bd = d;
                    best = i;
                }
            }
            return new Vec3(q.xs()[best] + t.leavesShift, 0, q.zs()[best]);
        }
        return null;
    }

    /** The point about {@code ahead} blocks further along the road towards the destination. */
    static Vec3 nextTarget(Trip t, double x, double z, int ahead) {
        Vec3 out = outward(t, x, z, ahead);
        if (out != null) return out;
        // 1. the street the road becomes in the destination (it runs from the edge inwards)
        SettlementPlan plan = RoadBook.place(t.dest);
        if (plan != null) for (SettlementPlan.Street q : plan.streets) {
            if (q.link() != t.link.key) continue;
            Vec3 v = along(q.xs(), q.zs(), t.destShift, x, z, ahead, true);
            if (v != null) return v;
        }
        // the way between the road and the gate of a monastery or a castle (it runs from the gate outwards)
        double[][] w = RoadNetwork.lone(t.link.b) ? LoneStand.walk(t.link.b) : null;
        if (w != null) {
            Vec3 v = along(w[0], w[1], t.shift + t.link.bShift, x, z, ahead, !t.toB);
            if (v != null) return v;
        }
        // 2. the road in this tile (it runs from a to b)
        RoadBook.Tile tile = RoadBook.peek((int) Math.floor(x), (int) Math.floor(z));
        if (tile != null) for (RoadTile.Pass q : tile.passes()) {
            if (q.link().key != t.link.key || q.line == null) continue;
            if (RoadNetwork.lone(q.link().b)) t.link = q.link();   // (only the last tile knows where on the ground it ends)
            Vec3 v = along(q.line.x, q.line.z, 0, x, z, ahead, t.toB);
            if (v != null) return v;
        }
        // 3. the road's rough line
        RoadNetwork.Link l = t.link;
        double best = Double.MAX_VALUE, arc = 0;
        for (int i = 0; i + 1 < l.xs.length; i++) {
            double ax = l.xs[i] + t.shift, az = l.zs[i], bx = l.xs[i + 1] + t.shift, bz = l.zs[i + 1];
            double dx = bx - ax, dz = bz - az, l2 = dx * dx + dz * dz;
            double u = l2 == 0 ? 0 : Math.max(0, Math.min(1, ((x - ax) * dx + (z - az) * dz) / l2));
            double d = Math.hypot(x - (ax + u * dx), z - (az + u * dz));
            if (d < best) {
                best = d;
                arc = l.cum[i] + u * Math.sqrt(l2);
            }
        }
        double want = t.toB ? arc + ahead : arc - ahead;
        if (t.toB && want >= l.length() || !t.toB && want <= 0) {
            // past the road's end point: head for the settlement
            return new Vec3(t.destX(), 0, t.destZ());
        }
        for (int i = 0; i + 1 < l.xs.length; i++) {
            if (want > l.cum[i + 1]) continue;
            double u = (want - l.cum[i]) / Math.max(1e-9, l.cum[i + 1] - l.cum[i]);
            return new Vec3(l.xs[i] + t.shift + u * (l.xs[i + 1] - l.xs[i]), 0, l.zs[i] + u * (l.zs[i + 1] - l.zs[i]));
        }
        return new Vec3(t.destX(), 0, t.destZ());
    }

    /** The point {@code ahead} blocks on along a line close by, or null when it is not near or ends before that. */
    private static Vec3 along(double[] xs, double[] zs, int shift, double x, double z, int ahead, boolean forward) {
        int best = -1;
        double bd = 12;
        for (int i = 0; i < xs.length; i++) {
            double d = Math.hypot(xs[i] + shift - x, zs[i] - z);
            if (d < bd) {
                bd = d;
                best = i;
            }
        }
        if (best < 0) return null;
        double run = 0;
        for (int i = best, sg = forward ? 1 : -1; i + sg >= 0 && i + sg < xs.length; i += sg) {
            run += Math.hypot(xs[i + sg] - xs[i], zs[i + sg] - zs[i]);
            if (run >= ahead) return new Vec3(xs[i + sg] + shift, 0, zs[i + sg]);
        }
        return null;   // off the end: the next part of the road takes over
    }

    /** Before the door of the inn a traveller is passing, or null. */
    private static BlockPos inn(double x, double z) {
        RoadBook.Tile tile = RoadBook.peek((int) Math.floor(x), (int) Math.floor(z));
        if (tile != null) for (BlockPos b : tile.inns()) if (Math.hypot(b.getX() - x, b.getZ() - z) < 12) return b;
        return null;
    }

    private static void arrive(ServerLevel level, Trip t) {
        STATS.arrived++;
        Entity m = t.mover;
        if (m instanceof WanderingTrader w) {
            m.removeTag(TAG);
            w.setWanderTarget(null);
            w.setDespawnDelay(2400);
            return;
        }
        Entity r = t.rider == null ? m : t.rider;
        if (!(r instanceof Villager v) || !settle(level, t, v)) {
            goOn(t);
            return;
        }
        if (t.rider != null) {
            r.stopRiding();
            // the horse stays in the village if it has few horses, else it is led away
            int horses = level.getEntitiesOfClass(AbstractHorse.class, m.getBoundingBox().inflate(48), h -> !h.entityTags().contains(TAG)).size();
            if (horses >= HORSES) LEFT.add(m);
            else stay(m);
        }
        stay(r);
        r.addTag(SETTLED);
        STATS.joined++;
    }

    /** Among so many free beds near him a newcomer looks for a way, once. */
    private static final int BEDS = 8;
    /** When that was done last. */
    private static long searched = -1;

    /** So many horses a place keeps of those that travellers come on. */
    private static final int HORSES = 4;

    private static void stay(Entity e) {
        e.removeTag(TAG);
        if (e instanceof Mob mob) mob.setPersistenceRequired();
    }

    /**
     * Gives an arriving villager a bed of the place, as far as it is loaded; false if there are not more beds than villagers, or all
     * are taken or have no way to them from here: a bed that he cannot get to he would give up within a minute, and stand behind
     * its house. Without a bed of his own he would stroll away, no longer be counted and make room for the next.
     */
    private static boolean settle(ServerLevel level, Trip t, Villager v) {
        SettlementPlan p = RoadBook.place(t.dest);
        double x = t.destX(), z = t.destZ(), y = t.mover.getY();
        int r = p != null && !p.rejected ? Math.min(p.radius, p.coreRadius + 32) : 48, beds = 0;
        List<BlockPos> free = new ArrayList<>();
        PoiManager poi = level.getPoiManager();
        for (int cz = (int) Math.floor(z - r) >> 4; cz <= (int) Math.floor(z + r) >> 4; cz++)
            for (int cx = (int) Math.floor(x - r) >> 4; cx <= (int) Math.floor(x + r) >> 4; cx++) {
                if (level.getChunkSource().getChunkNow(cx, cz) == null) continue;
                for (PoiRecord b : poi.getInChunk(h -> h.is(PoiTypes.HOME), new ChunkPos(cx, cz), PoiManager.Occupancy.ANY).toList()) {
                    beds++;
                    // (Minecraft takes a bed that is marked as slept in from whoever is awake)
                    if (b.hasSpace() && !level.getBlockState(b.getPos()).getOptionalValue(BedBlock.OCCUPIED).orElse(true)) free.add(b.getPos());
                }
            }
        if (free.isEmpty()) return false;
        // (the crew of a caravan sits on it and does not live here; who came as a traveller and has strolled out of the place still does)
        AABB box = new AABB(x - r, y - 64, z - r, x + r, y + 64, z + r);
        if (level.getEntitiesOfClass(Villager.class, box.inflate(64, 0, 64), o -> !o.isNoAi() && !o.entityTags().contains(TAG) && (o.entityTags().contains(SETTLED) || box.contains(o.position()))).size() >= beds) return false;
        // the nearest one that he finds a way to, all in one search as villagers do it themselves
        free.sort(Comparator.comparingDouble(b -> b.distToCenterSqr(v.position())));
        searched = tick;
        Path way = v.getNavigation().createPath(Set.copyOf(free.subList(0, Math.min(BEDS, free.size()))), 1);
        if (way == null || !way.canReach()) return false;
        BlockPos bed = way.getTarget();
        if (poi.take(h -> h.is(PoiTypes.HOME), (h, at) -> at.equals(bed), bed, 1).isEmpty()) return false;
        v.releasePoi(MemoryModuleType.HOME);
        v.getBrain().setMemory(MemoryModuleType.HOME, GlobalPos.of(level.dimension(), bed));
        v.getBrain().eraseMemory(MemoryModuleType.CANT_REACH_WALK_TARGET_SINCE);   // (from his journey: it would count against the bed)
        return true;
    }

    /** There is no bed for it: a rest at the inn or in the middle of the place, then on along another road, or back along the same where there is no other. */
    private static void goOn(Trip t) {
        STATS.wentOn++;
        List<RoadNetwork.PlacedLink> ways = new ArrayList<>();
        for (RoadNetwork.PlacedLink q : RoadNetwork.linksOf(t.dest)) if (q.l().key != t.link.key && q.l().joins()) ways.add(q);
        RoadNetwork.PlacedLink q = ways.isEmpty() ? null : ways.get(RNG.nextInt(ways.size()));
        Trip n = q == null ? new Trip(t.mover, t.link, t.shift, !t.toB, t.kind) : new Trip(t.mover, q.l(), t.destShift + q.shiftX(), q.l().a.id() == t.dest.id(), t.kind);
        n.rider = t.rider;
        n.started = tick;
        n.leaves = t.dest;
        n.leavesShift = t.destShift;
        n.rested = true;
        n.restUntil = tick + 600 + RNG.nextInt(1200);
        TRIPS.put(n.mover.getUUID(), n);
        double x = t.destX(), z = t.destZ();
        SettlementPlan p = RoadBook.place(t.dest);
        if (p == null || p.rejected) return;
        double least = Double.MAX_VALUE;
        for (BlockPos b : RoadBook.rests(p)) {
            double bx = b.getX() + 0.5 + t.destShift, bz = b.getZ() + 0.5, d = Math.hypot(bx - n.mover.getX(), bz - n.mover.getZ());
            if (d >= least) continue;
            least = d;
            x = bx;
            z = bz;
        }
        send(n.mover, new BlockPos((int) Math.floor(x), p.centreY, (int) Math.floor(z)));
    }

    /** Sends a walker, a trader or a horse to a place. */
    private static void send(Entity m, BlockPos at) {
        if (m instanceof Villager v) v.getBrain().setMemory(MemoryModuleType.WALK_TARGET, new WalkTarget(at, 0.55f, 1));
        else if (m instanceof WanderingTrader w) w.setWanderTarget(at);
        else if (m instanceof Mob mob) mob.getNavigation().moveTo(at.getX() + 0.5, at.getY(), at.getZ() + 0.5, 1.4);
    }

    /** Takes a traveller out of the world, and who rides on it. A bed or a place of work that a villager had claimed is free again. */
    private static void removeAll(Entity e) {
        for (Entity p : List.copyOf(e.getPassengers())) if (!(p instanceof Player)) removeAll(p);
        OWN.remove(e.getUUID());
        if (e instanceof Villager v) {
            if (v.isSleeping()) v.stopSleeping();   // else his bed stays marked as slept in for ever
            for (var memory : Villager.POI_MEMORIES.keySet()) v.releasePoi(memory);
        }
        e.discard();
    }

    // ================================================================================================ spawning

    private static void spawnNear(ServerLevel level, double ax, double az) {
        int T = Terrain.size();
        record Place(RoadTile.Pass pass, int i) {
        }
        List<Place> places = new ArrayList<>();
        for (int tz = Math.floorDiv((int) az - 96, T) * T; tz <= az + 96; tz += T)
            for (int tx = Math.floorDiv((int) ax - 96, T) * T; tx <= ax + 96; tx += T) {
                RoadBook.Tile r = RoadBook.peek(tx, tz);
                if (r == null) continue;
                for (RoadTile.Pass p : r.passes()) {
                    if (p.line == null) continue;
                    for (int j = 0; j < p.line.n; j += 4) {
                        double d = Math.hypot(p.line.x[j] - ax, p.line.z[j] - az);
                        if (d >= 40 && d <= 96) places.add(new Place(p, j));
                    }
                }
            }
        if (places.isEmpty()) return;
        Place c = places.get(RNG.nextInt(places.size()));
        int x = (int) Math.floor(c.pass.line.x[c.i]), z = (int) Math.floor(c.pass.line.z[c.i]);
        if (!Loaded.at(level, x, z) || !level.isPositionEntityTicking(new BlockPos(x, 0, z))) return;
        int y = level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, x, z);
        if (!level.getFluidState(new BlockPos(x, y - 1, z)).isEmpty()) return;
        RoadNetwork.Link l = c.pass.link();
        // the shift of the link in this frame: the tile's roads are in world columns; find it from the rough line
        int shift = shiftOf(l, x, z);
        boolean toB;
        SettlementPlan pa = RoadBook.place(l.a), pb = RoadBook.place(l.b);
        if (pa != null && pa.rejected && !(pb != null && pb.rejected)) toB = true;
        else if (pb != null && pb.rejected && !(pa != null && pa.rejected)) toB = false;
        else {
            // most travellers near a settlement are heading for it (arriving), the rest are setting out
            double[] a = end(l, false), b = end(l, true);
            double da = Math.hypot(a[0] + shift - x, a[1] - z), db = Math.hypot(b[0] + shift - x, b[1] - z);
            toB = RNG.nextFloat() < 0.7f ? db < da : da < db;
        }
        float r = RNG.nextFloat();
        String kind = l.cls == RoadNetwork.PATH || r < 0.55f ? "walker" : r < 0.8f ? "rider" : "trader";
        // somebody sets out: one who came as a traveller himself, if there is one
        SettlementIndex.Settlement from = toB ? l.a : l.b;
        int fromShift = toB ? shift : shift + l.bShift;
        Villager old = kind.equals("walker") ? settled(level, from, fromShift, ax, y, az) : null;
        if (old != null) {
            old.addTag(TAG);
            OWN.add(old.getUUID());
            Trip t = new Trip(old, l, shift, toB, kind);
            t.leaves = from;
            t.leavesShift = fromShift;
            t.started = tick;
            TRIPS.put(old.getUUID(), t);
            STATS.setOut++;
            return;
        }
        Entity mover;
        Entity rider = null;
        switch (kind) {
            case "trader" -> {
                WanderingTrader w = EntityTypes.WANDERING_TRADER.create(level, EntitySpawnReason.EVENT);
                if (w == null) return;
                w.snapTo(x + 0.5, y, z + 0.5, RNG.nextFloat() * 360f, 0f);
                w.finalizeSpawn(level, level.getCurrentDifficultyAt(new BlockPos(x, y, z)), EntitySpawnReason.EVENT, null);
                w.setDespawnDelay(48000);
                mover = w;
                STATS.traders++;
            }
            case "rider" -> {
                var horse = EntityTypes.HORSE.create(level, EntitySpawnReason.EVENT);
                Villager v = EntityTypes.VILLAGER.create(level, EntitySpawnReason.EVENT);
                if (horse == null || v == null) return;
                horse.snapTo(x + 0.5, y, z + 0.5, RNG.nextFloat() * 360f, 0f);
                horse.finalizeSpawn(level, level.getCurrentDifficultyAt(new BlockPos(x, y, z)), EntitySpawnReason.EVENT, null);
                horse.setTamed(true);
                horse.setItemSlot(EquipmentSlot.SADDLE, new ItemStack(Items.SADDLE));
                horse.getGoalSelector().addGoal(0, new HoldCourse(horse));
                villager(level, v, x, y, z);
                mover = horse;
                rider = v;
                STATS.riders++;
            }
            default -> {
                Villager v = EntityTypes.VILLAGER.create(level, EntitySpawnReason.EVENT);
                if (v == null) return;
                villager(level, v, x, y, z);
                mover = v;
                STATS.walkers++;
            }
        }
        mover.addTag(TAG);
        OWN.add(mover.getUUID());
        if (rider != null) OWN.add(rider.getUUID());
        level.addFreshEntity(mover);
        if (rider != null) {
            rider.addTag(TAG);
            level.addFreshEntity(rider);
            rider.startRiding(mover, true, false);
        }
        Trip t = new Trip(mover, l, shift, toB, kind);
        t.rider = rider;
        t.started = tick;
        TRIPS.put(mover.getUUID(), t);
        STATS.spawned++;
    }

    /** A resident of a place near a player who once came as a traveller and whom nobody would miss: without a name, no partner in trade, awake; or null. */
    private static Villager settled(ServerLevel level, SettlementIndex.Settlement s, int shift, double ax, double y, double az) {
        SettlementPlan p = RoadBook.place(s);
        if (p == null || p.rejected || Math.hypot(p.centreX + shift - ax, p.centreZ - az) > p.radius + 96) return null;
        List<Villager> all = level.getEntitiesOfClass(Villager.class, new AABB(ax - 96, y - 64, az - 96, ax + 96, y + 64, az + 96),
                v -> v.entityTags().contains(SETTLED) && !v.entityTags().contains(TAG) && v.isAlive() && !v.isSleeping() && !v.isPassenger() && !v.isLeashed() && !v.hasCustomName() && v.getVillagerXp() == 0 && v.getTradingPlayer() == null
                        && Math.hypot(v.getX() - p.centreX - shift, v.getZ() - p.centreZ) < p.radius);
        return all.isEmpty() ? null : all.get(RNG.nextInt(all.size()));
    }

    private static void villager(ServerLevel level, Villager v, int x, int y, int z) {
        v.snapTo(x + 0.5, y, z + 0.5, RNG.nextFloat() * 360f, 0f);
        v.finalizeSpawn(level, level.getCurrentDifficultyAt(new BlockPos(x, y, z)), EntitySpawnReason.EVENT, null);
        String[] profs = {"cartographer", "leatherworker", "shepherd", "fletcher", "mason", "farmer", "none", "none"};
        String prof = profs[RNG.nextInt(profs.length)];
        if (!prof.equals("none"))
            BuiltInRegistries.VILLAGER_PROFESSION.get(Identifier.fromNamespaceAndPath("minecraft", prof))
                    .ifPresent(h -> v.setVillagerData(v.getVillagerData().withProfession(h)));
    }

    /** The multiple of the planet period that puts link l's rough line near (x, z) (0 off planets). */
    private static int shiftOf(RoadNetwork.Link l, int x, int z) {
        if (!com.github.xandergos.terraindiffusionmc.world.WorldPlanet.active()) return 0;
        int P = com.github.xandergos.terraindiffusionmc.world.WorldPlanet.periodBlocks();
        double mid = (l.minX + l.maxX) / 2;
        return (int) Math.round((x - mid) / P) * P;
    }

    /** Keeps a travelling horse on course: holds the movement slot so its idle wandering does not start. */
    static final class HoldCourse extends Goal {
        private final Mob mob;

        HoldCourse(Mob mob) {
            this.mob = mob;
            setFlags(EnumSet.of(Flag.MOVE, Flag.JUMP));
        }

        @Override
        public boolean canUse() {
            return TRIPS.containsKey(mob.getUUID());
        }
    }

    // ================================================================================================ test anchor

    /** Console tests: a position that counts as a player for spawning and despawning (null to stop). */
    public static void setAnchor(int[] a) {
        anchor = a;
    }
}
