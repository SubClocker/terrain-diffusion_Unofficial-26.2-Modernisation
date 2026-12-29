package com.github.xandergos.terraindiffusionmc.trees;

import com.github.xandergos.terraindiffusionmc.trees.block.LivingBlocks;
import com.github.xandergos.terraindiffusionmc.trees.block.LivingWood;
import com.github.xandergos.terraindiffusionmc.trees.core.Neighbours;
import com.github.xandergos.terraindiffusionmc.trees.core.TreeForm;
import com.github.xandergos.terraindiffusionmc.village.GrowthCheck;
import java.lang.reflect.Field;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Proxy;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.Map;
import java.util.TreeSet;
import net.minecraft.core.BlockPos;
import net.minecraft.core.MappedRegistry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.level.LevelAccessor;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;

/**
 * A tree or a fallen stem that is made with its chunk looks at the chunks round it and no further, however wide its crown is (run
 * its main; part of the build). Those further out may not be made yet, so the game complains about every such look, and what it
 * tells depends on the order in which chunks are made. Every form stands in the corners of a chunk, full-grown and with room
 * all round, and stems lie in every direction; without their bounds some of them must be found to look too far.
 */
public final class NearChunksCheck {
    private static final int GROUND = 64;
    private static final Map<Long, BlockState> SET = new HashMap<>();
    /** How many chunks away the farthest look was, and how often it was more than one. */
    private static int farthest, looks;

    private static void look(int x, int z) {
        int away = Math.max(Math.abs(x >> 4), Math.abs(z >> 4));
        farthest = Math.max(farthest, away);
        if (away > 1) looks++;
    }

    private static int ground(int x, int z) {
        look(x, z);
        return GROUND + Math.floorDiv(x + 2 * z, 23);   // a slope, so that roots and low leaves go their own way
    }

    public static void main(String[] args) throws Exception {
        GrowthCheck.prepare(args[0]);
        GrowthCheck.country(2);
        register();
        LevelAccessor level = level();
        boolean bad = false;
        for (boolean bounds : new boolean[]{true, false}) {
            int trees = 0, wood = 0;
            TreeSet<String> far = new TreeSet<>();
            looks = farthest = 0;
            for (TreeForm form : TreeForm.all().values()) for (int corner = 0; corner < 4; corner++) {
                SET.clear();
                int was = looks;
                LivingTreePlacer.Plan plan = new LivingTreePlacer.Plan();
                plan.form = form;
                plan.seed = 977L * corner + 31;
                int x = corner % 2 * 15, z = corner / 2 * 15;
                plan.foot = new BlockPos(x, ground(x, z), z);
                plan.height = form.hHi;
                plan.ground = NearChunksCheck::ground;
                if (bounds) plan.round(0, 0);
                Neighbours none = new Neighbours();
                none.begin(plan.height, Math.max(1f, form.crown(plan.height, form.radiusOpen)));
                if (LivingTreePlacer.place(level, plan, none)) trees++;
                wood += SET.size();
                if (looks > was) far.add(form.id);
            }
            System.out.println("  " + trees + " trees, " + wood + " blocks" + (bounds ? "" : ", without bounds") + ": " + looks + " looks further than the next chunk, the farthest " + farthest + " chunks away " + far);
            bad |= bounds ? looks > 0 || trees < 3 * TreeForm.all().size() : looks == 0;
            int stems = 0;
            looks = farthest = 0;
            for (int i = 0; i < 720; i++) {
                SET.clear();
                int x = i % 4 * 5, z = i / 4 % 4 * 5;
                float angle = (float) (i * Math.PI / 113), cos = (float) Math.cos(angle), sin = (float) Math.sin(angle);
                // cut to the length that reaches the edge, as those who lay them do; where something stands in its way it turns aside, up to three times
                float length = Math.min(cos > 0 ? (30 - x) / cos : (-15 - x) / cos, sin > 0 ? (30 - z) / sin : (-15 - z) / sin) - 1f;
                for (int turn = 0; turn < i % 4; turn++) for (int d = 3; d < 6; d++) {
                    double way = angle + (turn == 0 ? 0 : turn == 1 ? -0.45 : 0.45);
                    int sx = x + (int) Math.round(d * Math.cos(way)), sz = z + (int) Math.round(d * Math.sin(way));
                    for (int up = 0; up < 2; up++) SET.put(new BlockPos(sx, ground(sx, sz) + up, sz).asLong(), Blocks.STONE.defaultBlockState());
                }
                if (LivingTreePlacer.fallen(level, new BlockPos(x, ground(x, z), z), LivingWood.get("oak"), angle, length, 10f, i % 10 / 10f, i % 2 == 0, true, i, bounds ? LivingTreePlacer.round(NearChunksCheck::ground, 0, 0) : NearChunksCheck::ground)) stems++;
            }
            System.out.println("  " + stems + " of 720 stems" + (bounds ? "" : ", without bounds") + ": " + looks + " looks further than the next chunk, the farthest " + farthest + " chunks away");
            bad |= bounds ? looks > 0 || stems < 400 : looks == 0;
        }
        System.out.println(bad ? "FAILED" : "passed: no tree looks beyond the chunks round its own, and without their bounds this test sees some that do");
        if (bad) System.exit(1);
    }

    /** Air over the ground, and what has been set. */
    private static LevelAccessor level() {
        return (LevelAccessor) Proxy.newProxyInstance(NearChunksCheck.class.getClassLoader(), new Class<?>[]{LevelAccessor.class}, (o, m, a) -> switch (m.getName()) {
            case "getBlockState" -> {
                BlockPos p = (BlockPos) a[0];
                look(p.getX(), p.getZ());
                BlockState b = SET.get(p.asLong());
                yield b != null ? b : (p.getY() >= GROUND + Math.floorDiv(p.getX() + 2 * p.getZ(), 23) ? Blocks.AIR : Blocks.GRASS_BLOCK).defaultBlockState();
            }
            case "setBlock" -> {
                BlockPos p = (BlockPos) a[0];
                look(p.getX(), p.getZ());
                SET.put(p.asLong(), (BlockState) a[1]);
                yield true;
            }
            case "getMinY" -> -64;
            case "getHeight" -> 384;
            default -> {
                if (m.isDefault()) yield InvocationHandler.invokeDefault(o, m, a);
                throw new UnsupportedOperationException(m.toString());
            }
        });
    }

    /** The blocks of the trees, which else the game's start registers; they have none of the game's tags. */
    public static void register() throws ReflectiveOperationException {
        LivingTreePlacer.feet = (l, p) -> false;   // (no chunks here that know of living trees)
        Field frozen = MappedRegistry.class.getDeclaredField("frozen"), loose = MappedRegistry.class.getDeclaredField("unregisteredIntrusiveHolders");
        frozen.setAccessible(true);
        loose.setAccessible(true);
        frozen.setBoolean(BuiltInRegistries.BLOCK, false);
        loose.set(BuiltInRegistries.BLOCK, new IdentityHashMap<>());
        LivingBlocks.make();
        java.lang.reflect.Method tags = net.minecraft.core.Holder.Reference.class.getDeclaredMethod("bindTags", java.util.Collection.class);
        tags.setAccessible(true);
        for (Block b : BuiltInRegistries.BLOCK) if (BuiltInRegistries.BLOCK.getKey(b).getNamespace().equals("terrain-diffusion-mc")) {
            tags.invoke(b.builtInRegistryHolder(), java.util.Set.of());
            for (BlockState s : b.getStateDefinition().getPossibleStates()) {
                Block.BLOCK_STATE_REGISTRY.add(s);
                s.initCache();
            }
        }
        frozen.setBoolean(BuiltInRegistries.BLOCK, true);
    }
}
