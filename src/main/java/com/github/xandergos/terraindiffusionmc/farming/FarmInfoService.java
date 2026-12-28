package com.github.xandergos.terraindiffusionmc.farming;

import com.github.xandergos.terraindiffusionmc.world.Loaded;
import com.github.xandergos.terraindiffusionmc.world.WorldFarming;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/**
 * Tells each player about the farmland or crop under their crosshair: every 10 ticks the server looks along each
 * player's view (block reach) and sends a {@link FarmInfoPayload} when what it would say changed, or every second while it
 * stands. Server thread; the verdicts come from {@link FarmClimate}'s caches.
 */
public final class FarmInfoService {
    private FarmInfoService() {
    }

    /** Look every 10 ticks; resend an unchanged line every 20 ticks (the client keeps it 8 s, enough at low TPS). */
    private static final int EVERY = 10, KEEP_ALIVE = 20;

    private record Last(FarmInfoPayload payload, long tick) {
    }

    private static final Map<UUID, Last> LAST = new HashMap<>();

    public static void tick(MinecraftServer server) {
        long tick = server.getTickCount();
        if (tick % EVERY != 0) return;
        for (ServerPlayer player : server.getPlayerList().getPlayers()) {
            if (!ServerPlayNetworking.canSend(player, FarmInfoPayload.TYPE)) continue;
            FarmInfoPayload p = WorldFarming.current() == WorldFarming.OFF ? null : look(player);
            Last last = LAST.get(player.getUUID());
            if (p == null) {
                if (last != null && last.payload().pos() != FarmInfoPayload.CLEAR) {
                    send(player, FarmInfoPayload.clear(), tick);
                }
                continue;
            }
            if (last == null || !last.payload().equals(p) || tick - last.tick() >= KEEP_ALIVE) send(player, p, tick);
        }
    }

    private static void send(ServerPlayer player, FarmInfoPayload p, long tick) {
        ServerPlayNetworking.send(player, p);
        LAST.put(player.getUUID(), new Last(p, tick));
    }

    public static void forget(UUID player) {
        LAST.remove(player);
    }

    public static void clear() {
        LAST.clear();
    }

    /** The payload for what the player looks at, or null when it is not farmland or a crop (or farming does not apply). */
    static FarmInfoPayload look(ServerPlayer player) {
        if (!(player.level() instanceof ServerLevel level) || !FarmClimate.applies(level)) return null;
        // (as far as his arm reaches: the way of his look may cross into land that is not finished)
        if (!Loaded.around(level, player.blockPosition(), net.minecraft.util.Mth.ceil(player.blockInteractionRange()) + 1)) return null;
        HitResult hr = player.pick(player.blockInteractionRange(), 1f, false);
        if (!(hr instanceof BlockHitResult bhr) || hr.getType() != HitResult.Type.BLOCK) return null;
        BlockPos hit = bhr.getBlockPos();
        FarmClimate.Eval e = info(level, hit);
        return e == null ? null : payload(hit, e);
    }

    /** The verdict for a block looked at: a crop, or farmland (with the crop on it, if any). */
    public static FarmClimate.Eval info(ServerLevel level, BlockPos hit) {
        if (level.getChunkSource().getChunkNow(hit.getX() >> 4, hit.getZ() >> 4) == null) return null;
        BlockState s = level.getBlockState(hit);
        if (FarmClimate.cropOf(s.getBlock()) != null) {
            // the upper half of a pitcher plant: its lower half holds the growth
            if (s.is(Blocks.PITCHER_CROP) && level.getBlockState(hit.below()).is(Blocks.PITCHER_CROP)) {
                return FarmClimate.evaluate(level, hit.below(), level.getBlockState(hit.below()), false);
            }
            return FarmClimate.evaluate(level, hit, s, false);
        }
        if (s.is(Blocks.FARMLAND)) {
            BlockState above = level.getBlockState(hit.above());
            if (FarmClimate.cropOf(above.getBlock()) != null) return FarmClimate.evaluate(level, hit.above(), above, false);
            return FarmClimate.evaluateFarmland(level, hit);
        }
        return null;
    }

    static FarmInfoPayload payload(BlockPos hit, FarmClimate.Eval e) {
        int flags = (e.flags() << FarmInfoPayload.SOIL_SHIFT)
                | (e.shelter() == FarmModel.Shelter.GREENHOUSE ? FarmInfoPayload.GREENHOUSE : 0)
                | (e.shelter() == FarmModel.Shelter.SHED ? FarmInfoPayload.SHED : 0)
                // a room: a glasshouse reads as a greenhouse, any other room as under a roof (no new flag bit)
                | (e.shelter() == FarmModel.Shelter.INDOOR ? (e.glazed() ? FarmInfoPayload.GREENHOUSE : FarmInfoPayload.SHED) : 0)
                | (e.crop() != null && !e.climate() ? FarmInfoPayload.CLIMATE_OFF : 0);
        FarmModel.Result r = e.result();
        byte soil = Float.isNaN(e.soil()) ? -1 : (byte) FarmModel.soilClass(e.soil()).ordinal();
        return new FarmInfoPayload(hit.asLong(), soil,
                (byte) (e.crop() != null ? e.crop().ordinal() : -1),
                (byte) (r != null ? r.verdict().ordinal() : -1),
                (byte) (r != null ? Math.round(Math.min(2f, r.m()) * 10f) : 0), (byte) e.worked(), flags);
    }
}
