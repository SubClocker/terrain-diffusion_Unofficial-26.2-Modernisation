package cubicproof;

import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;

/** -Dtd.run=memory: the heap in use at view distances 5, 12 and 32, on plain land in an ordinary world and at three heights of the tall one. */
final class MemoryRun {
    static void run(ClientGameTestContext ctx) {
        double title = used();
        Proof.say(String.format("memory at the title screen: %.0f MB", title));
        for (String kind : System.getProperty("td.memory", "metre,plain,minecraft:normal").split(","))
            for (int view : java.util.Arrays.stream(System.getProperty("td.views", "5,12,32").split(",")).mapToInt(Integer::parseInt).toArray()) {
                ctx.runOnClient(mc -> mc.options.renderDistance().set(view));
                try (TestSingleplayerContext sp = Proof.create(ctx, kind)) {
                    Worlds.quiet(sp);
                    int[][] at = !kind.equals("metre") || view == 32 ? new int[][]{{0, 0, 0}} : new int[][]{{0, 0, 0}, {1024, 8_000, 0}};
                    for (int[] p : at) {
                        sp.getServer().runCommand("gamemode spectator @a");
                        sp.getServer().runCommand("tp @a " + p[0] + ".5 " + (p[1] + (kind.startsWith("minecraft") ? 130 : 20)) + " " + p[2] + ".5 0 -90"); // looks up: little to draw
                        int server = 0, client = 0;
                        for (int i = 0, calm = 0; i < 1500 && calm < 8; i++) {
                            ctx.waitTicks(10);
                            int s = sp.getServer().computeOnServer(q -> q.overworld().getChunkSource().getLoadedChunksCount() + (q.overworld().getChunkSource().getLightEngine().hasLightWork() ? 1 : 0));
                            int c = ctx.computeOnClient(mc -> mc.level.getChunkSource().getLoadedChunksCount());
                            calm = s == server && c == client && c > view * view ? calm + 1 : 0;
                            server = s;
                            client = c;
                        }
                        double u = used();
                        Proof.say(String.format("memory %s world, view %d, y %d: %.0f MB over the title, %d columns on the server, %d on the client", switch (kind) { case "metre" -> "tall"; case "plain" -> "ordinary flat"; default -> "ordinary real"; }, view, p[1], u - title, server, client));
                        Proof.say("  columns on the server by state: " + sp.getServer().computeOnServer(q -> states(q.overworld())));
                    }
                }
            }
        Proof.say("RESULT memory: done");
    }

    /** How far the columns on the server have got, and how many full ones the window's view needs; the holders are not public. */
    private static String states(net.minecraft.server.level.ServerLevel l) {
        try {
            var f = net.minecraft.server.level.ChunkMap.class.getDeclaredField("visibleChunkMap");
            f.setAccessible(true);
            java.util.Map<String, Integer> n = new java.util.TreeMap<>();
            for (Object h : ((java.util.Map<?, ?>) f.get(l.getChunkSource().chunkMap)).values()) {
                var c = ((net.minecraft.server.level.ChunkHolder) h).getLatestChunk();
                n.merge(c == null ? "none" : c.getPersistedStatus().toString().replace("minecraft:", ""), 1, Integer::sum);
            }
            return n.toString();
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
    }

    private static double used() {
        double best = Double.MAX_VALUE;
        for (int i = 0; i < 3; i++) {
            System.gc();
            best = Math.min(best, Runtime.getRuntime().totalMemory() - Runtime.getRuntime().freeMemory());
        }
        return best / (1 << 20);
    }
}
