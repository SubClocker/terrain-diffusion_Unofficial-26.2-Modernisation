package cubicproof;

import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.minecraft.client.Options;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.FallingBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.phys.Vec3;

import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

/** What a player does on real ground with keys and hands: walks, flies, digs, builds, sets a torch. The same place is looked at again after the world was opened anew. */
final class Hands {
    private static final int DEEP = 4;

    /** Where it was done, and which block has to be there on both sides (null: air). */
    record Done(String name, BlockPos stand, Map<BlockPos, Block> blocks) {
    }

    /** Ground near a place on which one can stand and work: five by five columns without a step of more than two blocks, firm and without anything that falls, dry. */
    private static BlockPos place(TestSingleplayerContext sp, int x, int z) {
        return sp.getServer().computeOnServer(s -> {
            ServerLevel l = s.overworld();
            BlockPos best = null;
            double far = 1e9;
            for (int i = -48; i <= 48; i++) for (int j = -48; j <= 48; j++) {
                double d = Math.hypot(i, j);
                if (d >= far || !work(l, x + i, z + j)) continue;
                far = d;
                best = top(l, x + i, z + j).above();
            }
            return best;
        });
    }

    private static BlockPos top(ServerLevel l, int x, int z) {
        return l.getHeightmapPos(Heightmap.Types.OCEAN_FLOOR, new BlockPos(x, 0, z)).below();
    }

    private static boolean work(ServerLevel l, int x, int z) {
        int y = top(l, x, z).getY();
        for (int i = -2; i <= 2; i++) for (int j = -2; j <= 2; j++) {
            BlockPos p = top(l, x + i, z + j);
            if (Math.abs(p.getY() - y) > 2 || !l.getBlockState(p).isFaceSturdy(l, p, Direction.UP)) return false;
            BlockState a = l.getBlockState(p.above());
            if (!a.isAir() && !a.canBeReplaced() || !a.getFluidState().isEmpty() || !l.getBlockState(p.above(2)).isAir()) return false;
            for (int k = 0; k <= DEEP + 1; k++) {
                BlockState b = l.getBlockState(p.below(k));
                if (b.getBlock() instanceof FallingBlock || !b.isCollisionShapeFullBlock(l, p.below(k))) return false;
            }
        }
        return true;
    }

    static Done work(ClientGameTestContext ctx, TestSingleplayerContext sp, int x, int z, String name) {
        BlockPos p = place(sp, x, z);
        if (p == null) {
            Real.must(false, "hands, " + name + ": no firm even ground within 48 m to stand on");
            return null;
        }
        var server = sp.getServer();
        // (deep snow is a wall to one who only walks, and nothing can be put where eight layers lie: it is not what is asked here)
        int cleared = server.computeOnServer(s -> {
            int n = 0;
            for (int i = -12; i <= 12; i++) for (int j = -12; j <= 12; j++) {
                BlockPos q = top(s.overworld(), p.getX() + i, p.getZ() + j);
                for (int k = 3; k >= 0; k--) if (s.overworld().getBlockState(q.above(k)).is(Blocks.SNOW)) {
                    s.overworld().setBlock(q.above(k), Blocks.AIR.defaultBlockState(), 3);
                    n++;
                }
            }
            return n;
        });
        Proof.say("hands, " + name + ": at " + p.toShortString() + "; layers of snow cleared at " + cleared + " places within 12 m first");
        server.runCommand("gamemode creative @a");
        server.runCommand(String.format(Locale.ROOT, "tp @a %d.5 %d %d.5 0 0", p.getX(), p.getY(), p.getZ()));
        // (a server that is behind tells the window late that the player is no spectator any more: told only once, he hung in the air for good)
        for (int i = 0; i < 60 && !ctx.computeOnClient(mc -> mc.player.onGround() && Math.abs(mc.player.getX() - p.getX() - 0.5) < 1 && !mc.player.isSpectator()); i++) {
            flying(ctx, false);
            ctx.waitTicks(20);
        }
        ctx.waitFor(mc -> mc.player.onGround(), 200);
        // walking: along the most even of eight ways, two seconds of the key
        float turn = server.computeOnServer(s -> {
            float t = 0;
            int least = 999;
            for (int a = 0; a < 8; a++) {
                int step = 0, last = p.getY() - 1;
                for (int k = 1; k <= 9; k++) {
                    int y = top(s.overworld(), (int) Math.floor(p.getX() + 0.5 - k * Math.sin(a * Math.PI / 4)), (int) Math.floor(p.getZ() + 0.5 + k * Math.cos(a * Math.PI / 4))).getY();
                    step = Math.max(step, y > last ? 3 * (y - last) : last - y);
                    last = y;
                }
                if (step < least) {
                    least = step;
                    t = a * 45;
                }
            }
            return t;
        });
        ctx.runOnClient(mc -> {
            mc.player.setYRot(turn);
            mc.player.setXRot(20);
        });
        Vec3 from = ctx.computeOnClient(mc -> mc.player.position());
        ctx.getInput().holdKeyFor((Options o) -> o.keyUp, 40);
        ctx.waitFor(mc -> mc.player.onGround(), 200);
        ctx.waitTicks(10);
        Vec3 to = ctx.computeOnClient(mc -> mc.player.position()), there = server.computeOnServer(s -> s.getPlayerList().getPlayers().get(0).position());
        int[] ground = server.computeOnServer(s -> {
            int hi = -99_999, lo = 99_999; // (at the edge of a block a player stands on its neighbour)
            for (double i : new double[]{-0.3, 0.3}) for (double j : new double[]{-0.3, 0.3}) {
                int y = s.overworld().getHeight(Heightmap.Types.MOTION_BLOCKING, (int) Math.floor(there.x + i), (int) Math.floor(there.z + j));
                hi = Math.max(hi, y);
                lo = Math.min(lo, y);
            }
            return new int[]{lo, hi};
        });
        double way = Math.hypot(to.x - from.x, to.z - from.z);
        Real.must(way > 3 && to.distanceTo(there) < 0.2 && there.y <= ground[1] + 0.01 && there.y > ground[1] - 1.01, String.format(Locale.ROOT, "walking, %s: %.1f m in two seconds from y %.1f to y %.2f; the server has the player at y %.2f, the ground under him ends at %d",
                name, way, from.y, to.y, there.y, ground[1]));
        // flying: up with the jump key, forwards, and down again to where the work is
        // (as a player does it, with the jump key twice: a player on the ground who is only told that he flies does so no more in the next tick)
        double low = ctx.computeOnClient(mc -> mc.player.getY());
        ctx.getInput().holdKeyFor((Options o) -> o.keyJump, 2);
        ctx.waitTicks(2);
        ctx.getInput().holdKeyFor((Options o) -> o.keyJump, 40);
        ctx.getInput().holdKeyFor((Options o) -> o.keyUp, 20);
        ctx.waitTicks(10);
        Vec3 up = ctx.computeOnClient(mc -> mc.player.position()), upThere = server.computeOnServer(s -> s.getPlayerList().getPlayers().get(0).position());
        Real.must(up.y > low + 8 && up.distanceTo(upThere) < 0.2, String.format(Locale.ROOT, "flying, %s: from y %.1f to y %.1f with the jump key; server and window %.2f m apart", name, low, up.y, up.distanceTo(upThere)));
        flying(ctx, false);
        server.runCommand(String.format(Locale.ROOT, "tp @a %d.5 %d %d.5 0 60", p.getX(), p.getY(), p.getZ()));
        ctx.waitFor(mc -> mc.player.onGround(), 200);
        // digging: a shaft beside the feet; its walls have to be ground, not a hole
        Map<BlockPos, Block> blocks = new LinkedHashMap<>();
        BlockPos first = server.computeOnServer(s -> top(s.overworld(), p.getX() + 1, p.getZ()));
        int broken = 0;
        for (int k = 0; k < DEEP; k++) {
            BlockPos q = first.below(k);
            ctx.runOnClient(mc -> mc.gameMode.startDestroyBlock(q, Direction.UP));
            ctx.waitTicks(8);
            if (Proof.both(ctx, sp, q, true).isAir() && Proof.both(ctx, sp, q, false).isAir()) broken++;
            blocks.put(q, null);
        }
        int walls = server.computeOnServer(s -> {
            int n = 0;
            for (int k = 1; k < DEEP; k++) for (Direction d : Direction.Plane.HORIZONTAL) {
                BlockPos q = first.below(k).relative(d);
                if (q.getY() <= top(s.overworld(), q.getX(), q.getZ()).getY() && s.overworld().getBlockState(q).isAir()) n++;
            }
            return n + (s.overworld().getBlockState(first.below(DEEP)).isAir() ? 1 : 0);
        });
        Real.must(broken == DEEP && walls == 0, "digging, " + name + ": " + broken + " of " + DEEP + " blocks gone on both sides, from " + first.toShortString() + " down; " + walls + " holes in the walls or the floor of the shaft");
        // building: a pillar of three bricks and a torch
        BlockPos pillar = server.computeOnServer(s -> top(s.overworld(), p.getX() - 1, p.getZ()).above()), torch = server.computeOnServer(s -> top(s.overworld(), p.getX(), p.getZ() + 1).above());
        for (int k = 0; k < 3; k++) {
            Proof.place(ctx, server, "bricks", pillar.above(k));
            blocks.put(pillar.above(k), Blocks.BRICKS);
        }
        Proof.place(ctx, server, "torch", torch);
        blocks.put(torch, Blocks.TORCH);
        Done d = new Done(name, p, blocks);
        String no = wrong(ctx, sp, d);
        Real.must(no.isEmpty(), "building, " + name + ": three bricks on one another and a torch by hand" + (no.isEmpty() ? ", on both sides, the torch gives light 14" : ": " + no));
        Proof.say("picture " + ctx.takeScreenshot("peak_" + Real.clock() + "_hands_" + name + "_" + p.getY() + "m"));
        server.runCommand("item replace entity @p weapon.mainhand with minecraft:air");
        server.runCommand("gamemode spectator @a");
        return d;
    }

    static void again(ClientGameTestContext ctx, TestSingleplayerContext sp, Done d) {
        if (d == null) return;
        String no = wrong(ctx, sp, d);
        Real.must(no.isEmpty(), "hands, " + d.name + ", after loading: shaft, pillar and torch " + (no.isEmpty() ? "as they were left" : "are not as they were left: " + no));
    }

    private static String wrong(ClientGameTestContext ctx, TestSingleplayerContext sp, Done d) {
        StringBuilder b = new StringBuilder();
        for (var e : d.blocks.entrySet()) for (boolean server : new boolean[]{true, false}) {
            BlockState is = Proof.both(ctx, sp, e.getKey(), server);
            if (e.getValue() == null ? !is.isAir() : !is.is(e.getValue())) b.append(server ? "; server: " : "; window: ").append(e.getKey().toShortString()).append(" is ").append(is);
            if (e.getValue() == Blocks.TORCH) {
                String l = server ? sp.getServer().computeOnServer(s -> Proof.light(s.overworld(), e.getKey())) : ctx.computeOnClient(mc -> Proof.light(mc.level, e.getKey()));
                if (!l.contains("block 14")) b.append(server ? "; server: " : "; window: ").append("light at the torch: ").append(l);
            }
        }
        return b.toString();
    }

    private static void flying(ClientGameTestContext ctx, boolean on) {
        ctx.runOnClient(mc -> {
            mc.player.getAbilities().mayfly = true;
            mc.player.getAbilities().flying = on;
            mc.player.onUpdateAbilities();
        });
        ctx.waitTicks(2);
    }

    private Hands() {
    }
}
