package com.github.xandergos.terraindiffusionmc.village;

import com.github.xandergos.terraindiffusionmc.config.TerrainDiffusionConfig;
import com.github.xandergos.terraindiffusionmc.world.SeaLevelShift;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerEntityEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.ai.goal.Goal;
import net.minecraft.world.entity.ai.memory.MemoryModuleType;
import net.minecraft.world.entity.ai.memory.WalkTarget;
import net.minecraft.world.entity.animal.equine.AbstractHorse;
import net.minecraft.world.entity.npc.villager.Villager;
import net.minecraft.world.entity.npc.wanderingtrader.WanderingTrader;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.phys.Vec3;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Travellers on the roads between settlements: villagers on foot, a few on horseback, and the odd wandering trader,
 * each walking along a road towards one of its two settlements and, on arrival, joining it (villagers stay as
 * residents, traders leave in their own time).
 *
 * <p>Spawned only near players (40-96 blocks away, on a road already generated there, in loaded chunks), at most
 * {@value #PER_PLAYER} within 160 blocks of a player and {@value #GLOBAL} in all. Steering: every second each
 * traveller gets the next point a few blocks ahead along the road (the routed road where its tile is known, else the
 * road's rough line): villagers through their walk target, traders through their wander target, horses through their
 * own navigation with a goal that keeps their idle wandering off (the rider is a passenger that does not steer, see
 * the {@code non_controlling_rider} tag). A traveller that makes no progress is pushed ahead along the road; a
 * mounted one that stays stuck gets off and walks. Travellers that end up more than 160 blocks from every player are
 * removed, and travellers loaded from a saved world (their trip was not saved) are removed as they load.
 */
public final class Travellers {
    public static final String TAG = "td_traveller";
    static final int PER_PLAYER = 3, GLOBAL = 24;

    /** One traveller's trip. */
    static final class Trip {
        final Entity mover;      // the walker, or the horse
        Entity rider;            // the villager on the horse
        final RoadNetwork.Link link;
        final int shift;         // link geometry is at x + shift in the world
        final boolean toB;
        final SettlementIndex.Settlement dest;
        final int destShift;
        double lastX, lastZ;
        int still, stuckTotal, pushes;
        long started;
        final String kind;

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
            SettlementPlan p = SettlementPlanner.peek(dest.id());
            return (p != null && !p.rejected ? p.centreX : dest.x()) + destShift;
        }

        double destZ() {
            SettlementPlan p = SettlementPlanner.peek(dest.id());
            return p != null && !p.rejected ? p.centreZ : dest.z();
        }

        double arriveRadius() {
            SettlementPlan p = SettlementPlanner.peek(dest.id());
            return p != null && !p.rejected ? Math.max(14, p.coreRadius * 0.55) : 10;
        }
    }

    /** Statistics since the server started. */
    public static final class Stats {
        public int spawned, walkers, riders, traders, arrived, joined, pushes, dismounts, gaveUp, despawnedFar, removedOnLoad;
    }

    public static final Stats STATS = new Stats();
    private static final Map<java.util.UUID, Trip> TRIPS = new ConcurrentHashMap<>();
    private static final List<Entity> TO_REMOVE = new ArrayList<>();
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
            Trip t = it.next().getValue();
            Entity m = t.mover;
            if (m.isRemoved() || !m.isAlive()) {
                // unloaded with its chunk (or died): if it loads again it is a stray and is removed then
                OWN.remove(m.getUUID());
                if (t.rider != null) OWN.remove(t.rider.getUUID());
                if (t.rider != null && !t.rider.isRemoved() && m.isAlive()) t.rider.removeTag(TAG);
                it.remove();
                continue;
            }
            double far = nearestAnchor(m, anchors);
            if (far > 160) {
                removeAll(m);
                STATS.despawnedFar++;
                it.remove();
                continue;
            }
            // arrived?
            double dd = Math.hypot(m.getX() - t.destX(), m.getZ() - t.destZ());
            if (dd < t.arriveRadius()) {
                arrive(level, t);
                it.remove();
                continue;
            }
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
                    Entity r = t.rider;
                    r.stopRiding();
                    STATS.dismounts++;
                    m.removeTag(TAG);
                    if (m instanceof Mob mob) mob.setPersistenceRequired();
                    it.remove();
                    Trip w = new Trip(r, t.link, t.shift, t.toB, "walker");
                    w.started = tick;
                    TRIPS.put(r.getUUID(), w);
                    continue;
                }
                if (t.stuckTotal >= 8) {
                    STATS.gaveUp++;
                    if (far > 32) removeAll(m);
                    else m.removeTag(TAG);
                    it.remove();
                    continue;
                }
            }
            Vec3 target = nextTarget(t, m.getX(), m.getZ(), 10 + push);
            if (target == null) continue;
            int tx = (int) Math.floor(target.x), tz = (int) Math.floor(target.z);
            if (!level.hasChunk(tx >> 4, tz >> 4)) continue;
            int ty = level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, tx, tz);
            BlockPos bp = new BlockPos(tx, ty, tz);
            if (m instanceof Villager v) {
                v.getBrain().setMemory(MemoryModuleType.WALK_TARGET, new WalkTarget(bp, 0.55f, 1));
            } else if (m instanceof WanderingTrader w) {
                w.setWanderTarget(bp);
            } else if (m instanceof Mob mob) {
                mob.getNavigation().moveTo(tx + 0.5, ty, tz + 0.5, 1.4);
            }
        }
    }

    /** The point about {@code ahead} blocks further along the road towards the destination. */
    static Vec3 nextTarget(Trip t, double x, double z, int ahead) {
        int T = RoadRouter.T();
        int tx = Math.floorDiv((int) Math.floor(x), T) * T, tz = Math.floorDiv((int) Math.floor(z), T) * T;
        // 1. the routed road in the destination's own area (towards the street exit: centreline runs exit -> P)
        RoadRouter.Part in = RoadRouter.peekInner(new SettlementIndex.Placed(t.dest, t.destShift), tx, tz);
        Vec3 v = onLegs(in, t.link.key, true, x, z, ahead, false);
        if (v != null) return v;
        // 2. the routed road in this tile (centreline runs a -> b)
        Vec3 o = onLegs(RoadRouter.peekTile(tx, tz), t.link.key, false, x, z, ahead, !t.toB);
        if (o != null) return o;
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

    private static Vec3 onLegs(RoadRouter.Part part, long key, boolean inner, double x, double z, int ahead, boolean backwards) {
        if (part == null) return null;
        RoadRouter.Leg bestLeg = null;
        int bj = -1;
        double bd = 12;
        for (RoadRouter.Leg leg : part.legs) {
            if (leg.link.key != key || leg.inner != inner) continue;
            for (int j = 0; j < leg.cx.length; j++) {
                double d = Math.hypot(leg.cx[j] + 0.5 - x, leg.cz[j] + 0.5 - z);
                if (d < bd) {
                    bd = d;
                    bestLeg = leg;
                    bj = j;
                }
            }
        }
        if (bestLeg == null) return null;
        int step = inner ? -ahead : backwards ? -ahead : ahead;
        int j = bj + step;
        if (inner && j < 0) j = 0;   // at the street exit: the arrival check takes over inside the village
        if (j < 0 || j >= bestLeg.cx.length) {
            if (inner) return new Vec3(bestLeg.cx[0] + 0.5, 0, bestLeg.cz[0] + 0.5);
            return null;   // off the end of this tile's part: the rough line carries on into the next tile
        }
        return new Vec3(bestLeg.cx[j] + 0.5, 0, bestLeg.cz[j] + 0.5);
    }

    private static void arrive(ServerLevel level, Trip t) {
        STATS.arrived++;
        Entity m = t.mover;
        if (t.rider != null) {
            Entity r = t.rider;
            r.stopRiding();
            r.removeTag(TAG);
            if (r instanceof Mob mob) mob.setPersistenceRequired();
            STATS.joined++;
            // the horse stays in the village if it has few horses, else it is led away (removed once out of sight)
            int horses = level.getEntitiesOfClass(AbstractHorse.class, m.getBoundingBox().inflate(48), h -> !h.entityTags().contains(TAG)).size();
            m.removeTag(TAG);
            if (horses >= 4 && level.getNearestPlayer(m, 32) == null) m.discard();
            else if (m instanceof Mob mob) mob.setPersistenceRequired();
            return;
        }
        m.removeTag(TAG);
        if (m instanceof WanderingTrader w) {
            w.setWanderTarget(null);
            w.setDespawnDelay(2400);
        } else {
            if (m instanceof Mob mob) mob.setPersistenceRequired();
            STATS.joined++;
        }
    }

    private static void removeAll(Entity e) {
        Entity root = e.getRootVehicle();
        for (Entity p : root.getIndirectPassengers()) p.discard();
        root.discard();
    }

    // ================================================================================================ spawning

    private static void spawnNear(ServerLevel level, double ax, double az) {
        int T = RoadRouter.T();
        List<Object[]> cands = new ArrayList<>();
        int tx0 = Math.floorDiv((int) ax - 96, T) * T, tz0 = Math.floorDiv((int) az - 96, T) * T;
        for (int tz = tz0; tz <= az + 96; tz += T)
            for (int tx = tx0; tx <= ax + 96; tx += T) {
                RoadRouter.Part p = RoadRouter.peekTile(tx, tz);
                if (p == null) continue;
                for (RoadRouter.Leg leg : p.legs)
                    for (int j = 0; j < leg.cx.length; j += 4) {
                        double d = Math.hypot(leg.cx[j] - ax, leg.cz[j] - az);
                        if (d < 40 || d > 96) continue;
                        cands.add(new Object[]{leg, j});
                    }
            }
        if (cands.isEmpty()) return;
        Object[] c = cands.get(RNG.nextInt(cands.size()));
        RoadRouter.Leg leg = (RoadRouter.Leg) c[0];
        int j = (Integer) c[1];
        int x = leg.cx[j], z = leg.cz[j];
        if (!level.hasChunk(x >> 4, z >> 4)) return;
        int y = level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, x, z);
        if (!level.getFluidState(new BlockPos(x, y - 1, z)).isEmpty()) return;
        RoadNetwork.Link l = leg.link;
        // the shift of the link in this frame: the leg's columns are world columns; find it from the rough line
        int shift = shiftOf(l, x, z);
        boolean toB;
        SettlementPlan pa = SettlementPlanner.peek(l.a.id()), pb = SettlementPlanner.peek(l.b.id());
        if (pa != null && pa.rejected && !(pb != null && pb.rejected)) toB = true;
        else if (pb != null && pb.rejected && !(pa != null && pa.rejected)) toB = false;
        else {
            // most travellers near a settlement are heading for it (arriving), the rest are setting out
            double da = Math.hypot(l.a.x() + shift - x, l.a.z() - z), db = Math.hypot(l.b.x() + l.bShift + shift - x, l.b.z() - z);
            toB = RNG.nextFloat() < 0.7f ? db < da : da < db;
        }
        float r = RNG.nextFloat();
        String kind = leg.cls == RoadNetwork.PATH || r < 0.55f ? "walker" : r < 0.8f ? "rider" : "trader";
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
