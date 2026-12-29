package com.github.xandergos.terraindiffusionmc.trees;

import com.github.xandergos.terraindiffusionmc.trees.core.TreeForm;
import com.github.xandergos.terraindiffusionmc.village.GrowthCheck;
import java.lang.reflect.Constructor;
import java.lang.reflect.Method;
import java.lang.reflect.RecordComponent;
import java.util.Arrays;
import java.util.Locale;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtOps;
import net.minecraft.nbt.Tag;

/**
 * What is remembered of a living tree fits together (run its main; part of the build): a tree in the shade has the years of its
 * height, so that it does not shoot up as soon as it lives; one of an earlier version gets them at the first look; the time of
 * the next look is kept with the chunk; and when a world is opened again a wood is not looked at all at once.
 */
public final class TreeYearsCheck {
    /** Blocks a tree may owe to its years when it is made. */
    private static final float OWED = 0.1f;
    private static boolean bad;

    public static void main(String[] args) throws Exception {
        GrowthCheck.prepare(args[0]);
        shade();
        kept();
        opened();
        System.out.println(bad ? "FAILED" : "passed: trees have the years of their height, and a wood opened again is looked at bit by bit");
        if (bad) System.exit(1);
    }

    private static void say(boolean ok, String what) {
        System.out.println("  " + (ok ? "" : "WRONG: ") + what);
        bad |= !ok;
    }

    private static float owes(TreeRecord t, TreeForm f) {
        return TreeLife.heightAt(f, t.years, t.full) - t.height;
    }

    /** Trees of every form and age, made lower because a bigger one stands over them. */
    private static void shade() throws Exception {
        Class<?> tree = Class.forName("com.github.xandergos.terraindiffusionmc.worldgen.flora.FloraFeature$Tree");
        Constructor<?> make = Arrays.stream(tree.getDeclaredConstructors()).max((a, b) -> a.getParameterCount() - b.getParameterCount()).orElseThrow();
        make.setAccessible(true);
        Method lower = tree.getDeclaredMethod("suppressed", float.class);
        lower.setAccessible(true);
        RecordComponent[] parts = tree.getRecordComponents();
        int all = 0, made = 0, old = 0, owing = 0, moved = 0;
        for (TreeForm f : TreeForm.all().values()) for (int i = 0; i < 24; i++) {
            float full = f.hLo + (f.hHi - f.hLo) * (i % 5) / 4f, years = f.years * (0.1f + 0.1f * i), h = TreeLife.heightAt(f, years, full), share = 0.32f + 0.25f * (i % 7) / 6f;
            Object[] a = new Object[parts.length];
            for (int k = 0; k < a.length; k++) {
                Class<?> c = parts[k].getType();
                a[k] = switch (parts[k].getName()) {
                    case "living" -> f;
                    case "height" -> h;
                    case "full" -> full;
                    case "years" -> years;
                    default -> c == int.class ? (Object) 0 : c == float.class ? (Object) 1f : c == boolean.class ? (Object) false : null;
                };
            }
            Object low = lower.invoke(make.newInstance(a), share);
            TreeRecord t = new TreeRecord();
            t.form = f.id;
            t.full = full;
            t.height = part(low, "height");
            t.years = part(low, "years");
            all++;
            if (owes(t, f) > OWED || Math.abs(t.height - h * share) > 0.01f) made++;
            // as the versions before had it: the same share of the years
            t.years = years * share;
            boolean owed = owes(t, f) > 1f;
            float was = t.years;
            if (owed) old++;
            // but what somebody planted has counted its years since then, however low it is still
            TreeRecord p = new TreeRecord();
            p.years = t.years;
            p.full = full;
            p.height = i % 2 == 0 ? 0f : t.height;
            p.flags = i % 2 == 0 ? 0 : TreeRecord.PLANTED;
            TreeLife.own(p, f, i % 2 == 0);
            if (p.years != was) moved++;
            TreeLife.own(t, f, false);
            if (owes(t, f) > 1f) owing++;
            if (!owed && t.years != was) moved++;
            // and only once: what it owes after a long absence is its own
            t.years = f.years;
            TreeLife.own(t, f, false);
            if (t.years != f.years) moved++;
        }
        say(made == 0, all + " trees in the shade: " + made + " owe more than " + OWED + " blocks when they are made");
        say(old > all / 4, "with the same share of the years as of the height " + old + " of them would owe over a block (this test sees them)");
        say(owing == 0 && moved == 0, "after the first look " + owing + " of those still do; trees that were well, seedlings and planted ones that changed all the same: " + moved);
        // a teak from a game: made 5.4 blocks high with the years of 9.5, and as it was after it had caught up
        TreeForm teak = TreeForm.get("teak");
        float[] low = teak(teak, 24.2169f, 5.386f), high = teak(teak, 24.2709f, 9.386f);
        say(low[0] > 4 && Math.abs(low[1]) < OWED && high[2] == 24.2709f, String.format(Locale.ROOT, "a teak that owed %.1f blocks owes %.2f after the first look; when it had caught up already it keeps its %.1f years", low[0], low[1], high[2]));
    }

    private static float[] teak(TreeForm f, float years, float height) {
        TreeRecord t = new TreeRecord();
        t.full = 15.407f;
        t.years = years;
        t.height = height;
        float before = owes(t, f);
        TreeLife.own(t, f, false);
        return new float[]{before, owes(t, f), t.years};
    }

    private static float part(Object record, String name) throws Exception {
        Method m = record.getClass().getDeclaredMethod(name);
        m.setAccessible(true);
        return (Float) m.invoke(record);
    }

    /** Written with a chunk and read again. */
    private static void kept() {
        TreeForm f = TreeForm.all().values().iterator().next();
        TreeRecord.Trees all = new TreeRecord.Trees();
        long now = 7_654_321L;
        for (int i = 0; i < 4000; i++) {
            TreeRecord t = new TreeRecord();
            t.x = i & 15;
            t.z = i >> 4 & 15;
            t.y = 9000 - 4 * i;
            t.species = t.form = f.id;
            t.seed = i * 0x9E3779B97F4A7C15L;
            t.years = 0.1f * i;
            t.full = 20;
            t.height = 10;
            t.flags = i & 0x7F;
            t.leanX = (i % 200 - 100) / 250f;
            t.leanZ = (i % 220 - 110) / 250f;
            t.seen = i % 9 == 0 ? 0 : now - 13L * i;
            t.next = t.seen + Math.round(200 * Math.pow(2, i / 340.0));   // up to 200 * 3,400 ticks
            all.list.add(t);
        }
        Tag tag = TreeRecord.Trees.CODEC.encodeStart(NbtOps.INSTANCE, all).getOrThrow();
        TreeRecord.Trees back = TreeRecord.Trees.CODEC.parse(NbtOps.INSTANCE, tag).getOrThrow();
        int wrong = 0, early = 0;
        double late = 0;
        for (int i = 0; i < 4000; i++) {
            TreeRecord a = all.list.get(i), b = back.list.get(i);
            if (a.x != b.x || a.y != b.y || a.z != b.z || a.seed != b.seed || a.years != b.years || a.height != b.height || a.full != b.full || a.flags != b.flags || a.seen != b.seen
                    || Math.abs(a.leanX - b.leanX) > 0.0021f || Math.abs(a.leanZ - b.leanZ) > 0.0021f || a.fit != b.fit) wrong++;
            if (a.seen == 0) {
                if (b.next != 0) wrong++;
            } else {
                if (b.next < a.next) early++;
                late = Math.max(late, (b.next - a.seen) / (double) (a.next - a.seen) - 1);
            }
        }
        say(wrong == 0 && early == 0 && late < 0.045, String.format(Locale.ROOT, "4000 records written and read: %d changed, next look too early %d, too late by %.1f %% at the most", wrong, early, 100 * late));
        // a chunk of an earlier version says nothing about the next look
        long[] d = ((CompoundTag) tag).getLongArray("trees").orElseThrow().clone();
        for (int i = 3; i < d.length; i += 5) d[i] &= 0xFFFFFFFFFFFFFFL;
        ((CompoundTag) tag).putLongArray("trees", d);
        long known = TreeRecord.Trees.CODEC.parse(NbtOps.INSTANCE, tag).getOrThrow().list.stream().filter(t -> t.next != 0).count();
        say(known == 0, "a chunk of an earlier version: " + known + " next looks out of nowhere");
    }

    /** A wood of 6,000 trees whose time has come, and as many whose time has not. */
    private static void opened() {
        TreeRecord.Trees all = new TreeRecord.Trees();
        long now = 900_000;
        for (int i = 0; i < 12000; i++) {
            TreeRecord t = new TreeRecord();
            t.seed = i * 0x5DEECE66DL + 11;
            t.seen = now - 30_000 - i;
            t.next = i % 2 == 0 ? now - i : now + 1 + i;
            all.list.add(t);
        }
        int before = most(all, now);
        TreeLife.opened(all, now);
        int after = most(all, now), moved = 0;
        for (int i = 1; i < 12000; i += 2) if (all.list.get(i).next != now + 1 + i) moved++;
        // the same trees in chunks that come in another order, and some of them ten minutes later
        TreeRecord.Trees turned = new TreeRecord.Trees();
        for (int i = 11998; i >= 0; i -= 2) {
            TreeRecord a = all.list.get(i), t = new TreeRecord();
            t.seed = a.seed;
            t.seen = a.seen;
            turned.list.add(t);
        }
        TreeLife.opened(turned, now);
        int other = 0;
        for (int i = 0; i < 6000; i++) if (turned.list.get(i).next != all.list.get(11998 - 2 * i).next) other++;
        for (TreeRecord t : turned.list) if (t.next > now + 12_000) t.next = 0;
        TreeLife.opened(turned, now + 12_000);
        for (int i = 0; i < 6000; i++) if (all.list.get(11998 - 2 * i).next > now + 12_000 && turned.list.get(i).next != all.list.get(11998 - 2 * i).next) other++;
        say(other == 0, "chunks in another order, or loaded again ten minutes later: " + other + " trees with another time");
        say(before == 6000 && after < 260 && moved == 0, "6,000 trees whose time has come: " + before + " in the first 640 ticks without a rule, at most " + after + " in any 640 now; others moved " + moved);
    }

    private static int most(TreeRecord.Trees all, long now) {
        int[] n = new int[80];
        for (int i = 0; i < all.list.size(); i += 2) n[(int) Math.max(0, Math.min(79, (all.list.get(i).next - now) / 640))]++;
        return Arrays.stream(n).max().orElse(0);
    }
}
