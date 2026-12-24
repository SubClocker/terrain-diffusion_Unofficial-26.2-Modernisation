package cubicproof;

import com.github.xandergos.terraindiffusionmc.cubic.AirNotes;
import com.github.xandergos.terraindiffusionmc.cubic.WidePos;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import net.minecraft.core.SectionPos;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;

/** -Dtd.check=notes: the notes of empty sections against the game's own list: a million random changes, copies that must stay as they were, and what a copy costs. */
final class NotesCheck {
    static void main(String[] a) {
        WidePos.on = true;
        Random r = new Random(3);
        AirNotes n = new AirNotes();
        LongOpenHashSet g = new LongOpenHashSet();
        List<LongOpenHashSet[]> copies = new ArrayList<>();
        int bad = 0;
        for (int i = 0; i < 1_000_000; i++) {
            long s = SectionPos.asLong(1_252_000 + r.nextInt(9), r.nextInt(1_443) - 694, -626_000 + r.nextInt(9));
            switch (r.nextInt(100)) {
                case 0 -> { // a column comes or goes
                    AirNotes m = new AirNotes();
                    LongOpenHashSet h = new LongOpenHashSet();
                    for (int y = r.nextInt(1_000) - 694; y < 749; y++) if (m.add(SectionPos.asLong(SectionPos.x(s), y, SectionPos.z(s))) != h.add(SectionPos.asLong(SectionPos.x(s), y, SectionPos.z(s)))) bad++;
                    if (r.nextBoolean()) {
                        if (n.addAll(m) != g.addAll(h)) bad++;
                    } else for (var k = m.longIterator(); k.hasNext(); ) {
                        long q = k.nextLong();
                        if (n.remove(q) != g.remove(q)) bad++;
                    }
                }
                case 1 -> {
                    if (i % 97 == 0) copies.add(new LongOpenHashSet[]{n.clone(), g.clone()});
                }
                case 2 -> {
                    if (i % 41 == 0) {
                        n.clear();
                        g.clear();
                    }
                }
                default -> {
                    if (r.nextBoolean() ? n.add(s) != g.add(s) : n.remove(s) != g.remove(s)) bad++;
                }
            }
            if (n.contains(s) != g.contains(s) || n.size() != g.size() || n.isEmpty() != g.isEmpty()) bad++;
        }
        copies.add(new LongOpenHashSet[]{n, g});
        for (LongOpenHashSet[] c : copies) {
            LongOpenHashSet seen = new LongOpenHashSet();
            for (var k = c[0].longIterator(); k.hasNext(); ) if (!seen.add(k.nextLong())) bad++;
            if (!seen.equals(c[1]) || c[0].size() != c[1].size()) bad++;
        }
        System.out.printf("[save] notes of empty sections: 1,000,000 changes and %d copies against the game's list, %d differ%n", copies.size(), bad);
        for (int v : new int[]{5, 20, 32}) {
            AirNotes m = new AirNotes();
            LongOpenHashSet h = v == 32 ? null : new LongOpenHashSet();
            int cols = 0;
            for (int x = -v; x <= v; x++) for (int z = -v; z <= v; z++) if (x * x + z * z <= v * v) {
                cols++;
                for (int y = 0; y < 749; y++) {
                    m.add(SectionPos.asLong(x, y, z));
                    if (h != null) h.add(SectionPos.asLong(x, y, z));
                }
            }
            long t = System.nanoTime();
            for (int i = 0; i < 20; i++) m.clone();
            double notes = (System.nanoTime() - t) / 20e6;
            t = System.nanoTime();
            if (h != null) for (int i = 0; i < 20; i++) h.clone();
            System.out.printf("[save] view distance %d, %d columns, %d entries: a copy takes %.3f ms, the game's %s%n", v, cols, m.size(), notes, h == null ? "not measured" : String.format("%.2f ms", (System.nanoTime() - t) / 20e6));
        }
        System.out.println("[save] RESULT notes " + (bad == 0 ? "pass" : "FAIL"));
    }
}
