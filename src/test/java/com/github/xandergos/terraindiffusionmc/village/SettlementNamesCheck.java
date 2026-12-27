package com.github.xandergos.terraindiffusionmc.village;

import com.github.xandergos.terraindiffusionmc.client.map.KnownSettlements;
import com.github.xandergos.terraindiffusionmc.world.WorldScaleManager;
import io.netty.buffer.Unpooled;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.Supplier;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.contents.TranslatableContents;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;

/**
 * Self-checking test of the names (run its main, with a folder to play in and, if not five, the number of towns): one place has one name, wherever it is written and
 * whatever becomes of it. On the made-up hills of {@link MonasteriesCheck} it asks for the name of every settlement as the
 * commands, the signposts and the explorer have it from the list, as the plan of the village has it from where it stands,
 * and after it has grown; for some towns it plans the houses and the roads and reads their signs, and what the
 * book of the world, the messages to the players (from which come "Discovered: ..." and JourneyMap's labels) and
 * the explorer's search say. The same for monasteries.
 */
public class SettlementNamesCheck {
    private static final int SCALE = 8, R = 32768, TOWNS = 5;
    private static int bad;

    private static void check(String what, boolean ok) {
        System.out.println((ok ? "PASS " : "FAIL ") + what);
        if (!ok) bad++;
    }

    /** The ground for the builders, of which only the texts of the signs are kept. */
    private static final class Signs implements BlockSink {
        final List<String[]> read = new ArrayList<>();
        private final Map<Long, BlockState> put = new java.util.HashMap<>();
        private int cx, cz;

        private static long key(int x, int y, int z) {
            return net.minecraft.core.BlockPos.asLong(x, y, z);
        }

        @Override
        public boolean writable(int x, int z) {
            return x >> 4 == cx && z >> 4 == cz;
        }

        @Override
        public BlockState get(int x, int y, int z) {
            BlockState b = put.get(key(x, y, z));
            return b != null ? b : (y < surface(x, z) ? Blocks.STONE : Blocks.AIR).defaultBlockState();
        }

        @Override
        public void set(int x, int y, int z, BlockState state) {
            if (writable(x, z)) put.put(key(x, y, z), state);
        }

        @Override
        public int surface(int x, int z) {
            return MonasteryStandCheck.height(x, z) + 1;
        }

        @Override
        public int waterSurface(int x, int z) {
            return Integer.MIN_VALUE;
        }

        @Override
        public int minY() {
            return -512;
        }

        @Override
        public int maxY() {
            return 2000;
        }

        @Override
        public void spawnVillager(double x, double y, double z, String profession) {
        }

        @Override
        public void sign(int x, int y, int z, BlockState state, String[] lines) {
            if (writable(x, z)) read.add(lines);
        }
    }

    /** The names with an arrow to them on the signs, and those over a distance (milestones). */
    private static Set<String> pointed(List<String[]> signs) {
        Set<String> l = new HashSet<>();
        for (String[] t : signs)
            for (int i = 0; i < t.length; i++) {
                String s = t[i] == null ? "" : t[i].trim(), a = s.replaceAll("[\u2190-\u2193]", "").trim();
                if (!a.isEmpty() && (!a.equals(s) || i + 1 < t.length && t[i + 1] != null && t[i + 1].matches("[0-9.]+ k?m"))) l.add(a);
            }
        return l;
    }

    private static Map<String, String> words() throws Exception {
        try (var in = SettlementNamesCheck.class.getResourceAsStream("/assets/terrain-diffusion-mc/lang/en_us.json")) {
            Map<String, String> m = new java.util.HashMap<>();
            com.google.gson.JsonParser.parseReader(new java.io.InputStreamReader(in, java.nio.charset.StandardCharsets.UTF_8)).getAsJsonObject().entrySet().forEach(e -> m.put(e.getKey(), e.getValue().getAsString()));
            return m;
        }
    }

    /** A text of ours as a player reads it. */
    private static String said(Component c, Map<String, String> words) {
        if (!(c.getContents() instanceof TranslatableContents t)) return c.getString();
        return String.format(words.getOrDefault(t.getKey(), "no words for " + t.getKey()), java.util.Arrays.stream(t.getArgs()).map(a -> a instanceof Component q ? said(q, words) : a).toArray());
    }

    private static SettlementIndex.Settlement grown(SettlementIndex.Settlement s, int houses) {
        return new SettlementIndex.Settlement(s.id(), s.x() + 700, s.z() - 900, s.livelihood(), s.kind(), s.waterX(), s.waterZ(), houses, s.suitability(), 2 * s.coreRadius(), 2 * s.radius(), s.seed(), s.guessX(), s.guessZ(), s.world());
    }

    /** So many monasteries in ruins that stand, the nearest to the middle: they are few. */
    static List<Monasteries.Monastery> ruins(int most) {
        List<Monasteries.Monastery> l = new ArrayList<>();
        for (int d = 0; d < 9 && l.size() < most; d++)
            for (int i = -d - 1; i <= d; i++) for (int j = -d - 1; j <= d; j++) {
                if (l.size() >= most || Math.max(Math.abs(2 * i + 1), Math.abs(2 * j + 1)) != 2 * d + 1) continue;
                for (Monasteries.Monastery m : Monasteries.in(j * R, i * R, j * R + R, i * R + R)) if (m.ruin() && Monasteries.onGround(m) != null) l.add(m);
            }
        return l;
    }

    /** Places without their names, in one order. */
    private static List<String> unnamed(List<SettlementBook.Place> l) {
        return l.stream().map(p -> new SettlementBook.Place(p.id(), "", p.x(), p.z(), p.buildings(), p.core(), p.radius(), p.lives(), p.site(), p.marks(), p.version()).toString()).sorted().toList();
    }

    @SuppressWarnings("unchecked")
    public static void main(String[] args) throws Exception {
        SettlementListCheck.game(Path.of(args[0]));
        SettlementListCheck.blocks();
        Field f = WorldScaleManager.class.getDeclaredField("currentScale");
        f.setAccessible(true);
        f.set(null, SCALE);
        MonasteriesCheck.world();
        SettlementIndex.open(null, null);
        Terrain.source = (x, z, T) -> LightStandCheck.tile(MonasteryStandCheck::height, x, z, T);
        Country.source = (x, z) -> LightStandCheck.sheet(MonasteryStandCheck::height, x, z);
        Trades.rock = (x, z) -> y -> Blocks.STONE.defaultBlockState();

        // the explorer asks for a place as somebody does who knows them all
        Class<?> explorer = Class.forName("com.github.xandergos.terraindiffusionmc.explorer.ExplorerSettlements"), what = Class.forName(explorer.getName() + "$What"), eye = Class.forName(explorer.getName() + "$Eyes");
        Field k = explorer.getDeclaredField("worldKey");
        k.setAccessible(true);
        k.set(null, (Supplier<String>) () -> "names");
        Method json = explorer.getDeclaredMethod("json", SettlementIndex.Settlement.class), id = explorer.getDeclaredMethod("id", SettlementIndex.Settlement.class);
        Method search = explorer.getDeclaredMethod("search", double.class, double.class, double.class, int.class, String.class, what, boolean.class, int.class, long.class, String.class, eye);
        json.setAccessible(true);
        id.setAccessible(true);
        search.setAccessible(true);
        Constructor<?> eyes = eye.getDeclaredConstructor(boolean.class, Set.class, Set.class, String.class);
        eyes.setAccessible(true);

        List<SettlementIndex.Placed> list = SettlementIndex.in(-R, -R, R, R);
        Map<Long, String> names = new TreeMap<>();
        Set<String> all = new HashSet<>();
        int none = 0, moved = 0, grown = 0, shown = 0, large = 0, odd = 0;
        for (SettlementIndex.Placed p : list) {
            String n = SettlementNames.of(p.s());
            names.put(p.s().id(), n);
            all.add(n);
            if (n.length() < 3 || n.length() > 12) odd++;
            SettlementIndex.Placed q = SettlementIndex.onGround(p);
            if (q == null) none++;
            else if (!SettlementNames.of(q.s()).equals(n)) moved++;
            for (int houses : new int[]{3, 21, 22, 60, 400}) if (!SettlementNames.of(grown(p.s(), houses)).equals(n)) {
                grown++;
                break;
            }
            if (!n.equals(((Map<String, Object>) json.invoke(null, p.s())).get("name"))) shown++;
            if (n.length() == 12) large++;
        }
        System.out.println(list.size() + " settlements, " + none + " find no place; " + all.size() + " different names, " + large + " of 12 letters: " + names.values().stream().limit(24).toList());
        check("the list and the finished ground: " + moved + " of " + (list.size() - none) + " settlements have two names", moved == 0 && list.size() > 100);
        check("grown or shrunk, and moved: " + grown + " have another one", grown == 0);
        check("the explorer's page: " + shown + " have another one", shown == 0);
        check("names have 3 to 12 letters, " + odd + " not, and most are told apart", odd == 0 && all.size() > 0.8 * list.size());

        for (Monasteries.Monastery m : Monasteries.in(-2 * R, -2 * R, 2 * R, 2 * R)) names.put(MonasteryRoads.end(m).id(), SettlementNames.of(MonasteryRoads.end(m)));
        for (SettlementIndex.Placed p : SettlementIndex.in(-2 * R, -2 * R, 2 * R, 2 * R)) names.put(p.s().id(), SettlementNames.of(p.s()));
        for (SettlementIndex.Placed p : list) for (RoadNetwork.PlacedLink l : RoadNetwork.linksOf(p.s())) if (CastleRoads.is(l.l().b)) names.put(l.l().b.id(), SettlementNames.of(l.l().b));
        Set<String> known = new HashSet<>(names.values());
        known.add("Castle");   // (what a signpost on the land of a town says of its castle)
        SettlementBook book = new SettlementBook();
        int towns = 0, plan = 0, noted = 0, told = 0, board = 0, posts = 0, wrong = 0, found = 0, ways = 0;
        long end = System.nanoTime() + 90_000_000_000L;
        final int most = args.length > 1 ? Integer.parseInt(args[1]) : TOWNS;   // (0: without the towns, which take long to plan)
        for (SettlementIndex.Placed p : list) {
            if (towns == most || System.nanoTime() > end) break;
            if (p.shiftX() != 0 || p.s().buildings() < 15 || p.s().buildings() > 40) continue;
            SettlementIndex.Placed q = SettlementIndex.onGround(p);
            SettlementPlan s = q == null ? null : SettlementPlanner.plan(q.s());
            if (s == null || s.rejected) continue;
            towns++;
            String n = names.get(p.s().id());
            if (!n.equals(s.name)) plan++;
            // the book, and the message to a player as it arrives
            book.note(s);
            SettlementBook.Place b = book.take().stream().filter(o -> o.id() == p.s().id()).findFirst().orElse(null);
            if (b == null || !n.equals(b.name())) noted++;
            else {
                FriendlyByteBuf buf = new FriendlyByteBuf(Unpooled.buffer());
                SettlementsPayload.CODEC.encode(buf, new SettlementsPayload(false, true, List.of(b)));
                if (!SettlementsPayload.CODEC.decode(buf).places().get(0).name().equals(n)) told++;
            }
            // what the signs say, in the village and along the roads round it
            Signs w = new Signs();
            for (w.cz = s.gz0 >> 4; w.cz <= s.gz0 + s.gh >> 4; w.cz++) for (w.cx = s.gx0 >> 4; w.cx <= s.gx0 + s.gw >> 4; w.cx++) SettlementPlacer.draw(s, w, w.cx, w.cz);
            if (w.read.stream().noneMatch(t -> List.of(t).contains(n))) board++;
            int T = Terrain.size(), tx = Math.floorDiv(s.centreX, T) * T, tz = Math.floorDiv(s.centreZ, T) * T;
            for (int[] o : new int[][]{{0, 0}, {T, 0}, {-T, 0}, {0, T}, {0, -T}}) {
                RoadTile r = RoadTile.tile(tx + o[0], tz + o[1]);
                for (w.cz = tz + o[1] >> 4; w.cz < tz + o[1] + T >> 4; w.cz++) for (w.cx = tx + o[0] >> 4; w.cx < tx + o[0] + T >> 4; w.cx++) r.draw(w, w.cx, w.cz);
            }
            Set<String> to = pointed(w.read);
            posts += to.size();
            for (String t : to) if (!known.contains(t)) {
                wrong++;
                System.out.println("     nobody is called " + t + ", on a sign near " + n + " at " + s.centreX + " " + s.centreZ);
            }
            // every road that leaves it by a street names where it goes
            for (RoadNetwork.PlacedLink l : RoadNetwork.linksOf(p.s())) if (to.contains(SettlementNames.sign(l.l().other(p.s())))) ways++;
            Object one = eyes.newInstance(false, Set.of(p.s().id()), Set.of(), null);
            Map<String, Object> got = (Map<String, Object>) search.invoke(null, (double) s.centreX, (double) s.centreZ, 5000.0, 0, " " + n.toUpperCase(java.util.Locale.ROOT), null, false, 10, 2000L, null, one);
            List<Map<String, Object>> places = (List<Map<String, Object>>) got.get("places");
            if (places.size() == 1 && places.get(0).get("id").equals(id.invoke(null, p.s())) && n.equals(places.get(0).get("name"))) found++;
        }
        if (most > 0) {
            check("of " + towns + " towns " + plan + " have another name in their plan, " + noted + " in the book of the world, " + told + " in the message to the players", towns > 0 && plan + noted + told == 0);
            check(board + " of them have no board with their own name", board == 0);
            check(posts + " names with an arrow or a distance on signs in them and along the roads, " + ways + " of the towns' own neighbours; " + wrong + " are nobody's", posts > 0 && ways > 0 && wrong == 0);
            check("the explorer finds " + found + " of them by the name", found == towns);
        }

        // a world from before the names hung on the place alone
        SettlementBook old = new SettlementBook();
        int was = 0;
        for (SettlementIndex.Placed p : list) if (was < 50 && p.shiftX() == 0) {
            old.write(new SettlementBook.Place(p.s().id(), was % 7 == 6 ? "" : "Before " + was, p.x(), p.s().z(), was % 7 == 6 ? 0 : 9, 40, 90, p.s().livelihood(), p.s().kind(), 0, 3));
            was++;
        }
        old.take();
        java.util.UUID ann = new java.util.UUID(1, 2), bob = new java.util.UUID(3, 4);
        for (SettlementIndex.Placed p : list) old.visit(ann, p.x(), p.s().z());
        old.visit(bob, list.get(0).x(), list.get(0).s().z());
        List<SettlementBook.Place> before = old.placesKnownTo(ann), his = old.placesKnownTo(bob);
        old.setDirty(false);
        old.rename();
        List<SettlementBook.Place> now = old.placesKnownTo(ann);
        check("the book of an older world: " + now.size() + " places known, all with the names of today", now.size() > 30 && old.isDirty() && now.stream().allMatch(p -> p.name().equals(SettlementNames.of(p.id()))));
        check("nothing else of them has changed, nor who knows them", unnamed(before).equals(unnamed(now)) && unnamed(his).equals(unnamed(old.placesKnownTo(bob))) && old.knownTo(ann).size() == now.size());
        var tag = SettlementBook.CODEC.encodeStart(net.minecraft.nbt.NbtOps.INSTANCE, old).getOrThrow();
        SettlementBook again = SettlementBook.CODEC.parse(net.minecraft.nbt.NbtOps.INSTANCE, tag).getOrThrow();
        again.rename();
        check("opened a second time it finds nothing to change", !again.isDirty() && Set.copyOf(again.placesKnownTo(ann)).equals(Set.copyOf(now)) && again.knownTo(bob).equals(old.knownTo(bob)));

        int boards = 0, other = 0;
        for (Monasteries.Monastery m : Monasteries.in(-R, -R, R, R)) {
            if (boards >= 4 || m.ruin()) continue;
            Monasteries.Site s = Monasteries.onGround(m);
            if (s == null) continue;
            Signs w = new Signs();
            int far = s.radius() + LoneStand.ROUND + 16;
            for (w.cz = s.z() - far >> 4; w.cz <= s.z() + far >> 4; w.cz++) for (w.cx = s.x() - far >> 4; w.cx <= s.x() + far >> 4; w.cx++) MonasteryStand.draw(MonasteryStand.near(w.cx, w.cz), w, w.cx, w.cz);
            String n = names.get(MonasteryRoads.end(m).id());
            List<String[]> t = w.read.stream().filter(q -> q.length > 2 && q[2] != null && q[2].matches("Hermitage|Monastery|Abbey")).toList();
            if (t.isEmpty()) System.out.println("     no board at the monastery at " + s.x() + " " + s.z());
            else if (t.size() == 1 && n.equals(t.get(0)[1])) boards++;
            else other++;
        }
        check(boards + " monasteries have a board with the name their signposts give, " + other + " another", boards > 1 && other == 0);
        // monasteries on the maps and in the messages, ruins too: what the signposts to them say
        Method card = explorer.getDeclaredMethod("json", long.class, eye);
        card.setAccessible(true);
        Object house = java.util.Arrays.stream(what.getEnumConstants()).filter(o -> o.toString().equals("MONASTERY")).findFirst().orElseThrow();
        Map<String, String> words = words();
        int maps = 0, ruins = 0, signed = 0, crowded = 0, asked = 0, cards = 0, labels = 0, searched = 0;
        List<Monasteries.Monastery> some = new ArrayList<>(Monasteries.in(-2 * R, -2 * R, 2 * R, 2 * R).stream().filter(m -> !m.ruin()).toList());
        some.addAll(ruins(2));
        for (Monasteries.Monastery m : some) {
            if (!m.ruin() && maps >= 6) continue;
            Monasteries.Site s = Monasteries.onGround(m);
            if (s == null) continue;
            maps++;
            if (m.ruin()) ruins++;
            String n = SettlementNames.of(MonasteryRoads.end(m)), kind = s.gate().size() == 0 ? "Hermitage" : s.gate().size() < 4 ? "Monastery" : "Abbey", whole = (m.ruin() ? "Ruins of " : "") + n + " " + kind;
            long sight = Sights.id(m);
            Object one = eyes.newInstance(false, Set.of(), Set.of(sight), null);
            if (!n.equals(((Map<String, Object>) card.invoke(null, sight, one)).get("name"))) cards++;
            for (String t : new String[]{n, n.toLowerCase(java.util.Locale.ROOT) + " " + kind, "nobody"}) {
                List<Map<String, Object>> l = (List<Map<String, Object>>) ((Map<String, Object>) search.invoke(null, (double) s.x(), (double) s.z(), 5000.0, 0, t, house, false, 10, 2000L, null, one)).get("places");
                if (t.equals("nobody") ? !l.isEmpty() : l.size() != 1 || !n.equals(l.get(0).get("name"))) searched++;
            }
            // as it arrives at the player's: the label on JourneyMap's map and what "Discovered: ..." says
            FriendlyByteBuf buf = new FriendlyByteBuf(Unpooled.buffer());
            SightsPayload.CODEC.encode(buf, new SightsPayload(false, true, List.of(Sights.seen(sight, Set.of()))));
            Sights.Seen told1 = SightsPayload.CODEC.decode(buf).sights().get(0);
            if (!whole.equals(said(KnownSettlements.sign(told1), words)) || !whole.equals(said(KnownSettlements.name(told1), words))) {
                labels++;
                System.out.println("     " + whole + " is called " + said(KnownSettlements.sign(told1), words) + ", " + said(KnownSettlements.name(told1), words));
            }
            // the posts where its road begins: in the settlement, or where it leaves another road
            SettlementIndex.Placed from = MonasteryRoads.to(m), stands = from == null || asked >= 5 ? null : SettlementIndex.onGround(new SettlementIndex.Placed(from.s(), 0));
            if (stands == null || !s.road().reached()) continue;
            for (RoadNetwork.Link l : MonasteryRoads.of(from.s())) if (l.b.id() == MonasteryRoads.end(m).id()) {
                SettlementPlan t = SettlementPlanner.plan(stands.s());
                if (t == null || t.rejected) continue;
                asked++;
                Signs w = new Signs();
                for (w.cz = t.gz0 >> 4; w.cz <= t.gz0 + t.gh >> 4; w.cz++) for (w.cx = t.gx0 >> 4; w.cx <= t.gx0 + t.gw >> 4; w.cx++) SettlementPlacer.draw(t, w, w.cx, w.cz);
                int T = Terrain.size(), x = Math.floorDiv((int) l.pax, T) * T, z = Math.floorDiv((int) l.paz, T) * T;
                RoadTile r = RoadTile.tile(x, z);
                for (w.cz = z >> 4; w.cz < z + T >> 4; w.cz++) for (w.cx = x >> 4; w.cx < x + T >> 4; w.cx++) r.draw(w, w.cx, w.cz);
                int leave = RoadNetwork.linksOf(from.s()).size();
                if (pointed(w.read).contains(n)) signed++;
                else if (leave > 4) crowded++;   // (a post has room for four)
                else System.out.println("     no post in or by " + t.name + " at " + t.centreX + " " + t.centreZ + ", from where " + leave + " roads leave, points to " + whole + " at " + s.x() + " " + s.z() + "; they name " + pointed(w.read));
            }
        }
        check("of " + maps + " monasteries, " + ruins + " of them ruins, " + cards + " have another name on the explorer's card, " + searched + " searches by name go wrong, " + labels + " are called otherwise in JourneyMap or when they are discovered",
                maps > 3 && ruins > 0 && cards + searched + labels == 0);
        check("of " + asked + " settlements with a road to one " + signed + " have a post that points to it, " + crowded + " have more roads than a post has room for", signed > 1 && signed + crowded == asked);
        System.out.println(bad == 0 ? "all passed" : bad + " failed");
        System.exit(bad == 0 ? 0 : 1);
    }
}
