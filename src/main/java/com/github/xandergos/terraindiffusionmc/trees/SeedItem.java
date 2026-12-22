package com.github.xandergos.terraindiffusionmc.trees;

import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.item.component.TooltipDisplay;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.Level;

import java.util.function.Consumer;

/** The seed of one species of tree or shrub ({@link TreeSeeds}). */
public final class SeedItem extends Item {
    public final String species;

    public SeedItem(String species, Properties properties) {
        super(properties);
        this.species = species;
    }

    @Override
    public InteractionResult useOn(UseOnContext context) {
        BlockPlaceContext at = new BlockPlaceContext(context);
        Level level = context.getLevel();
        BlockPos p = at.getClickedPos();
        Player player = context.getPlayer();
        if (!at.canPlace() || player != null && !player.mayUseItemAt(p, context.getClickedFace(), context.getItemInHand())) return InteractionResult.FAIL;
        Component no = TreeSeeds.refusal(this, level, p);
        if (no != null) {
            if (player != null && !level.isClientSide()) player.sendOverlayMessage(no);
            return InteractionResult.FAIL;
        }
        if (!(level instanceof ServerLevel server)) return InteractionResult.SUCCESS;
        Component said = TreeSeeds.sow(server, p, this, true);
        if (said != null && player != null) player.sendOverlayMessage(said);
        context.getItemInHand().consume(1, player);
        return InteractionResult.SUCCESS_SERVER;
    }

    @Override
    @SuppressWarnings("deprecation")
    public void appendHoverText(ItemStack stack, TooltipContext context, TooltipDisplay display, Consumer<Component> out, TooltipFlag flag) {
        TreeSeeds.describe(species).forEach(out);
    }
}
