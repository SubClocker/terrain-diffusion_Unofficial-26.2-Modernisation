package cubicproof;

import com.github.xandergos.terraindiffusionmc.cubic.WidePos;
import com.github.xandergos.terraindiffusionmc.world.ContinentSize;
import com.github.xandergos.terraindiffusionmc.world.WorldPlanet;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.Level;

/**
 * -Dtd.run=around: a player really crosses the edge of the planet of 1 block = 1 metre, on foot, flying fast, on a horse, by a pearl
 * and through a portal, and over a pole; an arrow follows. At every tick no player and no entity may be at a place without a number,
 * nor a player so near to one that a chunk he loads has none. The test land is made a planet for this by its settings alone.
 */
final class Around {
    private static int half, zp, nowhere, wrong;
    private static double farthest;

    static void run(ClientGameTestContext ctx) {
        try (TestSingleplayerContext sp = Proof.create(ctx, "metre")) {
            Worlds.quiet(sp);
            sp.getServer().runOnServer(s -> WorldPlanet.set(WorldPlanet.V1, ContinentSize.EARTH, 30));
            half = WorldPlanet.periodBlocks() / 2;
            zp = WorldPlanet.poleBlocks();
            ServerTickEvents.END_SERVER_TICK.register(s -> {
                for (Entity e : s.overworld().getAllEntities()) {
                    int room = e instanceof ServerPlayer ? (s.getPlayerList().getViewDistance() + 8) * 16 : 0, x = e.getBlockX(), z = e.getBlockZ();
                    if (WidePos.pack(x - room, 0, z - room) == WidePos.NOWHERE || WidePos.pack(x + room, 0, z + room) == WidePos.NOWHERE) nowhere++;
                    if (e instanceof ServerPlayer) farthest = Math.max(farthest, Math.max(Math.abs(e.getX()) - half, Math.abs(e.getZ()) - zp));
                }
            });
            // a road at y 100 up to the edge, past it, and where it goes on
            way(ctx, sp, half - 40, half + 40, -3, 3);
            way(ctx, sp, -half - 40, -half + 200, -3, 3);
            way(ctx, sp, -3, 3, -zp - 40, -zp + 40);
            way(ctx, sp, -half - 3, -half + 3, -zp - 40, -zp + 200);

            start(ctx, sp, half - 8, 0, -90, "creative");
            ctx.getInput().holdKeyFor(o -> o.keyUp, 100);
            east(ctx, sp, "on foot");

            start(ctx, sp, 0, -zp + 8, 180, "creative");
            ctx.getInput().holdKeyFor(o -> o.keyUp, 100);
            at(ctx, sp, "over the north pole on foot", -half - 5, -half + 5, -zp, -zp + 60);

            start(ctx, sp, half - 60, 0, -90, "spectator");
            ctx.runOnClient(mc -> mc.player.getAbilities().setFlyingSpeed(0.8f));
            ctx.getInput().holdKeyFor(o -> o.keyUp, 60);
            east(ctx, sp, "flying fast");
            ctx.runOnClient(mc -> mc.player.getAbilities().setFlyingSpeed(0.05f));

            start(ctx, sp, half - 8, 0, -90, "creative");
            sp.getServer().runCommand("summon horse " + (half - 8) + " 101 0 {Tame:1b,Rotation:[-90f,0f],equipment:{saddle:{id:\"minecraft:saddle\"}}}");
            ctx.waitTicks(10);
            sp.getServer().runCommand("ride @p mount @e[type=horse,limit=1]");
            ctx.waitTicks(10);
            ctx.getInput().holdKeyFor(o -> o.keyUp, 100);
            east(ctx, sp, "on a horse");
            say(sp.getServer().computeOnServer(s -> player(s).getVehicle() != null), "still on the horse");
            sp.getServer().runCommand("ride @p dismount");
            sp.getServer().runCommand("kill @e[type=horse]");

            start(ctx, sp, half - 6, 0, -90, "creative");
            sp.getServer().runCommand("item replace entity @p weapon.mainhand with minecraft:ender_pearl 16");
            ctx.waitTicks(10);
            ctx.runOnClient(mc -> mc.player.setXRot(-15));
            ctx.getInput().pressKey(o -> o.keyUse);
            ctx.waitTicks(120);
            east(ctx, sp, "by a thrown pearl");

            start(ctx, sp, half - 12, 0, -90, "creative");
            sp.getServer().runCommand("summon arrow " + (half - 3) + " 104 0 {Motion:[2.0d,0.3d,0.0d]}");
            ctx.waitTicks(100);
            String arrows = sp.getServer().computeOnServer(s -> {
                StringBuilder b = new StringBuilder();
                for (Entity e : s.overworld().getAllEntities()) if (e instanceof net.minecraft.world.entity.projectile.Projectile) b.append(String.format("%.0f %.0f %.0f; ", e.getX(), e.getY(), e.getZ()));
                return b.toString();
            });
            say(arrows.startsWith("-199"), "an arrow shot over the edge lies at " + arrows);

            int nx = (half + 400) / 8;
            sp.getServer().runCommand("execute in minecraft:the_nether run tp @a " + nx + " 70 0");
            ctx.waitTicks(100);
            for (String c : new String[]{"fill X1 69 -3 X9 75 3 air", "fill X1 69 -3 X9 69 3 obsidian", "fill X3 69 0 X6 73 0 obsidian", "fill X4 70 0 X5 72 0 nether_portal[axis=x]"}) {
                String k = c;
                for (int i = 1; i < 10; i++) k = k.replace("X" + i, "" + (nx + i));
                sp.getServer().runCommand("execute in minecraft:the_nether run " + k);
            }
            sp.getServer().runCommand("execute in minecraft:the_nether run tp @a " + (nx + 5) + ".0 70 0.5");
            for (int i = 0; i < 120 && sp.getServer().computeOnServer(s -> player(s).level().dimension() != Level.OVERWORLD); i++) ctx.waitTicks(5);
            say(sp.getServer().computeOnServer(s -> player(s).level().dimension() == Level.OVERWORLD), "the portal, 400 m past the edge in the Nether's numbers, leads out");
            at(ctx, sp, "through a portal", -half, -half + 800, -800, 800);
        } finally {
            WorldPlanet.set(WorldPlanet.ENDLESS, ContinentSize.DEFAULT, 2);
        }
        say(nowhere == 0, String.format("ticks in which an entity had no number or a player loaded a chunk without one: %d; farthest a player got past the edge: %.1f blocks", nowhere, farthest));
        Proof.compared(Proof.judged, 1, "things judged in this game");
        Proof.say(wrong == 0 ? "RESULT around: pass" : "RESULT around: " + wrong + " wrong");
    }

    private static ServerPlayer player(net.minecraft.server.MinecraftServer s) {
        return s.getPlayerList().getPlayers().getFirst();
    }

    private static void say(boolean ok, String what) {
        Proof.judged++;
        if (!ok) wrong++;
        Proof.say((ok ? "ok    " : "WRONG ") + what);
    }

    private static void way(ClientGameTestContext ctx, TestSingleplayerContext sp, int x0, int x1, int z0, int z1) {
        sp.getServer().runCommand("gamemode spectator @a");
        sp.getServer().runCommand("tp @a " + Math.clamp((x0 + x1) / 2, -half + 20, half - 20) + " 120 " + Math.clamp((z0 + z1) / 2, -zp + 20, zp - 20));
        ctx.waitTicks(40);
        sp.getServer().runOnServer(s -> {
            for (int x = x0; x <= x1; x++) for (int z = z0; z <= z1; z++) s.overworld().setBlock(new net.minecraft.core.BlockPos(x, 100, z), net.minecraft.world.level.block.Blocks.STONE.defaultBlockState(), 2);
        });
    }

    private static void start(ClientGameTestContext ctx, TestSingleplayerContext sp, int x, int z, int yaw, String mode) {
        sp.getServer().runCommand("gamemode " + mode + " @a");
        sp.getServer().runCommand("tp @a " + x + ".5 101 " + z + ".5 " + yaw + " 0");
        ctx.waitTicks(20);
        Arrived.all(ctx, x >> 4, z >> 4, 2, false);
        ctx.waitTicks(60); // past the time in which a step back over the line is let through
    }

    private static void east(ClientGameTestContext ctx, TestSingleplayerContext sp, String how) {
        at(ctx, sp, "over the east edge " + how, -half, -half + 700, -20, 20);
    }

    private static void at(ClientGameTestContext ctx, TestSingleplayerContext sp, String how, double x0, double x1, double z0, double z1) {
        ctx.waitTicks(40);
        boolean there = Arrived.all(ctx, ctx.computeOnClient(mc -> mc.player.chunkPosition().x()), ctx.computeOnClient(mc -> mc.player.chunkPosition().z()), 2, false);
        double[] s = sp.getServer().computeOnServer(q -> new double[]{player(q).getX(), player(q).getY(), player(q).getZ()}), c = ctx.computeOnClient(mc -> new double[]{mc.player.getX(), mc.player.getY(), mc.player.getZ()});
        say(there && s[0] >= x0 && s[0] <= x1 && s[2] >= z0 && s[2] <= z1 && Math.abs(s[0] - c[0]) < 2 && Math.abs(s[2] - c[2]) < 2, String.format("%s: server %.1f %.1f %.1f, window %.1f %.1f %.1f, columns around him %s", how, s[0], s[1], s[2], c[0], c[1], c[2], there ? "all there" : "missing"));
    }
}
