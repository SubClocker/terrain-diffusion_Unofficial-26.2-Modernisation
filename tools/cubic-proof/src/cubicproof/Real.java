package cubicproof;

import com.github.xandergos.terraindiffusionmc.cubic.SharedSection;
import com.github.xandergos.terraindiffusionmc.world.RiverWater;
import com.github.xandergos.terraindiffusionmc.world.TerrainDiffusionDensityFunction;
import com.github.xandergos.terraindiffusionmc.world.WorldScaleManager;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.level.levelgen.Heightmap;

import java.util.Map;
import java.util.TreeMap;
import java.util.TreeSet;

/**
 * -Dtd.run=real -Dtd.spawn=x,z: the mod's own land in the world of 1 block = 1 metre: made, looked at, saved, opened again. A vein of ore
 * is set on purpose across borders of unopened rock and compared with the same vein in rock that was opened before.
 */
final class Real {
    private static final int VIEW = Integer.getInteger("td.view", 12), R = 4;
    private static int bad;

    private static void must(boolean ok, String what) {
        if (!ok) bad++;
        Proof.say((ok ? "ok    " : "FAIL  ") + what);
    }

    static void run(ClientGameTestContext ctx) {
        String[] at = System.getProperty("td.spawn").split(",");
        int x = Integer.parseInt(at[0]), z = Integer.parseInt(at[1]);
        ctx.runOnClient(mc -> mc.options.renderDistance().set(5));
        long t = System.nanoTime();
        net.fabricmc.fabric.api.client.gametest.v1.world.TestWorldSave save;
        Map<String, Long> before;
        try (TestSingleplayerContext sp = Proof.create(ctx, "terrain-diffusion-mc:metre_land", System.getProperty("td.seed", "5225971578199142948"),
                () -> com.github.xandergos.terraindiffusionmc.world.ContinentSize.setPending(com.github.xandergos.terraindiffusionmc.world.ContinentSize.EARTH), s -> s.setGenerateStructures(false))) {
            Proof.say(String.format("the world is there after %.0f s; scale %d", (System.nanoTime() - t) / 1e9, WorldScaleManager.getCurrentScale()));
            must(WorldScaleManager.getCurrentScale() == WorldScaleManager.METRE, "the world knows that it is one of 1 block = 1 metre");
            int out = sp.getServer().computeOnServer(s -> s.registryAccess().lookupOrThrow(Registries.PLACED_FEATURE).get(com.github.xandergos.terraindiffusionmc.cubic.TallWorlds.OUT).map(h -> h.size()).orElse(0));
            must(out == 10, out + " of 10 features of the deep rock are on the list of those left out");
            save = sp.getWorldSave();
            Worlds.quiet(sp);
            for (String c : new String[]{"time set noon", "weather clear", "gamemode spectator @a"}) sp.getServer().runCommand(c);
            before = place(ctx, sp, x, z, "first");
            ore(sp, x, z);
            views(ctx, sp, x, z);
        }
        t = System.nanoTime();
        try (TestSingleplayerContext sp = save.open()) {
            Proof.say(String.format("open again after %.0f s; scale %d", (System.nanoTime() - t) / 1e9, WorldScaleManager.getCurrentScale()));
            Map<String, Long> after = place(ctx, sp, x, z, "after loading");
            int diff = 0;
            for (var e : before.entrySet()) if (!e.getValue().equals(after.get(e.getKey()))) diff++;
            must(diff == 0 && after.size() == before.size(), "after loading " + diff + " of " + before.size() + " columns have other blocks or heights");
            ctx.runOnClient(mc -> mc.options.renderDistance().set(5));
        }
        Proof.say(bad == 0 ? "RESULT pass" : "RESULT " + bad + " failed");
    }

    /** Stands over the place until 9 x 9 columns are there; what they are made of. */
    private static Map<String, Long> place(ClientGameTestContext ctx, TestSingleplayerContext sp, int x, int z, String name) {
        int ground = sp.getServer().computeOnServer(s -> top(x, z));
        sp.getServer().runCommand("tp @a " + x + ".5 " + (ground + 60) + " " + z + ".5 0 60");
        ctx.waitTicks(10);
        long t = System.nanoTime();
        for (int i = 0; !Arrived.all(ctx, x >> 4, z >> 4, R, true); i++) if (i == 9) throw new IllegalStateException("columns did not come");
        Worlds.light(ctx, sp);
        Map<String, Long> sums = new TreeMap<>();
        String text = sp.getServer().computeOnServer(s -> {
            int own = 0, lo = 99_999, hi = -99_999, wrong = 0, wet = 0, all = 0, deep = 0;
            int[] rows = new int[3];
            for (int cx = (x >> 4) - R; cx <= (x >> 4) + R; cx++) for (int cz = (z >> 4) - R; cz <= (z >> 4) + R; cz++) {
                LevelChunk c = s.overworld().getChunk(cx, cz);
                long sum = 17;
                LevelChunkSection[] q = c.getSections();
                for (int i = 0; i < q.length; i++) {
                    if (q[i] instanceof SharedSection h) sum = sum * 31 + h.block.hashCode();
                    else {
                        own++;
                        for (int k = 0; k < 4096; k++) sum = sum * 31 + net.minecraft.world.level.block.Block.getId(q[i].getBlockState(k & 15, k >> 8, k >> 4 & 15));
                    }
                }
                for (int k = 0; k < 256; k++) {
                    int bx = c.getPos().getMinBlockX() + (k & 15), bz = c.getPos().getMinBlockZ() + (k >> 4);
                    TerrainDiffusionDensityFunction.column(bx, bz, rows);
                    lo = Math.min(lo, rows[0]);
                    hi = Math.max(hi, rows[0]);
                    all++;
                    // the ground block that the tile names: solid, whatever grows on it; and far below it rock
                    if (c.getBlockState(new BlockPos(bx, rows[0] - 1, bz)).isAir()) wrong++;
                    if (c.getBlockState(new BlockPos(bx, rows[0] - 300, bz)).isAir() || c.getBlockState(new BlockPos(bx, c.getMinY(), bz)) != Blocks.BEDROCK.defaultBlockState()) deep++;
                    if (RiverWater.surface(bx, bz) != Integer.MIN_VALUE) wet++;
                    sum = sum * 31 + c.getHeight(Heightmap.Types.MOTION_BLOCKING, k & 15, k >> 4);
                }
                sums.put(cx + " " + cz, sum);
            }
            return String.format("%d columns: ground from %d to %d m; %.1f sections of their own each; %d of %d places without ground where the tile has it, %d without rock 300 m deeper or without the world's floor; %d with river or lake",
                    sums.size(), lo, hi, own / (double) sums.size(), wrong, all, deep, wet);
        });
        Proof.say(name + String.format(": %.0f s until they stood; ", (System.nanoTime() - t) / 1e9) + text);
        must(text.contains(" 0 without rock"), name + ": rock down to the world's floor everywhere");
        return sums;
    }

    private static int top(int x, int z) {
        int[] rows = new int[3];
        TerrainDiffusionDensityFunction.column(x, z, rows);
        return Math.max(rows[0], RiverWater.surface(x, z));
    }

    /** The same vein twice: in rock that nobody opened, and 256 blocks beside it in rock whose sections were opened first. */
    private static void ore(TestSingleplayerContext sp, int x, int z) {
        String text = sp.getServer().computeOnServer(s -> {
            ServerLevel l = s.overworld();
            var vein = s.registryAccess().lookupOrThrow(Registries.CONFIGURED_FEATURE).getOrThrow(net.minecraft.resources.ResourceKey.create(Registries.CONFIGURED_FEATURE, net.minecraft.resources.Identifier.withDefaultNamespace("ore_granite"))).value();
            StringBuilder b = new StringBuilder();
            int failed = 0;
            for (int n = 0; n < 6; n++) {
                BlockPos a = new BlockPos(x & ~15, -3_008 - 64 * n, z & ~15), o = a.offset(48, 0, 0);
                int opened = 0, shared = 0;
                for (int i = -2; i <= 1; i++) for (int j = -2; j <= 1; j++) for (int k = -2; k <= 1; k++) {
                    BlockPos q = o.offset(i * 16 + 3, j * 16 + 3, k * 16 + 3);
                    BlockState was = l.getBlockState(q);
                    l.setBlock(q, Blocks.GLASS.defaultBlockState(), 2);
                    l.setBlock(q, was, 2);
                    LevelChunk c = l.getChunkAt(a.offset(i * 16, 0, k * 16));
                    if (c.getSection(c.getSectionIndex(a.getY() + j * 16)) instanceof SharedSection) shared++;
                }
                for (BlockPos p : new BlockPos[]{a, o}) vein.place(l, l.getChunkSource().getGenerator(), RandomSource.create(77 + n), p);
                TreeSet<String> one = new TreeSet<>(), two = new TreeSet<>();
                for (BlockPos p : new BlockPos[]{a, o}) for (int i = 0; i < 32_768 * 8; i++) {
                    BlockPos q = p.offset((i & 63) - 32, (i >> 12) - 32, (i >> 6 & 63) - 32);
                    if (l.getBlockState(q).is(Blocks.GRANITE)) (p == a ? one : two).add(q.subtract(p).toShortString());
                }
                for (int i = -2; i <= 1; i++) for (int j = -2; j <= 1; j++) for (int k = -2; k <= 1; k++) {
                    LevelChunk c = l.getChunkAt(a.offset(i * 16, 0, k * 16));
                    if (!(c.getSection(c.getSectionIndex(a.getY() + j * 16)) instanceof SharedSection)) opened++;
                }
                if (!one.equals(two) || one.isEmpty() || shared != 64) failed++;
                b.append(String.format(" %d/%d blocks in %d sections;", one.size(), two.size(), opened));
            }
            return failed + " of 6 veins across unopened rock differ from the same vein in opened rock:" + b;
        });
        must(text.startsWith("0 "), text);
    }

    private static void views(ClientGameTestContext ctx, TestSingleplayerContext sp, int x, int z) {
        for (int v : new int[]{VIEW, Integer.getInteger("td.far", 20)}) {
            ctx.runOnClient(mc -> mc.options.renderDistance().set(v));
            sp.getServer().runOnServer(s -> s.getPlayerList().setViewDistance(v));
            long t = System.nanoTime();
            int want = (int) (Math.PI * v * v * 0.95), n = 0, have = 0;
            while (n < 6_000 && (have = ctx.computeOnClient(mc -> mc.level.getChunkSource().getLoadedChunksCount())) < want) {
                ctx.waitTicks(10);
                n += 10;
            }
            Proof.say(String.format("view distance %d: %d columns in the window after %.0f s", v, have, (System.nanoTime() - t) / 1e9));
            int g = sp.getServer().computeOnServer(s -> top(x, z));
            double[][] spots = v == VIEW ? new double[][]{{x, g + 55, z, 90, 32}, {x, g + 55, z, -90, 32}, {x, g + 3, z, 0, 5}, {x, g + 120, z, 180, 60}} : new double[][]{{x, g + 90, z, 90, 28}, {x, g + 90, z, 0, 25}};
            for (int i = 0; i < spots.length; i++) {
                double[] p = spots[i];
                sp.getServer().runCommand(String.format("tp @a %.1f %.1f %.1f %.0f %.0f", p[0] + 0.5, p[1], p[2] + 0.5, p[3], p[4]));
                ctx.waitTicks(20);
                ctx.runOnClient(mc -> mc.gui.hud.getChat().clearMessages(false));
                Proof.settle(ctx, 1_200);
                String plain = ctx.takeScreenshot("real_" + v + "_" + i).toString();
                if (i == 0) {
                    ctx.getInput().pressKey(com.mojang.blaze3d.platform.InputConstants.KEY_F3);
                    ctx.waitTicks(4);
                    ctx.takeScreenshot("real_" + v + "_" + i + "_f3");
                    ctx.getInput().pressKey(com.mojang.blaze3d.platform.InputConstants.KEY_F3);
                }
                Proof.say("picture " + plain);
            }
            Proof.say(Worlds.clocks());
        }
    }

    private Real() {
    }
}
