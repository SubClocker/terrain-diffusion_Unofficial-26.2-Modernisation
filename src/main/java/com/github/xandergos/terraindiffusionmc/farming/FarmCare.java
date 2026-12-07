package com.github.xandergos.terraindiffusionmc.farming;

import com.github.xandergos.terraindiffusionmc.TerrainDiffusionMc;
import com.github.xandergos.terraindiffusionmc.world.WorldFarming;
import com.mojang.serialization.Codec;
import net.fabricmc.fabric.api.attachment.v1.AttachmentRegistry;
import net.fabricmc.fabric.api.attachment.v1.AttachmentType;
import net.fabricmc.fabric.api.event.player.UseBlockCallback;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LevelEvent;
import net.minecraft.world.level.chunk.LevelChunk;

import java.util.ArrayList;
import java.util.List;

/**
 * Bone meal on bare farmland works it into the soil: each use raises that block's soil score by 0.08, up to three
 * times (+0.24, poor soil to average); the HUD shows the level ("worked 2/3"). Kept per farmland block, for good, in a small list attached to its chunk (saved with the chunk); a block
 * that is no longer farmland simply stops counting.
 */
public final class FarmCare {
    private FarmCare() {
    }

    /** Most levels a farmland block can hold, and the score each adds. */
    public static final int MAX_LEVEL = 3;
    public static final float PER_LEVEL = 0.08f;
    /** Most worked blocks remembered per chunk; the oldest go first. */
    private static final int MAX_ENTRIES = 256;

    /** Entries {@code (localX | localZ << 4 | (y + 2048) << 8) << 2 | level}. */
    private static final AttachmentType<List<Integer>> WORKED = AttachmentRegistry.create(
            Identifier.fromNamespaceAndPath(TerrainDiffusionMc.MOD_ID, "worked_soil"),
            b -> b.persistent(Codec.INT.listOf()));

    public static void register() {
        UseBlockCallback.EVENT.register((player, level, hand, hit) -> {
            if (level.isClientSide() || !(level instanceof ServerLevel server)) return InteractionResult.PASS;
            ItemStack stack = player.getItemInHand(hand);
            if (!stack.is(Items.BONE_MEAL) || WorldFarming.current() == WorldFarming.OFF) return InteractionResult.PASS;
            BlockPos pos = hit.getBlockPos();
            // spectators, adventure mode and spawn protection: as vanilla, no use
            if (player.isSpectator() || !player.mayUseItemAt(pos, hit.getDirection(), stack)
                    || !level.mayInteract(player, pos)) {
                return InteractionResult.PASS;
            }
            if (!server.getBlockState(pos).is(Blocks.FARMLAND) || !server.getBlockState(pos.above()).isAir()) {
                return InteractionResult.PASS;
            }
            if (!FarmClimate.applies(server)) return InteractionResult.PASS;
            if (!raise(server, pos)) return InteractionResult.PASS;   // already fully worked: nothing used
            if (!player.getAbilities().instabuild) stack.shrink(1);
            server.levelEvent(LevelEvent.PARTICLES_AND_SOUND_PLANT_GROWTH, pos.above(), 15);
            return InteractionResult.SUCCESS;
        });
    }

    private static int packed(BlockPos pos) {
        return ((pos.getX() & 15) | (pos.getZ() & 15) << 4 | (pos.getY() + 2048) << 8) << 2;
    }

    /** The bone-meal level (0..3) of a farmland block. */
    public static int level(ServerLevel level, BlockPos pos) {
        LevelChunk c = level.getChunkSource().getChunkNow(pos.getX() >> 4, pos.getZ() >> 4);
        if (c == null) return 0;
        List<Integer> list = c.getAttached(WORKED);
        if (list == null) return 0;
        int key = packed(pos);
        for (int e : list) if ((e & ~3) == key) return e & 3;
        return 0;
    }

    /** The soil bonus of a farmland block (0..0.24). */
    public static float bonus(ServerLevel level, BlockPos pos) {
        return level(level, pos) * PER_LEVEL;
    }

    /** Raises a farmland block's level by one; false when it is already at the top or its chunk is not loaded. */
    private static boolean raise(ServerLevel level, BlockPos pos) {
        LevelChunk c = level.getChunkSource().getChunkNow(pos.getX() >> 4, pos.getZ() >> 4);
        if (c == null) return false;
        List<Integer> old = c.getAttached(WORKED);
        List<Integer> list = old == null ? new ArrayList<>() : new ArrayList<>(old);
        int key = packed(pos), lvl = 0, at = -1;
        for (int i = 0; i < list.size(); i++) {
            if ((list.get(i) & ~3) == key) {
                at = i;
                lvl = list.get(i) & 3;
                break;
            }
        }
        if (lvl >= MAX_LEVEL) return false;
        if (at >= 0) list.remove(at);
        list.add(key | (lvl + 1));   // the newest last
        while (list.size() > MAX_ENTRIES) list.remove(0);
        c.setAttached(WORKED, List.copyOf(list));
        c.markUnsaved();
        return true;
    }
}
