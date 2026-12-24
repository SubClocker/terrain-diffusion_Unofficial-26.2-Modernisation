package cubicproof.rock;

import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.world.phys.AABB;

import java.util.ArrayList;
import java.util.List;

/**
 * -Dtd.rock=true -Dtd.pauses=true: a fall at full speed in which, once, the server or the making of rock stands still for 26 ticks (1.3 s of
 * the game's time), as when Java cleans its memory or a disk is slow. In a dug shaft, whose surroundings are kept, and in one that belongs to
 * the rock itself, as a cave would, where nothing is kept: there a stand-in closes the shaft until its true content is made.
 *
 * <p>With the mark, whoever is about to touch a stand-in that may hide an opening is told so: the window lets the player hang still for that
 * tick, as the game does over a column that has not come, and the server makes the section at once.
 */
public final class Pauses {
    public static final boolean ON = Boolean.getBoolean("td.pauses");
    static final int STILL = 26, SPEED_AT = -900, OUT_AT = -1_600;
    /** The natural shaft: five blocks across, over four columns. */
    static final int X = 1_006, Z = 1_006, WIDE = 5, TOP = -17, FLOOR = -2_500;

    /** Turns of the server's loop still to be left out, and whether the thread that makes rock stands still. */
    public static volatile int serverOut;
    static volatile boolean makersOut;
    private static volatile int makersFor;
    /** Whether the mark is asked. */
    public static volatile boolean mark;

    static boolean open(int x, int y, int z) {
        return ON && y <= TOP && y > FLOOR && x >= X && x < X + WIDE && z >= Z && z < Z + WIDE;
    }

    /** The mark: this section, as long as it is a stand-in, may close an opening. */
    static boolean mayBeOpen(int cx, int cy, int cz) {
        return ON && (cy << 4) <= TOP && (cy << 4) + 15 > FLOOR && cx >= X >> 4 && cx <= X + WIDE - 1 >> 4 && cz >= Z >> 4 && cz <= Z + WIDE - 1 >> 4;
    }

    private static List<SectionPos> closed(Level level, AABB box) {
        List<SectionPos> l = new ArrayList<>();
        for (int x = (int) Math.floor(box.minX) >> 4; x <= (int) Math.floor(box.maxX) >> 4; x++) for (int z = (int) Math.floor(box.minZ) >> 4; z <= (int) Math.floor(box.maxZ) >> 4; z++) {
            if (!(level.getChunk(x, z, ChunkStatus.FULL, false) instanceof LevelChunk c)) continue;
            for (int y = (int) Math.floor(box.minY) >> 4; y <= (int) Math.floor(box.maxY) >> 4; y++)
                if (mayBeOpen(x, y, z) && c.getSection(c.getSectionIndexFromSectionY(y)) instanceof com.github.xandergos.terraindiffusionmc.cubic.SharedSection) l.add(SectionPos.of(x, y, z));
        }
        return l;
    }

    /** In the window, before the player moves: whether he has to hang still for this tick. */
    public static boolean hold(Entity p) {
        if (!mark || closed(p.level(), p.getBoundingBox().expandTowards(p.getDeltaMovement()).expandTowards(0, -0.1, 0)).isEmpty()) return false;
        held++;
        return true;
    }

    /** On the server, before it follows a step of the player: what may be open on the way is made now. */
    public static void path(ServerPlayer p, double x, double y, double z) {
        Steps.one();
        Rock r = Rock.of(p.level());
        if (!mark || r == null || p.distanceToSqr(x, y, z) > 40_000) return;
        for (SectionPos s : closed(p.level(), p.getBoundingBox().minmax(p.getBoundingBox().move(x - p.getX(), y - p.getY(), z - p.getZ())))) r.now(s);
    }

    // ---- what is watched

    private static volatile boolean watching, reached;
    private static volatile int held, windowTicks, windowGround, windowBlocked, windowStill, serverTicks, serverGround, serverBlocked, back, died;
    private static volatile double health, lowest, last, apart, fastest;

    static void register() {
        Steps.register();
        ClientTickEvents.END_CLIENT_TICK.register(mc -> {
            if (!watching || mc.player == null) return;
            double y = mc.player.getY();
            if (!reached && y <= SPEED_AT) {
                reached = true;
                if (plan == 1) serverOut = STILL;
                if (plan == 2) {
                    makersFor = STILL;
                    makersOut = true;
                }
            }
            windowTicks++;
            if (mc.player.onGround()) windowGround++;
            if (!mc.level.noCollision(mc.player)) windowBlocked++;
            if (reached && Math.abs(y - last) < 0.01) windowStill++;
            if (y > last + 0.5) back++;
            health = Math.min(health, mc.player.getHealth());
            if (mc.player.isDeadOrDying()) died++;
            if (reached) lowest = Math.min(lowest, y);
            fastest = Math.min(fastest, y - last);
            last = y;
        });
        ServerTickEvents.END_SERVER_TICK.register(s -> {
            if (makersOut && --makersFor <= 0) makersOut = false;
            if (!watching || s.overworld().players().isEmpty()) return;
            ServerPlayer p = s.overworld().players().getFirst();
            serverTicks++;
            if (p.onGround()) serverGround++;
            if (!s.overworld().noCollision(p)) serverBlocked++;
            apart = Math.max(apart, Math.abs(p.getY() - last));
        });
    }

    private static volatile int plan;

    static void run(ClientGameTestContext ctx, TestServerContext server, RockRun run) {
        for (String c : new String[]{"gamerule fall_damage true", "gamerule immediate_respawn true", "gamerule natural_health_regeneration false"}) server.runCommand(c);
        // the dug shaft, all of it before the first fall
        server.runCommand("tp @a 1.5 14 1.5 0 90");
        run.rest(ctx, server, "above where the shaft will be");
        for (int y = 15; y > -2_500; y -= 32) {
            int top = y;
            server.runOnServer(s -> {
                for (int i = top; i > top - 32; i--) for (int k = 0; k < 9; k++) s.overworld().setBlock(new BlockPos(k % 3, i, k / 3), Blocks.AIR.defaultBlockState(), 2);
            });
            ctx.waitTicks(1);
        }
        server.runCommand("tp @a " + (X + 2.5) + " 14 " + (Z + 2.5) + " 0 90");
        run.rest(ctx, server, "above the natural shaft");
        server.runOnServer(s -> { // its mouth: from the grass to where the rock begins
            for (int y = 0; y > TOP; y--) for (int k = 0; k < WIDE * WIDE; k++) s.overworld().setBlock(new BlockPos(X + k % WIDE, y, Z + k / WIDE), Blocks.AIR.defaultBlockState(), 2);
        });
        fall(ctx, server, run, "dug", 1.5, 1.5, 0, false);
        fall(ctx, server, run, "dug", 1.5, 1.5, 1, false);
        fall(ctx, server, run, "dug", 1.5, 1.5, 2, false);
        fall(ctx, server, run, "natural", X + 2.5, Z + 2.5, 0, false);
        fall(ctx, server, run, "natural", X + 2.5, Z + 2.5, 1, false);
        fall(ctx, server, run, "natural", X + 2.5, Z + 2.5, 2, false);
        fall(ctx, server, run, "natural", X + 2.5, Z + 2.5, 0, true);
        fall(ctx, server, run, "natural", X + 2.5, Z + 2.5, 1, true);
        fall(ctx, server, run, "natural", X + 2.5, Z + 2.5, 2, true);
    }

    private static void fall(ClientGameTestContext ctx, TestServerContext server, RockRun run, String shaft, double x, double z, int what, boolean marked) {
        String name = "a fall in the " + shaft + " shaft, " + new String[]{"nothing stands still", "the server stands still for 1.3 s", "the making of rock stands still for 1.3 s"}[what] + (marked ? ", with the mark" : "");
        mark = marked;
        server.runCommand("gamemode spectator @a");
        server.runCommand("effect give @a minecraft:instant_health 1 20");
        server.runCommand("tp @a " + x + " 8 " + z + " 0 80");
        run.rest(ctx, server, name);
        held = windowTicks = windowGround = windowBlocked = windowStill = serverTicks = serverGround = serverBlocked = back = died = 0;
        health = 20;
        apart = fastest = 0;
        lowest = last = 8;
        reached = false;
        plan = what;
        int doors = server.computeOnServer(s -> {
            Rock.server.closest = Rock.NEAR * 16;
            return doors();
        });
        server.runCommand("gamemode survival @a");
        watching = true;
        Steps.reset();
        long t = System.nanoTime();
        int n = 0;
        String shot = "";
        for (; n < 900 && last > OUT_AT && died == 0; n++) {
            ctx.waitTicks(1);
            if (reached && shot.isEmpty() && (serverOut > 0 && serverOut <= 4 || makersOut && makersFor <= 4 || what == 0)) shot = " " + ctx.takeScreenshot("pause_" + shaft + "_" + what + (marked ? "_mark" : ""));
        }
        watching = false;
        String heard = Steps.heard();
        double rate = n / ((System.nanoTime() - t) / 1e9);
        serverOut = 0;
        makersOut = false;
        server.runCommand("gamemode spectator @a");
        int made = server.computeOnServer(s -> doors()) - doors;
        // (the dug shaft and the natural one are deeper than where the fall is ended: no floor belongs anywhere on the way)
        boolean ok = health >= 20 && died == 0 && windowGround == 0 && serverGround == 0 && windowBlocked == 0 && serverBlocked == 0 && back == 0 && last <= OUT_AT;
        RockRun.say((ok ? "ok    " : marked || what == 0 ? "FAIL  " : "FAILED AS IT MAY WITHOUT THE MARK  ") + String.format("%s: %d ticks at %.1f a second, at most %.1f m/s, down to %.0f; health %.1f of 20%s; on a floor where none belongs %d ticks in the window, %d on the server; in a block %d and %d; put back up %d times; still for %d ticks, held by the mark %d; the two sides at most %.0f m apart; rock not yet made no nearer than %d m; sections made at once on the server's thread %d; %s;%s",
                name, n, rate, -fastest * 20, last, health, died > 0 ? ", he died" : "", windowGround, serverGround, windowBlocked, serverBlocked, back, windowStill, held, apart, Rock.server.closest, made, heard, shot));
        if (!ok && (marked || what == 0 || shaft.equals("dug"))) run.failed();
    }

    private static int doors() {
        return Rock.server.doors.entrySet().stream().filter(e -> !e.getKey().startsWith("always")).mapToInt(e -> e.getValue()[0]).sum();
    }

    private Pauses() {
    }
}
