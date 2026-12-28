package com.github.xandergos.terraindiffusionmc.trees;

import com.github.xandergos.terraindiffusionmc.trees.block.CrownBlock;
import com.github.xandergos.terraindiffusionmc.trees.block.LivingBlocks;
import com.github.xandergos.terraindiffusionmc.trees.block.SeedlingBlock;
import com.github.xandergos.terraindiffusionmc.trees.core.TreeForm;
import com.github.xandergos.terraindiffusionmc.village.ClearAir;
import com.github.xandergos.terraindiffusionmc.weather.Season;
import com.github.xandergos.terraindiffusionmc.weather.WeatherService;
import com.github.xandergos.terraindiffusionmc.world.SeaLevelShift;
import com.github.xandergos.terraindiffusionmc.worldgen.flora.FloraCatalogue;
import com.github.xandergos.terraindiffusionmc.worldgen.flora.FloraCatalogue.Axis;
import com.github.xandergos.terraindiffusionmc.worldgen.flora.FloraCatalogue.Species;
import com.github.xandergos.terraindiffusionmc.worldgen.flora.FloraFeature;
import net.fabricmc.fabric.api.creativetab.v1.FabricCreativeModeTab;
import net.fabricmc.fabric.api.loot.v3.LootTableEvents;
import net.fabricmc.fabric.api.registry.CompostableRegistry;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.Registry;
import net.minecraft.core.dispenser.BlockSource;
import net.minecraft.core.dispenser.OptionalDispenseItemBehavior;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.tags.BlockTags;
import net.minecraft.util.Mth;
import net.minecraft.util.RandomSource;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.DispenserBlock;
import net.minecraft.world.level.block.LeavesBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.material.Fluids;
import net.minecraft.world.level.storage.loot.parameters.LootContextParams;
import net.minecraft.world.phys.Vec3;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * One seed for every species of tree and shrub: where it drops from, where it takes and what it says about a place.
 *
 * <p>The leaves are the game's own and shared by many species, so a leaf is asked for its tree: down the count of
 * steps to the wood, down the wood to the foot, and there in the register ({@link LivingTrees}). Where no tree is
 * registered (worlds with the usual block trees) the plants of the place itself answer.
 */
public final class TreeSeeds {
    private static final String FILE = "/data/terrain-diffusion-mc/flora/seeds_v1.txt", KEY = LivingBlocks.MOD_ID + ".seed.";
    private static final Map<String, SeedItem> ITEMS = new LinkedHashMap<>();
    /** Species whose usual block tree stands for one that has none. */
    private static final Map<String, String> STAND_IN = new java.util.HashMap<>();
    /** The tree whose leaves are being turned into items; empty for one that is not known. */
    private static final ThreadLocal<String> TREE = new ThreadLocal<>();

    private TreeSeeds() {
    }

    public static SeedItem of(String species) {
        return species == null ? null : ITEMS.get(species);
    }

    public static Collection<SeedItem> all() {
        return ITEMS.values();
    }

    /** The species whose block tree grows from this one's seed in worlds without living trees. */
    static String classicOf(String species) {
        return STAND_IN.getOrDefault(species, species);
    }

    public static void register() {
        try (InputStream in = TreeSeeds.class.getResourceAsStream(FILE)) {
            if (in == null) throw new IOException(FILE + " missing");
            BufferedReader r = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8));
            for (String line; (line = r.readLine()) != null; ) {
                if (line.isBlank() || line.startsWith("#")) continue;
                String[] w = line.trim().split("\\s+");
                Identifier id = Identifier.fromNamespaceAndPath(LivingBlocks.MOD_ID, w[1]);
                ITEMS.put(w[0], Registry.register(BuiltInRegistries.ITEM, id,
                        new SeedItem(w[0], new Item.Properties().setId(ResourceKey.create(Registries.ITEM, id)))));
                if (w.length > 2) STAND_IN.put(w[0], w[2]);
            }
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
        OptionalDispenseItemBehavior sower = new OptionalDispenseItemBehavior() {
            @Override
            protected ItemStack execute(BlockSource source, ItemStack stack) {
                BlockPos p = source.pos().relative(source.state().getValue(DispenserBlock.FACING));
                SeedItem seed = (SeedItem) stack.getItem();
                setSuccess(source.level().getBlockState(p).canBeReplaced() && refusal(seed, source.level(), p) == null);
                if (isSuccess()) {
                    sow(source.level(), p, seed, true);
                    stack.shrink(1);
                }
                return stack;
            }
        };
        for (SeedItem i : ITEMS.values()) {
            CompostableRegistry.INSTANCE.add(i, 0.3f);
            DispenserBlock.registerBehavior(i, sower);
        }
        Registry.register(BuiltInRegistries.CREATIVE_MODE_TAB, Identifier.fromNamespaceAndPath(LivingBlocks.MOD_ID, "tree_seeds"),
                FabricCreativeModeTab.builder().title(Component.translatable("itemGroup." + LivingBlocks.MOD_ID + ".tree_seeds"))
                        .icon(() -> new ItemStack(of("quercus")))
                        .displayItems((params, out) -> ITEMS.values().forEach(out::accept)).build());
        LootTableEvents.MODIFY_DROPS.register((table, context, drops) -> {
            BlockState s = context.getOptionalParameter(LootContextParams.BLOCK_STATE);
            if (s == null || !(s.getBlock() instanceof LeavesBlock)) return;
            Vec3 o = context.getOptionalParameter(LootContextParams.ORIGIN);
            if (o != null) fromLeaf(context.getLevel(), BlockPos.containing(o), s, drops);
        });
    }

    // ------------------------------------------------------------------ dropping

    /** Seeds ripen in autumn; few hang on or lie about in the rest of the year. */
    private static float season(ServerLevel level) {
        int month = Season.month(level.getOverworldClockTime());
        return month >= 8 && month <= 10 ? 2.5f : 1f;
    }

    /** Runs the breaking of a tree's leaves, so that they give the seeds of its species. */
    static void fromTree(TreeRecord tree, Runnable r) {
        TREE.set(tree == null ? "" : tree.species);
        try {
            r.run();
        } finally {
            TREE.remove();
        }
    }

    private static void fromLeaf(ServerLevel level, BlockPos p, BlockState leaf, List<ItemStack> drops) {
        if (leaf.getValue(LeavesBlock.PERSISTENT) || level.dimension() != Level.OVERWORLD) return;
        for (ItemStack i : drops) if (i.is(leaf.getBlock().asItem())) return;   // shears and silk touch take the leaves themselves
        RandomSource random = level.getRandom();
        // low trees and shrubs have few leaves and as many seeds for their size
        float u = random.nextFloat(), chance = 0.025f * season(level);
        if (u >= chance * 4) return;
        SeedItem seed = of(speciesOf(level, p, leaf));
        if (seed == null) return;
        TreeForm f = common(FloraCatalogue.get().byId(seed.species));
        if (u < chance * (f == null || f.heightMid() > 8 ? 1 : f.heightMid() > 4 ? 2 : 4)) drops.add(new ItemStack(seed));
    }

    /** The seeds of a palm's, a cactus' or a low shrub's crown when it comes down. */
    static void fromCrowns(ServerLevel level, TreeRecord tree, int crowns, List<ItemStack> out) {
        SeedItem seed = tree == null ? null : of(tree.species);
        if (seed == null || crowns == 0) return;
        TreeForm f = TreeForm.get(tree.form);
        float n = (f != null && f.heightMid() > 4 ? 1.2f : 0.35f) * Math.min(1f, season(level) / 1.7f) * Math.min(3, crowns);
        int k = (int) (n + level.getRandom().nextFloat());
        if (k > 0) out.add(new ItemStack(seed, k));
    }

    private static TreeForm common(Species s) {
        if (s == null) return null;
        FloraCatalogue.Form[] fs = s.mature.length > 0 ? s.mature : s.small;
        return fs.length == 0 ? null : FloraFeature.living(fs[0]);
    }

    /** The species of the tree a leaf hangs on; null if nothing with such leaves grows there. */
    private static String speciesOf(ServerLevel level, BlockPos p, BlockState leaf) {
        String known = TREE.get();
        if (known != null && !known.isEmpty()) return known;
        if (known == null) {
            // down the leaves to the wood they hang on
            BlockPos.MutableBlockPos at = p.mutable(), q = new BlockPos.MutableBlockPos();
            down:
            for (int d = leaf.getValue(LeavesBlock.DISTANCE); d > 0 && d < LeavesBlock.DECAY_DISTANCE; d--) {
                for (Direction dir : Direction.values()) {
                    BlockState s = level.getBlockState(q.setWithOffset(at, dir));
                    if (d == 1 ? TreeCells.isWood(s) : s.getBlock() instanceof LeavesBlock && s.getValue(LeavesBlock.DISTANCE) == d - 1) {
                        if (d > 1) {
                            at.set(q);
                            continue down;
                        }
                        TreeRecord t = LivingTrees.of(level, q.immutable());
                        if (t != null) return t.species;
                    }
                }
                break;
            }
            // cut off from its wood: the nearest tree with such leaves
            TreeRecord near = near(level, p, leaf);
            if (near != null) return near.species;
        }
        if (!SeaLevelShift.isOurs(level.getChunkSource().getGenerator()) && !LivingTrees.here(level)) return null;
        String leaves = BuiltInRegistries.BLOCK.getKey(leaf.getBlock()).getPath().replace("flowering_azalea", "azalea");
        boolean living = LivingTrees.here(level);
        // the same answer for the leaves of one tree
        float u = (Mth.getSeed(p.getX() >> 3, 0, p.getZ() >> 3) >>> 8 & 0xFFFF) / 65536f;
        java.util.function.Predicate<Species> bears = x -> (living || !x.living) && TreeLife.formOf(x, leaves, false) != null;
        if (!SeaLevelShift.isOurs(level.getChunkSource().getGenerator())) {
            // land without a climate of ours: the first species with such leaves
            for (Species x : FloraCatalogue.get().all) if (bears.test(x)) return x.id;
            return null;
        }
        Species s = FloraFeature.likely(bears, p.getX(), p.getZ(), u);
        return s == null ? null : s.id;
    }

    private static TreeRecord near(ServerLevel level, BlockPos p, BlockState leaf) {
        String leaves = BuiltInRegistries.BLOCK.getKey(leaf.getBlock()).getPath();
        TreeRecord best = null;
        double bestD = 14 * 14;
        for (int cz = p.getZ() - 14 >> 4; cz <= p.getZ() + 14 >> 4; cz++) {
            for (int cx = p.getX() - 14 >> 4; cx <= p.getX() + 14 >> 4; cx++) {
                LevelChunk c = level.getChunkSource().getChunkNow(cx, cz);
                TreeRecord.Trees all = c == null ? null : c.getAttached(LivingTrees.TREES);
                if (all == null) continue;
                for (TreeRecord t : all.list) {
                    double dx = cx * 16 + t.x - p.getX(), dz = cz * 16 + t.z - p.getZ(), d = dx * dx + dz * dz;
                    if (d >= bestD || t.y > p.getY() + 3) continue;
                    TreeForm f = TreeForm.get(t.form);
                    if (f == null || !f.leaves.equals(leaves) && !f.leaves2.equals(leaves)) continue;
                    bestD = d;
                    best = t;
                }
            }
        }
        return best;
    }

    /** A seed that has lain on wild ground until it would vanish may come up. */
    public static void rot(ServerLevel level, ItemEntity item, SeedItem seed) {
        if (!TreeSettings.seeding() || TreeSettings.growthSpeed() <= 0 || !item.onGround() && !item.isInWater()) return;
        RandomSource random = level.getRandom();
        BlockPos p = item.blockPosition();
        BlockState here = level.getBlockState(p);
        if (random.nextFloat() > 0.3f || !here.canBeReplaced() || refusal(seed, level, p) != null || fit(seed, level, p).value() < 0.3f) return;
        TreeRecord.Trees there = level.getChunkAt(p).getAttached(LivingTrees.TREES);
        int home = there == null ? 0 : there.home;
        if (there != null && there.list.size() > home + home / 4 + 2 || TreeLife.crowded(level, p) || !TreeLife.free(level, p, ClearAir.near(level))) return;
        sow(level, p, seed, false);
    }

    // ------------------------------------------------------------------ sowing

    /** Why a seed cannot be set at a place at all; null if it can. */
    public static Component refusal(SeedItem seed, Level level, BlockPos p) {
        Component name = seed.getName(new ItemStack(seed));
        if (level.dimension() != Level.OVERWORLD) return Component.translatable(KEY + "no.world", name);
        Species s = FloraCatalogue.get().byId(seed.species);
        boolean water = level.getFluidState(p).is(Fluids.WATER);
        if (water && (s == null || !wades(s))) return Component.translatable(KEY + "no.water", name);
        if (water && !level.getFluidState(p.above()).isEmpty() || !water && !level.getFluidState(p).isEmpty()) return Component.translatable(KEY + "no.deep", name);
        if (!SeedlingBlock.ground(level.getBlockState(p.below()))) return Component.translatable(KEY + "no.ground", name);
        return null;
    }

    /** Whether a species comes up in shallow water. */
    private static boolean wades(Species s) {
        return s.maxWater > 0;
    }

    private static final FloraFeature.Fit GOOD = new FloraFeature.Fit(1f, null, false);

    private static FloraFeature.Fit fit(SeedItem seed, ServerLevel level, BlockPos p) {
        Species s = FloraCatalogue.get().byId(seed.species);
        if (s == null || !SeaLevelShift.isOurs(level.getChunkSource().getGenerator())) return GOOD;
        FloraFeature.Fit f = FloraFeature.fit(s, p.getX(), p.getZ(), WeatherService.normalsAt(p));
        if (f == null) f = GOOD;
        float soil = s.keep(ground(level, p.below()));
        return soil < f.value() ? new FloraFeature.Fit(Math.max(0.1f, soil), null, false) : f;
    }

    private static String ground(BlockGetter level, BlockPos p) {
        BlockState s = level.getBlockState(p);
        return s.is(BlockTags.SAND) ? "sand" : s.is(Blocks.GRAVEL) ? "gravel" : s.is(Blocks.MUD) || s.is(Blocks.MUDDY_MANGROVE_ROOTS) ? "mud" : "soil";
    }

    /** Sets a seedling of the seed's species; what is to be said about the place, null if it is a good one. */
    public static Component sow(ServerLevel level, BlockPos p, SeedItem seed, boolean byHand) {
        FloraFeature.Fit fit = fit(seed, level, p);
        boolean living = LivingTrees.here(level);
        TreeForm form = TreeLife.formFor(FloraCatalogue.get().byId(seed.species), fit, level.getRandom());
        if (form == null) return null;
        TreeRecord t = TreeLife.plant(level, p, seed.species, form, byHand, fit.value());
        if (!living) t.flags |= TreeRecord.CLASSIC;
        level.playSound(null, p, SoundEvents.GRASS_PLACE, SoundSource.BLOCKS, 0.7f, 1.1f);
        if (fit.value() >= 0.35f) return null;
        Component why = Component.translatable(KEY + "why." + why(fit));
        return Component.translatable(KEY + "no.fit", seed.getName(new ItemStack(seed)),
                Component.translatable(KEY + (fit.value() < 0.05f ? "then.die" : "then.small"), why));
    }

    private static String why(FloraFeature.Fit f) {
        if (f.worst() == null) return "soil";
        return switch (f.worst()) {
            case T, TMIN, TMAX -> f.low() ? "cold" : "warm";
            case P, DRY -> f.low() ? "dry" : "rain";
            case W -> f.low() ? "thirst" : "soak";
            case SAL -> f.low() ? "fresh" : "salt";
            default -> "year";
        };
    }

    // ------------------------------------------------------------------ in words

    private static final float[] WARMTH = {1f, 6f, 12f, 17f, 22.5f}, WET = {0.4f, 0.8f, 1.2f, 1.9f};

    private static int step(float[] steps, float v) {
        int i = 0;
        while (i < steps.length && v >= steps[i]) i++;
        return i;
    }

    /** "cool to mild" for the best part of an envelope, steps {@code none} at its open ends. */
    private static MutableComponent range(String kind, float[] steps, float a, float b) {
        int i = step(steps, Float.isNaN(a) ? Float.NEGATIVE_INFINITY : a), j = step(steps, Float.isNaN(b) ? Float.POSITIVE_INFINITY : b);
        MutableComponent from = Component.translatable(KEY + kind + i);
        return i == j ? from : Component.translatable(KEY + "to", from, Component.translatable(KEY + kind + j));
    }

    /** What a species needs, in short lines of plain words. */
    public static List<Component> describe(String species) {
        List<Component> out = new ArrayList<>();
        Species s = FloraCatalogue.get().byId(species);
        if (s == null) return out;
        float[] t = s.env(Axis.T), dry = s.env(Axis.DRY), w = s.env(Axis.W), sal = s.env(Axis.SAL), min = s.env(Axis.TMIN), p = s.env(Axis.P), coast = s.env(Axis.COAST);
        MutableComponent warmth = t == null ? null : range("t.", WARMTH, t[1], t[2]);
        // without a word on drought the rain says it, against a middling warmth
        float per = t == null || Float.isNaN(t[1]) || Float.isNaN(t[2]) ? 400 : 10 * Math.max(0, t[1] + t[2]) + 140;
        float lo = dry != null ? dry[1] : p != null ? p[1] / per : Float.NaN;
        float hi = dry != null && !Float.isNaN(dry[2]) ? dry[2] : p != null ? p[2] / per : Float.NaN;
        boolean open = dry != null ? Float.isNaN(dry[2]) : p == null || Float.isNaN(p[2]);
        MutableComponent rain = dry == null && p == null ? null : open && step(WET, lo) < WET.length
                ? Component.translatable(KEY + "more", Component.translatable(KEY + "w." + step(WET, lo))) : range("w.", WET, lo, Math.max(lo, hi));
        if (warmth != null) out.add((rain == null ? warmth : Component.translatable(KEY + "climate", warmth, rain)).withStyle(ChatFormatting.GRAY));
        List<String> more = new ArrayList<>();
        if (sal != null && sal[1] > 0) more.add("salt");
        if (wades(s)) more.add("water");
        else if (w != null && w[1] >= 0.35f) more.add("wet");
        if (coast != null && coast[1] > 0) more.add("coast");
        if (min != null && min[1] >= 5) more.add("frost");
        for (String m : more) out.add(Component.translatable(KEY + m).withStyle(ChatFormatting.GRAY));
        TreeForm f = common(s);
        if (f != null) {
            int tall = Math.round(f.shown(true)), low = Math.max(1, Math.min(tall - 1, Math.round(f.shown(false))));
            out.add((tall < 2 ? Component.translatable(KEY + "low") : Component.translatable(KEY + "height", low, tall)).withStyle(ChatFormatting.DARK_GRAY));
        }
        return out;
    }
}
