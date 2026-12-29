package cubicproof;

import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.levelgen.Heightmap;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * The program ends hard in the middle of saving (-Dtd.kill=file, at the end of another run), and a new game (-Dtd.run=killed -Dtd.kill=file) looks at what is left: every column has to be the one
 * that was saved before or the one that was being saved, whole; none may be lost or mixed.
 */
public final class Kill {
    /** After so many columns were written the program ends. */
    private static final int AFTER = 40;
    private static volatile int left = -1;

    /** From the mixin, on the thread that writes. */
    public static void write(Path dir, ChunkPos pos) {
        if (left < 0 || !dir.endsWith("region") || --left > 0) return;
        System.out.println("[proof] KILLED while column " + pos.x() + " " + pos.z() + " was written: its data is in the file, the file's table not yet");
        System.out.flush();
        Runtime.getRuntime().halt(137);
    }

    private static String digest(SavedColumns.Column c) {
        return Long.toHexString(Arrays.stream(c.of()).reduce(17, (h, v) -> h * 1_000_003 + v));
    }

    /** Everything saved and written down; then one block changed in each column round the player, written down, saved, and the end in the middle of it. */
    static void now(ClientGameTestContext ctx, TestSingleplayerContext sp, Path save, Path out) {
        sp.getServer().runOnServer(s -> s.saveEverything(true, true, true));
        Map<Long, SavedColumns.Column> before = SavedColumns.read(save, Real.BOTTOM, Real.SECTIONS);
        sp.getServer().runOnServer(s -> {
            var l = s.overworld();
            var me = s.getPlayerList().getPlayers().get(0).chunkPosition();
            Set<Long> at = new HashSet<>();
            for (int i = -4; i <= 4; i++) for (int j = -4; j <= 4; j++) {
                int x = (me.x() + i << 4) + 8, z = (me.z() + j << 4) + 8;
                l.setBlock(l.getHeightmapPos(Heightmap.Types.MOTION_BLOCKING, new BlockPos(x, 0, z)), Blocks.GOLD_BLOCK.defaultBlockState(), 2 | 16);
                at.add(ChunkPos.pack(me.x() + i, me.z() + j));
            }
            Map<Long, SavedColumns.Column> after = SavedColumns.live(l, at);
            List<String> lines = new ArrayList<>();
            lines.add(save.toString());
            before.forEach((k, c) -> lines.add(k + " " + digest(c) + " " + (after.containsKey(k) ? digest(after.get(k)) : "-")));
            try {
                Files.write(out, lines);
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
            Proof.say("KILL: " + before.size() + " columns are saved, " + after.size() + " of them changed by one block each; the program ends when " + AFTER + " of these are being written");
            left = AFTER;
            s.saveEverything(true, true, true);
        });
        ctx.waitTicks(200);
        Real.must(false, "the program should have ended while saving, and did not: " + left + " writes were missing");
    }

    /** What the program left behind, before a game opens it and after. */
    static void left(ClientGameTestContext ctx) {
        LinkCheck.keptWindows();
        Worlds.clocks(ctx);
        Waits.ticks(50);
        List<String> lines;
        try {
            lines = Files.readAllLines(Path.of(System.getProperty("td.kill")));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        Path save = Path.of(lines.get(0));
        Map<Long, SavedColumns.Column> file = SavedColumns.read(save, Real.BOTTOM, Real.SECTIONS);
        int old = 0, now = 0, same = 0, lost = 0, mixed = 0;
        StringBuilder names = new StringBuilder();
        for (String line : lines.subList(1, lines.size())) {
            String[] p = line.split(" ");
            long at = Long.parseLong(p[0]);
            SavedColumns.Column c = file.get(at);
            String is = c == null ? "" : digest(c);
            if (c == null) lost++;
            else if (p[2].equals("-") && is.equals(p[1])) same++;
            else if (!p[2].equals("-") && is.equals(p[1])) old++;
            else if (is.equals(p[2])) now++;
            else mixed++;
            if (c == null || !is.equals(p[1]) && !is.equals(p[2])) names.append("; column ").append(ChunkPos.getX(at)).append(' ').append(ChunkPos.getZ(at)).append(c == null ? " is gone" : " is neither");
        }
        Real.must(lost == 0 && mixed == 0 && old > 0 && now > 0, String.format("after the end in the middle of saving: %d columns; of the changed ones %d as they were saved before, %d as they were being saved; %d others unchanged; %d lost, %d neither the one nor the other%s",
                lines.size() - 1, old, now, same, lost, mixed, names));
        ctx.runOnClient(mc -> mc.options.renderDistance().set(5));
        Real.small(ctx, true);
        try (TestSingleplayerContext sp = new net.fabricmc.fabric.impl.client.gametest.world.TestWorldSaveImpl(ctx, save).open()) {
            Real.game = sp;
            Worlds.quiet(sp);
            var p = sp.getServer().computeOnServer(s -> s.getPlayerList().getPlayers().get(0).blockPosition());
            Real.stand(ctx, sp, p.getX(), p.getZ());
            Real.loaded(sp, save, file, file.keySet(), "after loading the world whose saving was cut off");
        }
        Real.result();
    }

    private Kill() {
    }
}
