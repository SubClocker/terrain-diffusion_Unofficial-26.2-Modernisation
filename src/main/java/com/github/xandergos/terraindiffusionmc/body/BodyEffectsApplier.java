package com.github.xandergos.terraindiffusionmc.body;

import com.github.xandergos.terraindiffusionmc.TerrainDiffusionMc;
import com.github.xandergos.terraindiffusionmc.body.core.BodyEffects;
import com.github.xandergos.terraindiffusionmc.body.core.BodyEffects.Stage;
import com.github.xandergos.terraindiffusionmc.config.TerrainDiffusionConfig;
import net.minecraft.ChatFormatting;
import com.github.xandergos.terraindiffusionmc.mixin.ServerPlayerBedAccessor;
import net.fabricmc.fabric.api.entity.event.v1.EntitySleepEvents;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.Holder;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.damagesource.DamageType;
import net.minecraft.world.entity.ai.attributes.Attribute;
import net.minecraft.world.entity.ai.attributes.AttributeInstance;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.attribute.BedRule;
import net.minecraft.world.attribute.EnvironmentAttributes;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.HorizontalDirectionalBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.storage.LevelData;

/**
 * The survival effects of body temperature on the server (task #70): attribute modifiers for movement, attack speed
 * and mining (transient, fixed ids, never saved), hunger from shivering and sweating, slower healing (through
 * {@code FoodDataBodyMixin}), damage at the critical stages, refused and broken sleep, food and drink that warm or
 * cool, and one-off hints in the action bar. The numbers come from {@link BodyEffects}.
 */
public final class BodyEffectsApplier {
    private BodyEffectsApplier() {
    }

    private static Identifier id(String path) {
        return Identifier.fromNamespaceAndPath(TerrainDiffusionMc.MOD_ID, path);
    }

    public static final Identifier MOVE_ID = id(BodyEffects.MOVE), ATTACK_ID = id(BodyEffects.ATTACK),
            MINING_ID = id(BodyEffects.MINING);
    public static final ResourceKey<DamageType> HYPOTHERMIA = ResourceKey.create(Registries.DAMAGE_TYPE, id("hypothermia"));
    public static final ResourceKey<DamageType> HEAT_STROKE = ResourceKey.create(Registries.DAMAGE_TYPE, id("heat_stroke"));
    /** Real seconds between action-bar hints at least. */
    private static final long HINT_TICKS = 20 * 20;

    /** The player's attributes as {@link BodyEffects.ModifierSink}. */
    record Sink(Player p) implements BodyEffects.ModifierSink {
        private AttributeInstance inst(String id) {
            Holder<Attribute> h = switch (id) {
                case BodyEffects.MOVE -> Attributes.MOVEMENT_SPEED;
                case BodyEffects.ATTACK -> Attributes.ATTACK_SPEED;
                default -> Attributes.BLOCK_BREAK_SPEED;
            };
            return p.getAttribute(h);
        }

        private static Identifier key(String id) {
            return switch (id) {
                case BodyEffects.MOVE -> MOVE_ID;
                case BodyEffects.ATTACK -> ATTACK_ID;
                default -> MINING_ID;
            };
        }

        @Override
        public double get(String id) {
            AttributeInstance a = inst(id);
            AttributeModifier m = a == null ? null : a.getModifier(key(id));
            return m == null ? Double.NaN : m.amount();
        }

        @Override
        public void put(String id, double amount) {
            AttributeInstance a = inst(id);
            if (a != null) {
                a.addOrUpdateTransientModifier(new AttributeModifier(key(id), amount,
                        AttributeModifier.Operation.ADD_MULTIPLIED_TOTAL));
            }
        }

        @Override
        public void remove(String id) {
            AttributeInstance a = inst(id);
            if (a != null) a.removeModifier(key(id));
        }
    }

    /** The difficulty as {@link BodyEffects} numbers it. */
    static int difficulty(ServerPlayer p) {
        return p.level().getDifficulty().getId();
    }

    static boolean hardcore(ServerPlayer p) {
        return p.level().getLevelData().isHardcore();
    }

    /**
     * Applies the effects of the player's stage after a body step of {@code dtReal} real seconds. Always works out the
     * stage (the client draws it in visual mode too); everything else only with {@code body.effects=on} and for a
     * player who is not immune.
     */
    static void apply(ServerPlayer p, BodyService.Runtime rt, double dtReal, long tick) {
        TerrainDiffusionConfig.BodyEffectsMode mode = TerrainDiffusionConfig.bodyEffects();
        Stage prev = rt.stage;
        rt.stage = BodyEffects.stage(rt.state.core, rt.stage);
        rt.shiver = BodyEffects.shiverFrac(rt.diag);
        rt.bits = 0;
        if (rt.immune || mode != TerrainDiffusionConfig.BodyEffectsMode.ON) {
            clearEffects(p, rt);
            if (mode == TerrainDiffusionConfig.BodyEffectsMode.VISUAL && !rt.immune) paradox(p, rt, tick);
            return;
        }
        int diff = difficulty(p);
        boolean hc = hardcore(p);
        double f = BodyEffects.factor(diff, hc, TerrainDiffusionConfig.bodyEffectsStrength());
        BodyEffects.Penalty pen = BodyEffects.penalty(rt.stage, f);
        BodyEffects.sync(new Sink(p), pen);
        rt.penalty = pen;
        rt.regen = pen.regen();

        // hunger: shivering and sweating cost food (vanilla already charges sprinting)
        double exh = BodyEffects.exhaustion(rt.diag, rt.state.core) * f;
        rt.exhaustion = exh;
        if (exh > 0) p.causeFoodExhaustion((float) (exh * dtReal));

        // damage at the critical stages
        boolean dmgOn = TerrainDiffusionConfig.bodyDamage();
        double interval = dmgOn ? BodyEffects.damageInterval(diff, hc) : 0;
        boolean critical = rt.stage.critical();
        int hits = rt.damage.advance(critical, dtReal, interval);
        if (hits > 0) hurt(p, rt.stage, hits, BodyEffects.damageFloor(diff, hc));

        // sleep
        boolean sleepBlock = TerrainDiffusionConfig.bodySleepBlock();
        if (sleepBlock && critical && p.isSleeping()) {
            p.stopSleepInBed(true, true);
            p.sendSystemMessage(Component.translatable(rt.stage.cold()
                    ? "terrain-diffusion-mc.body.too_cold_to_sleep" : "terrain-diffusion-mc.body.too_hot_to_sleep"), true);
        }
        rt.bits = BodyEffects.bits(pen, critical && interval > 0, sleepBlock && rt.stage.noSleep());

        // one hint on entering a worse stage, at most every 20 s
        if (prev != null && rt.stage.severity() > prev.severity() && tick - rt.lastHint >= HINT_TICKS) {
            rt.lastHint = tick;
            p.sendSystemMessage(Component.translatable("terrain-diffusion-mc.body.hint."
                    + rt.stage.name().toLowerCase(java.util.Locale.ROOT)), true);
        }
        paradox(p, rt, tick);
    }

    /**
     * Paradoxical warmth at severe and critical hypothermia: every 45 to 90 real seconds, 4 s of feeling warm (a real
     * late sign). Only a message and a tint on the client; nothing is taken off.
     */
    private static void paradox(ServerPlayer p, BodyService.Runtime rt, long tick) {
        boolean deepCold = rt.stage == Stage.SEVERE_COLD || rt.stage == Stage.CRITICAL_COLD;
        if (!deepCold) {
            rt.paradoxNext = -1;
            rt.paradoxUntil = -1;
            return;
        }
        if (rt.paradoxNext < 0) rt.paradoxNext = tick + 20L * (45 + Math.floorMod(p.getId() * 31L + tick, 46L));
        if (tick >= rt.paradoxNext) {
            rt.paradoxUntil = tick + 80;
            rt.paradoxNext = tick + 20L * (45 + Math.floorMod(tick * 7919L, 46L));
            p.sendSystemMessage(Component.translatable("terrain-diffusion-mc.body.paradox")
                    .withStyle(ChatFormatting.GRAY, ChatFormatting.ITALIC), true);
        }
        if (tick < rt.paradoxUntil) rt.bits |= BodyEffects.BIT_PARADOX;
    }

    private static void hurt(ServerPlayer p, Stage stage, int hits, float floor) {
        ServerLevel level = p.level();
        Holder<DamageType> type = level.registryAccess().lookupOrThrow(Registries.DAMAGE_TYPE)
                .getOrThrow(stage.cold() ? HYPOTHERMIA : HEAT_STROKE);
        DamageSource src = new DamageSource(type);
        for (int i = 0; i < hits; i++) {
            if (p.isDeadOrDying()) return;
            float amount = 1f;
            if (floor > 0) {
                amount = Math.min(amount, p.getHealth() - floor);
                if (amount <= 0) return;
            }
            p.hurtServer(level, src, amount);
        }
    }

    /**
     * Marks the three body attributes dirty so the next attribute sync replaces the client's whole modifier list (an
     * alive respawn from the End: the client copied the old player's transient body modifiers, the server has none).
     */
    static void resyncModifiers(Player p) {
        Sink sink = new Sink(p);
        for (String id : new String[]{BodyEffects.MOVE, BodyEffects.ATTACK, BodyEffects.MINING}) {
            if (!Double.isNaN(sink.get(id))) continue;
            sink.put(id, 0);
            sink.remove(id);
        }
    }

    /** Removes the modifiers and resets the effect counters (the stage stays). */
    static void clearEffects(Player p, BodyService.Runtime rt) {
        BodyEffects.clear(new Sink(p));
        if (rt != null) {
            rt.penalty = BodyEffects.Penalty.NONE;
            rt.regen = 1;
            rt.regenGate.acc = 0;
            rt.damage.acc = 0;
            rt.exhaustion = 0;
            rt.bits = 0;
        }
    }

    /** Everything off: the modifiers, the counters, food heat and the stage (feature off, reset, respawn, join). */
    public static void clear(Player p, BodyService.Runtime rt) {
        clearEffects(p, rt);
        if (rt != null) {
            rt.stage = Stage.NORMAL;
            rt.intakes.clear();
            rt.paradoxNext = -1;
            rt.paradoxUntil = -1;
        }
    }

    /** 1 when this tick of the player's healing timer is to be undone (FoodDataBodyMixin), else 0. */
    public static int regenSkip(Player p) {
        BodyService.Runtime rt = BodyService.RUNTIME.get(p.getUUID());
        if (rt == null) return 0;
        return rt.regenGate.skip(rt.regen);
    }

    /** A food or drink was consumed: queue its heat (ConsumableBodyMixin). Server thread. */
    public static void intake(ServerPlayer p, ItemStack stack) {
        if (p.level().getServer() == null || !BodyService.applies(p.level().getServer())) return;
        if (BodyService.immune(p) || TerrainDiffusionConfig.bodyEffects() == TerrainDiffusionConfig.BodyEffectsMode.OFF) return;
        BodyEffects.FoodHeat h = ClothingTable.food(stack);
        if (h == null) return;
        BodyService.runtime(p).intakes.add(h);
    }

    /** Whether sleeping is refused now, and why (EntitySleepEvents.ALLOW_SLEEPING). */
    static Player.BedSleepingProblem sleepProblem(ServerPlayer p, BlockPos pos) {
        if (!TerrainDiffusionConfig.bodySleepBlock()
                || TerrainDiffusionConfig.bodyEffects() != TerrainDiffusionConfig.BodyEffectsMode.ON
                || p.level().getServer() == null || !BodyService.applies(p.level().getServer()) || BodyService.immune(p)) {
            return null;
        }
        BodyService.Runtime rt = BodyService.RUNTIME.get(p.getUUID());
        if (rt == null || rt.stage == null || !rt.stage.noSleep()) return null;
        // refusing here cancels all of ServerPlayer.startSleepInBed, which sets the bed spawn before its own checks:
        // keep that, so a freezing player who reaches a shelter bed still respawns there
        setBedSpawnAsVanilla(p, pos);
        return new Player.BedSleepingProblem(Component.translatable(rt.stage.cold()
                ? "terrain-diffusion-mc.body.too_cold_to_sleep" : "terrain-diffusion-mc.body.too_hot_to_sleep"));
    }

    /** The spawn part of vanilla ServerPlayer.startSleepInBed (26.2): bed rule allows it, bed in reach, not obstructed. */
    private static void setBedSpawnAsVanilla(ServerPlayer p, BlockPos pos) {
        if (pos == null || p.isSleeping() || !p.isAlive()) return;
        ServerLevel level = p.level();
        BlockState bed = level.getBlockState(pos);
        if (!bed.hasProperty(HorizontalDirectionalBlock.FACING)) return;
        Direction facing = bed.getValue(HorizontalDirectionalBlock.FACING);
        BedRule rule = level.environmentAttributes().getValue(EnvironmentAttributes.BED_RULE, pos);
        if (!rule.canSetSpawn(level)) return;
        ServerPlayerBedAccessor acc = (ServerPlayerBedAccessor) p;
        if (!acc.terrainDiffusion$bedInRange(pos, facing) || acc.terrainDiffusion$bedBlocked(pos, facing)) return;
        if (!EntitySleepEvents.ALLOW_SETTING_SPAWN.invoker().allowSettingSpawn(p, pos)) return;
        p.setRespawnPosition(new ServerPlayer.RespawnConfig(
                LevelData.RespawnData.of(level.dimension(), pos, p.getYRot(), p.getXRot()), false), true);
    }
}
