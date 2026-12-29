package cubicproof;

import com.github.xandergos.terraindiffusionmc.world.RiverWater;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.minecraft.client.Minecraft;
import net.minecraft.client.SectionUpdateTracker;
import net.minecraft.client.renderer.chunk.CompiledSectionMesh;
import net.minecraft.client.renderer.chunk.SectionRenderDispatcher.RenderSection;
import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.world.level.ChunkPos;

import java.lang.reflect.Field;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * What should be in the picture and is not drawn, and the reason, which is the game's own answer for each section in sight. The game lists a
 * section as soon as its own column is there, but hands it over to be made only when all eight columns round it are there too, with their
 * light: at the edge of what has arrived some are always listed and not made.
 */
final class Sights {
    /** Sections in sight; not made because a column beside them is not there; handed over and in the queue; not handed over although nothing is missing; places of the river, and those with water drawn and no bed. */
    record Seen(int sections, int edge, int queued, int left, int river, int bedless, String text) {
        int bad() {
            return edge + queued + left + bedless;
        }

        @Override
        public String toString() {
            return String.format("%d sections in sight; not made: %d for want of a column beside them, %d handed over and still in the queue, %d with nothing missing and not handed over; %d of %d places in the river with the water drawn and the bed under it not%s",
                    sections, edge, queued, left, bedless, river, text);
        }
    }

    /** Since when a section has been listed without being made. */
    private static final Map<Long, Long> SINCE = new HashMap<>();

    private static Object get(Class<?> c, String field, Object of) {
        try {
            Field f = c.getDeclaredField(field);
            f.setAccessible(true);
            return f.get(of);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
    }

    private static SectionUpdateTracker tracker(Minecraft mc) {
        return (SectionUpdateTracker) get(net.minecraft.client.renderer.extract.LevelExtractor.class, "sectionUpdateTracker", mc.levelExtractor);
    }

    static Seen look(ClientGameTestContext ctx) {
        return ctx.computeOnClient(Sights::look);
    }

    private static Seen look(Minecraft mc) {
        SectionUpdateTracker t = tracker(mc);
        var drawn = new HashSet<Long>();
        Map<Long, Long> since = new HashMap<>();
        StringBuilder b = new StringBuilder();
        int all = 0, edge = 0, queued = 0, left = 0, river = 0, bedless = 0;
        long now = System.nanoTime();
        for (RenderSection q : mc.levelRenderer.visibleSections()) {
            all++;
            long node = q.getSectionNode();
            if (q.getSectionMesh() != CompiledSectionMesh.UNCOMPILED) {
                drawn.add(node);
                continue;
            }
            long first = SINCE.getOrDefault(node, now);
            since.put(node, first);
            String why;
            var dirty = t.getDirtyState(node);
            Object task = get(RenderSection.class, "lastCompileTask", q);
            if (!t.hasAllNeighbors(mc.level, node)) {
                edge++;
                StringBuilder w = new StringBuilder("wants column");
                for (int i = -1; i <= 1; i++) for (int j = -1; j <= 1; j++) {
                    int cx = SectionPos.x(node) + i, cz = SectionPos.z(node) + j;
                    if (!mc.level.getChunkSource().hasChunk(cx, cz)) w.append(' ').append(cx).append(',').append(cz);
                    else if (!mc.level.getLightEngine().lightOnInColumn(SectionPos.getZeroNode(cx, cz))) w.append(' ').append(cx).append(',').append(cz).append(" (without light)");
                }
                why = w.toString();
            } else if (task != null && !((AtomicBoolean) get(task.getClass().getSuperclass(), "isCancelled", task)).get()) {
                queued++;
                why = "in the queue";
            } else {
                left++;
                why = dirty != null && dirty.isDirty() ? "marked as to be made, not handed over" : "nobody asks for it";
            }
            if (since.size() <= 6) b.append(String.format("; %s, %.0f m away, for %.0f s: %s", q.getRenderOrigin().toShortString(),
                    Math.sqrt(q.getRenderOrigin().offset(8, 8, 8).distToCenterSqr(mc.gameRenderer.mainCamera().position())), (now - first) / 1e9, why));
        }
        SINCE.clear();
        SINCE.putAll(since);
        BlockPos eye = BlockPos.containing(mc.gameRenderer.mainCamera().position());
        var frame = mc.gameRenderer.mainCamera().getCullFrustum();
        int far = (int) (mc.options.getEffectiveRenderDistance() * 16 * 0.85), named = 0;
        var p = new BlockPos.MutableBlockPos();
        for (int i = -far; i <= far; i += 4) for (int j = -far; j <= far; j += 4) {
            int x = eye.getX() + i, z = eye.getZ() + j, w = RiverWater.surface(x, z);
            if (w == Integer.MIN_VALUE || i * i + j * j > far * far || !mc.level.getChunkSource().hasChunk(x >> 4, z >> 4)) continue;
            if (!frame.pointInFrustum(x + 0.5, w, z + 0.5)) continue;
            int y = w - 1;
            while (y > w - 60 && !mc.level.getBlockState(p.set(x, y, z)).canOcclude()) y--;
            if (!frame.pointInFrustum(x + 0.5, y + 1, z + 0.5)) continue;
            long top = SectionPos.asLong(p.set(x, w - 1, z)), bed = SectionPos.asLong(p.set(x, y, z));
            if (top == bed || !drawn.contains(top)) continue;
            river++;
            if (!drawn.contains(bed)) {
                bedless++;
                if (named++ < 3) b.append("; water without its bed at ").append(x).append(' ').append(y).append(' ').append(z);
            }
        }
        return new Seen(all, edge, queued, left, river, bedless, b.toString());
    }

    /** The columns that the server's circle has and the window has not. */
    static Set<String> missing(ClientGameTestContext ctx, TestSingleplayerContext sp, int[] all) {
        Set<Long> want = sp.getServer().computeOnServer(s -> {
            Set<Long> w = new HashSet<>();
            s.getPlayerList().getPlayers().get(0).getChunkTrackingView().forEach(c -> w.add(ChunkPos.pack(c.x(), c.z())));
            return w;
        });
        all[0] = want.size();
        return ctx.computeOnClient(mc -> {
            Set<String> m = new TreeSet<>();
            for (long c : want) if (!mc.level.getChunkSource().hasChunk(ChunkPos.getX(c), ChunkPos.getZ(c))) m.add(ChunkPos.getX(c) + "," + ChunkPos.getZ(c));
            return m;
        });
    }

    /**
     * Waits until every column of the circle has come, at most ten minutes, and then until everything in sight is made, at most two. On the
     * way it writes what is not made and why.
     *
     * @return empty when all is there, otherwise what is not
     */
    static String all(ClientGameTestContext ctx, TestSingleplayerContext sp, String name) {
        long t = System.nanoTime(), said = 0;
        int[] all = new int[1];
        Set<String> miss;
        ctx.waitTicks(4);
        while (!(miss = missing(ctx, sp, all)).isEmpty() && System.nanoTime() - t < 600_000_000_000L) {
            if (System.nanoTime() - said > 20_000_000_000L) {
                Proof.say(String.format("%s: %d of %d columns are still to come after %.0f s; %s", name, miss.size(), all[0], (System.nanoTime() - t) / 1e9, look(ctx)));
                said = System.nanoTime();
            }
            Proof.meanwhile(ctx);
            ctx.waitTicks(5);
        }
        double came = (System.nanoTime() - t) / 1e9;
        if (!miss.isEmpty()) return String.format("%d of %d columns did not come in %.0f s: %s", miss.size(), all[0], came, miss);
        t = System.nanoTime();
        Seen s;
        while ((s = look(ctx)).bad() > 0 && System.nanoTime() - t < 120_000_000_000L) {
            Proof.meanwhile(ctx);
            ctx.waitTicks(2);
        }
        Proof.say(String.format("%s: all %d columns came after %.0f s, then everything in sight was%s made after %.1f s more; %s", name, all[0], came, s.bad() > 0 ? " NOT" : "", (System.nanoTime() - t) / 1e9, s));
        return s.bad() == 0 ? "" : s.toString();
    }

    /** One section in the middle of the picture is un-made behind the game's back, so that nobody asks for it: the look has to find that one and no other. */
    static String planted(ClientGameTestContext ctx) {
        long node = ctx.computeOnClient(mc -> {
            SectionUpdateTracker t = tracker(mc);
            for (RenderSection q : mc.levelRenderer.visibleSections()) {
                double d = q.getRenderOrigin().offset(8, 8, 8).distToCenterSqr(mc.gameRenderer.mainCamera().position());
                if (d < 50 * 50 || d > 120 * 120 || q.getSectionMesh() == CompiledSectionMesh.UNCOMPILED || q.getSectionMesh() == CompiledSectionMesh.EMPTY || !t.hasAllNeighbors(mc.level, q.getSectionNode())) continue;
                var dirty = t.getDirtyState(q.getSectionNode());
                if (dirty == null || dirty.isDirty()) continue;
                q.reset();
                return q.getSectionNode();
            }
            return 0L;
        });
        if (node == 0) return "no section to un-make";
        ctx.waitTicks(3);
        Seen s = look(ctx);
        boolean found = s.left == 1 && s.edge == 0 && s.queued == 0 && s.text.contains("nobody asks");
        ctx.runOnClient(mc -> tracker(mc).setDirty(SectionPos.x(node), SectionPos.y(node), SectionPos.z(node), false));
        long t = System.nanoTime();
        while (look(ctx).bad() > 0 && System.nanoTime() - t < 60_000_000_000L) ctx.waitTicks(2);
        boolean again = look(ctx).bad() == 0;
        return (found ? "found" : "NOT found") + (again ? ", and made again once it is asked for" : ", and NOT made again") + "; " + s;
    }

    private Sights() {
    }
}
