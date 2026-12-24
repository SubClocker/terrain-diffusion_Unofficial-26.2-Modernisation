package com.github.xandergos.terraindiffusionmc.village;

import com.github.xandergos.terraindiffusionmc.world.ContinentSize;
import com.github.xandergos.terraindiffusionmc.world.WorldPlanet;
import com.mojang.serialization.JsonOps;
import io.netty.buffer.Unpooled;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtOps;
import net.minecraft.network.FriendlyByteBuf;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Random;
import java.util.Set;
import java.util.UUID;

/**
 * Self-checking test (run its main with a game folder): the book of the settlements of a world, without a game. Who discovers what, across the
 * seam of a planet too, what is kept with the world, a town that grows, a place only heard of, and the time it takes with
 * 20 players.
 */
public class SettlementBookCheck {
    private static int bad;

    private static void check(String what, boolean ok) {
        System.out.println((ok ? "PASS " : "FAIL ") + what);
        if (!ok) bad++;
    }

    private static SettlementBook.Place place(long id, int x, int z, int buildings, int core, int radius, int version) {
        return new SettlementBook.Place(id, buildings == 0 ? "" : "Place " + id, x, z, buildings, core, radius, Livelihood.HERDING, SiteKind.CONFLUENCE, SettlementBook.RIVER, version);
    }

    private static List<Long> ids(List<SettlementBook.Place> l) {
        return l.stream().map(SettlementBook.Place::id).sorted().toList();
    }

    /** As the threads that make chunks do it. */
    private static void write(SettlementBook b, SettlementBook.Place... l) {
        for (SettlementBook.Place p : l) b.write(p);
        b.take();
    }

    public static void main(String[] args) throws Exception {
        SettlementListCheck.game(java.nio.file.Path.of(args[0]));   // (the lights on the coast ask for the world's settings)
        UUID ann = new UUID(1, 2), bob = new UUID(3, 4);
        SettlementBook b = new SettlementBook();
        write(b, place(1, 0, 0, 40, 100, 220, 5), place(2, 300, 0, 3, 20, 25, 1), place(3, 0, 500, 0, 0, 0, 1), place(4, -1500, -1500, 12, 60, 130, 1));
        check("away from everything nothing is found", b.visit(ann, 5000, 5000).isEmpty());
        check("at the edge of the fields the town is", ids(b.visit(ann, -219, 0)).equals(List.of(1L)));
        check("once only", b.visit(ann, -219, 0).isEmpty());
        check("a hamlet at 52 blocks, not at 53", b.visit(ann, 354, 0).isEmpty() && ids(b.visit(ann, 352, 0)).equals(List.of(2L)));
        check("where nothing stands nothing is found", b.visit(ann, 0, 500).isEmpty());
        check("in the next square", ids(b.visit(ann, -1400, -1450)).equals(List.of(4L)));
        check("the other player knows nothing of it", b.knownTo(bob).isEmpty() && b.knownTo(ann).equals(Set.of(1L, 2L, 4L)));
        check("and finds the same place anew", ids(b.visit(bob, 0, 0)).equals(List.of(1L)));

        check("heard of a place nobody has built", b.reveal(bob, place(9, 9000, 0, 20, 70, 150, 0)) && !b.reveal(bob, place(9, 9000, 0, 20, 70, 150, 0)) && b.knownTo(bob).contains(9L));
        write(b, place(9, 9100, 40, 22, 75, 160, 1));
        check("it is built elsewhere: that counts, and it is discovered already", b.visit(bob, 9100, 190).isEmpty() && ids(b.visit(ann, 9100, 190)).equals(List.of(9L)));
        write(b, place(1, 0, 0, 44, 110, 260, 9));
        check("a town that has grown is found further out", ids(b.visit(new UUID(5, 6), -255, 0)).equals(List.of(1L)));
        var open = SettlementBook.class.getDeclaredField("open");
        open.setAccessible(true);
        open.set(null, b);
        write(b, place(2, 300, 0, 0, 0, 0, 1), place(4, -1500, -1500, 9, 50, 110, 1));
        check("a place that stands stays though a later plan of it fails, and follows one that does not", b.placesKnownTo(ann).contains(place(2, 300, 0, 3, 20, 25, 1)) && b.placesKnownTo(ann).contains(place(4, -1500, -1500, 9, 50, 110, 1)));
        b.reveal(bob, place(10, 20000, 0, 8, 30, 60, 0));
        write(b, place(10, 20000, 0, 0, 0, 0, 1));
        check("one that was only heard of goes when nothing comes of it", ids(b.placesKnownTo(bob)).equals(List.of(1L, 9L)));
        open.set(null, null);

        b.setShowAll(false);
        var saved = SettlementBook.CODEC.encodeStart(JsonOps.INSTANCE, b).getOrThrow();
        SettlementBook c = SettlementBook.CODEC.parse(JsonOps.INSTANCE, saved).getOrThrow();
        check("kept with the world: who knows what, and the option", c.knownTo(ann).equals(b.knownTo(ann)) && c.knownTo(bob).equals(b.knownTo(bob)) && !c.showAll());
        check("kept with the world: the places", c.visit(ann, 0, 0).isEmpty() && c.visit(new UUID(7, 8), 0, 0).equals(List.of(place(1, 0, 0, 44, 110, 260, 9))));
        check("the book of a new world: empty, the explorer shows all", SettlementBook.CODEC.parse(JsonOps.INSTANCE, new com.google.gson.JsonObject()).getOrThrow().showAll());

        // the form it is saved in
        var tag = SettlementBook.CODEC.encodeStart(NbtOps.INSTANCE, b).getOrThrow();
        SettlementBook again = SettlementBook.CODEC.parse(NbtOps.INSTANCE, tag).getOrThrow();
        check("the same in the game's own form", again.placesKnownTo(ann).stream().collect(java.util.stream.Collectors.toSet()).equals(new HashSet<>(b.placesKnownTo(ann))) && !again.showAll());
        CompoundTag torn = (CompoundTag) tag.copy();
        byte[] bytes = torn.getByteArray("places").orElseThrow();
        torn.putByteArray("places", java.util.Arrays.copyOf(bytes, bytes.length / 2));
        again = SettlementBook.CODEC.parse(NbtOps.INSTANCE, torn).getOrThrow();
        check("places cut short are left out, who knows what stays", again.placesKnownTo(ann).isEmpty() && again.knownTo(ann).equals(b.knownTo(ann)));
        bytes[0] = 99;
        torn.putByteArray("places", bytes);
        check("and so are those of another version", SettlementBook.CODEC.parse(NbtOps.INSTANCE, torn).getOrThrow().placesKnownTo(ann).isEmpty());

        // what a client is told
        check("the client is told of what its player knows and what stands", ids(b.placesKnownTo(ann)).equals(List.of(1L, 2L, 4L, 9L)) && b.placesKnownTo(new UUID(9, 9)).isEmpty());
        List<SettlementBook.Place> many = new ArrayList<>(b.placesKnownTo(ann));
        for (int k = 100; k < 1300; k++) many.add(place(-k, k * 1000, -k * 1000, k % 100, k, 2 * k, k));
        List<SettlementBook.Place> back = new ArrayList<>();
        int firsts = 0, most = 0;
        for (SettlementsPayload p : SettlementsPayload.whole(many)) {
            FriendlyByteBuf buf = new FriendlyByteBuf(Unpooled.buffer());
            SettlementsPayload.CODEC.encode(buf, p);
            most = Math.max(most, buf.readableBytes());
            SettlementsPayload q = SettlementsPayload.CODEC.decode(buf);
            if (q.first()) firsts++;
            back.addAll(q.places());
        }
        check("the packets bring it over unchanged (the largest " + most / 1024 + " KB)", back.equals(many) && firsts == 1 && most < 64 * 1024);
        List<Sights.Seen> sights = new ArrayList<>(), over = new ArrayList<>();
        for (int k = 0; k < 1100; k++)
            sights.add(new Sights.Seen(k * 7919L << 20 ^ 1L << 62, Sights.Kind.values()[k % 4], 900 - k * 31, k * 17 - 5000, k % 6, k % 5 == 0,
                    k % 4 == 3 ? null : new CoastLights.Lamp(CoastLights.Colour.values()[k % CoastLights.Colour.values().length], k % 22, k % 4, k % 21), k % 7 == 0 ? "" : "Drisi " + k, k % 3 == 0 ? "" : "Köln " + k));
        int first = 0;
        for (SightsPayload p : SightsPayload.whole(sights)) {
            FriendlyByteBuf buf = new FriendlyByteBuf(Unpooled.buffer());
            SightsPayload.CODEC.encode(buf, p);
            SightsPayload q = SightsPayload.CODEC.decode(buf);
            if (q.first()) first++;
            over.addAll(q.sights());
            if (buf.isReadable()) over.clear();
        }
        check("so do those of the lights and monasteries", over.equals(sights) && first == 1 && SightsPayload.whole(List.of()).size() == 1);
        check("a player who knows nothing gets one empty packet", SettlementsPayload.whole(List.of()).size() == 1);

        WorldPlanet.set(WorldPlanet.V1, ContinentSize.EARTH, 8);
        check("(a planet)", WorldPlanet.active());
        int half = WorldPlanet.periodBlocks() / 2;
        SettlementBook p = new SettlementBook();
        write(p, place(1, half - 40, 1000, 40, 100, 220, 1), place(2, -half + 30, -2000, 40, 100, 220, 1));
        check("across the seam, eastwards", ids(p.visit(ann, -half + 100, 1000)).equals(List.of(1L)));
        check("across the seam, westwards", ids(p.visit(ann, half - 100, -2000)).equals(List.of(2L)));
        check("the nearest a player knows, across the seam", p.nearestKnown(ann, -half + 100, 1000).id() == 1 && p.nearestKnown(ann, -half + 100, -1900).id() == 2 && p.nearestKnown(bob, 0, 0) == null);
        check("and where it is from there", half - 40 + SettlementBook.turns(half - 40, -half + 100) == -half - 40 && SettlementBook.turns(half - 40, half - 500) == 0);
        check("not from further away", p.visit(bob, -half + 200, 1000).isEmpty());

        // 20 players, 20,000 places on 400 x 400 km of their planet; the same answer as looking at every place
        Random r = new Random(5);
        SettlementBook big = new SettlementBook();
        List<SettlementBook.Place> all = new ArrayList<>();
        int side = 107_000;
        for (int k = 0; k < 20_000; k++) {
            int core = 20 + r.nextInt(150);
            all.add(place(k, r.nextInt(side), r.nextInt(side), 3 + r.nextInt(90), core, core * 2, 1));
        }
        write(big, all.toArray(new SettlementBook.Place[0]));
        UUID[] who = new UUID[20];
        double[][] at = new double[20][];
        List<Set<Long>> right = new ArrayList<>();
        for (int k = 0; k < 20; k++) {
            who[k] = new UUID(k, 77);
            at[k] = new double[]{r.nextInt(side), r.nextInt(side), r.nextDouble() * 7};
            right.add(new HashSet<>());
        }
        int rounds = 4000;   // each a look at all 20, a step of 25 blocks apart
        java.lang.management.ThreadMXBean cpu = java.lang.management.ManagementFactory.getThreadMXBean();
        long longest = 0;
        long[] took = new long[rounds / 2];
        for (int n = 0; n < rounds; n++) {
            long t0 = System.nanoTime(), c0 = cpu.getCurrentThreadCpuTime();
            for (int k = 0; k < 20; k++) big.visit(who[k], at[k][0], at[k][1]);
            long d = System.nanoTime() - t0, own = cpu.getCurrentThreadCpuTime() - c0;
            if (n >= rounds / 2) {
                took[n - rounds / 2] = own;   // (the clock on the wall also counts what else the machine is doing)
                longest = Math.max(longest, d);
            }
            for (int k = 0; k < 20; k++) {
                if (n % 40 == 0) for (SettlementBook.Place q : all)
                    if (Math.hypot(q.x() - Math.floor(at[k][0]), q.z() - Math.floor(at[k][1])) <= Math.max(q.core() + 32, q.radius())) right.get(k).add(q.id());
                at[k][0] += 25 * Math.cos(at[k][2]);
                at[k][1] += 25 * Math.sin(at[k][2]);
            }
        }
        boolean same = true;
        int found = 0;
        for (int k = 0; k < 20; k++) {
            same &= big.knownTo(who[k]).containsAll(right.get(k));
            found += big.knownTo(who[k]).size();
        }
        check("20 players walking: nothing near them is missed (" + found + " discoveries)", same && found > 200);
        // on a busy machine the same work takes the processor up to three times as long: what others leave in its memory has to be read again. So the calmest tenth counts
        java.util.Arrays.sort(took);
        double each = took[took.length / 10] / 1000.0;
        System.out.printf("20,000 places: one look at 20 players takes %.1f us of the processor when it is not disturbed, %.1f us on average here, %.0f us at most on the clock; one in 3 s%n", each, java.util.Arrays.stream(took).average().orElseThrow() / 1000, longest / 1000.0);
        check("that is less than a thousandth of a tick", each < 50);
        System.out.printf("20,000 places and %d discoveries are saved as %d KB%n", found, SettlementBook.CODEC.encodeStart(NbtOps.INSTANCE, big).getOrThrow().sizeInBytes() / 1024);
        System.out.println(bad == 0 ? "all passed" : bad + " failed");
        System.exit(bad == 0 ? 0 : 1);
    }
}
