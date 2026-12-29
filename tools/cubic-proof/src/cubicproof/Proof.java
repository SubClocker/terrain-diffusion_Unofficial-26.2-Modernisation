package cubicproof;

import com.github.xandergos.terraindiffusionmc.cubic.WidePos;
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

/** The first proof of worlds of 23,088 blocks: place, light, draw, break, save and load at the highest block, +8,000, 0, -10,000 and the lowest block. */
public class Proof implements FabricClientGameTest {
    /** Where to stand and which way to look; first says what to build there. The strips of the land lie 1,024 blocks apart. */
    record Spot(String name, int x, int y, float yaw, float pitch, boolean sky, String... first) {
    }

    static final Spot[] SPOTS = {
            new Spot("summit_8000", 1024, 8_000, -20, 12, true),
            new Spot("pit_-10000", 2048, -10_000, -20, 12, true),
            new Spot("cave_-10000", 3072, -10_000, -20, 12, false),
            new Spot("sea_0", 0, 0, -20, 12, true),
            new Spot("highest_11983", 40, WidePos.MAX_Y, -20, 50, true, "fill 36 11982 -4 44 11982 8 minecraft:stone_bricks"),
            new Spot("lowest_-11103", -40, WidePos.MIN_Y + 1, -20, 12, false, "fill -45 -11103 -5 -31 -11100 9 minecraft:air", "fill -45 -11104 -5 -31 -11104 9 minecraft:bedrock"),
    };
    int wrong;

    static void say(String s) {
        System.out.println("[proof] " + s);
    }

    /** Called before a check says its result: one that has compared too little ends as an error, it is neither passed nor failed. */
    static void compared(long n, long least, String what) {
        if (n < Math.max(1, least)) throw new IllegalStateException("NOTHING COMPARED: " + n + " " + what + (least > 1 ? ", at least " + least + " are asked for" : ""));
    }

    /** How often something was judged in this game. */
    static int judged;

    void must(boolean ok, String what) {
        judged++;
        if (!ok) wrong++;
        say((ok ? "ok    " : "WRONG ") + what);
    }

    @Override
    public void runTest(ClientGameTestContext ctx) {
        ctx.runOnClient(mc -> {
            mc.options.renderDistance().set(Integer.getInteger("td.rd", 5));
            mc.options.guiScale().set(1);
        });
        if (System.getProperty("td.run", "").equals("ordinary")) { // first: also runs with a jar that knows no tall worlds
            Ordinary.both(ctx, System.getProperty("name", Boolean.getBoolean("td.cubic") ? "on" : "off"));
            say("RESULT ordinary: done");
            return;
        }
        if (System.getProperty("td.run", "").equals("real")) {
            Real.run(ctx);
            return;
        }
        if (System.getProperty("td.run", "").equals("photon")) {
            Photon.run(ctx);
            return;
        }
        if (System.getProperty("td.run", "").equals("dh")) {
            Dh.run(ctx);
            return;
        }
        if (System.getProperty("td.run", "").equals("killed")) {
            Kill.left(ctx);
            return;
        }
        if (System.getProperty("td.run", "").equals("menu")) {
            Menu.run(ctx);
            return;
        }
        if (System.getProperty("td.run", "").equals("live")) {
            Live.run(ctx);
            return;
        }
        if (System.getProperty("td.run", "").equals("first")) {
            First.run(ctx);
            return;
        }
        if (System.getProperty("td.run", "").equals("peak")) {
            Peak.run(ctx);
            return;
        }
        if (System.getProperty("td.run", "").equals("fixed")) { // also with a jar that knows no tall worlds
            FixedOrder.run(ctx, System.getProperty("name", "fixed"));
            say("RESULT fixed: done");
            return;
        }
        if (cubicproof.rock.Rock.ON) {
            new cubicproof.rock.RockRun().run(ctx);
            return;
        }
        if (System.getProperty("td.run", "").equals("worlds")) {
            Worlds w = new Worlds();
            w.run(ctx);
            try (TestSingleplayerContext sp = create(ctx, "metre")) {
                pictures(ctx, sp, "first", SPOTS[3], SPOTS[4], SPOTS[5]);
                say(wrong == 0 ? "RESULT three pictures: pass" : "RESULT three pictures: " + wrong + " wrong");
                w.wrong = 0;
                w.outside(ctx, sp);
            }
            say(w.wrong == 0 ? "RESULT outside: pass" : "RESULT outside: " + w.wrong + " wrong");
            return;
        }
        if (System.getProperty("td.run", "").equals("reload")) {
            new Worlds().reload(ctx);
            return;
        }
        if (System.getProperty("td.run", "").equals("feel")) {
            Feel.run(ctx);
            return;
        }
        if (System.getProperty("td.run", "").equals("flight")) {
            Flight.run(ctx);
            return;
        }
        if (System.getProperty("td.run", "").equals("around")) {
            Around.run(ctx);
            return;
        }
        if (System.getProperty("td.run", "").equals("memory")) {
            MemoryRun.run(ctx);
            return;
        }
        if (Boolean.getBoolean("td.cost")) {
            new cubicproof.cost.CostRun().run(ctx);
            return;
        }
        if (System.getProperty("td.run", "").equals("all")) new Worlds().run(ctx);
        TestWorldSave save;
        try (TestSingleplayerContext sp = create(ctx, "metre")) {
            save = sp.getWorldSave();
            pictures(ctx, sp, "a", SPOTS);
        }
        try (TestSingleplayerContext sp = save.open()) {
            say("the world is open again");
            again(ctx, sp);
        }
        compared(judged, 1, "things judged in this game");
        say(wrong == 0 ? "RESULT pictures: pass" : "RESULT pictures: " + wrong + " wrong");
    }

    public static TestSingleplayerContext create(ClientGameTestContext ctx, String preset) {
        return create(ctx, preset, "cubic", () -> {
        });
    }

    static TestSingleplayerContext create(ClientGameTestContext ctx, String preset, String seed, Runnable first) {
        return create(ctx, preset, seed, first, s -> {
        });
    }

    static TestSingleplayerContext create(ClientGameTestContext ctx, String preset, String seed, Runnable first, java.util.function.Consumer<WorldCreationUiState> last) {
        return ctx.worldBuilder().setUseConsistentSettings(false).adjustSettings(s -> {
            first.run();
            s.setSeed(seed);
            s.setGenerateStructures(preset.indexOf(':') > 0);
            s.setGameMode(WorldCreationUiState.SelectedGameMode.CREATIVE);
            s.setWorldType(new WorldCreationUiState.WorldTypeEntry(s.getSettings().worldgenLoadContext().lookupOrThrow(Registries.WORLD_PRESET)
                    .getOrThrow(ResourceKey.create(Registries.WORLD_PRESET, preset.indexOf(':') > 0 ? Identifier.parse(preset) : Identifier.fromNamespaceAndPath(preset.equals("metre") ? "terrain-diffusion-mc" : "cubicproof", preset)))));
            last.accept(s);
        }).create();
    }

    /**
     * Another view distance in a world that runs already. Setting the option is not enough: the window tells the server of it only when the
     * options are saved, and until then the server goes on sending columns for the old one, however long one waits.
     */
    public static void distance(ClientGameTestContext ctx, int view) {
        ctx.runOnClient(mc -> {
            mc.options.renderDistance().set(view);
            mc.options.broadcastOptions();
        });
    }

    /** Done again and again while a test waits for something. */
    static java.util.function.Consumer<ClientGameTestContext> meanwhile;

    static boolean meanwhile(ClientGameTestContext ctx) {
        if (meanwhile != null) meanwhile.accept(ctx);
        return false;
    }

    public static void settle(ClientGameTestContext ctx, int most) {
        int n = 0;
        ctx.waitTicks(4);
        while (n < most && !meanwhile(ctx) && !ctx.computeOnClient(mc -> mc.levelRenderer.hasRenderedAllSections())) {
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
    void pictures(ClientGameTestContext ctx, TestSingleplayerContext sp, String run, Spot... spots) {
        var server = sp.getServer();
        server.runCommand("gamerule advance_time false");
        server.runCommand("gamerule spawn_mobs false");
        server.runCommand("gamerule random_tick_speed 0");
        server.runCommand("weather clear 1000000");
        server.runCommand("time set 6000");
        say("world " + server.computeOnServer(s -> s.overworld().getMinY() + " to " + s.overworld().getMaxY() + ", " + s.overworld().getSectionsCount() + " sections"));
        for (Spot q : spots) {
            long t0 = System.nanoTime();
            int x = q.x, y = q.y;
            stand(ctx, sp, q);
            BlockPos torch = new BlockPos(x + 2, y, 3), stone = new BlockPos(x - 1, y, 4), gone = new BlockPos(x, y, 5);
            place(ctx, server, "torch", torch);
            place(ctx, server, "bricks", stone);
            place(ctx, server, "bricks", stone.above());
            place(ctx, server, "gold_block", gone);
            for (boolean srv : new boolean[]{true, false}) {
                String who = q.name + (srv ? " server: " : " client: ");
                must(both(ctx, sp, torch, srv).is(Blocks.TORCH), who + "torch by hand at " + torch.toShortString());
                must(both(ctx, sp, y == WidePos.MAX_Y ? stone : stone.above(), srv).is(Blocks.BRICKS), who + "stone on stone");
                must(both(ctx, sp, gone, srv).is(Blocks.GOLD_BLOCK), who + "block to break is there");
            }
            for (int i = 0; i < 2 && y == WidePos.MAX_Y; i++) must(both(ctx, sp, stone.above(), i == 0).is(Blocks.VOID_AIR), "nothing above the highest block");
            ctx.runOnClient(mc -> mc.gameMode.startDestroyBlock(gone, Direction.UP));
            ctx.waitTicks(8);
            must(both(ctx, sp, gone, true).isAir() && both(ctx, sp, gone, false).isAir(), q.name + " broken by hand on both sides");
            String ls = server.computeOnServer(s -> light(s.overworld(), torch) + ", 5 away " + light(s.overworld(), torch.offset(5, 0, 0)));
            String lc = ctx.computeOnClient(mc -> light(mc.level, torch) + ", 5 away " + light(mc.level, torch.offset(5, 0, 0)));
            String want = q.sky ? "sky 15 block 14, 5 away sky 15 block 9" : "sky 0 block 14, 5 away sky 0 block 9";
            must(ls.equals(want), q.name + " light on the server: " + ls);
            must(lc.equals(want), q.name + " light on the client: " + lc);
            settle(ctx, 200);
            sp.getServer().runCommand("item replace entity @p weapon.mainhand with minecraft:air");
            ctx.runOnClient(mc -> {
                mc.gui.hud.getChat().clearMessages(false);
                mc.options.setCameraType(CameraType.THIRD_PERSON_BACK);
            });
            ctx.waitTicks(4);
            String plain = ctx.takeScreenshot(run + "_" + q.name).toString();
            ctx.getInput().pressKey(InputConstants.KEY_F3);
            ctx.waitTicks(4);
            say("pictures " + plain + " and " + ctx.takeScreenshot(run + "_" + q.name + "_f3") + String.format(" after %.0f s, memory %d MB", (System.nanoTime() - t0) / 1e9,
                    (Runtime.getRuntime().totalMemory() - Runtime.getRuntime().freeMemory()) >> 20));
            ctx.getInput().pressKey(InputConstants.KEY_F3);
            ctx.runOnClient(mc -> mc.options.setCameraType(CameraType.FIRST_PERSON));
        }
    }

    /** Goes there and waits until the client has the ground and has drawn it. */
    static void stand(ClientGameTestContext ctx, TestSingleplayerContext sp, Spot q) {
        String tp = "tp @a " + q.x + ".5 " + q.y + " 0.5 " + q.yaw + " " + q.pitch;
        for (int i = 0; i < (q.first.length > 0 ? 2 : 1); i++) {
            sp.getServer().runCommand(tp);
            ctx.waitTicks(20);
            ctx.waitFor(mc -> Arrived.here(mc, q.x >> 4, 0), 1200);
            if (i == 0) for (String c : q.first) sp.getServer().runCommand(c); // then back to the place the player may have fallen from
        }
        ctx.waitFor(mc -> !mc.level.getBlockState(new BlockPos(q.x, q.y - 1, 0)).isAir(), 1200);
        settle(ctx, 200);
    }

    static void place(ClientGameTestContext ctx, net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext server, String item, BlockPos p) {
        server.runCommand("item replace entity @p weapon.mainhand with minecraft:" + item);
        ctx.waitTicks(3);
        ctx.runOnClient(mc -> mc.gameMode.useItemOn(mc.player, InteractionHand.MAIN_HAND, new BlockHitResult(Vec3.atBottomCenterOf(p), Direction.UP, p.below(), false)));
        ctx.waitTicks(4);
    }

    /** After saving and loading: the same blocks and the same light. */
    void again(ClientGameTestContext ctx, TestSingleplayerContext sp) {
        for (Spot q : SPOTS) {
            int x = q.x, y = q.y;
            stand(ctx, sp, new Spot(q.name, x, y, q.yaw, q.pitch, q.sky));
            BlockPos torch = new BlockPos(x + 2, y, 3), stone = new BlockPos(x - 1, y, 4), gone = new BlockPos(x, y, 5);
            for (boolean srv : new boolean[]{true, false})
                must(both(ctx, sp, torch, srv).is(Blocks.TORCH) && both(ctx, sp, y == WidePos.MAX_Y ? stone : stone.above(), srv).is(Blocks.BRICKS) && both(ctx, sp, gone, srv).isAir(),
                        q.name + (srv ? " server" : " client") + " after loading");
            String want = q.sky ? "sky 15 block 9" : "sky 0 block 9";
            String l = ctx.computeOnClient(mc -> light(mc.level, torch.offset(5, 0, 0)));
            must(l.equals(want), q.name + " light after loading: " + l);
        }
    }
}
