package com.github.xandergos.terraindiffusionmc.village.building;

import com.github.xandergos.terraindiffusionmc.village.BlockSink;
import com.github.xandergos.terraindiffusionmc.village.Castles;
import com.github.xandergos.terraindiffusionmc.village.building.CastleLayout.Edge;
import com.github.xandergos.terraindiffusionmc.village.building.CastleLayout.Flight;
import com.github.xandergos.terraindiffusionmc.village.building.CastleLayout.Form;
import com.github.xandergos.terraindiffusionmc.village.building.CastleLayout.Gate;
import com.github.xandergos.terraindiffusionmc.village.building.CastleLayout.Head;
import com.github.xandergos.terraindiffusionmc.village.building.CastleLayout.House;
import com.github.xandergos.terraindiffusionmc.village.building.CastleLayout.Side;
import com.github.xandergos.terraindiffusionmc.village.building.CastleLayout.Tower;
import com.github.xandergos.terraindiffusionmc.village.building.CastleLayout.Use;
import com.github.xandergos.terraindiffusionmc.village.building.CastleLayout.Ward;
import com.github.xandergos.terraindiffusionmc.village.building.Frame.Box;
import com.github.xandergos.terraindiffusionmc.village.building.Frame.Face;
import net.minecraft.core.Direction;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static com.github.xandergos.terraindiffusionmc.village.building.Kit.B;
import static com.github.xandergos.terraindiffusionmc.village.building.Kit.bottom;
import static com.github.xandergos.terraindiffusionmc.village.building.Kit.facing;
import static com.github.xandergos.terraindiffusionmc.village.building.Kit.hanging;
import static com.github.xandergos.terraindiffusionmc.village.building.Kit.stair;
import static com.github.xandergos.terraindiffusionmc.village.building.Kit.top;

/**
 * Draws a castle as its {@link CastleLayout} has it at one stage: ground, walls, towers, gates, stairs, rooms, light.
 * The whole castle is drawn at once into one {@link Kit}, so that every part can look at the others; whoever keeps the
 * result hands it out chunk by chunk.
 */
public final class Castle {
    private static final BlockState AIR = Frame.AIR;

    private final CastleLayout l;
    private final int x0, z0;
    /** World level of row 0 of the drawing. */
    private final int base;

    private Castle(CastleLayout l, int x0, int z0) {
        this.l = l;
        this.x0 = x0;
        this.z0 = z0;
        this.base = l.s.y();
    }

    /** Lays a castle out on its ground (columns of the rectangle at (x0, z0), row by row); null where nothing fits. */
    public static Castle of(Castles.Site s, Palette pal, int x0, int z0, int w, int d, short[] ground, boolean[] wet) {
        CastleLayout l = new CastleLayout(s, pal, x0, z0, w, d, ground, wet);
        return l.plan() ? new Castle(l, x0, z0) : null;
    }

    /** The largest stage there is room for. */
    public int most() { return l.most; }

    /** The way out of the outermost gate at a stage: {x, z, level, direction out (2D index), half width}, the first column before gate and ditch. */
    public int[] gate(int stage) {
        Ward q = outer(stage);
        Gate t = q.gate;
        int o = ditched(q) ? MOAT + 1 : 5;
        return new int[]{x0 + t.x + t.out.getStepX() * o, z0 + t.z + t.out.getStepZ() * o, t.y, t.out.get2DDataValue(), t.half};
    }

    private Ward outer(int stage) {
        Ward q = null;
        for (Ward o : l.wards) if (o.lives(stage)) q = o;
        return q;
    }

    /** Whether the castle at a stage uses a column of the world: walls, towers, yards, ditch. */
    public boolean takes(int stage, int wx, int wz) {
        int x = wx - x0, z = wz - z0;
        if (!l.has(x, z)) return false;
        for (Ward q : l.wards) if (q.lives(stage) && q.depth(x, z) > (q == outer(stage) && ditched(q) ? -MOAT - 1 : -3)) return true;
        for (Tower t : l.towers) if (t.lives(stage) && t.in(x, z, t.r + 2)) return true;
        return false;
    }

    /** One line about what stands there, for tools. */
    public String about(int stage) {
        StringBuilder b = new StringBuilder("stage " + stage + "/" + l.most + ":");
        for (Ward q : l.wards) if (q.lives(stage)) b.append(" ward ").append(q.no).append(' ').append(q.edge).append(" area ").append(q.area).append(" sides ").append(q.sides.size()).append(" stairs ").append(q.flights.size()).append(" gate ").append(q.gate.kind).append(';');
        for (Tower t : l.towers) if (t.lives(stage)) b.append(t.great ? " KEEP " : " tower ").append(t.form).append(t.r).append(' ').append(t.head).append(" h").append(t.top - t.floor);
        b.append(';');
        for (House h : l.houses) if (h.lives(stage)) b.append(' ').append(h.use).append(' ').append(h.w).append('x').append(h.d);
        return b.toString();
    }

    // ================================================================================================= one drawing

    /** A stone found in the same country that does not look the same. */
    private static Palette second(Palette p) {
        com.github.xandergos.terraindiffusionmc.pipeline.BiomeClassifier.Province r = p.rock();
        String stone = p.stone();
        switch (p.rubbleStem()) {
            case "cobblestone" -> r = com.github.xandergos.terraindiffusionmc.pipeline.BiomeClassifier.Province.GRANITE;
            case "mud_brick" -> { r = com.github.xandergos.terraindiffusionmc.pipeline.BiomeClassifier.Province.SANDSTONE; stone = "sandstone"; }
            case "sandstone", "red_sandstone" -> { r = com.github.xandergos.terraindiffusionmc.pipeline.BiomeClassifier.Province.ORDINARY; stone = p.arid() ? "mud_bricks" : "cobblestone"; }
            case "cobbled_deepslate" -> stone = "tuff_bricks";
            default -> { r = com.github.xandergos.terraindiffusionmc.pipeline.BiomeClassifier.Province.ORDINARY; stone = "cobblestone"; }
        }
        return new Palette(p.wood(), stone, p.arid() && !stone.equals("cobblestone"), p.cold(), p.wooded(), r, p.tradition(), p.wet(), p.south());
    }

    /** Outer edge of the ditch, blocks before the wall. */
    private static final int BERM = 3, MOAT = 10;

    /** Whether the ward has a ditch: stone castles where one can come on level ground. */
    private boolean ditched(Ward q) { return q.edge == Edge.CURTAIN && q.no >= 1 && (l.roll(80) < 0.8 || l.water); }

    /** Draws the castle at a stage into the world. */
    public void draw(int stage, BlockSink to) { new Drawing(stage, to).all(); }

    private final class Drawing {
        final int stage;
        final short[] land;
        final Kit k;
        final Shell sh;
        final Frame f;
        final Look look;
        final Inside in;
        final Palette pal = l.pal;
        final List<Ward> wards = new ArrayList<>();
        final List<Tower> towers = new ArrayList<>();
        final boolean arid = pal.arid(), ruin = l.s.of().holder() == Castles.Holder.NOBODY, wild = l.s.of().holder() == Castles.Holder.PILLAGERS;
        final boolean bands;
        final String colour;
        final double age;
        /** Columns inside a wall of some ward at this stage. */
        final byte[] yard;

        Drawing(int stage, BlockSink to) {
            this.stage = stage;
            this.land = l.g.clone();
            BuildingSite s = new BuildingSite(BuildingType.WATCHTOWER, 0, x0, z0, Direction.NORTH, base, l.seed, pal, 30, (char) 0, new short[0], 0, false, false, l.wealth, ruin ? 0 : wild ? 1 : 2);
            k = new Kit(s, new BuildingCanvas(s, to), l.w, l.d, land);
            sh = new Shell(k);
            f = sh.f;
            look = sh.l;
            in = new Inside(sh);
            for (Ward q : l.wards) if (q.lives(stage)) wards.add(q);
            for (Tower t : l.towers) if (t.lives(stage)) towers.add(t);
            bands = switch (pal.tradition()) { case COAST, INLAND, WET_HILLS -> l.roll(81) < 0.6; case STEPPE -> l.roll(81) < 0.3; default -> false; };
            colour = wild ? "black" : look.cloth.equals("light_gray") || look.cloth.equals("brown") ? "red" : look.cloth;
            age = ruin ? 1 : wild ? 0.9 : 0.75 - 0.2 * l.wealth;
            yard = new byte[l.w * l.d];
        }

        void all() {
            ground();
            for (Ward q : wards) edge(q);
            for (Tower t : towers) foot(t);
            for (Tower t : towers) if (!t.gate) tower(t);
            for (Ward q : wards) gate(q);
            for (Tower t : towers) if (t.gate) tower(t);
            for (Ward q : wards) for (Flight e : q.flights) flight(q, e);
            for (House h : l.houses) if (h.lives(stage)) house(h);
            things();
            if (!ruin) lights();
            k.flush();
        }

        // ------------------------------------------------------------------------------------------------- blocks

        void set(int x, int y, int z, BlockState b) { k.set(x, y - base, z, b); }

        BlockState at(int x, int y, int z) {
            if (k.drawn(x, y - base, z)) return k.at(x, y - base, z);
            return y < ground(x, z) ? B("dirt") : AIR;
        }

        boolean free(int x, int y, int z) { return at(x, y, z).isAir(); }

        /** Level of the ground as the castle has made it. */
        int ground(int x, int z) { return land[Math.max(0, Math.min(l.d - 1, z)) * l.w + Math.max(0, Math.min(l.w - 1, x))]; }

        /** The other stone of the country: what a part raised or mended later is built of. */
        private final Palette other = second(l.pal);
        /** The stone of the part just drawn, that of its later upper part, the row where that starts, and rows of squared stone. */
        private Palette own = l.pal, late = other;
        private int raised = Integer.MAX_VALUE;
        private int[] courses = {};
        private final int plinth = l.wealth == 0 ? 1 : 2 + l.pick(83, 3);

        private void phase(Palette own, int raised, int... courses) {
            this.own = own;
            this.late = own == other ? pal : other;
            this.raised = raised;
            this.courses = courses;
        }

        /** Masonry at a place; {@code foot}: level of the ground before it, {@code out}: the side it looks to. */
        BlockState stone(int x, int y, int z, int foot, Direction out, boolean squared, Stonework.Form form) {
            int above = Math.max(0, y - foot), wx = x0 + x, wz = z0 + z;
            double damp = Stonework.damp(pal, above, out, false, l.water && above < 4 ? above : 99) * (0.4 + 0.7 * age);
            if (above > 2 && Stonework.patch(wx, Math.floorDiv(y, 7), wz, 2, 1, 77) < 0.08) damp += 0.4 * pal.wet();   // where the rain runs down
            double wear = Stonework.wear(age, 0.25 * l.wealth, squared || above < 2);
            Palette p = own;
            // a part raised later begins at an uneven row; a breach mended is a patch of the other stone
            if (y >= raised + (int) (2.4 * Stonework.patch(wx, 0, wz, 3, 1, 61))) p = late;
            else if (above > 1 && age > 0.4 && Stonework.patch(wx, y, wz, 5, 4, 63) < 0.05) p = late;
            if (!squared) {   // the foot is of large squared stones, more of them the lower
                for (int c : courses) squared |= y == c;
                squared |= above < plinth && Stonework.hash(wx >> 1, y, wz >> 1, 65) < 0.95 - 0.18 * above;
                if (squared) p = own;
            }
            boolean band = bands && !squared && !bare && above > 1 && Math.floorMod(y, 5) == 0;
            return Stonework.block(p, band ? Stonework.Use.BRICK : squared ? Stonework.Use.DRESSED : Stonework.Use.RUBBLE, form, wx, y, wz, squared && above < 2 ? above : 5, damp, wear);
        }

        BlockState stone(int x, int y, int z, int foot, Direction out) { return stone(x, y, z, foot, out, false, Stonework.Form.FULL); }

        Direction way(double dx, double dz) { return Math.abs(dx) > Math.abs(dz) ? dx > 0 ? Direction.EAST : Direction.WEST : dz > 0 ? Direction.SOUTH : Direction.NORTH; }

        Direction out(Side e) { return way(CastleLayout.N[e.k()][0], CastleLayout.N[e.k()][1]); }

        /** Lowest ground on and round a column, before anything was built. */
        int low(int x, int z) {
            int m = 999;
            for (int b = -1; b <= 1; b++) for (int a = -1; a <= 1; a++) m = Math.min(m, Math.min(l.ground(x + a, z + b), ground(x + a, z + b)));
            return m;
        }

        // ================================================================================================= ground

        /** Levels of yards and ditch, and what they are covered with. */
        void ground() {
            int w = l.w, d = l.d;
            float[] h = new float[w * d], lo = new float[w * d], hi = new float[w * d];
            for (int i = 0; i < h.length; i++) h[i] = l.g[i];
            for (Ward q : wards) { int[] b = q.box(); for (int z = b[1]; z <= b[3]; z++) for (int x = b[0]; x <= b[2]; x++) if (l.has(x, z) && q.in(x, z)) yard[z * w + x] = (byte) Math.max(yard[z * w + x], q.no + 1); }
            for (int r = 0; r < 4; r++) {
                float[] n = h.clone();
                for (int z = 1; z < d - 1; z++) for (int x = 1; x < w - 1; x++) {
                    int i = z * w + x;
                    if (yard[i] == 0) continue;
                    float s = 0;
                    int m = 0;
                    for (int b = -1; b <= 1; b++) for (int a = -1; a <= 1; a++) if (yard[i + b * w + a] != 0) { s += h[i + b * w + a]; m++; }
                    n[i] = s / m;
                }
                h = n;
            }
            Arrays.fill(lo, -999);
            Arrays.fill(hi, 999);
            for (House t : l.houses) if (t.lives(stage)) for (int z = t.z - 1; z <= t.z + t.sz(); z++) for (int x = t.x - 1; x <= t.x + t.sx(); x++) pin(lo, hi, x, z, t.y);
            for (Tower t : towers) if (!t.gate) for (int[] c : l.cells(t, 1)) if (yard[c[1] * w + c[0]] != 0 && (t.ward == null || t.ward.depth(c[0], c[1]) > t.ward.thick)) pin(lo, hi, c[0], c[1], t.floor);
            for (Ward q : wards) {
                Gate t = q.gate;
                Direction r = t.out.getClockWise();
                for (int o = q.edge == Edge.CURTAIN ? -8 : -2; o <= 4; o++) for (int a = -t.half - 1; a <= t.half + 1; a++) pin(lo, hi, t.x + r.getStepX() * a + t.out.getStepX() * o, t.z + r.getStepZ() * a + t.out.getStepZ() * o, t.y);
                for (Flight e : q.flights) for (int i = -2; i <= 0; i++) for (int p = 0; p < 3; p++) { int[] c = CastleLayout.at(q, e.side(), e.s0() + e.dir() * i, q.thick + 0.3 + p); pin(lo, hi, c[0], c[1], e.y()); }
            }
            // away from what is fixed the ground may rise and fall by half a block each step
            for (int pass = 0; pass < 2; pass++) {
                for (int z = 1; z < d - 1; z++) for (int x = 1; x < w - 1; x++) { int i = z * w + x; lo[i] = Math.max(lo[i], Math.max(lo[i - 1], lo[i - w]) - 0.5f); hi[i] = Math.min(hi[i], Math.min(hi[i - 1], hi[i - w]) + 0.5f); }
                for (int z = d - 2; z > 0; z--) for (int x = w - 2; x > 0; x--) { int i = z * w + x; lo[i] = Math.max(lo[i], Math.max(lo[i + 1], lo[i + w]) - 0.5f); hi[i] = Math.min(hi[i], Math.min(hi[i + 1], hi[i + w]) + 0.5f); }
            }
            for (int i = 0; i < h.length; i++) if (yard[i] != 0) land[i] = (short) Math.round(lo[i] > hi[i] ? (lo[i] + hi[i]) / 2 : Math.max(lo[i], Math.min(hi[i], h[i])));
            for (Ward q : wards) {   // the way before the gate
                Gate t = q.gate;
                Direction r = t.out.getClockWise();
                for (int o = 0; o <= 4; o++) for (int a = -t.half - 1; a <= t.half + 1; a++) { int x = t.x + r.getStepX() * a + t.out.getStepX() * o, z = t.z + r.getStepZ() * a + t.out.getStepZ() * o; if (l.has(x, z)) land[z * w + x] = (short) t.y; }
            }
            Ward last = wards.get(wards.size() - 1);
            if (ditched(last)) ditch(last);
            cover();
        }

        private void pin(float[] lo, float[] hi, int x, int z, int y) {
            if (!l.has(x, z)) return;
            lo[z * l.w + x] = y;
            hi[z * l.w + x] = y;
        }

        /** Marks of {@link #yard} outside the walls. */
        private static final byte DITCH = 50, WAY = 51;

        /** A ditch before the sides that look to level ground; it runs out where the ground falls away by itself. */
        private void ditch(Ward q) {
            int[] b = q.box();
            boolean wetDitch = l.water;
            int rim = Integer.MAX_VALUE;
            List<int[]> all = new ArrayList<>();
            for (int z = b[1] - MOAT; z <= b[3] + MOAT; z++) for (int x = b[0] - MOAT; x <= b[2] + MOAT; x++) {
                if (!l.has(x, z) || yard[z * l.w + x] != 0) continue;
                double p = -q.depth(x, z);
                if (p <= BERM || p >= MOAT || l.wet[z * l.w + x]) continue;
                Side e = q.side(x, z);
                double turn = Math.cos(CastleLayout.angle(e.k()) - l.neck);
                if (turn < (wetDitch ? -2 : 0.25)) continue;
                int foot = l.ground(x - (int) Math.round(p * CastleLayout.N[e.k()][0] / CastleLayout.len(e.k())), z - (int) Math.round(p * CastleLayout.N[e.k()][1] / CastleLayout.len(e.k())));
                if (l.ground(x, z) < foot - 3 - p * 0.35 || l.ground(x, z) > foot + 9) continue;
                boolean older = false;
                for (Tower t : towers) older |= t.in(x, z, t.r + 1);
                if (older) continue;
                rim = Math.min(rim, l.ground(x, z));
                int deep = (int) Math.min(4, 1.3 * Math.min(p - BERM + 0.6, MOAT - p + 0.4));
                all.add(new int[]{x, z, deep});
            }
            for (int[] c : all) {
                int i = c[1] * l.w + c[0];
                land[i] = (short) (wetDitch ? Math.min(l.g[i], rim - c[2]) : l.g[i] - c[2]);
                yard[i] = DITCH;
            }
            if (wetDitch) for (int[] c : all) for (int y = land[c[1] * l.w + c[0]]; y < rim - 1; y++) set(c[0], y, c[1], B("water"));
        }

        /** Surface of yards, ditch and the made-up ground under them. */
        private void cover() {
            int w = l.w;
            for (int z = 1; z < l.d - 1; z++) for (int x = 1; x < w - 1; x++) {
                int i = z * w + x, y = land[i], g = l.g[i];
                if (yard[i] == 0 && y == g) continue;
                for (int v = Math.min(g - 1, y - 1); v < y; v++) set(x, v, z, v == y - 1 ? surface(x, z, i) : B(arid ? "packed_mud" : "coarse_dirt"));
                for (int v = y; v < Math.max(g, y) + 3; v++) if (!k.drawn(x, v - base, z)) set(x, v, z, AIR);
            }
        }

        /** What people have trodden or laid there: stones on the ways, bare earth in the open, grass along the edges. */
        private BlockState surface(int x, int z, int i) {
            int wx = x0 + x, wz = z0 + z;
            double h = Stonework.hash(wx, 0, wz, 41), p = Stonework.patch(wx, 0, wz, 5, 1, 43);
            if (yard[i] == DITCH) return B(l.water ? h < 0.5 ? "gravel" : "mud" : h < 0.25 ? "gravel" : h < 0.4 ? "coarse_dirt" : arid ? "packed_mud" : "grass_block");
            double way = 99, deep = 99;
            for (Ward q : wards) {
                Gate t = q.gate;
                int o = t.o(x, z), a = Math.abs(t.a(x, z));
                if (o <= 12 && o >= -11) way = Math.min(way, a - t.half + (o < -7 ? 0.7 * (-7 - o) : 0));
                double m = q.depth(x, z);
                if (m >= 0) deep = Math.min(deep, m - q.thick);
            }
            for (House t : l.houses) if (t.lives(stage)) {
                int fx = x - t.front.getStepX() * 2, fz = z - t.front.getStepZ() * 2;
                if (t.in(fx, fz, 0) && !t.in(x, z, 0)) way = Math.min(way, 0.6);
                if (t.use == Use.WELL) way = Math.min(way, Math.hypot(x - t.x - t.sx() / 2.0, z - t.z - t.sz() / 2.0) - 3.5);
            }
            if (ruin) way += 1.5;
            if (way < 1 + p) return h < 0.16 ? B("gravel") : h < 0.62 ? pal.rubble() : h < 0.74 ? pal.dressed() : B(arid ? "packed_mud" : h < 0.86 ? pal.wet() > 0.3 ? "mossy_cobblestone" : "cobblestone" : "coarse_dirt");
            double worn = 1.6 - 0.35 * Math.min(way, 6) + (deep < 2 ? -0.5 : 0) + 1.3 * (p - 0.5) - (ruin ? 1.2 : 0);
            if (arid) return B(h < 0.5 ? "packed_mud" : h < 0.8 ? "coarse_dirt" : pal.stone().contains("sand") ? "sandstone" : "gravel");
            return worn > 0.35 ? B(h < 0.45 ? "dirt_path" : h < 0.8 ? "coarse_dirt" : "gravel") : B(h < 0.12 ? "coarse_dirt" : h < 0.2 ? "podzol" : "grass_block");
        }

        // ================================================================================================= walls

        /** Rhythm of the battlements: blocks of a merlon and its gap. */
        private int[] rhythm() {
            return switch (pal.tradition()) { case DESERT, SAVANNA -> new int[]{1, 1}; case HIGHLAND, TROPICS -> new int[]{3, 1}; case COAST, STEPPE -> new int[]{2, 1}; default -> l.roll(82) < 0.5 ? new int[]{2, 2} : new int[]{2, 1}; };
        }

        /** No bands of brick just now: battlements. */
        private boolean bare;

        void battlement(int x, int y, int z, int foot, Direction out, int n) {
            int[] m = rhythm();
            if (n < 0) n += 1000 * (m[0] + m[1]);
            bare = true;
            set(x, y, z, stone(x, y, z, foot, out));
            if (Math.floorMod(n, m[0] + m[1]) >= m[0]) { set(x, y + 1, z, AIR); bare = false; return; }
            set(x, y + 1, z, stone(x, y + 1, z, foot, out));
            if (arid && Math.floorMod(n, 4) == 0) set(x, y + 2, z, bottom(stone(x, y + 2, z, foot, out, false, Stonework.Form.SLAB)));
            bare = false;
        }

        /** Whether an older ward still standing holds the column. */
        private boolean older(Ward q, int x, int z) {
            for (Ward o : wards) if (o != q && o.no < q.no && o.in(x, z)) return true;
            return false;
        }

        /** Number of a column of the front in the rhythm of the battlements; on slanting sides it follows the shifts. */
        private int beat(Ward q, Side e, int st, int x, int z) {
            int[] n = CastleLayout.N[e.k()];
            return (e.k() & 3) == 0 ? st - e.first() + 1 : Math.floorMod(q.c[e.k()] - n[0] * (x - q.ax) - n[1] * (z - q.az), CastleLayout.RUN);
        }

        /** Stations that carry a buttress, two or three blocks wide. */
        private boolean[] piers(Ward q) {
            boolean[] r = new boolean[q.stations];
            if (arid || l.roll(84 + q.no) < 0.35) return r;
            int gap = 9 + l.pick(86 + q.no, 4), wide = 2 + l.pick(88 + q.no, 2);
            for (Side e : q.sides) {
                if (e.n() < 13) continue;
                int n = Math.max(1, (e.n() - 4) / gap), off = (e.n() - (n - 1) * gap - wide) / 2;
                for (int i = 0; i < n; i++) for (int j = 0; j < wide; j++) r[Math.min(q.stations - 1, e.first() + off + i * gap + j)] = true;
            }
            return r;
        }

        void edge(Ward q) {
            int[] b = q.box();
            Gate t = q.gate;
            boolean[] piers = q.edge == Edge.CURTAIN ? piers(q) : null;
            Palette body = q.no > 1 && l.roll(90 + q.no) < 0.4 ? other : pal;
            boolean higher = l.roll(92 + q.no) < 0.6;
            int over = 2 + l.pick(94 + q.no, 3);
            for (int z = b[1] - 3; z <= b[3] + 3; z++) for (int x = b[0] - 3; x <= b[2] + 3; x++) {
                if (!l.has(x, z)) continue;
                double p = q.depth(x, z);
                if (p < -2 || p >= q.thick + 1 || older(q, x, z)) continue;
                boolean way = Math.abs(t.a(x, z)) <= t.half && Math.abs(t.o(x, z)) < 8;
                if (q.edge != Edge.CURTAIN) { if (p >= 0 && p < 1 && !way) fence(q, x, z); continue; }
                Side e = q.side(x, z);
                int st = q.station(e, x, z), y1 = q.walk[st], g = ground(x, z);
                Direction o = out(e);
                phase(body, higher && Stonework.patch(st, 0, q.no, 15, 1, 67) < 0.5 ? y1 - over : Integer.MAX_VALUE, l.wealth > 0 ? y1 - 1 : -99);
                if (p < 0 && p >= -1.01 && piers[st] && !way && !gatedNear(q, x, z) && ground(x, z) > y1 - 13 && ground(x, z) < y1 - 5 && yard[z * l.w + x] != DITCH) {
                    for (int y = low(x, z) - 2; y < y1 - 2; y++) set(x, y, z, stone(x, y, z, l.ground(x, z), o, true, Stonework.Form.FULL));
                    set(x, y1 - 2, z, stair(stone(x, y1 - 2, z, 0, o, true, Stonework.Form.STAIRS), o.getOpposite(), false));
                    continue;
                }
                if (p < 0) { if (!way) batter(x, z, -p, o, l.ground(x - o.getStepX() * (p < -1 ? 2 : 1), z - o.getStepZ() * (p < -1 ? 2 : 1))); continue; }
                if (p >= q.thick) { rail(q, e, st, x, z, y1, g, o); continue; }
                int foot = p < 1 ? l.ground(x + o.getStepX(), z + o.getStepZ()) : g;
                for (int y = low(x, z) - 2; y < y1; y++) set(x, y, z, stone(x, y, z, foot, p < 1 ? o : o.getOpposite()));
                for (int y = y1; y < y1 + 4; y++) set(x, y, z, AIR);
                if (p < 1) { battlement(x, y1, z, foot, o, beat(q, e, st, x, z)); continue; }
                int back = q.walk[Math.floorMod(st - 1, q.stations)], on = q.walk[Math.floorMod(st + 1, q.stations)];
                Direction up = e.alongX() ? e.sign() > 0 ? Direction.EAST : Direction.WEST : e.sign() > 0 ? Direction.SOUTH : Direction.NORTH;
                if (back < y1 || on < y1) set(x, y1 - 1, z, stair(stone(x, y1 - 1, z, foot, o, true, Stonework.Form.STAIRS), back < y1 ? up : up.getOpposite(), false));
                else set(x, y1 - 1, z, Stonework.hash(x0 + x, y1, z0 + z, 9) < 0.6 ? pal.dressed() : stone(x, y1 - 1, z, foot, null));
            }
        }

        private boolean gatedNear(Ward q, int x, int z) {
            if (CastleLayout.gated(q.gate, x, z, 3)) return true;
            for (Tower t : towers) if (t.in(x, z, t.r + 2)) return true;
            return false;
        }

        /** Sloping foot of a wall, {@code far} blocks before it, where the ground does not fall away. */
        private void batter(int x, int z, double far, Direction out, int foot) {
            int g = l.ground(x, z);
            if (yard[z * l.w + x] == DITCH || land[z * l.w + x] != g || g < foot - 2 || l.wet[z * l.w + x]) return;
            int high = far <= 1 ? 2 : 0;
            for (int y = g - 2; y < g + high; y++) set(x, y, z, stone(x, y, z, g, out));
            set(x, g + high, z, stair(stone(x, g + high, z, g, out, false, Stonework.Form.STAIRS), out.getOpposite(), false));
        }

        /** The inner edge of the wall walk: boards on brackets with a rail. */
        private void rail(Ward q, Side e, int st, int x, int z, int y1, int g, Direction o) {
            if (g > y1 - 4) return;
            boolean wood = !arid;
            set(x, y1 - 1, z, top(wood ? look.boardSlab : pal.rubbleSlab()));
            if (st % 4 == 1) set(x, y1 - 2, z, stair(wood ? look.bracket : pal.rubbleStairs(), o, true));
            for (int y = y1; y < y1 + 3; y++) set(x, y, z, AIR);
            set(x, y1, z, wood ? look.fence : pal.rubbleWall());
        }

        /** Palisade or low wall of a yard. */
        private void fence(Ward q, int x, int z) {
            int g = ground(x, z), st = q.station(x, z), foot = low(x, z);
            if (q.edge == Edge.PALISADE) {
                int h = 3 + (Stonework.hash(x0 + x, 3, z0 + z, 5) < 0.4 ? 1 : 0);
                for (int y = foot - 2; y < g + h; y++) set(x, y, z, look.log);
                set(x, g + h, z, look.fence);
                return;
            }
            Direction o = out(q.side(x, z));
            boolean pier = st % 6 == 0;
            for (int y = foot - 2; y < g + 2; y++) set(x, y, z, stone(x, y, z, l.ground(x, z), o, pier, Stonework.Form.FULL));
            set(x, g + 2, z, pier ? stone(x, g + 2, z, foot, o, true, Stonework.Form.FULL) : bottom(Stonework.coping(pal, x0 + x, g + 2, z0 + z, Stonework.damp(pal, 1, null, false, 99), age)));
        }

        /** Stairs against the inner face of the wall. */
        void flight(Ward q, Flight e) {
            Side s = e.side();
            Direction up = s.alongX() ? s.sign() * e.dir() > 0 ? Direction.EAST : Direction.WEST : s.sign() * e.dir() > 0 ? Direction.SOUTH : Direction.NORTH, o = out(s);
            int[] b = q.box();
            for (int z = b[1]; z <= b[3]; z++) for (int x = b[0]; x <= b[2]; x++) {
                double p = q.depth(x, z);
                if (p < q.thick || p >= q.thick + 3 || q.side(x, z) != s) continue;
                int i = e.step(q.station(s, x, z)), y1 = q.walk[q.station(s, x, z)];
                if (i < 0) continue;
                boolean edge = p >= q.thick + 2;   // a low stone edge beside the steps
                int y = Math.min(y1, e.y() + i);   // walking level before the step
                if (edge) {
                    if (i < 2 || i > e.n()) continue;
                    if (y1 - y > 3) continue;
                    y = y1;
                    if (i > e.n()) continue;
                }
                if (edge) continue;
                int g = low(x, z);
                for (int v = g - 1; v < y; v++) set(x, v, z, stone(x, v, z, ground(x, z), o.getOpposite()));
                for (int v = y; v < y1 + 3; v++) if (i < e.n() || v >= y1) { if (v < y + 4 || i >= e.n()) set(x, v, z, AIR); }
                if (i < e.n()) set(x, y, z, stair(stone(x, y, z, g, o, true, Stonework.Form.STAIRS), up, false));
                else set(x, y1 - 1, z, pal.dressed());
                if (i > e.n() || i == e.n() && p >= q.thick + 1) set(x, y1, z, i == e.n() && p < q.thick + 1 ? AIR : arid ? pal.rubbleWall() : look.fence);
                if (i == e.n() + 1 && p < q.thick + 1) set(x, y1, z, arid ? pal.rubbleWall() : look.fence);
            }
        }

        // ================================================================================================= towers

        private int rad(Tower t, int y) { return t.taper && y > t.floor + (t.top - t.floor) * 0.55 ? t.r - 1 : t.r; }

        /** Batter round a tower. */
        void foot(Tower t) {
            for (int ring = 1; ring <= 2; ring++) for (int[] c : l.cells(t, ring)) {
                if (t.in(c[0], c[1], t.r + ring - 1) || !l.has(c[0], c[1]) || yard[c[1] * l.w + c[0]] != 0) continue;
                boolean way = false;
                for (Ward q : wards) way |= Math.abs(q.gate.a(c[0], c[1])) <= q.gate.half + 1 && Math.abs(q.gate.o(c[0], c[1])) < 12;
                if (!way) batter(c[0], c[1], ring, way(c[0] - t.x, c[1] - t.z), l.ground(t.x + (c[0] - t.x) * t.r / (t.r + ring), t.z + (c[1] - t.z) * t.r / (t.r + ring)));
            }
        }

        /** A door in a tower: the cell of its leaf, the cells through the wall, direction out, level. */
        private record Door(int x, int z, int n, Direction out, int y, boolean leaf) {
            int ix() { return x - out.getStepX(); }

            int iz() { return z - out.getStepZ(); }
        }

        /** Walking levels of the floors of a tower, the platform last. */
        private int[] levels(Tower t) {
            List<Integer> l = new ArrayList<>(List.of(t.floor));
            int last = t.floor;
            for (int to : t.walk > t.floor + 3 ? new int[]{t.walk, t.top} : new int[]{t.top}) {
                int n = Math.max(1, (int) Math.round((to - last) / 5.0)), from = last;
                for (int i = 1; i <= n; i++) l.add(last = from + (to - from) * i / n);
            }
            return l.stream().mapToInt(i -> i).toArray();
        }

        void tower(Tower t) {
            int[] lv = levels(t);
            int id = l.towers.indexOf(t);
            int[] rows = l.wealth == 0 || arid ? new int[0] : Arrays.stream(lv).skip(1).filter(y -> l.wealth > 1 || y == lv[lv.length - 1] || y == lv[1]).map(y -> y - 1).toArray();
            phase(t.ward != null && t.ward.no > 1 && l.roll(90 + t.ward.no) < 0.4 ? other : pal, l.roll(520 + id) < 0.45 && lv.length > 2 ? lv[lv.length - 2] + 1 : Integer.MAX_VALUE, rows);
            int[] foot = new int[]{Integer.MAX_VALUE};
            // solid first, then the rooms cut out
            for (int[] c : l.cells(t, 0)) {
                int x = c[0], z = c[1], g = low(x, z) - 2;
                foot[0] = Math.min(foot[0], g + 2);
                Direction o = way(x - t.x, z - t.z);
                boolean corner = t.form == Form.SQUARE && Math.abs(x - t.x) == t.r && Math.abs(z - t.z) == t.r;
                for (int y = g; y < t.top; y++) {
                    if (!t.in(x, z, rad(t, y))) { set(x, y, z, AIR); continue; }
                    boolean slim = corner || t.taper && t.form == Form.SQUARE && Math.abs(x - t.x) == rad(t, y) && Math.abs(z - t.z) == rad(t, y);
                    // corners bonded of long and short stones in turn
                    if (!slim && t.form == Form.SQUARE && (y & 1) == 0 && Math.abs(x - t.x) + Math.abs(z - t.z) == 2 * t.r - 1) slim = true;
                    set(x, y, z, stone(x, y, z, ground(x + o.getStepX(), z + o.getStepZ()), o, slim && !arid, Stonework.Form.FULL));
                }
                for (int y = t.top; y < t.top + 4; y++) set(x, y, z, AIR);
                if (t.inner(x, z)) for (int i = 0; i + 1 < lv.length; i++) {
                    for (int y = lv[i]; y < lv[i + 1] - 1; y++) set(x, y, z, AIR);
                    if (i > 0) set(x, lv[i] - 1, z, look.floorUp.at(x, lv[i] - 1 - base, z));
                    else set(x, lv[0] - 1, z, stone(x, lv[0] - 1, z, 0, null, true, Stonework.Form.FULL));
                }
                if (t.inner(x, z)) set(x, t.top - 1, z, pal.dressed());
            }
            List<Door> doors = new ArrayList<>();
            Door in = toYard(t);
            if (in != null) doors.add(in);
            if (t.walk > t.floor + 3) doors.addAll(toWalk(t));
            for (Door q : doors) cut(q);
            head(t, foot[0]);
            boolean[][] keep = new boolean[lv.length][];
            List<int[]> all = new ArrayList<>();
            for (int[] c : l.cells(t, 0)) if (t.inner(c[0], c[1])) all.add(c);
            Steps up = new Steps(all, t.x, t.z);
            up.climb(lv, doors);
            for (int i = 0; i + 1 < lv.length; i++) { slits(t, lv[i], i, lv.length, doors); room(t, lv, i, up, doors); }
        }

        private void cut(Door q) {
            for (int i = 0; i < q.n; i++) {
                int x = q.x + q.out.getStepX() * i, z = q.z + q.out.getStepZ() * i;
                for (int y = 0; y < 2; y++) set(x, q.y + y, z, AIR);
                set(x, q.y - 1, z, pal.dressed());
                Direction a = q.out.getClockWise();
                if (i == q.n - 1) set(x, q.y + 2, z, pal.dressed());
                else if (q.n > 1) set(x, q.y + 2, z, pal.dressed());
            }
            if (q.leaf) f.door(f.new Face(q.x, q.z, 1, q.out), 0, q.y - base, look.door, false);
        }

        /** Door from a tower's lowest room to the yard. */
        private Door toYard(Tower t) {
            Door best = null;
            double least = 1e9;
            Ward q = t.ward != null ? t.ward : wards.get(0);
            for (Direction o : Frame.SIDES) for (int a = -(t.r - t.wall); a <= t.r - t.wall; a++) {
                Door c = through(t, o, a, t.floor);
                if (c == null || c.n > 5) continue;
                int x = c.x + o.getStepX() * c.n, z = c.z + o.getStepZ() * c.n;
                boolean open = false;
                for (Ward p : wards) open |= p.depth(x, z) > p.thick && !(p.no > 0 && Math.abs(p.gate.a(x, z)) > p.gate.half && CastleLayout.gated(p.gate, x, z, 0));
                if (!open || Math.abs(ground(x, z) - t.floor) > 1) continue;
                for (Ward p : wards) for (Flight e : p.flights) if (p.side(x, z) == e.side() && p.depth(x, z) < p.thick + 3 && e.step(p.station(x, z)) >= 0) open = false;
                for (House h : l.houses) if (h.lives(stage) && h.in(x, z, 0)) open = false;
                if (!open) continue;
                double v = 0.8 * Math.abs(a) + c.n - 0.1 * q.depth(x, z);
                if (t.gate) v -= 2 * -q.gate.o(x, z);
                if (v < least) { least = v; best = c; }
            }
            return best;
        }

        /** The straight way from the inside of a tower out through its wall at an offset from the middle. */
        private Door through(Tower t, Direction o, int a, int y) {
            Direction r = o.getClockWise();
            int x = t.x + r.getStepX() * a, z = t.z + r.getStepZ() * a, n = 0;
            if (!t.inner(x, z)) return null;
            while (t.inner(x, z)) { x += o.getStepX(); z += o.getStepZ(); }
            int sx = x, sz = z;
            while (t.in(x, z)) { x += o.getStepX(); z += o.getStepZ(); n++; }
            return new Door(sx, sz, n, o, y, true);
        }

        /** Whether one walks there at the level of the wall walk: on the wall, or in the room over a gate. */
        private boolean deck(Ward q, int x, int z, int y) {
            Gate t = q.gate;
            if (t.kind == 2 && Math.abs(t.a(x, z)) <= t.half && t.o(x, z) <= 1 && t.o(x, z) >= -3) return true;
            double p = q.depth(x, z);
            if (p < 1 || p >= q.thick || q.walk(x, z) != y) return false;
            for (Tower o : towers) if (o.in(x, z)) return false;
            return !older(q, x, z);
        }

        private List<Door> toWalk(Tower t) {
            List<Door> l = new ArrayList<>();
            Ward q = t.ward;
            if (q == null || !wards.contains(q)) return l;
            Door[] best = new Door[2];
            double[] least = {1e9, 1e9};
            int mid = q.station(t.x, t.z), n = q.stations;
            for (Direction o : Frame.SIDES) for (int a = -(t.r - t.wall); a <= t.r - t.wall; a++) {
                Door c = through(t, o, a, t.walk);
                if (c == null || c.n > 6) continue;
                int x = c.x + o.getStepX() * c.n, z = c.z + o.getStepZ() * c.n;
                if (!deck(q, x, z, t.walk)) continue;
                int side = Math.floorMod(q.station(x, z) - mid, n) < n / 2 ? 0 : 1;
                double v = Math.abs(a) + 1.5 * c.n;
                if (v < least[side]) { least[side] = v; best[side] = c; }
            }
            for (Door c : best) if (c != null) l.add(c);
            return l;
        }

        /** Battlements, crown and roof of a tower. */
        private void head(Tower t, int foot) {
            int y = t.top, r = rad(t, y - 1);
            boolean crown = t.head == Head.CROWN || t.head == Head.CROWN_ROOFED, roof = t.head == Head.ROOFED || t.head == Head.CROWN_ROOFED;
            int e = crown ? r + 1 : r;
            List<int[]> ring = new ArrayList<>();
            for (int z = t.z - e; z <= t.z + e; z++) for (int x = t.x - e; x <= t.x + e; x++) {
                if (!t.in(x, z, e)) continue;
                Direction o = way(x - t.x, z - t.z);
                boolean rim = !t.in(x + 1, z, e) || !t.in(x - 1, z, e) || !t.in(x, z + 1, e) || !t.in(x, z - 1, e);
                if (crown && !t.in(x, z, r)) {
                    set(x, y - 2, z, stair(stone(x, y - 2, z, foot, o, true, Stonework.Form.STAIRS), o.getOpposite(), true));
                    set(x, y - 1, z, stone(x, y - 1, z, foot, o, true, Stonework.Form.FULL));
                } else if (!t.inner(x, z)) set(x, y - 1, z, pal.dressed());
                if (rim) ring.add(new int[]{x, z});
                else for (int v = y; v < y + 3; v++) set(x, v, z, AIR);
            }
            ring.sort((a, b) -> Double.compare(Math.atan2(a[1] - t.z, a[0] - t.x), Math.atan2(b[1] - t.z, b[0] - t.x)));
            for (int i = 0; i < ring.size(); i++) {
                int[] c = ring.get(i);
                int n = i;
                if (t.form == Form.SQUARE) {   // even on every side, the corners solid
                    int u = Math.abs(c[0] - t.x) == e ? Math.abs(c[1] - t.z) : Math.abs(c[0] - t.x), m = rhythm()[0] + rhythm()[1];
                    n = u == e ? 0 : (u + (rhythm()[0] - 1) / 2) % m;
                    if (u == 0) n = 0;
                }
                battlement(c[0], y, c[1], foot, way(c[0] - t.x, c[1] - t.z), n);
            }
            if (roof) {
                int q = e + 1;
                if (t.form == Form.SQUARE) f.roofs(look.tile, new Frame.Roof(t.x - q, t.z - q, t.x + q, t.z + q, y + 2 - base, look.pitch == 1 && pal.tradition() != Tradition.INLAND ? 1 : 2, 2, Frame.SIDES));
                else f.cone(t.x, t.z, q + 0.3, y + 2 - base, look.pitch == 1 ? 1.4 : 2.4, look.tile);
                k.set(t.x, y + 1 - base, t.z, AIR);
            } else if (!t.gate) flag(t);
        }

        /** The colours of the holder over a tower. */
        private void flag(Tower t) {
            if (ruin || !t.great && l.roll(500 + t.x) > 0.4) return;
            int y = t.top, h = t.great ? 6 : 5;
            int x = t.x, z = t.z;
            set(x, y - 1, z, look.log);
            for (int i = 0; i < h; i++) set(x, y + i, z, look.fence);
            Direction o = Direction.EAST;
            set(x + 1, y + h - 1, z, facing(B(colour + "_wall_banner"), o));
        }

        /** Arrow loops of a storey, or the windows of the holder's rooms high in the great tower. */
        private void slits(Tower t, int y, int no, int of, List<Door> doors) {
            boolean lord = t.great && no >= 2;
            int[] at = t.r >= 6 ? new int[]{-2, 2} : new int[]{0};
            for (Direction o : Frame.SIDES) for (int a : at) {
                Door c = through(t, o, a, y);
                if (c == null) continue;
                int x = c.x + o.getStepX() * c.n, z = c.z + o.getStepZ() * c.n;
                boolean blind = !free(x, y + 1, z) || !free(x, y + 2, z) || no == 0 && yard[z * l.w + x] != 0 && !t.great;
                for (Door d : doors) if (d.out == o && Math.abs(d.y - y) < 4 && Math.abs((d.x - c.x) + (d.z - c.z)) < 2) blind = true;
                if (blind || no == 0 && t.great) continue;
                int m = 0;
                for (int i = 0; i < c.n; i++) {
                    int px = c.x + o.getStepX() * i, pz = c.z + o.getStepZ() * i;
                    if (!free(px, y + 1, pz)) m = i;
                }
                for (int i = 0; i <= m; i++) {
                    int px = c.x + o.getStepX() * i, pz = c.z + o.getStepZ() * i;
                    BlockState b = i < m ? AIR : lord ? look.pane : B("iron_bars");
                    set(px, y + 1, pz, b);
                    set(px, y + 2, pz, b);
                    if (i == m && lord) set(px, y + 3, pz, pal.dressed());
                }
            }
        }

        /** Stairs that wind up along the inside of a tower's wall. */
        private final class Steps {
            final int[][] ring;
            /** Cells of a floor that stay open or belong to the stairs, by level. */
            final List<int[]> taken = new ArrayList<>(), kept = new ArrayList<>();

            Steps(List<int[]> cells, int cx, int cz) {
                List<int[]> r = new ArrayList<>();
                for (int[] c : cells) {
                    boolean edge = false;
                    for (int b = -1; b <= 1; b++) for (int a = -1; a <= 1; a++) { boolean is = false; for (int[] o : cells) is |= o[0] == c[0] + a && o[1] == c[1] + b; edge |= !is; }
                    if (edge) r.add(c);
                }
                r.sort((a, b) -> Double.compare(Math.atan2(a[1] - cz, a[0] - cx), Math.atan2(b[1] - cz, b[0] - cx)));
                ring = r.toArray(new int[0][]);
            }

            int[] cell(int i) { return ring[Math.floorMod(i, ring.length)]; }

            void climb(int[] lv, List<Door> doors) {
                int m = ring.length, start = 0, last = -1;
                for (int s = 0; s + 1 < lv.length; s++) {
                    int n = lv[s + 1] - lv[s], bi = 0, bd = 1;
                    double least = 1e9;
                    for (int dir = -1; dir <= 1; dir += 2) for (int i = 0; i < m; i++) {
                        double c = s == 0 ? 0.01 * i : 0.05 * Math.floorMod((i - start) * dir, m) + (dir == last ? 0 : 0.3);
                        for (int j = -1; j <= n; j++) {
                            int[] p = cell(i + dir * j);
                            for (Door d : doors) {
                                if (d.ix() != p[0] || d.iz() != p[1]) continue;
                                if (d.y == lv[s] && j >= 0 && j < 3 || d.y == lv[s + 1] && j >= n - 4 && j < n - 1) c += 1000;
                            }
                            for (int[] o : taken) if (o[0] == p[0] && o[1] == p[1] && o[2] == lv[s] && j >= -1 && j <= 3) c += 100;
                        }
                        for (int j = 1; j < n + 1; j++) { int[] p = cell(i + dir * j), q = cell(i + dir * (j - 1)); if (Math.abs(p[0] - q[0]) + Math.abs(p[1] - q[1]) != 1) c += 1000; }
                        if (c < least) { least = c; bi = i; bd = dir; }
                    }
                    for (int j = 0; j < n; j++) {
                        int[] p = cell(bi + bd * j), q = j == 0 ? cell(bi - bd) : cell(bi + bd * (j - 1));
                        int y = lv[s] + j;
                        if (j >= n - 4) set(p[0], lv[s + 1] - 1, p[1], AIR);
                        if (j < n - 1 && j >= n - 4) taken.add(new int[]{p[0], p[1], lv[s + 1]});
                        set(p[0], y, p[1], stair(stone(p[0], y, p[1], 0, null, true, Stonework.Form.STAIRS), way(p[0] - q[0], p[1] - q[1]), false));
                        if (j < 4) taken.add(new int[]{p[0], p[1], lv[s]});
                        if (j == n - 1) kept.add(new int[]{p[0], p[1], lv[s + 1]});
                    }
                    int[] a = cell(bi - bd), b = cell(bi + bd * n);
                    kept.add(new int[]{a[0], a[1], lv[s]});
                    kept.add(new int[]{b[0], b[1], lv[s + 1]});
                    start = bi + bd * (n + 1);
                    last = bd;
                }
            }

            /** Tells a room what of its floor the stairs need. */
            void mark(Room r, int y) {
                for (int[] c : kept) if (c[2] == y) r.keep(c[0], c[1]);
                for (int[] c : taken) if (c[2] == y) r.take(c[0], c[1]);
            }
        }

        /** What stands in a tower's rooms: stores below, a guard room by the wall walk, the holder's rooms in the great tower. */
        private void room(Tower t, int[] lv, int i, Steps up, List<Door> doors) {
            int q = t.r - t.wall, y = lv[i] - base;
            Room r = new Room(k, new Box(t.x - q, t.z - q, t.x + q, t.z + q), y, lv[i + 1] - 1 - base);
            for (int x = t.x - q; x <= t.x + q; x++) for (int z = t.z - q; z <= t.z + q; z++) if (!t.inner(x, z)) r.take(x, z);
            for (Door c : doors) if (c.y == lv[i]) r.keep(c.ix(), c.iz());
            up.mark(r, lv[i]);
            if (ruin) return;
            k.apart(3000 + 40 * l.towers.indexOf(t) + i, () -> {
                if (i == 0) { r.anywhere(Inside.barrel()); r.anywhere(Inside.barrel()); r.anywhere(B("chest")); if (t.great) { r.anywhere(B("decorated_pot")); r.anywhere(Inside.barrel()); } }
                else if (t.great && i == 1) { in.table(r); r.anywhere(B("chest")); r.anywhere(Inside.barrel()); }
                else if (t.great && i == lv.length - 2 && lv.length > 3) { r.beds(1); r.anywhere(B("chest")); r.anywhere(B("bookshelf")); }
                else { r.anywhere(Inside.barrel()); r.anywhere(B("fletching_table")); if (k.chance(0.5)) in.table(r); }
                r.lamp();
            });
        }

        // ================================================================================================= gates

        void gate(Ward q) {
            Gate t = q.gate;
            Direction r = t.out.getClockWise();
            int h = t.half, y = t.y;
            phase(q.no > 1 && l.roll(90 + q.no) < 0.4 ? other : pal, Integer.MAX_VALUE, q.edge == Edge.CURTAIN && l.wealth > 0 ? new int[]{q.walk[q.station(t.side, t.x, t.z)] - 1, q.walk[q.station(t.side, t.x, t.z)] + 4} : new int[0]);
            Face a = f.new Face(t.x - r.getStepX() * h, t.z - r.getStepZ() * h, 2 * h + 1, t.out);   // cells of the way: i across, o outwards
            if (t.kind == 3) {
                for (int i : new int[]{-1, 2 * h + 1}) {
                    int x = a.px(i, 0), z = a.pz(i, 0);
                    for (int v = low(x, z) - 1; v < y + 4; v++) set(x, v, z, q.edge == Edge.PALISADE ? look.log : stone(x, v, z, y, t.out, true, Stonework.Form.FULL));
                    if (q.edge != Edge.PALISADE) set(x, y + 4, z, bottom(pal.dressedSlab()));
                    else a.set(i, y + 4 - base, 0, look.fence);
                    a.set(i, y + 2 - base, 1, facing(B(colour + "_wall_banner"), Direction.NORTH));
                }
                for (int i = 0; i <= 2 * h; i++) {
                    if (q.edge == Edge.PALISADE) a.set(i, y + 3 - base, 0, Frame.log(look.log, Direction.Axis.X));
                    a.set(i, y - base, 0, facing(look.gate, Direction.NORTH).trySetValue(BlockStateProperties.OPEN, true));
                    for (int v = y + 1; v < y + 3; v++) a.set(i, v - base, 0, AIR);
                }
                return;
            }
            int w1 = q.walk[q.station(t.side, t.x, t.z)], front = t.kind == 0 ? 0 : t.kind == 1 ? 3 : 2, back = t.kind == 0 ? -q.thick : t.kind == 1 ? -5 : -4, side = t.kind == 0 ? 0 : t.kind == 1 ? 3 : 1;
            int high = t.kind == 0 ? 4 : 5;
            // body
            if (t.kind != 0) for (int i = -side; i <= 2 * h + side; i++) for (int o = back; o <= front; o++) {
                int x = a.px(i, o), z = a.pz(i, o);
                boolean edge = i == -side || i == 2 * h + side, corner = edge && (o == back || o == front);
                Direction to = edge ? i < 0 ? r.getOpposite() : r : o == back ? t.out.getOpposite() : t.out;
                for (int v = low(x, z) - 2; v < w1 + 5; v++) set(x, v, z, stone(x, v, z, y, to, corner && t.kind == 1, Stonework.Form.FULL));
                for (int v = w1 + 5; v < w1 + 9; v++) set(x, v, z, AIR);
            }
            // the way through, with a pointed or round head, portcullis and leaves
            for (int o = back; o <= front; o++) for (int i = 0; i <= 2 * h; i++) {
                for (int v = 0; v < high; v++) a.set(i, y + v - base, o, AIR);
                a.set(i, y - 1 - base, o, Stonework.hash(x0 + a.px(i, o), 1, z0 + a.pz(i, o), 7) < 0.7 ? pal.rubble() : pal.dressed());
                if (o == front || o == back) { set(a.px(i, o), y + high, a.pz(i, o), pal.dressed()); }
            }
            BlockState arch = arid ? pal.rubbleStairs() : pal.dressedStairs();
            for (int o = back; o <= front; o++) {
                a.set(0, y + high - 1 - base, o, stair(arch, Direction.WEST, true));
                a.set(2 * h, y + high - 1 - base, o, stair(arch, Direction.EAST, true));
            }
            for (int o : new int[]{front, back}) for (int i : new int[]{-1, 2 * h + 1}) for (int v = 0; v < high; v++) set(a.px(i, o), y + v, a.pz(i, o), pal.dressed());
            int bars = front - 1;
            for (int i = 1; i < 2 * h; i++) a.set(i, y + high - 1 - base, bars, B("iron_bars"));
            BlockState leaf = B(pal.wood().equals("bamboo") ? "jungle_trapdoor" : "dark_oak_trapdoor").trySetValue(BlockStateProperties.OPEN, true);
            for (int n = 1; n <= 2; n++) for (int v = 0; v < high - 1; v++) {
                a.set(0, y + v - base, bars - n, leaf.trySetValue(BlockStateProperties.HORIZONTAL_FACING, Direction.EAST));
                a.set(2 * h, y + v - base, bars - n, leaf.trySetValue(BlockStateProperties.HORIZONTAL_FACING, Direction.WEST));
            }
            a.set(h, y + high - 1 - base, (front + back) / 2 - (t.kind == 0 ? 0 : 1), hanging(B("lantern")));
            if (t.kind == 0) {   // a box on corbels over the arch
                for (int i = 1; i < 2 * h; i++) {
                    a.set(i, w1 - 2 - base, 1, stair(arch, Direction.SOUTH, true));
                    int x = a.px(i, 1), z = a.pz(i, 1);
                    set(x, w1 - 1, z, pal.dressed());
                    set(x, w1, z, stone(x, w1, z, y, t.out));
                    set(x, w1 + 1, z, i == h ? AIR : stone(x, w1 + 1, z, y, t.out));
                    set(a.px(i, 0), w1, a.pz(i, 0), AIR);
                    set(a.px(i, 0), w1 + 1, a.pz(i, 0), AIR);
                }
                return;
            }
            // the room over the way
            int in0 = t.kind == 1 ? -2 : 0, in1 = t.kind == 1 ? 2 * h + 2 : 2 * h, o0 = back + 1, o1 = front - 1;
            List<int[]> cells = new ArrayList<>();
            for (int i = in0; i <= in1; i++) for (int o = o0; o <= o1; o++) {
                for (int v = w1; v < w1 + 4; v++) a.set(i, v - base, o, AIR);
                a.set(i, w1 - 1 - base, o, look.board);
                set(a.px(i, o), w1 + 4, a.pz(i, o), pal.dressed());
                cells.add(new int[]{a.px(i, o), a.pz(i, o)});
            }
            for (int i : new int[]{in0 + 1, h, in1 - 1}) for (int v = 1; v < 3; v++) a.set(i, w1 + v - base, front, B("iron_bars"));
            a.set(h, w1 + 1 - base, back, look.pane);
            a.set(h, w1 + 2 - base, back, look.pane);
            Box b = new Box(Math.min(a.px(in0, o0), a.px(in1, o1)), Math.min(a.pz(in0, o0), a.pz(in1, o1)), Math.max(a.px(in0, o0), a.px(in1, o1)), Math.max(a.pz(in0, o0), a.pz(in1, o1)));
            List<Door> doors = new ArrayList<>();
            if (t.kind == 1) for (int s : new int[]{-1, 1}) {
                Direction o = s < 0 ? r.getOpposite() : r;
                int i = s < 0 ? -side : 2 * h + side;
                for (int n : new int[]{-1, 0, -2, 1}) {
                    int x = a.px(i, n) + o.getStepX(), z = a.pz(i, n) + o.getStepZ();
                    if (!deck(q, x, z, w1)) continue;
                    Door c = new Door(a.px(i, n), a.pz(i, n), 1, o, w1, true);
                    cut(c);
                    doors.add(c);
                    break;
                }
            }
            int[] lv = {w1, w1 + 5};
            Steps up = new Steps(cells, (b.x0() + b.x1()) / 2, (b.z0() + b.z1()) / 2);
            if (t.kind == 1) up.climb(lv, doors);
            Room m = new Room(k, b, w1 - base, w1 + 4 - base);
            for (Door c : doors) m.keep(c.ix(), c.iz());
            if (t.kind == 2) for (int s : new int[]{in0, in1}) for (int o = o0; o <= o1; o++) m.keep(a.px(s, o), a.pz(s, o));
            up.mark(m, w1);
            if (!ruin) k.apart(2900 + q.no, () -> { m.anywhere(B("chest")); m.anywhere(Inside.barrel()); in.table(m); m.lamp(); });
            k.mark(BuildingCatalogue.PLACE_GUARD, t.x, w1 - base, t.z);
            // battlements over it
            for (int i = -side; i <= 2 * h + side; i++) for (int o = back; o <= front; o++) {
                boolean end = i == -side || i == 2 * h + side;
                if (o != back && o != front && (!end || t.kind == 2)) continue;
                int u = end ? o - back : Math.abs(i - h);
                battlement(a.px(i, o), w1 + 5, a.pz(i, o), y, o == back ? t.out.getOpposite() : o == front ? t.out : end && i < 0 ? r.getOpposite() : r, end && (o == back || o == front) ? 0 : u);
            }
            for (int i : new int[]{-1, 2 * h + 1}) if (!ruin) a.set(i, y + 3 - base, front + 1, facing(B(colour + "_wall_banner"), Direction.NORTH));
        }

        /** The deck over the ditch before a gate. */
        private void bridge(Ward q) {
            Gate t = q.gate;
            Direction r = t.out.getClockWise();
            int h = t.half;
            Face a = f.new Face(t.x - r.getStepX() * h, t.z - r.getStepZ() * h, 2 * h + 1, t.out);
            int from = t.kind == 0 ? 1 : t.kind == 1 ? 4 : 3;
            for (int o = from; o <= MOAT + 1; o++) for (int i = -1; i <= 2 * h + 1; i++) {
                int x = a.px(i, o), z = a.pz(i, o);
                if (!l.has(x, z)) continue;
                boolean over = yard[z * l.w + x] == DITCH, edge = i < 0 || i > 2 * h;
                for (int v = t.y; v < Math.max(l.ground(x, z), t.y) + 4; v++) set(x, v, z, AIR);
                if (over) {
                    set(x, t.y - 1, z, edge ? Frame.log(look.post, t.out.getAxis()) : look.board);
                    if (edge) set(x, t.y, z, look.fence);
                    if (edge && (o - from) % 3 == 1) for (int v = ground(x, z) - 1; v < t.y - 1; v++) set(x, v, z, stone(x, v, z, ground(x, z), r));
                } else if (!edge) for (int v = Math.min(ground(x, z), t.y) - 2; v < t.y; v++) set(x, v, z, v == t.y - 1 ? pal.rubble() : B("coarse_dirt"));
            }
        }

        // ================================================================================================= buildings

        void house(House h) {
            phase(pal, Integer.MAX_VALUE);
            if (h.type != null) {
                short[] g = new short[h.w * h.d];
                BuildingSite s = new BuildingSite(h.type, h.variant, x0 + h.x, z0 + h.z, h.front, h.y, Kit.mix(l.seed, 77 + h.no), pal, 30, (char) 0, g, 0, false, false, l.wealth, ruin ? 0 : 2);
                for (int j = 0; j < h.d; j++) for (int i = 0; i < h.w; i++) g[j * h.w + i] = (short) ground(s.worldX(i, j) - x0, s.worldZ(i, j) - z0);
                BuildingCatalogue.place(s, new Onto());
                return;
            }
            for (int z = h.z; z < h.z + h.sz(); z++) for (int x = h.x; x < h.x + h.sx(); x++) {
                for (int y = low(x, z) - 1; y < h.y; y++) set(x, y, z, stone(x, y, z, h.y - 1, null));
                for (int y = h.y; y < h.y + 12; y++) set(x, y, z, AIR);
            }
            k.view(h.x, h.z, h.w, h.d, h.front, () -> k.lift(h.y - base, () -> {
                k.stage(4000 + h.no);
                switch (h.use) {
                    case HALL -> hall(h);
                    case QUARTERS -> quarters(h);
                    case KITCHEN -> kitchen(h);
                    case LODGING -> lodging(h);
                    default -> store(h);
                }
            }));
        }

        private Look.Wall wall() { return look.single == Look.Wall.LIME || look.single == Look.Wall.MUD ? look.single : Look.Wall.STONE; }

        /** The great hall: open hearth or fireplace, long tables, the holder's seat at the end. */
        private void hall(House h) {
            Box b = new Box(0, 0, h.w - 1, h.d - 1);
            int high = 5, c = h.w / 2;
            sh.simple(b, high, wall(), true, true, 1);
            Face a = f.face(b, Direction.NORTH);
            sh.clear(a, c - 1, c, 0, 2);
            f.doubleDoor(a, c - 1, 0, look.door);
            Room r = in.room(new Box(1, 1, h.w - 2, h.d - 2), 0, high + 1);
            int mz = h.d / 2;
            in.hearth(r, 1, mz, Direction.WEST, high + 1);
            for (int z = mz - 1; z <= mz + 1; z++) if (r.fits(h.w - 2, z)) r.put(h.w - 2, z, stair(look.boardStair, Direction.EAST, false));
            for (int z = mz - 1; z <= mz + 1; z++) r.put(h.w - 4, z, look.board);
            for (int x = 4; x <= h.w - 7; x++) if (Math.abs(x - c) > 1 || h.d > 8) {
                int z = h.d - 3;
                if (r.put(x, z, look.fence)) r.on(x, z, look.plate);
                r.put(x, z + 1, stair(look.boardStair, Direction.SOUTH, false));
            }
            for (int z : new int[]{2, h.d - 3}) if (k.free(h.w - 2, 3, z)) k.set(h.w - 2, 3, z, facing(B(colour + "_wall_banner"), Direction.WEST));
            for (int x = 3; x < h.w - 2; x += 5) r.lamp(x, mz);
        }

        /** Beds of the garrison, a table, arms on the wall. */
        private void quarters(House h) {
            Box b = new Box(0, 0, h.w - 1, h.d - 1);
            sh.simple(b, 4, wall(), true, true, 1);
            Face a = f.face(b, Direction.NORTH);
            int c = h.w / 2;
            sh.clear(a, c, c, 0, 2);
            sh.door(a, c, false);
            Room r = in.room(new Box(1, 1, h.w - 2, h.d - 2), 0, 5);
            in.hearth(r, 1, h.d / 2, Direction.WEST, 5);
            r.beds(h.w / 2);
            in.table(r);
            r.anywhere(B("chest"));
            r.anywhere(B("fletching_table"));
            in.lamps(r);
        }

        private void kitchen(House h) {
            Box b = new Box(0, 0, h.w - 1, h.d - 1);
            sh.simple(b, 4, wall(), true, true, 1);
            Face a = f.face(b, Direction.NORTH);
            int c = h.w / 2;
            sh.clear(a, c, c, 0, 2);
            sh.door(a, c, false);
            Room r = in.room(new Box(1, 1, h.w - 2, h.d - 2), 0, 5);
            in.hearth(r, 1, h.d / 2, Direction.WEST, 5);
            r.job(h.w - 2, h.d - 2, facing(B("smoker"), Direction.WEST), "butcher");
            r.anywhere(B("water_cauldron").trySetValue(BlockStateProperties.LEVEL_CAULDRON, 3));
            r.anywhere(Inside.barrel());
            r.anywhere(Inside.barrel());
            in.table(r);
            in.lamps(r);
        }

        private void lodging(House h) {
            Box b = new Box(0, 0, h.w - 1, h.d - 1);
            sh.simple(b, 4, wall(), true, true, 1);
            Face a = f.face(b, Direction.NORTH);
            int c = h.w / 2;
            sh.clear(a, c, c, 0, 2);
            sh.door(a, c, false);
            Room r = in.room(new Box(1, 1, h.w - 2, h.d - 2), 0, 5);
            in.hearth(r, h.w - 2, h.d / 2, Direction.EAST, 5);
            in.chamber(r, 2);
        }

        private void store(House h) {
            Box b = new Box(0, 0, h.w - 1, h.d - 1);
            sh.simple(b, 4, wall(), false, true, 1);
            Face a = f.face(b, Direction.NORTH);
            int c = h.w / 2;
            sh.door(a, c, false);
            Room r = in.room(new Box(1, 1, h.w - 2, h.d - 2), 0, 5);
            for (int i = 0; i < h.w; i++) r.against(k.chance(0.6) ? Direction.SOUTH : k.chance(0.5) ? Direction.EAST : Direction.WEST, k.chance(0.75) ? Inside.barrel() : B(k.pick("hay_block", "chest", "decorated_pot")));
            in.lamps(r);
        }

        /** What else stands about in a yard, and the bridge. */
        private void things() {
            Ward q = wards.get(wards.size() - 1);
            if (ditched(q)) bridge(q);
        }

        /** The castle as a place other designs are drawn onto. */
        private final class Onto implements BlockSink {
            public boolean writable(int x, int z) { return l.has(x - x0, z - z0); }

            public BlockState get(int x, int y, int z) { return at(x - x0, y, z - z0); }

            public void set(int x, int y, int z, BlockState s) { Drawing.this.set(x - x0, y, z - z0, s); }

            public int surface(int x, int z) { return ground(x - x0, z - z0); }

            public int waterSurface(int x, int z) { return Integer.MIN_VALUE; }

            public int minY() { return base - 30; }

            public int maxY() { return base + 90; }

            public void spawnVillager(double x, double y, double z, String profession) { k.c.villager((int) Math.floor(x) - x0, (int) Math.floor(y) - base, (int) Math.floor(z) - z0, profession); }

            public void spawnAnimal(double x, double y, double z, String type) { k.c.animal((int) Math.floor(x) - x0, (int) Math.floor(y) - base, (int) Math.floor(z) - z0, type); }
        }

        // ================================================================================================= light

        /** Puts torches where it would be dark enough for monsters: on floors, walks and yards inside the walls. */
        private void lights() {
            int w = l.w, d = l.d, y0 = Integer.MAX_VALUE, y1 = base + k.top() + 2;
            for (int i = 0; i < land.length; i++) if (yard[i] != 0 && yard[i] < DITCH) y0 = Math.min(y0, land[i]);
            y0 -= 3;
            int h = y1 - y0, n = w * d;
            byte[] light = new byte[n * h], clear = new byte[n * h];   // clear: 0 stone, 1 air, 2 something light passes
            int[] queue = new int[n * h];
            int tail = 0;
            for (int y = 0; y < h; y++) for (int z = 0; z < d; z++) for (int x = 0; x < w; x++) {
                int i = y * n + z * w + x;
                BlockState b = at(x, y + y0, z);
                clear[i] = (byte) (b.isAir() ? 1 : Kit.full(b) && b.canOcclude() ? 0 : 2);
                if (Kit.isLight(b)) { light[i] = (byte) b.getLightEmission(); queue[tail++] = i; }
            }
            flood(light, clear, queue, tail, w, d, h);
            int[] seen = new int[n * h], back = new int[4000];
            int turn = 0;
            for (int pass = 0; pass < 2; pass++) for (int y = 2; y < h - 2; y++) for (int z = 2; z < d - 2; z++) for (int x = 2; x < w - 2; x++) {
                int i = y * n + z * w + x;
                byte in = yard[z * w + x];
                if (light[i] > 0 || clear[i] == 0 || clear[i + n] == 0 || clear[i - n] != 0 || y + y0 < ground(x, z)) continue;
                if (in == 0 || in >= DITCH) { boolean tower = false; for (Tower t : towers) tower |= t.in(x, z, t.r + 1); if (!tower) continue; }
                turn++;
                int j = -1, head = 0, end = 0;   // the nearest place at head height with a wall behind it, as light goes
                back[end++] = i;
                seen[i] = turn;
                while (head < end && j < 0) {
                    int c = back[head++], cx = c % w, cz = c / w % d, cy = c / n;
                    if (cy > 2 && clear[c] == 1 && clear[c - n] == 1 && clear[c - 2 * n] == 0) for (Direction o : Frame.SIDES) {
                        int p = c + o.getStepX() + o.getStepZ() * w, py = cy + y0;
                        if (j >= 0 || clear[p] != 0 || k.at(cx + o.getStepX(), py - base, cz + o.getStepZ()).isAir()) continue;
                        set(cx, py, cz, facing(B("wall_torch"), o.getOpposite()));
                        j = c;
                    }
                    if (end > back.length - 8 || Math.abs(cx - x) + Math.abs(cy - y) + Math.abs(cz - z) > (pass == 0 ? 6 : 9)) continue;
                    for (int s : new int[]{1, -1, w, -w, n, -n}) { int p = c + s; if (p >= 0 && p < clear.length && clear[p] != 0 && seen[p] != turn) { seen[p] = turn; back[end++] = p; } }
                }
                if (j < 0) {   // no wall near: a post, in the yard only
                    if (pass == 0 && y + y0 == ground(x, z) && clear[i] == 1 && clear[i + n] == 1 && clear[i + 1] == 1 && clear[i - 1] == 1 && clear[i + w] == 1 && clear[i - w] == 1) {
                        set(x, y + y0, z, look.fence);
                        set(x, y + 1 + y0, z, B("lantern"));
                        j = i + n;
                    } else continue;
                }
                light[j] = 14;
                queue[0] = j;
                flood(light, clear, queue, 1, w, d, h);
            }
        }

        private static void flood(byte[] light, byte[] clear, int[] q, int tail, int w, int d, int h) {
            int n = w * d, cap = q.length, head = 0, count = tail;
            tail %= cap;
            while (count > 0) {
                int i = q[head];
                head = (head + 1) % cap;
                count--;
                int v = light[i] - 1;
                if (v <= 0) continue;
                int x = i % w, z = i / w % d, y = i / n;
                for (int s = 0; s < 6; s++) {
                    int j = switch (s) { case 0 -> x > 0 ? i - 1 : -1; case 1 -> x < w - 1 ? i + 1 : -1; case 2 -> z > 0 ? i - w : -1; case 3 -> z < d - 1 ? i + w : -1; case 4 -> y > 0 ? i - n : -1; default -> y < h - 1 ? i + n : -1; };
                    if (j < 0 || clear[j] == 0 || light[j] >= v || count >= cap) continue;
                    light[j] = (byte) v;
                    q[tail] = j;
                    tail = (tail + 1) % cap;
                    count++;
                }
            }
        }
    }
}
