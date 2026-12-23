package com.github.xandergos.terraindiffusionmc.village;

import com.github.xandergos.terraindiffusionmc.village.building.BuildingCatalogue;
import com.github.xandergos.terraindiffusionmc.village.building.BuildingSite;
import com.github.xandergos.terraindiffusionmc.village.building.BuildingType;
import com.github.xandergos.terraindiffusionmc.world.HeightConverter;
import com.github.xandergos.terraindiffusionmc.world.WorldScaleManager;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.function.IntBinaryOperator;
import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;

/**
 * Self-checking test of the lights as they are built (run its main, with a folder to play in): on the made-up coast of
 * {@link CoastLightsCheck} each stands the same whatever order the chunks are made in, with its lamp where the map shows it,
 * on dry land or on the quay, and that of a port stays where it is when the port grows.
 */
public class LightStandCheck {
    private static final int SCALE = 8, R = 16 * 256 * SCALE;
    private static int bad;

    private static void check(String what, boolean ok) {
        System.out.println((ok ? "PASS " : "FAIL ") + what);
        if (!ok) bad++;
    }

    private static int height(int x, int z) {
        float m = CoastLightsCheck.ground((z + 0.5) / SCALE, (x + 0.5) / SCALE);
        return HeightConverter.seaLevel() + (int) Math.floor(m / (30f / SCALE) + (m > 0 ? 1 : 0));
    }

    static Terrain tile(int tx, int tz, int T) {
        return tile(LightStandCheck::height, tx, tz, T);
    }

    static Country.Sheet sheet(int x0, int z0) {
        return sheet(LightStandCheck::height, x0, z0);
    }

    /** A tile of made-up ground: grass and the sea. */
    static Terrain tile(IntBinaryOperator height, int tx, int tz, int T) {
        Terrain t = new Terrain(tx, tz, T, T);
        for (int i = 0; i < T * T; i++) {
            t.g[i] = (short) height.applyAsInt(tx + i % T, tz + i / T);
            t.biome[i] = 25;
            t.sea[i] = t.g[i] < HeightConverter.seaLevel();
            if (t.sea[i]) t.wy[i] = (short) HeightConverter.seaLevel();
        }
        return t;
    }

    static Country.Sheet sheet(IntBinaryOperator height, int x0, int z0) {
        Country.Sheet s = new Country.Sheet();
        int K = Country.K, C = Country.C;
        for (int o = 0; o < K * K; o++) {
            int x = x0 + o % K * C + C / 2, z = z0 + o / K * C + C / 2;
            s.g[o] = height.applyAsInt(x, z);
            s.steep[o] = (float) (Math.hypot(height.applyAsInt(x + 8, z) - height.applyAsInt(x - 8, z), height.applyAsInt(x, z + 8) - height.applyAsInt(x, z - 8)) / 16);
            s.water[o] = s.g[o] < HeightConverter.seaLevel() ? Country.OPEN : Country.DRY;
        }
        return s;
    }

    /** What the chunks have built, on ground that is stone, water and air. */
    static void delete(java.nio.file.Path dir) throws java.io.IOException {
        try (var l = java.nio.file.Files.walk(dir)) {
            for (java.nio.file.Path p : l.sorted(java.util.Comparator.reverseOrder()).toList()) java.nio.file.Files.delete(p);
        }
    }

    static final class Built implements BlockSink {
        final Map<Long, BlockState> put = new HashMap<>();
        private final IntBinaryOperator height;
        int cx, cz, outside;

        Built(IntBinaryOperator height) {
            this.height = height;
        }

        @Override public boolean writable(int x, int z) {
            return x >> 4 == cx && z >> 4 == cz;
        }

        @Override public BlockState get(int x, int y, int z) {
            if (!writable(x, z)) outside++;
            BlockState s = put.get(BlockPos.asLong(x, y, z));
            return s != null ? s : y < surface(x, z) ? Blocks.STONE.defaultBlockState() : y < HeightConverter.seaLevel() ? Blocks.WATER.defaultBlockState() : Blocks.AIR.defaultBlockState();
        }

        @Override public void set(int x, int y, int z, BlockState s) {
            if (writable(x, z)) put.put(BlockPos.asLong(x, y, z), s);
        }

        @Override public int surface(int x, int z) {
            return height.applyAsInt(x, z);
        }

        @Override public int waterSurface(int x, int z) {
            return surface(x, z) < HeightConverter.seaLevel() ? HeightConverter.seaLevel() : Integer.MIN_VALUE;
        }

        @Override public int minY() {
            return -2000;
        }

        @Override public int maxY() {
            return 2000;
        }

        @Override public void spawnVillager(double x, double y, double z, String p) {
        }
    }

    interface Drawer {
        void chunk(BlockSink sink, int cx, int cz);
    }

    static int drawn, broken;

    /** What a check says at its end about plans and drawings that broke off with an error. */
    static String broken() {
        return "broken off: " + broken + " of " + drawn + " chunks, " + LoneStand.BROKEN + " plans";
    }

    static boolean whole() {
        return broken == 0 && LoneStand.BROKEN.get() == 0;
    }

    /** Draws the chunks within r blocks of (x, z) in some order. */
    static Built draw(IntBinaryOperator height, int x, int z, int r, long order, Drawer d) {
        Built w = new Built(height);
        List<int[]> c = new ArrayList<>();
        for (int b = z - r >> 4; b <= z + r >> 4; b++) for (int a = x - r >> 4; a <= x + r >> 4; a++) c.add(new int[]{a, b});
        Collections.shuffle(c, new Random(order));
        for (int[] q : c) {
            w.cx = q[0];
            w.cz = q[1];
            drawn++;
            try {
                d.chunk(w, q[0], q[1]);
            } catch (RuntimeException e) {   // (the game goes on without the rest of the chunk and only writes it down)
                if (broken++ == 0) e.printStackTrace(System.out);
            }
        }
        return w;
    }

    /** The place of the lamp in a site: {x, y, z}. */
    private static int[] lamp(BuildingSite b) {
        for (int[] m : BuildingCatalogue.places(b)) if (m[3] == BuildingCatalogue.PLACE_LIGHT) return new int[]{b.worldX(m[0], m[2]), b.groundY() + m[1], b.worldZ(m[0], m[2])};
        return null;
    }

    private static boolean shines(Built w, int[] at) {
        int most = 0;
        for (int y = -2; y <= 3; y++)
            for (int z = -2; z <= 2; z++)
                for (int x = -2; x <= 2; x++) {
                    BlockState s = w.put.get(BlockPos.asLong(at[0] + x, at[1] + y, at[2] + z));
                    if (s != null) most = Math.max(most, s.getLightEmission());
                }
        return most == 15;
    }

    public static void main(String[] args) throws Exception {
        SettlementListCheck.game(Path.of(args[0]));
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
        java.lang.reflect.Field f = WorldScaleManager.class.getDeclaredField("currentScale");
        f.setAccessible(true);
        f.set(null, SCALE);
        CoastLightsCheck.world();
        SettlementIndex.open(null, null);
        Terrain.source = (x, z, T) -> tile(LightStandCheck::height, x, z, T);
        Country.source = (x, z) -> sheet(LightStandCheck::height, x, z);
        Trades.rock = (x, z) -> y -> Blocks.STONE.defaultBlockState();

        List<CoastLights.Light> heads = new ArrayList<>(), ports = new ArrayList<>();
        for (CoastLights.Light l : CoastLights.in(-R, -R, 2 * R, 2 * R)) (l.kind() == CoastLights.Kind.HARBOUR ? ports : heads).add(l);
        int n = 0, gone = 0, outside = 0, blocks = 0;
        boolean same = true, there = true, dry = true, map = true, clear = true, front = true;
        StringBuilder kinds = new StringBuilder();
        for (CoastLights.Light l : heads) {
            CoastLights.Site s = CoastLights.onGround(l);
            if (s == null) continue;
            Built a = null;
            List<BuildingSite> b = List.of();
            for (int o = 1; o < 3; o++) {
                LightStand.clear();
                Built w = draw(LightStandCheck::height, s.x(), s.z(), 130, o, (sink, cx, cz) -> LightStand.draw(LightStand.near(cx, cz), sink, cx, cz));
                if (a != null) same &= a.put.equals(w.put);
                a = w;
                outside += w.outside;
            }
            for (CoastLights.Alone q : LightStand.near(s.x() >> 4, s.z() >> 4)) if (q.site().light().equals(l)) b = LightStand.standing(q);
            s = CoastLights.peek(l);
            if (b.isEmpty()) {
                gone++;
                map &= s == null;
                continue;
            }
            n++;
            blocks += a.put.size();
            BuildingSite t = b.getFirst();
            kinds.append(' ').append(t.type()).append(b.size() > 1 ? "+landing" : "");
            int[] at = lamp(t);
            map &= s != null && at != null && Math.abs(at[0] - s.x()) <= 1 && Math.abs(at[2] - s.z()) <= 1;
            there &= at != null && shines(a, at);
            dry &= at != null && height(at[0], at[2]) > HeightConverter.seaLevel();
            clear &= LightStand.keepsOff(t.minX() + t.sizeX() / 2, t.minZ() + t.sizeZ() / 2, false) && LightStand.keepsOff(t.minX() - 2, t.minZ() - 2, true) && !LightStand.keepsOff(t.minX() - 2 * R, t.minZ(), true);
            front &= t.type() == switch (s.kind()) {
                case ROCK -> BuildingType.ROCK_LIGHT;
                case BEACON -> BuildingType.BEACON;
                default -> BuildingType.LIGHTHOUSE;
            };
        }
        check(n + " of " + heads.size() + " lights stand by themselves, " + gone + " found no room:" + kinds, n > 0.6 * heads.size());
        check("the same blocks in another order of the chunks, " + blocks / Math.max(1, n) + " each", same && blocks > 300 * n);
        check("no chunk looks into another, " + outside, outside == 0);
        check("on dry land", dry);
        check("with a lamp that gives full light", there);
        check("where the map shows it, and not on the map where there is none", map);
        check("each of the kind it is on the map", front);
        check("plants keep off, trees a little farther", clear);

        // the lights of ports: by the plan of the port
        n = gone = 0;
        boolean stays = true, quay = true;
        map = there = true;
        for (CoastLights.Light l : ports) {
            if (n + gone >= 6) break;
            SettlementIndex.Placed p = SettlementIndex.onGround(l.port());
            if (p == null) continue;
            SettlementPlanner.clearCache();
            SettlementPlan a = SettlementPlanner.plan(p.s());
            if (a.rejected) continue;
            CoastLights.Site s = CoastLights.peek(l);
            if (a.light == null) {
                gone++;
                map &= s == null;
                continue;
            }
            n++;
            int[] at = lamp(a.light);
            map &= s != null && at != null && at[0] == s.x() && at[2] == s.z();
            quay &= height(at[0], at[2]) < HeightConverter.seaLevel() && a.light.groundY() == HeightConverter.seaLevel() + 1;
            SettlementPlanner.clearCache();
            SettlementPlanner.size = q -> a.entries + 15;
            BuildingSite b = SettlementPlanner.plan(p.s()).light;
            SettlementPlanner.size = null;
            stays &= b != null && b.minX() == a.light.minX() && b.minZ() == a.light.minZ() && b.facing() == a.light.facing() && b.variant() == a.light.variant() && b.light() == a.light.light();
        }
        check(n + " of " + (n + gone) + " ports have room for their light", n > gone);
        check("a mole out in the water, as high as the quay", quay);
        check("and on the map where it stands", map);
        check("a light stays where it is when the port grows", stays);
        check(broken(), whole());
        System.out.println(bad == 0 ? "all passed" : bad + " failed");
        System.exit(bad == 0 ? 0 : 1);
    }
}
