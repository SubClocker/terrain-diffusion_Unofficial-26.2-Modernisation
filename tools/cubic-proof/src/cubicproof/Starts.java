package cubicproof;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** What the server's thread, and the terrain's while the server waits for it, were at from asking for a world until it is there. */
final class Starts extends Thread {
    private static final String MOD = "com.github.xandergos.terraindiffusionmc.";
    private final Map<String, long[]> steps = new LinkedHashMap<>();
    private final long from = System.nanoTime();
    private volatile boolean over;

    Starts() {
        super("td-starts");
        setDaemon(true);
        start();
    }

    @Override
    public void run() {
        Thread server = null, terrain = null;
        long last = System.nanoTime();
        while (!over) {
            try {
                Thread.sleep(100);
            } catch (InterruptedException e) {
                return;
            }
            if (server == null || !server.isAlive() || terrain == null) for (Thread t : Thread.getAllStackTraces().keySet()) {
                if (t.getName().equals("Server thread")) server = t;
                if (t.getName().equals("terrain-diffusion-inference")) terrain = t;
            }
            String step = server == null ? "before the server's thread is there (data packs, screens)" : step(server.getStackTrace());
            if (terrain != null && step.contains("genHeightmap")) step = "tile: " + step(terrain.getStackTrace());
            long now = System.nanoTime();
            synchronized (steps) {
                long[] v = steps.computeIfAbsent(step, k -> new long[2]);
                if (v[0] == 0) v[1] = now - from;
                v[0] += now - last;
            }
            last = now;
        }
    }

    /** The three outermost places of the mod, or of the game's server where there are none. */
    private static String step(StackTraceElement[] s) {
        List<String> own = new ArrayList<>(), game = new ArrayList<>();
        for (int i = s.length - 1; i >= 0; i--) {
            String c = s[i].getClassName(), n = c.substring(c.lastIndexOf('.') + 1) + "." + s[i].getMethodName();
            if (n.contains("$$Lambda") || n.contains("lambda$spin") || n.contains("mixinextras") || n.contains("runServer")) continue;
            if (c.startsWith(MOD) && !own.contains(n)) own.add(n);
            if (c.startsWith("net.minecraft.") && !game.contains(n)) game.add(n);
        }
        String g = String.join(" > ", game.subList(0, Math.min(own.isEmpty() ? 4 : 1, game.size())));
        return own.isEmpty() ? g : (g + " > " + String.join(" > ", own.subList(0, Math.min(4, own.size()))));
    }

    /** One line a step that took over a second, in the order of their beginning. */
    void end() {
        over = true;
        synchronized (steps) {
            steps.forEach((k, v) -> {
                if (v[0] > 1_000_000_000L) Proof.say(String.format("start of the world: %.1f s (first after %.0f s) in %s", v[0] / 1e9, v[1] / 1e9, k));
            });
        }
    }
}
