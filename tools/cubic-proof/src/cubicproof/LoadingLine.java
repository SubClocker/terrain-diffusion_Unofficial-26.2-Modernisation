package cubicproof;

import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;

import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

/** What the mod's line on the loading screen said, written down as it is drawn: while the game waits for its server no test thread can look at the screen. */
public final class LoadingLine {
    private static final Map<String, long[]> SEEN = new LinkedHashMap<>();
    private static final Map<String, String> LAST = new LinkedHashMap<>();
    /** By line: how often its words changed, when last, the longest it stood still (ns), and whether the second picture is taken. */
    private static final Map<String, long[]> RUNS = new LinkedHashMap<>();

    private LoadingLine() {
    }

    /** From the drawing: the line's name and its words. The 20th time and again after three minutes a picture of the screen is taken (it shows the one before). */
    public static synchronized void drawn(String key, String words) {
        long now = System.nanoTime();
        long[] s = SEEN.computeIfAbsent(key, k -> new long[]{now, now, 0});
        s[1] = now;
        s[2]++;
        long[] r = RUNS.computeIfAbsent(key, k -> new long[]{0, now, 0, 0});
        if (!words.equals(LAST.put(key, words))) {
            r[0]++;
            r[1] = now;
        }
        r[2] = Math.max(r[2], now - r[1]);
        boolean later = r[3] == 0 && now - s[0] > 180_000_000_000L;
        if (later) r[3] = 1;
        if (s[2] == 20 || later) Screenshot.grab(Minecraft.getInstance().gameDirectory, "line_" + key.replaceAll(".*\\.", "") + "_" + Real.clock() + ".png", Minecraft.getInstance().gameRenderer.mainRenderTarget(), 1, m -> {
        });
    }

    /** Whether the line was there and its seconds ran: changed so often, and never stood still for longer than so many seconds. */
    static synchronized boolean ran(String key, int times, double still) {
        for (Map.Entry<String, long[]> e : RUNS.entrySet()) if (e.getKey().endsWith("." + key)) return e.getValue()[0] >= times && e.getValue()[2] < still * 1e9;
        return false;
    }

    public static synchronized String said() {
        StringBuilder b = new StringBuilder("LOADING LINE: ");
        if (SEEN.isEmpty()) return b.append("never drawn").toString();
        SEEN.forEach((k, s) -> b.append(String.format(Locale.ROOT, "%s drawn %d times in %.1f s, its words changed %d times and stood still for at most %.1f s, last \"%s\"; ", k.replaceAll(".*\\.", ""), s[2], (s[1] - s[0]) / 1e9, RUNS.get(k)[0], RUNS.get(k)[2] / 1e9, LAST.get(k))));
        return b.toString();
    }
}
