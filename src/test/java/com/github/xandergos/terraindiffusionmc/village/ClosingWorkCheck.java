package com.github.xandergos.terraindiffusionmc.village;

import com.github.xandergos.terraindiffusionmc.pipeline.LocalTerrainProvider;
import com.github.xandergos.terraindiffusionmc.world.WorldScaleManager;
import java.io.IOException;
import java.lang.reflect.Field;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.stream.IntStream;
import java.util.stream.Stream;

/**
 * Self-checking test (run its main with a game folder that holds the terrain models; only their settings are read): the world is
 * closed while what people have built is worked out. Whoever does that for a chunk that is not begun, or ahead of time, is let
 * go; a second thread that waits for the same thing, for a chunk that is being finished, is told all there is; and nothing half
 * known is written into the world's folder. For every kind of work of {@link WorldChangeCheck}, let go at several places of it.
 * A second argument names the kinds to try, as 4,7; with {@code closing.at} only at that place, and with {@code closing.keep}, a
 * folder, the files of a world that is not as it should be are kept there beside those of the undisturbed one.
 */
public final class ClosingWorkCheck {
    private static int bad;

    private static void check(String what, boolean ok) {
        System.out.println((ok ? "PASS " : "FAIL ") + what);
        System.out.flush();
        if (!ok) bad++;
    }

    private static void work(WorldChangeCheck.Work w) {
        try {
            w.run();
        } catch (Exception e) {
            throw e instanceof RuntimeException r ? r : new IllegalStateException(e);
        }
    }

    /** What the second thread was told: whether anything was left out, and what stands there. */
    private static String told(WorldChangeCheck.Work w, int kind) {
        RoadNetwork.missed();
        work(w);
        boolean less = RoadNetwork.missed();
        String s = "";
        if (kind == 11) {
            SettlementPlan p = SettlementPlanner.plan(port);
            s = " " + p.buildings.size() + " buildings, " + p.streets.size() + " streets" + (p.rejected ? ", REJECTED" : "") + (p.less ? ", LESS" : "");
            less |= RoadNetwork.missed();
        }
        return (less ? "LESS THAN THERE IS" : "all") + s;
    }

    /** What {@link #same} said last. */
    private static String same;

    /** Which files of the world in a folder are not as in the first one; "" when none. */
    private static String same(Map<String, String> want, Path first, Path a) throws IOException {
        Map<String, String> now = WorldChangeCheck.files(a);
        same = WorldChangeCheck.difference(want, now);
        String keep = System.getProperty("closing.keep");
        if (!same.isEmpty()) WorldChangeCheck.compare(want, now);
        if (!same.isEmpty() && keep != null) for (Path p : List.of(first, a)) copy(p, Path.of(keep, p.getFileName().toString()));
        return same;
    }

    private static void copy(Path from, Path to) throws IOException {
        try (Stream<Path> s = Files.walk(from)) {
            for (Path p : s.filter(Files::isRegularFile).toList()) {
                Path q = to.resolve(from.relativize(p).toString());
                Files.createDirectories(q.getParent());
                Files.copy(p, q, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
            }
        }
    }

    private static SettlementIndex.Settlement port;

    /** Whether all ground but that of the settlements' list is at hand, so that who is let go is refused only the list. */
    private static volatile boolean atHand;
    /** Whether the next region of the list can not be made, as when the terrain models fail once. */
    private static final AtomicBoolean FAIL = new AtomicBoolean();
    private static final ThreadLocal<Boolean> LIST = ThreadLocal.withInitial(() -> false);

    /** Tells the ground of the list from all other. */
    private static void list() {
        SiteSurvey.Source land = SiteSurvey.source;
        SiteSurvey.source = (i, j, n) -> {
            if (FAIL.compareAndSet(true, false)) throw new IllegalStateException("refused once, on purpose");
            LIST.set(true);
            try {
                return land.survey(i, j, n);
            } finally {
                LIST.set(false);
            }
        };
    }

    /**
     * What every kind of work begins with is made, and the settlements all round; then, if so wished, somebody does all of it who
     * has been let go before he began. Little of it needs ground that he would be refused: he gets far.
     */
    private static String known(boolean late) throws Exception {
        final int R = WorldChangeCheck.R;
        SettlementIndex.in(-R, -R, 3 * R, 2 * R);
        List<WorldChangeCheck.Work> all = new ArrayList<>();
        for (int k = 0; k < 12; k++) all.add(WorldChangeCheck.one(k));
        all.add(() -> CoastLights.in(R, 0, 2 * R, R));
        all.add(() -> Monasteries.in(R, 0, 2 * R, R));
        all.add(() -> Castles.in(R, 0, 2 * R, R));
        if (!late) return "";
        int[] n = new int[2];
        LocalTerrainProvider.Behind[] b = new LocalTerrainProvider.Behind[1];
        Thread t = new Thread(() -> {
            for (WorldChangeCheck.Work w : all) try {
                w.run();
                n[0]++;
            } catch (Throwable e) {
                n[1]++;
            }
            b[0].close();
        }, "let go before he began");
        b[0] = LocalTerrainProvider.Behind.open(t);
        LocalTerrainProvider.Behind.drop();
        t.start();
        t.join(120_000);
        return t.isAlive() ? "HE IS STILL AT IT" : n[0] + " kinds of work gone through, " + n[1] + " broken off";
    }

    /** Where a settlement of the list stands, in words. */
    private static String stands(SettlementIndex.Placed p) {
        SettlementIndex.Placed g = SettlementIndex.onGround(p);
        return g == null ? "nowhere" : g.s().x() + " " + g.s().z() + " with " + g.s().buildings() + " houses";
    }

    /**
     * A settlement whose place hangs on neighbours in a region of the list that is not known yet. That one can not be read, once: by
     * somebody the models fail, and by somebody who is let go though the ground itself is at hand. Then nothing may be decided, whoever
     * works ahead must find it undecided, and who asks next must find the place of the undisturbed world.
     */
    private static void neighbour(Path tmp, long seed, Map<Long, String> stands) throws Exception {
        final int C = SettlementIndex.cellBlocks(), N = WorldChangeCheck.R / C;
        List<int[]> at = new ArrayList<>();
        WorldChangeCheck.open(tmp.resolve("near"), seed);
        for (SettlementIndex.Placed p : SettlementIndex.in(0, 0, WorldChangeCheck.R, WorldChangeCheck.R)) {
            int i = Math.floorDiv(p.x(), C), j = Math.floorDiv(p.s().z(), C), rim = Math.min(Math.min(i, N - 1 - i), Math.min(j, N - 1 - j));
            if (rim >= 2 && rim <= 5) at.add(new int[]{p.x(), p.s().z(), p.s().buildings()});
        }
        WorldChangeCheck.close(tmp.resolve("near"));
        at.sort(Comparator.comparingInt(q -> -q[2]));   // (the larger ones may move farther, and so look farther)
        int found = 0;
        for (int k = 0; k < Math.min(24, at.size()) && found < 3; k++)
            for (int way = 0; way < 2; way++) {
                Path a = tmp.resolve("near" + k + "_" + way);
                int x = at.get(k)[0], z = at.get(k)[1];
                WorldChangeCheck.open(a, seed);
                SettlementIndex.Placed p = SettlementIndex.in(x, z, x + 1, z + 1).get(0);
                SettlementIndex.missed();
                String first, who;
                boolean asked;
                if (way == 0) {
                    who = "the models fail once";
                    FAIL.set(true);
                    first = stands(p);
                    asked = !FAIL.getAndSet(false);
                } else {
                    who = "let go, with the ground at hand";
                    String[] s = {""};
                    atHand = true;
                    Thread t = WorldChangeCheck.worker(() -> LocalTerrainProvider.forWorld(() -> s[0] = stands(p)), 1);
                    asked = WorldChangeCheck.held.await(120, TimeUnit.SECONDS);
                    LocalTerrainProvider.dropWorld();
                    WorldChangeCheck.go.countDown();
                    t.join(120_000);
                    atHand = false;
                    world(LocalTerrainProvider.Wish.withTiles());
                    first = s[0];
                }
                if (!asked) {   // (all its neighbours were known already)
                    WorldChangeCheck.close(a);
                    break;
                }
                found += way;
                boolean missed = way == 1 || SettlementIndex.missed(), open = !SettlementIndex.peek(p).decided();
                SettlementIndex.Undecided u = SettlementIndex.undecidedNear(p.x(), p.s().z(), 100);
                boolean ahead = u != null && u.place().s().id() == p.s().id();
                String then = stands(p), right = stands.get(p.s().id());
                check("a settlement with a neighbour that is not known, " + who + ": first it stands " + first + (open ? ", not decided" : ", DECIDED") + (missed ? "" : ", and nobody is told that something is missing")
                        + (ahead ? "; who works ahead finds it" : "; WHO WORKS AHEAD DOES NOT FIND IT") + "; asked again it stands " + then + ", undisturbed " + right, open && missed && ahead && then.equals(right));
                WorldChangeCheck.close(a);
                WorldChangeCheck.open(a, seed);
                check("   and in the world opened again it stands there too", stands(SettlementIndex.in(x, z, x + 1, z + 1).get(0)).equals(right));
                WorldChangeCheck.close(a);
            }
        check("settlements that could be tried like that: " + found, found > 0);
    }

    private static Field world;

    private static void world(LocalTerrainProvider.Wish w) throws IllegalAccessException {
        world.set(null, w);
    }

    public static void main(String[] args) throws Exception {
        Path tmp = Files.createTempDirectory("closing");
        long t0 = System.nanoTime();
        try {
            SettlementListCheck.game(Path.of(args[0]));
            SettlementListCheck.castles(true);
            SettlementListCheck.blocks();
            Field f = WorldScaleManager.class.getDeclaredField("currentScale");
            world = LocalTerrainProvider.class.getDeclaredField("world");
            f.setAccessible(true);
            f.set(null, WorldChangeCheck.SCALE);
            world.setAccessible(true);
            Method submit = LocalTerrainProvider.class.getDeclaredMethod("submitToInferenceThread", Callable.class);
            submit.setAccessible(true);
            // reading ground is a question to the terrain models, as in the game: it is refused to who is let go
            WorldChangeCheck.read = () -> {
                if (atHand && !LIST.get()) return;
                try {
                    submit.invoke(null, (Callable<Void>) () -> null);
                } catch (InvocationTargetException e) {
                    throw e.getCause() instanceof RuntimeException r ? r : new IllegalStateException(e.getCause());
                } catch (IllegalAccessException e) {
                    throw new IllegalStateException(e);
                }
            };
            WorldChangeCheck.land();
            list();
            final long A = WorldChangeCheck.seed(42);
            SettlementIndex.setForTools(WorldChangeCheck.SCALE, A, 1);
            SettlementIndex.open(null, null);
            WorldChangeCheck.about = WorldChangeCheck.about();
            port = WorldChangeCheck.port(0);
            Path first = tmp.resolve("first");
            WorldChangeCheck.open(first, A);
            WorldChangeCheck.all();
            Map<Long, String> stands = new HashMap<>();
            for (SettlementIndex.Placed p : SettlementIndex.in(0, 0, WorldChangeCheck.R, WorldChangeCheck.R)) stands.put(p.s().id(), stands(p));
            WorldChangeCheck.close(first);
            Map<String, String> want = WorldChangeCheck.files(first);
            System.out.println("   the world has the seed " + A + ", and undisturbed " + want.keySet());

            for (int n = 1; n <= Integer.getInteger("closing.again", 1); n++) {   // (what differs without any disturbance is not the closing's doing)
                Path a = tmp.resolve("again" + n);
                WorldChangeCheck.open(a, A);
                WorldChangeCheck.all();
                WorldChangeCheck.close(a);
                check("the same world once more, undisturbed" + same(want, first, a), same.isEmpty());
            }

            if (args.length < 2 || Boolean.getBoolean("closing.late")) {
                Path[] w = {tmp.resolve("without"), tmp.resolve("late")};
                String did = "";
                for (Path a : w) {
                    WorldChangeCheck.open(a, A);
                    did = known(a == w[1]);
                    WorldChangeCheck.close(a);
                }
                check("who was let go before he began writes nothing down (" + did + ")" + same(WorldChangeCheck.files(w[0]), w[0], w[1]), same.isEmpty());
                neighbour(tmp, A, stands);
            }

            int tried = 0;
            for (int kind : args.length > 1 ? Arrays.stream(args[1].split(",")).mapToInt(Integer::parseInt).toArray() : IntStream.range(0, 12).toArray()) {
                Path x = tmp.resolve("count" + kind + "_" + ++tried);
                WorldChangeCheck.open(x, A);
                WorldChangeCheck.Work one = WorldChangeCheck.one(kind);
                String[] whole = new String[1];
                Thread t = WorldChangeCheck.worker(() -> whole[0] = told(one, kind), -1);
                t.join();
                int last = WorldChangeCheck.steps;
                WorldChangeCheck.close(x);
                check(WorldChangeCheck.KINDS[kind] + ": undisturbed it reads ground " + last + " times and is told " + whole[0], last > 0 && whole[0].startsWith("all"));
                int times = Integer.getInteger("closing.times", 1);
                List<Integer> steps = new ArrayList<>(new TreeSet<>(Arrays.asList(1, (last + 2) / 3, (2 * last + 2) / 3, last)));
                if (kind == 2 || kind == 4 || kind == 11) steps.add(-(last + 1) / 2);   // (in the middle, and he is refused nothing afterwards but the list)
                for (int step : steps) for (int time = 1; time <= times; time++) {
                    final int at = Math.abs(step);
                    if (Integer.getInteger("closing.at", step) != step) continue;
                    boolean ahead = step == 1 || step == last && last < 3;   // the first of them works ahead of time, not for a chunk
                    Path a = tmp.resolve("a" + kind + "_" + step + "_" + tried + (times > 1 ? "_" + time : ""));
                    WorldChangeCheck.open(a, A);
                    WorldChangeCheck.Work w = WorldChangeCheck.one(kind);
                    LocalTerrainProvider.Behind[] b = new LocalTerrainProvider.Behind[1];
                    CountDownLatch begin = new CountDownLatch(1);
                    t = WorldChangeCheck.worker(() -> {
                        begin.await();
                        try {
                            if (ahead) work(w);
                            else LocalTerrainProvider.forWorld(() -> work(w));
                        } catch (LocalTerrainProvider.Unwanted | java.util.concurrent.CancellationException e) {
                            // let go
                        } finally {
                            if (b[0] != null) b[0].close();
                        }
                    }, at);
                    if (ahead) b[0] = LocalTerrainProvider.Behind.open(t);
                    begin.countDown();
                    boolean there = WorldChangeCheck.held.await(120, TimeUnit.SECONDS);
                    String[] got = new String[1];
                    Thread second = new Thread(() -> got[0] = told(w, kind), "finishes a chunk");
                    second.start();
                    second.join(300);   // (it stands behind the first now, where what they need is shared)
                    boolean waited = second.isAlive();
                    atHand = step < 0;
                    LocalTerrainProvider.Behind.drop();
                    LocalTerrainProvider.dropWorld();
                    WorldChangeCheck.go.countDown();
                    t.join(120_000);
                    second.join(120_000);
                    String how = WorldChangeCheck.KINDS[kind] + ", " + (ahead ? "made ahead of time" : "for a chunk not begun") + ", let go at step " + at + " of " + last + (atHand ? ", the ground at hand" : "");
                    atHand = false;
                    check(how + ": the second " + (waited ? "waited and" : "did not wait and") + " was told " + got[0], there && !t.isAlive() && !second.isAlive() && whole[0].equals(got[0]));
                    // (the rest of the closing, and the next opening)
                    WorldChangeCheck.close(a);
                    if (kind == 11) check(how + ": the plan that was handed on stands in the world's book", Files.readString(a.resolve("book.txt")).contains("id=" + port.id()));
                    world(LocalTerrainProvider.Wish.withTiles());
                    WorldChangeCheck.open(a, A);
                    WorldChangeCheck.all();
                    WorldChangeCheck.close(a);
                    check(how + ": and opened again the world is as if never disturbed" + same(want, first, a), same.isEmpty());
                }
            }
        } finally {
            SettlementIndex.close();
            TownMap.open(null);
            try (Stream<Path> s = Files.walk(tmp)) {
                for (Path p : s.sorted(Comparator.reverseOrder()).toList()) Files.delete(p);
            }
        }
        System.out.printf("%s, %.0f s%n", bad == 0 ? "ALL PASS" : bad + " FAILED", (System.nanoTime() - t0) / 1e9);
        System.exit(bad == 0 ? 0 : 1);
    }

    private ClosingWorkCheck() {
    }
}
