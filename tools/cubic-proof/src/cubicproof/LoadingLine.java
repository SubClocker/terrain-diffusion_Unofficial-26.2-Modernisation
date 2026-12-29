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

    private LoadingLine() {
    }

    /** From the drawing: the line's name and its words. The 20th time a picture of the screen is taken (it shows the one before). */
    public static synchronized void drawn(String key, String words) {
        long now = System.nanoTime();
        long[] s = SEEN.computeIfAbsent(key, k -> new long[]{now, now, 0});
        s[1] = now;
        s[2]++;
        LAST.put(key, words);
        if (s[2] == 20) Screenshot.grab(Minecraft.getInstance().gameDirectory, "line_" + key.replaceAll(".*\\.", "") + "_" + Real.clock() + ".png", Minecraft.getInstance().gameRenderer.mainRenderTarget(), 1, m -> {
        });
    }

    public static synchronized String said() {
        StringBuilder b = new StringBuilder("LOADING LINE: ");
        if (SEEN.isEmpty()) return b.append("never drawn").toString();
        SEEN.forEach((k, s) -> b.append(String.format(Locale.ROOT, "%s drawn %d times in %.1f s, last \"%s\"; ", k.replaceAll(".*\\.", ""), s[2], (s[1] - s[0]) / 1e9, LAST.get(k))));
        return b.toString();
    }
}
