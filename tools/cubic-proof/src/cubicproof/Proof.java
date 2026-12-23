package cubicproof;

import com.mojang.blaze3d.platform.InputConstants;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.fabricmc.fabric.api.client.gametest.v1.world.TestWorldSave;
import net.minecraft.client.CameraType;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.worldselection.WorldCreationUiState;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;

/** The first proof of worlds of 23,088 blocks: place, light, draw, break, save and load at +8,000, 0 and -10,000. */
public class Proof implements FabricClientGameTest {
    static final String[] NAMES = {"sea_0", "summit_8000", "pit_-10000", "cave_-10000"};
    int wrong;

    static void say(String s) {
        System.out.println("[proof] " + s);
    }

    void must(boolean ok, String what) {
        if (!ok) wrong++;
        say((ok ? "ok    " : "WRONG ") + what);
    }

    @Override
    public void runTest(ClientGameTestContext ctx) {
        ctx.runOnClient(mc -> {
            mc.options.renderDistance().set(Integer.getInteger("td.rd", 5));
            mc.options.guiScale().set(1);
        });
        if (cubicproof.cubes.Cubes.ON) {
            new cubicproof.cubes.CubesRun().run(ctx);
            return;
        }
        if (System.getProperty("td.run", "").equals("worlds")) {
            new Worlds().run(ctx);
            return;
        }
        if (Boolean.getBoolean("td.cost")) {
            new cubicproof.cost.CostRun().run(ctx);
            return;
        }
        TestWorldSave save;
        try (TestSingleplayerContext sp = create(ctx, "metre")) {
            save = sp.getWorldSave();
            pictures(ctx, sp, "a");
        }
        try (TestSingleplayerContext sp = save.open()) {
            say("the world is open again");
            again(ctx, sp);
        }
        say(wrong == 0 ? "pictures: pass" : "pictures: " + wrong + " wrong");
        if (System.getProperty("td.run", "").equals("all")) new Worlds().run(ctx);
        else say("RESULT done");
    }

    public static TestSingleplayerContext create(ClientGameTestContext ctx, String preset) {
        return ctx.worldBuilder().setUseConsistentSettings(false).adjustSettings(s -> {
            s.setSeed("cubic");
            s.setGenerateStructures(false);
            s.setGameMode(WorldCreationUiState.SelectedGameMode.CREATIVE);
            s.setWorldType(new WorldCreationUiState.WorldTypeEntry(s.getSettings().worldgenLoadContext().lookupOrThrow(Registries.WORLD_PRESET)
                    .getOrThrow(ResourceKey.create(Registries.WORLD_PRESET, Identifier.fromNamespaceAndPath("cubicproof", preset)))));
        }).create();
    }

    static void settle(ClientGameTestContext ctx, int most) {
        int n = 0;
        ctx.waitTicks(4);
        while (n < most && !ctx.computeOnClient(mc -> mc.levelRenderer.hasRenderedAllSections())) {
            ctx.waitTicks(2);
            n += 2;
        }
    }

    static BlockState both(ClientGameTestContext ctx, TestSingleplayerContext sp, BlockPos p, boolean server) {
        return server ? sp.getServer().computeOnServer(s -> s.overworld().getBlockState(p)) : ctx.computeOnClient(mc -> mc.level.getBlockState(p));
    }

    static String light(Level l, BlockPos p) {
        return "sky " + l.getBrightness(LightLayer.SKY, p) + " block " + l.getBrightness(LightLayer.BLOCK, p);
    }

    /** Stand there, put a torch and three blocks down by hand, break one, take the picture. */
    void pictures(ClientGameTestContext ctx, TestSingleplayerContext sp, String run) {
        var server = sp.getServer();
        server.runCommand("gamerule advance_time false");
        server.runCommand("gamerule spawn_mobs false");
        server.runCommand("weather clear 1000000");
        server.runCommand("time set 6000");
        say("world " + server.computeOnServer(s -> s.overworld().getMinY() + " to " + s.overworld().getMaxY() + ", " + s.overworld().getSectionsCount() + " sections"));
        ctx.getInput().pressKey(InputConstants.KEY_F3);
        for (int strip : new int[]{Land.TOP, Land.PIT, Land.CAVE, Land.SEA}) {
            long t0 = System.nanoTime();
            int x = strip * 1024, y = Land.BASE[strip];
            server.runCommand("tp @a " + x + ".5 " + y + " 0.5 -20 12");
            ctx.waitTicks(20);
            final int fx = x;
            ctx.waitFor(mc -> mc.level.hasChunk(fx >> 4, 0) && !mc.level.getBlockState(new BlockPos(fx, y - 1, 0)).isAir(), 1200);
            settle(ctx, 200);
            BlockPos torch = new BlockPos(x + 2, y, 3), stone = new BlockPos(x - 1, y, 4), gone = new BlockPos(x, y, 5);
            place(ctx, server, "torch", torch);
            place(ctx, server, "bricks", stone);
            place(ctx, server, "bricks", stone.above());
            place(ctx, server, "gold_block", gone);
            for (boolean srv : new boolean[]{true, false}) {
                String who = NAMES[strip] + (srv ? " server: " : " client: ");
                must(both(ctx, sp, torch, srv).is(Blocks.TORCH), who + "torch by hand at " + torch.toShortString());
                must(both(ctx, sp, stone.above(), srv).is(Blocks.BRICKS), who + "stone on stone");
                must(both(ctx, sp, gone, srv).is(Blocks.GOLD_BLOCK), who + "block to break is there");
            }
            ctx.runOnClient(mc -> mc.gameMode.startDestroyBlock(gone, Direction.UP));
            ctx.waitTicks(8);
            must(both(ctx, sp, gone, true).isAir() && both(ctx, sp, gone, false).isAir(), NAMES[strip] + " broken by hand on both sides");
            String ls = server.computeOnServer(s -> light(s.overworld(), torch) + ", 5 away " + light(s.overworld(), torch.offset(5, 0, 0)));
            String lc = ctx.computeOnClient(mc -> light(mc.level, torch) + ", 5 away " + light(mc.level, torch.offset(5, 0, 0)));
            String want = strip == Land.CAVE ? "sky 0 block 14, 5 away sky 0 block 9" : "sky 15 block 14, 5 away sky 15 block 9";
            must(ls.equals(want), NAMES[strip] + " light on the server: " + ls);
            must(lc.equals(want), NAMES[strip] + " light on the client: " + lc);
            settle(ctx, 200);
            ctx.runOnClient(mc -> mc.options.setCameraType(CameraType.THIRD_PERSON_BACK));
            ctx.waitTicks(4);
            say("picture " + ctx.takeScreenshot(run + "_" + NAMES[strip]) + String.format(" after %.0f s, memory %d MB", (System.nanoTime() - t0) / 1e9,
                    (Runtime.getRuntime().totalMemory() - Runtime.getRuntime().freeMemory()) >> 20));
            ctx.runOnClient(mc -> mc.options.setCameraType(CameraType.FIRST_PERSON));
        }
    }

    static void place(ClientGameTestContext ctx, net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext server, String item, BlockPos p) {
        server.runCommand("item replace entity @p weapon.mainhand with minecraft:" + item);
        ctx.waitTicks(3);
        ctx.runOnClient(mc -> mc.gameMode.useItemOn(mc.player, InteractionHand.MAIN_HAND, new BlockHitResult(Vec3.atBottomCenterOf(p), Direction.UP, p.below(), false)));
        ctx.waitTicks(4);
    }

    /** After saving and loading: the same blocks and the same light. */
    void again(ClientGameTestContext ctx, TestSingleplayerContext sp) {
        for (int strip = 0; strip < 4; strip++) {
            int x = strip * 1024, y = Land.BASE[strip];
            sp.getServer().runCommand("tp @a " + x + ".5 " + y + " 0.5 -20 12");
            ctx.waitTicks(20);
            ctx.waitFor(mc -> mc.level.hasChunk(x >> 4, 0) && !mc.level.getBlockState(new BlockPos(x, y - 1, 0)).isAir(), 1200);
            settle(ctx, 200);
            BlockPos torch = new BlockPos(x + 2, y, 3), stone = new BlockPos(x - 1, y, 4), gone = new BlockPos(x, y, 5);
            for (boolean srv : new boolean[]{true, false})
                must(both(ctx, sp, torch, srv).is(Blocks.TORCH) && both(ctx, sp, stone.above(), srv).is(Blocks.BRICKS) && both(ctx, sp, gone, srv).isAir(),
                        NAMES[strip] + (srv ? " server" : " client") + " after loading");
            String want = strip == Land.CAVE ? "sky 0 block 9" : "sky 15 block 9";
            String l = ctx.computeOnClient(mc -> light(mc.level, torch.offset(5, 0, 0)));
            must(l.equals(want), NAMES[strip] + " light after loading: " + l);
            say("picture " + ctx.takeScreenshot("b_" + NAMES[strip]));
        }
    }
}
