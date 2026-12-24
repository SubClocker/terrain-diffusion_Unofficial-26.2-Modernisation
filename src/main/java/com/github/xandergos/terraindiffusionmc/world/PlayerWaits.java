package com.github.xandergos.terraindiffusionmc.world;

import net.minecraft.network.protocol.game.ClientboundMoveVehiclePacket;
import net.minecraft.network.protocol.game.ServerboundMovePlayerPacket;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.PositionMoveRotation;
import net.minecraft.world.entity.Relative;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.slf4j.LoggerFactory;

/**
 * A player whose land is not finished, as after a teleport to a place where nobody has been, waits for it; the game does
 * not. The first thing a player's tick asks is whether his head is in a wall, and that question holds the server's thread
 * until the chunk has been made: no other player, animal or clock moves meanwhile, for as long as the terrain models take.
 *
 * <p>So his tick is left out until the chunks he touches are finished, as the game does it for a spectator outside the
 * world's chunks, and he is treated like one whose own game is still loading: nothing hurts him, and nothing that he does is
 * listened to, as every such thing asks for blocks. His own game lets him sink slowly while it has no ground; when the land
 * is there he is told once more where he stands. One who flies by himself does not sink and may go on.
 */
public final class PlayerWaits {
    /** After this time (ns) the game may wait for the chunk in its own way, in case nobody makes it. */
    private static final long LONGEST = 120_000_000_000L;

    /** What every player has. */
    public interface Waiting {
        State terrainDiffusionMc$waiting();
    }

    public static final class State {
        /** When the wait began (System.nanoTime), if it goes on. */
        private long since;
        private boolean waits, tooLong;
        /** Where his own game last said that he goes, if the land there is not finished. */
        private AABB towards;
    }

    private PlayerWaits() {
    }

    private static State of(ServerPlayer p) {
        return ((Waiting) p).terrainDiffusionMc$waiting();
    }

    /** Whether the player's tick is left out for now, and whatever he does. */
    public static boolean waits(ServerPlayer p) {
        State s = of(p);
        return s.waits || !s.tooLong && !finished(p.level(), p.getBoundingBox());   // (he may have been sent there since his last tick)
    }

    /** Before the game listens to where the player, or what he steers, goes: land that is not finished holds him, not the game. */
    public static void towards(ServerPlayer p, Entity moved, double x, double z) {
        State s = of(p);
        double dx = x - moved.getX(), dz = z - moved.getZ();
        if (s.tooLong || !(dx * dx + dz * dz <= 100)) return;   // (more than ten blocks at once are not believed by the game either)
        AABB there = moved.getBoundingBox().move(dx, 0, dz);
        if (finished(p.level(), there)) return;
        s.towards = there;
        begin(s);
    }

    private static void begin(State s) {
        if (s.waits) return;
        s.waits = true;
        s.since = System.nanoTime();
    }

    /**
     * One who flies by himself does not sink, so he may go on while he waits: his place is written down as his game tells
     * it, without a look at the blocks there.
     */
    public static void fly(ServerPlayer p, ServerboundMovePlayerPacket m) {
        if (!p.getAbilities().flying || p.isPassenger() || p.isSleeping() || !p.isAlive() || !waits(p)) return;
        double x = Mth.clamp(m.getX(p.getX()), -3.0E7, 3.0E7), y = Mth.clamp(m.getY(p.getY()), -2.0E7, 2.0E7), z = Mth.clamp(m.getZ(p.getZ()), -3.0E7, 3.0E7);
        if (p.distanceToSqr(x, y, z) > 100) {
            p.connection.teleport(p.getX(), p.getY(), p.getZ(), p.getYRot(), p.getXRot());
            return;
        }
        p.absSnapTo(x, y, z, Mth.wrapDegrees(m.getYRot(p.getYRot())), Mth.wrapDegrees(m.getXRot(p.getXRot())));
        p.level().getChunkSource().move(p);
        of(p).towards = null;
    }

    /** Before each of the player's ticks. */
    public static void look(ServerPlayer p) {
        State s = of(p);
        if (finished(p.level(), p.getBoundingBox()) && (s.towards == null || finished(p.level(), s.towards))) {
            boolean waited = s.waits || s.tooLong;
            s.waits = s.tooLong = false;
            s.towards = null;
            if (waited) goOn(p);
            return;
        }
        if (s.tooLong) return;
        begin(s);
        if (System.nanoTime() - s.since > LONGEST) {
            s.waits = false;
            s.tooLong = true;
            LoggerFactory.getLogger(PlayerWaits.class).info("The land at {} {} is not finished after two minutes; the game now waits for it", p.getBlockX(), p.getBlockZ());
            return;
        }
        // (he hangs in the air, but nobody is to take him for one who flies without being allowed to)
        p.connection.resetFlyingTicks();
    }

    /** Whether every chunk that a body in this place would touch is finished, with a block to spare. */
    private static boolean finished(ServerLevel level, AABB body) {
        return Loaded.land(level, Mth.floor(body.minX - 1), Mth.floor(body.minZ - 1), Mth.floor(body.maxX + 1), Mth.floor(body.maxZ + 1));
    }

    /**
     * Puts the player, or what he steers, back to where the server has him; how he looks and moves stays his own. What he did
     * meanwhile went unheard: whether he crouches is taken from his keys, and he is shown the things he still has.
     */
    private static void goOn(ServerPlayer p) {
        p.setShiftKeyDown(p.getLastClientInput().shift());
        p.containerMenu.sendAllDataToRemote();
        Entity ridden = p.getRootVehicle();
        if (ridden != p) {
            if (ridden.getControllingPassenger() == p) p.connection.send(ClientboundMoveVehiclePacket.fromEntity(ridden));
        } else if (!p.getAbilities().flying) {
            p.connection.teleport(new PositionMoveRotation(p.position(), Vec3.ZERO, 0, 0), Relative.union(Relative.DELTA, Relative.ROTATION));
        }
    }
}
