package com.github.xandergos.terraindiffusionmc.world;

import net.minecraft.core.SectionPos;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.game.ClientboundMoveVehiclePacket;
import net.minecraft.network.protocol.game.ServerboundMovePlayerPacket;
import net.minecraft.server.level.ChunkHolder;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.level.TicketType;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.PositionMoveRotation;
import net.minecraft.world.entity.Relative;
import net.minecraft.world.level.ChunkPos;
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
 * listened to, as every such thing asks for blocks. He is told what he waits for. His own game holds him where he is as long
 * as it has no land there; one without this mod lets him fall, and nobody believes it. When the land is there he is told once
 * more where he stands. One who comes to the edge of the finished land waits there and may turn round. One who flies by
 * himself does not fall and may go on.
 *
 * <p>The game learns from a player's steps which land he needs. One who waits takes none, so it is told here where he is;
 * otherwise nobody would make the land that he waits for.
 */
public final class PlayerWaits {
    /**
     * After so many ticks, and so many nanoseconds, in which nobody was making land round him the game waits for it in its own
     * way, which has it made. As long as somebody is making it he waits, however long that takes: the game would only wait for
     * the same. (Both, as a server that has fallen behind runs hundreds of ticks in a second or two.)
     */
    static final int NOBODY = 200;
    static final long NOBODY_NANOS = 10_000_000_000L;
    /** He is told what he waits for once it has taken so long, and again so often, for the line above his things fades. */
    static final long TOLD_NANOS = 2_000_000_000L;

    /** What every player has. */
    public interface Waiting {
        State terrainDiffusionMc$waiting();
    }

    public static final class State {
        private boolean waits, tooLong;
        /** For how many ticks in a row nobody has been making his land, and since when. */
        private int nobody;
        private long since;
        /** Since when he waits (0: he does not), and when he was told last. */
        private long begun, told;
        /** Where his own game last said that he goes, if the land there is not finished. */
        private AABB towards;

        /** His land is not finished in this tick either. @return false when the game is to wait for it in its own way */
        boolean goesOn(boolean beingMade, long now) {
            if (beingMade) nobody = 0;
            else if (nobody++ == 0) since = now;
            tooLong = nobody >= NOBODY && now - since >= NOBODY_NANOS;
            waits = !tooLong;
            if (begun == 0) begun = told = now;
            return waits;
        }

        /** He was sent on, or flies on, while he waits: it is another land now, and the ten seconds begin anew. */
        void elsewhere() {
            nobody = 0;
        }

        /** Whether he is to be told now that he waits. */
        boolean tells(long now) {
            if (begun == 0 || now - told < TOLD_NANOS) return false;
            told = now;
            return true;
        }

        /** His land is there. @return whether he has waited for it */
        boolean over() {
            boolean waited = waits || tooLong;
            waits = tooLong = false;
            nobody = 0;
            begun = 0;
            towards = null;
            return waited;
        }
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

    /**
     * Before the game listens to where the player, or what he steers, goes: land that is not finished holds him, not the game.
     * If he turns round he is listened to again, without having waited for the land he has left alone.
     */
    public static void towards(ServerPlayer p, Entity moved, double x, double z) {
        State s = of(p);
        double dx = x - moved.getX(), dz = z - moved.getZ();
        if (!(dx * dx + dz * dz <= 100)) return;   // (more than ten blocks at once are not believed by the game either)
        AABB there = moved.getBoundingBox().move(dx, 0, dz);
        if (finished(p.level(), there)) {
            if (s.towards != null && finished(p.level(), p.getBoundingBox())) turnsRound(p, s);
            return;
        }
        if (s.tooLong) return;
        s.towards = there;
        s.waits = true;
    }

    /** He stands on finished land and no longer goes where there is none. */
    private static void turnsRound(ServerPlayer p, State s) {
        s.over();
        catchUp(p);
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
            if (s.over()) goOn(p);
            return;
        }
        if (s.tooLong) return;
        // (what he needs is known by where he was when his last step was heard; a teleport is none)
        if (p.getLastSectionPos().asLong() != SectionPos.asLong(p.blockPosition())) {
            p.level().getChunkSource().move(p);
            s.elsewhere();
        }
        ask(p.level(), p.getBoundingBox());
        if (s.towards != null) ask(p.level(), s.towards);
        long now = System.nanoTime();
        if (!s.goesOn(beingMade(p), now)) {
            LoggerFactory.getLogger(PlayerWaits.class).info("Nobody is making the land at {} {}; the game now waits for it", p.getBlockX(), p.getBlockZ());
            goOn(p);   // (his own game may have let him sink far below meanwhile, and from now on it is believed again)
            return;
        }
        // (he hangs in the air, but nobody is to take him for one who flies without being allowed to)
        p.connection.resetFlyingTicks();
        if (s.tells(now)) p.sendOverlayMessage(Component.translatableWithFallback("terrain-diffusion-mc.waits.land", "Making the land here ..."));
    }

    /**
     * Has the chunks made that a body in this place would touch. The game has the chunks round a player handed out by one of
     * the threads that make chunks, four at a time. When all of these threads wait for terrain, as after he was sent on from
     * land that was not finished either, the land under his feet is not even asked for.
     */
    private static void ask(ServerLevel level, AABB body) {
        for (int x = Mth.floor(body.minX - 1) >> 4; x <= Mth.floor(body.maxX + 1) >> 4; x++)
            for (int z = Mth.floor(body.minZ - 1) >> 4; z <= Mth.floor(body.maxZ + 1) >> 4; z++)
                if (!Loaded.at(level, x << 4, z << 4)) level.getChunkSource().addTicketWithRadius(TicketType.PLAYER_SPAWN, new ChunkPos(x, z), 0);   // (holds for a second)
    }

    /** Whether every chunk that a body in this place would touch is finished, with a block to spare. */
    private static boolean finished(ServerLevel level, AABB body) {
        return Loaded.land(level, Mth.floor(body.minX - 1), Mth.floor(body.minZ - 1), Mth.floor(body.maxX + 1), Mth.floor(body.maxZ + 1));
    }

    /**
     * Whether a chunk that he can see is under way: wanted as a finished one, and not finished yet. The game takes on only a few
     * at a time, so the ones he touches may not be wanted yet while others round him are being made.
     */
    private static boolean beingMade(ServerPlayer p) {
        ChunkPos at = p.chunkPosition();
        int view = p.level().getServer().getPlayerList().getViewDistance();
        for (int r = 0; r <= view; r++)
            for (int dx = -r; dx <= r; dx++)
                for (int dz = -r; dz <= r; dz += dx == -r || dx == r ? 1 : 2 * r)
                    if (underWay(p.level().getChunkSource().chunkMap.getUpdatingChunkIfPresent(ChunkPos.pack(at.x() + dx, at.z() + dz)))) return true;
        return false;
    }

    /** What the game keeps of a chunk (null: nothing) says that it is wanted, and its work neither done nor given up. */
    static boolean underWay(ChunkHolder chunk) {
        return chunk != null && !chunk.getFullChunkFuture().isDone();
    }

    /** What he did while he waited went unheard: whether he crouches is taken from his keys, and he is shown the things he still has. */
    private static void catchUp(ServerPlayer p) {
        p.setShiftKeyDown(p.getLastClientInput().shift());
        p.containerMenu.sendAllDataToRemote();
    }

    /** Puts the player, or what he steers, back to where the server has him; how he looks and moves stays his own. */
    private static void goOn(ServerPlayer p) {
        catchUp(p);
        Entity ridden = p.getRootVehicle();
        if (ridden != p) {
            if (ridden.getControllingPassenger() == p) p.connection.send(ClientboundMoveVehiclePacket.fromEntity(ridden));
        } else if (!p.getAbilities().flying) {
            p.connection.teleport(new PositionMoveRotation(p.position(), Vec3.ZERO, 0, 0), Relative.union(Relative.DELTA, Relative.ROTATION));
        }
    }
}
