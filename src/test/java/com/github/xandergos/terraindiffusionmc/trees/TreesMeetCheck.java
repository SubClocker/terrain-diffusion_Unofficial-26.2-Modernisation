package com.github.xandergos.terraindiffusionmc.trees;

import com.github.xandergos.terraindiffusionmc.trees.block.LivingWoodBlock;
import com.github.xandergos.terraindiffusionmc.trees.core.Neighbours;
import com.github.xandergos.terraindiffusionmc.trees.core.TreeForm;
import com.github.xandergos.terraindiffusionmc.village.GrowthCheck;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.tags.BlockTags;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.LevelAccessor;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LeavesBlock;
import net.minecraft.world.level.block.state.BlockState;

/**
 * Two trees whose crowns, stilts or roots run into one another give the same blocks whichever of them is made first, and both
 * stand (run its main; part of the build). Chunks are made in the order in which people come by, and the same seed has to give
 * the same land. Every form meets the next one of the list, two to five blocks away; the rule "the first one keeps its place",
 * put in for a trial, must be found.
 */
public final class TreesMeetCheck {
    private static final int GROUND = 64;
    private static final Map<Long, BlockState> SET = new HashMap<>();
    private static final Set<Long> FEET = new HashSet<>();

    private static int ground(int x, int z) {
        return GROUND + Math.floorDiv(x + 2 * z, 23);
    }

    public static void main(String[] args) throws Exception {
        GrowthCheck.prepare(args[0]);
        GrowthCheck.country(2);
        NearChunksCheck.register();
        tags();
        LevelAccessor level = level();
        List<TreeForm> forms = List.copyOf(new TreeMap<>(TreeForm.all()).values());
        boolean bad = false;
        for (boolean first : new boolean[]{false, true}) {
            // (a foot everywhere: no wood gives way, so the first one keeps its place)
            LivingTreePlacer.feet = first ? (l, p) -> true : (l, p) -> FEET.contains(p.asLong());
            int pairs = 0, met = 0, apart = 0, blocks = 0, lost = 0;
            for (int i = 0; i < forms.size(); i++) for (int k = 0; k < 4; k++) {
                LivingTreePlacer.Plan[] two = {plan(forms.get(i), 31 * i + k, 0, 0), plan(forms.get((i + 1 + 7 * k) % forms.size()), 57 * i + k, 2 + k, k % 3 - 1)};
                Map<Long, BlockState> one = made(level, two[0], two[1]), other = made(level, two[1], two[0]);
                pairs++;
                int n = 0;
                Set<Long> all = new HashSet<>(one.keySet());
                all.addAll(other.keySet());
                for (long p : all) if (!Objects.equals(one.get(p), other.get(p))) n++;
                if (n > 0) apart++;
                blocks += n;
                int sum = 0;
                for (LivingTreePlacer.Plan p : two) {
                    Map<Long, BlockState> alone = made(level, p);
                    sum += alone.size();
                    if (stands(alone, p)) for (Map<Long, BlockState> m : List.of(one, other)) if (!stands(m, p)) lost++;
                }
                if (one.size() < sum) met++;
                if (n > 0 && !first && apart <= 5) System.out.println("    " + two[0].form.id + " and " + two[1].form.id + ", " + two[1].foot.toShortString() + ": " + n + " blocks differ");
            }
            System.out.println("  " + (first ? "the first one keeps its place: " : "") + pairs + " pairs of trees, " + met + " of them run into one another: " + apart + " pairs differ between the two orders, in " + blocks + " blocks; trees without a foot " + lost);
            bad |= first ? apart == 0 : apart > 0 || lost > 0 || met < pairs / 2;
        }
        System.out.println(bad ? "FAILED" : "passed: two trees give the same land whichever comes first, and this test sees it where they do not");
        if (bad) System.exit(1);
    }

    /** Without a game the tags of the blocks are empty: leaves get theirs, all others none. */
    private static void tags() throws ReflectiveOperationException {
        Method bind = Holder.Reference.class.getDeclaredMethod("bindTags", Collection.class);
        bind.setAccessible(true);
        for (Block b : BuiltInRegistries.BLOCK) bind.invoke(b.builtInRegistryHolder(), b instanceof LeavesBlock ? List.of(BlockTags.LEAVES) : List.of());
    }

    private static LivingTreePlacer.Plan plan(TreeForm form, long seed, int x, int z) {
        LivingTreePlacer.Plan plan = new LivingTreePlacer.Plan();
        plan.form = form;
        plan.seed = 977L * seed + 5;
        plan.foot = new BlockPos(x, ground(x, z), z);
        plan.height = 0.5f * (form.hLo + form.hHi);
        plan.ground = TreesMeetCheck::ground;
        plan.round(0, 0);
        return plan;
    }

    private static Map<Long, BlockState> made(LevelAccessor level, LivingTreePlacer.Plan... trees) {
        SET.clear();
        FEET.clear();
        for (LivingTreePlacer.Plan p : trees) {
            Neighbours none = new Neighbours();
            none.begin(p.height, Math.max(1f, p.form.crown(p.height, p.form.radiusOpen)));
            p.beards = true;
            p.hangs = (x, z) -> {
                for (LivingTreePlacer.Plan o : trees) {
                    float d = out(o, x, z) - out(p, x, z);
                    if (o != p && hung(o.form) && (d < 0 || d == 0 && o.foot.getX() < p.foot.getX())) return false;
                }
                return true;
            };
            if (LivingTreePlacer.place(level, p, none)) for (int y = 0; y < 4; y++) FEET.add(p.foot.above(y).asLong());
        }
        Map<Long, BlockState> all = new HashMap<>(SET);
        all.values().removeIf(BlockState::isAir);
        return all;
    }

    private static float out(LivingTreePlacer.Plan p, int x, int z) {
        int dx = x - p.foot.getX(), dz = z - p.foot.getZ();
        return (dx * dx + dz * dz) / Hangings.reach(p.form, p.height);
    }

    private static boolean hung(TreeForm f) {
        return f.flag("vine") + f.flag("moss") > 0f;
    }

    private static boolean stands(Map<Long, BlockState> all, LivingTreePlacer.Plan p) {
        BlockState foot = all.get(p.foot.asLong());
        return foot != null && foot.getBlock() instanceof LivingWoodBlock;
    }

    /** Air over the ground, and what has been set. */
    private static LevelAccessor level() {
        return (LevelAccessor) Proxy.newProxyInstance(TreesMeetCheck.class.getClassLoader(), new Class<?>[]{LevelAccessor.class}, (o, m, a) -> switch (m.getName()) {
            case "getBlockState" -> {
                BlockPos p = (BlockPos) a[0];
                BlockState b = SET.get(p.asLong());
                yield b != null ? b : (p.getY() >= ground(p.getX(), p.getZ()) ? Blocks.AIR : Blocks.GRASS_BLOCK).defaultBlockState();
            }
            case "setBlock" -> {
                SET.put(((BlockPos) a[0]).asLong(), (BlockState) a[1]);
                yield true;
            }
            case "getMinY" -> -64;
            case "getRandom" -> RandomSource.create(1);
            case "getHeight" -> 384;
            default -> {
                if (m.isDefault()) yield InvocationHandler.invokeDefault(o, m, a);
                throw new UnsupportedOperationException(m.toString());
            }
        });
    }
}
