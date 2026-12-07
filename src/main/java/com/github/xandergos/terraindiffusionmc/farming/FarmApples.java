package com.github.xandergos.terraindiffusionmc.farming;

import com.github.xandergos.terraindiffusionmc.weather.WeatherService;
import com.github.xandergos.terraindiffusionmc.world.WorldFarming;
import net.fabricmc.fabric.api.loot.v3.LootTableEvents;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.RandomSource;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.storage.loot.LootTable;
import net.minecraft.world.level.storage.loot.parameters.LootContextParams;
import net.minecraft.world.phys.Vec3;

import java.util.List;

/**
 * Apples follow the climate: oak and dark oak leaves drop apples by {@link FarmModel#appleFactor}, which wants a winter
 * chill, a warm summer long enough to ripen them and winters that do not kill the trees. In the tropics they hardly
 * fruit; in the temperate belt up to twice as often (Realistic) or half again (Gentle).
 */
public final class FarmApples {
    private FarmApples() {
    }

    public static void register() {
        LootTableEvents.MODIFY_DROPS.register((holder, ctx, drops) -> {
            if (drops.isEmpty() || WorldFarming.current() == WorldFarming.OFF || FarmCompat.climateOff()) return;
            ResourceKey<LootTable> key = holder.unwrapKey().orElse(null);
            if (key == null || !(key.equals(Blocks.OAK_LEAVES.getLootTable().orElse(null))
                    || key.equals(Blocks.DARK_OAK_LEAVES.getLootTable().orElse(null)))) return;
            ServerLevel level = ctx.getLevel();
            if (!FarmClimate.applies(level)) return;
            Vec3 origin = ctx.getOptionalParameter(LootContextParams.ORIGIN);
            if (origin == null) return;
            float[] n = WeatherService.normalsAt(BlockPos.containing(origin));
            if (n == null) return;
            float a = FarmModel.appleFactor(WorldFarming.current() == WorldFarming.REALISTIC, n[0], n[2]);
            apply(drops, a, ctx.getRandom());
        });
    }

    /** Removes apples with chance 1 - a, or adds one per apple stack with chance a - 1. */
    static void apply(List<ItemStack> drops, float a, RandomSource random) {
        for (int i = drops.size() - 1; i >= 0; i--) {
            ItemStack s = drops.get(i);
            if (!s.is(Items.APPLE)) continue;
            if (a < 1f) {
                if (random.nextFloat() >= a) drops.remove(i);
            } else if (random.nextFloat() < a - 1f) {
                s.grow(1);
            }
        }
    }
}
