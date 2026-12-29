package com.github.xandergos.terraindiffusionmc.worldgen.disturbance;

import com.github.xandergos.terraindiffusionmc.world.SeaLevelShift;
import com.github.xandergos.terraindiffusionmc.world.WorldDisturbance;
import com.github.xandergos.terraindiffusionmc.worldgen.disturbance.DisturbanceField.Sample;
import com.github.xandergos.terraindiffusionmc.worldgen.disturbance.DisturbanceRegimes.Regime;
import com.github.xandergos.terraindiffusionmc.trees.block.LivingWood;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.Holder;
import net.minecraft.core.Registry;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.tags.BlockTags;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.DoublePlantBlock;
import net.minecraft.world.level.block.RotatedPillarBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import net.minecraft.world.level.chunk.ChunkGenerator;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.levelgen.feature.ConfiguredFeature;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Places what disturbances leave behind, once per chunk just before {@code freeze_top_layer}: charred and
 * weathered snags and fallen logs where the veto removed trees (same species and size), wind-aligned logs with
 * root plates in windthrow gaps, the young even-aged cohort of old burns, shrubs and tall herbs in avalanche
 * paths, broken logs and boulders of the local rock on runout fans and slide deposits, bare scar ground, and
 * fireweed and charcoal in fresh burns.
 *
 * <p>Every object belongs to the chunk holding its origin (a vetoed tree, or a point of a jittered lattice inside
 * the chunk) and may reach into the neighbouring chunks, as trees do; each write goes only into air or plants.
 * All choices come from position hashes: no shared random stream is drawn.
 */
public final class DisturbanceFeature {
    private static final long S_PLANT = 0x91A47L, S_LAT = 0x1A77L, S_OBJ = 0x0B1EL, S_GROUND = 0x96D1L, S_TREE = 0x7AEEL;
    private static final Block BLACK_TERRACOTTA = BuiltInRegistries.BLOCK.getValue(Identifier.withDefaultNamespace("black_terracotta"));
    private static volatile Map<String, Holder<ConfiguredFeature<?, ?>>> features;
    private static volatile RegistryAccess featuresFor;

    private DisturbanceFeature() {
    }

    /** Called once per chunk (from {@code freeze_top_layer}) with the chunk's origin. */
    public static void placeChunk(WorldGenLevel level, ChunkGenerator generator, BlockPos origin) {
        if (!WorldDisturbance.enabled()) return;
        if (!SeaLevelShift.isOurs(generator)) return;
        int x0 = origin.getX() & ~15, z0 = origin.getZ() & ~15;
        List<DisturbanceHooks.Vetoed> vetoed = DisturbanceHooks.takeVetoed(x0, z0);
        Sample s = DisturbanceHooks.sample(level.getSeed(), x0, z0);
        if (s == null || !s.any) return;
        new Placer(level, generator, s).run(vetoed);
    }

    private static Holder<ConfiguredFeature<?, ?>> feature(RegistryAccess access, String name) {
        if (featuresFor != access) {
            synchronized (DisturbanceFeature.class) {
                if (featuresFor != access) {
                    features = new HashMap<>();
                    featuresFor = access;
                }
            }
        }
        Map<String, Holder<ConfiguredFeature<?, ?>>> m = features;
        synchronized (m) {
            if (m.containsKey(name)) return m.get(name);
            Registry<ConfiguredFeature<?, ?>> reg = access.lookupOrThrow(Registries.CONFIGURED_FEATURE);
            Optional<? extends Holder<ConfiguredFeature<?, ?>>> h = reg.get(Identifier.fromNamespaceAndPath("terrain-diffusion-mc", "tree/" + name));
            Holder<ConfiguredFeature<?, ?>> v = h.isPresent() ? h.get() : null;
            m.put(name, v);
            return v;
        }
    }

    private static final class Placer {
        final WorldGenLevel level;
        final ChunkGenerator gen;
        final Sample s;
        final long seed;
        final int[] ground = new int[256];
        /**
         * Plants by species grows the young trees of burns and windthrow gaps itself (an even-aged cohort chosen from
         * the zone's species by the time since the event), so the regime's cohort trees and seedlings are left out.
         */
        final boolean flora = com.github.xandergos.terraindiffusionmc.world.WorldFlora.enabled();
        /** Living trees: shrubs, stubs and logs are made of branches. */
        final boolean living = com.github.xandergos.terraindiffusionmc.world.WorldFlora.livingTrees();
        final BlockPos.MutableBlockPos mp = new BlockPos.MutableBlockPos();

        /** The living wood of a log block. */
        static LivingWood wood(BlockState log) {
            LivingWood w = LivingWood.get(BuiltInRegistries.BLOCK.getKey(log.getBlock()).getPath().replace("_log", ""));
            return w == null || w.branch() == null ? LivingWood.get("weathered") : w;
        }

        Placer(WorldGenLevel level, ChunkGenerator gen, Sample s) {
            this.level = level;
            this.gen = gen;
            this.s = s;
            this.seed = level.getSeed();
        }

        void run(List<DisturbanceHooks.Vetoed> vetoed) {
            for (int c = 0; c < 256; c++) ground[c] = s.type[c] == DisturbanceField.NONE ? Integer.MIN_VALUE : groundY(s.x0 + (c & 15), s.z0 + (c >> 4));
            // 1. ground: clear the understory of fresh burns, bare scar soil, herbs
            for (int c = 0; c < 256; c++) if (ground[c] != Integer.MIN_VALUE) groundAndPlants(c);
            // 2. young trees and shrubs on lattices
            lattice();
            // 3. what is left of the trees the field removed
            for (DisturbanceHooks.Vetoed v : vetoed) if (s.contains(v.x(), v.z())) remnant(v);
            // 4. boulders and broken logs on fans and deposits
            debris();
        }

        Regime regime(int c) {
            return DisturbanceRegimes.of(s.biome[c]);
        }

        double u(long salt, int x, int z, int i) {
            return DHash.u(DHash.h(seed, salt, x, z), i);
        }

        // -------------------------------------------------------------------------------- ground and plants

        void groundAndPlants(int c) {
            int x = s.x0 + (c & 15), z = s.z0 + (c >> 4), gy = ground[c];
            byte type = s.type[c];
            int age = s.age[c];
            Regime r = regime(c);
            boolean biomeGround = r != null && r.biomeGround();
            double n = DHash.noise(seed, S_GROUND, x, z, 5);
            double u0 = u(S_PLANT, x, z, 0), u1 = u(S_PLANT, x, z, 1);
            BlockPos top = new BlockPos(x, gy, z), above = top.above();
            switch (type) {
                case DisturbanceField.BURN -> {
                    if (s.sev[c] == DisturbanceField.SEV_SURFACE || biomeGround) return;
                    if (age < 8) {
                        clearPlants(x, gy, z);
                        if (n > 0.1) setSoil(top, Blocks.COARSE_DIRT.defaultBlockState());
                    }
                    if (age >= 2 && age < 25) {
                        // fireweed in drifts, grasses, berries and seedlings
                        double fw = DHash.noise(seed, S_GROUND + 1, x, z, 9);
                        if (fw > 0.25 && u0 < 0.45) plant(above, u1 < 0.7 ? Blocks.ALLIUM : Blocks.PINK_TULIP);
                        else if (u0 < 0.22) plant(above, Blocks.SHORT_GRASS);
                        else if (u0 < 0.27 && age >= 4) doublePlant(above, Blocks.TALL_GRASS);
                        else if (u0 < 0.29 && r != null && r.cohort() != null && r.aval() > 0) plant(above, Blocks.SWEET_BERRY_BUSH);
                        else if (u0 < 0.31 && age >= 3 && age < 15 && !flora) plant(above, sapling(r, u1));
                    }
                }
                case DisturbanceField.CHUTE, DisturbanceField.FAN -> {
                    if (u0 < 0.18) plant(above, Blocks.SHORT_GRASS);
                    else if (u0 < 0.26) doublePlant(above, Blocks.TALL_GRASS);
                    else if (u0 < 0.31) doublePlant(above, Blocks.LARGE_FERN);
                    else if (u0 < 0.35) plant(above, Blocks.BUSH);
                    else if (u0 < 0.37) plant(above, u1 < 0.5 ? Blocks.CORNFLOWER : Blocks.ALLIUM);
                }
                case DisturbanceField.SCAR, DisturbanceField.SLIDE, DisturbanceField.DEPOSIT -> {
                    if (age < 8) clearPlants(x, gy, z);
                    if (age < 25) {
                        BlockState g;
                        if (type == DisturbanceField.SCAR && s.slope[c] >= 0.9) g = localRock(x, gy, z, Blocks.GRAVEL.defaultBlockState());
                        else if (n > 0.35) g = Blocks.GRAVEL.defaultBlockState();
                        else if (n > -0.2) g = Blocks.COARSE_DIRT.defaultBlockState();
                        else if (type == DisturbanceField.DEPOSIT && r != null && r.wet() && n < -0.6) g = Blocks.MUD.defaultBlockState();
                        else g = Blocks.ROOTED_DIRT.defaultBlockState();
                        setSoil(top, g);
                    }
                    if (age >= 5 && u0 < Math.min(0.3, age * 0.015)) plant(above, Blocks.SHORT_GRASS);
                }
                case DisturbanceField.WINDTHROW -> {
                    if (age < 30) {
                        if (u0 < 0.10) plant(above, Blocks.FERN);
                        else if (u0 < 0.14) doublePlant(above, Blocks.LARGE_FERN);
                        else if (u0 < 0.16 && age >= 2 && !flora) plant(above, sapling(r, u1));
                    }
                }
                default -> {
                }
            }
        }

        Block sapling(Regime r, double u) {
            String[] co = r != null ? r.cohort() : null;
            String t = co != null && co.length > 0 ? co[(int) (u * co.length)] : "birch";
            return switch (t) {
                case "pine", "black_spruce", "hemlock", "sitka_spruce", "pinyon", "juniper", "longleaf_pine", "redwood_young" -> Blocks.SPRUCE_SAPLING;
                case "oak", "alder" -> Blocks.OAK_SAPLING;
                case "rainforest_understory" -> Blocks.JUNGLE_SAPLING;
                case "eucalypt" -> Blocks.ACACIA_SAPLING;
                default -> Blocks.BIRCH_SAPLING;
            };
        }

        // -------------------------------------------------------------------------------- lattices

        // Densities: undisturbed forest here carries about 30 stems/ha; spacing 4 is 625 points/ha and spacing 6 is
        // 278. About a tenth of the attempts on burned ground succeed (space, soil, slope), so the young stand of
        // 15-45 years uses 0.15-0.3 to land near 15-30 stems/ha against about 30 in the mature forest.
        void lattice() {
            latticePass(4, 0);
            latticePass(6, 1);
        }

        /** Jittered lattice points inside the chunk, spacing {@code sp}; {@code pass} picks what it places. */
        void latticePass(int sp, int pass) {
            long ci0 = Math.floorDiv(s.x0, sp), ci1 = Math.floorDiv(s.x0 + 15, sp);
            long cj0 = Math.floorDiv(s.z0, sp), cj1 = Math.floorDiv(s.z0 + 15, sp);
            for (long ci = ci0; ci <= ci1; ci++) for (long cj = cj0; cj <= cj1; cj++) {
                long h = DHash.h(seed, S_LAT + pass, ci, cj);
                int x = (int) (ci * sp + Math.min(sp - 1, (int) (DHash.u(h, 0) * (sp - 1)))), z = (int) (cj * sp + Math.min(sp - 1, (int) (DHash.u(h, 1) * (sp - 1))));
                if (!s.contains(x, z)) continue;
                int c = s.idx(x, z);
                if (ground[c] == Integer.MIN_VALUE) continue;
                Regime r = regime(c);
                if (r == null) continue;
                double p = DHash.u(h, 2), pick = DHash.u(h, 3);
                byte type = s.type[c];
                int age = s.age[c];
                String what = null;
                boolean crown = type == DisturbanceField.BURN && s.sev[c] != DisturbanceField.SEV_SURFACE;
                if (pass == 0) {
                    if (crown && age >= 8 && age < 25 && p < 0.14) what = pickOf(r.shrubs(), pick);
                    else if (crown && !flora && age >= 15 && age < 45 && p < (age < 25 ? 0.15 : 0.3)) what = pickOf(r.cohort(), pick);
                    else if ((type == DisturbanceField.CHUTE && s.strength[c] >= 50 || type == DisturbanceField.FAN) && p < 0.3) what = pickOf(r.shrubs(), pick);
                    else if ((type == DisturbanceField.SCAR || type == DisturbanceField.SLIDE || type == DisturbanceField.DEPOSIT) && age >= 10 && p < 0.25) what = pickOf(r.shrubs(), pick);
                } else {
                    if (crown && !flora && age >= 45 && age < 80 && p < 0.1) what = pickOf(r.cohort(), pick);
                    else if (type == DisturbanceField.WINDTHROW && !flora && age >= 10 && p < 0.12) what = pickOf(r.cohort(), pick);
                    else if (type == DisturbanceField.CHUTE && s.strength[c] < 50 && p < 0.4) what = pickOf(r.shrubs(), pick);
                }
                if (what != null) placeTree(what, x, ground[c] + 1, z, DHash.h(seed, S_TREE, x, z));
            }
        }

        String pickOf(String[] list, double u) {
            if (list == null || list.length == 0) return null;
            return list[Math.min(list.length - 1, (int) (u * list.length))];
        }

        void placeTree(String name, int x, int y, int z, long h) {
            if (living) {
                BlockState now = level.getBlockState(mp.set(x, y, z));
                if (!now.isAir() && !isPlant(now)) return;
                clearPlants(x, y - 1, z);
                com.github.xandergos.terraindiffusionmc.worldgen.flora.FloraFeature.placeLiving(level, name, new BlockPos(x, y, z), h);
                return;
            }
            Holder<ConfiguredFeature<?, ?>> f = feature(level.registryAccess(), name);
            if (f == null) return;
            BlockState at = level.getBlockState(mp.set(x, y, z));
            if (!at.isAir() && !isPlant(at)) return;
            if (isPlant(at)) clearPlants(x, y - 1, z);
            DisturbanceHooks.EXEMPT.set(Boolean.TRUE);
            try {
                f.value().place(level, gen, RandomSource.create(h), new BlockPos(x, y, z));
            } finally {
                DisturbanceHooks.EXEMPT.set(Boolean.FALSE);
            }
        }

        // -------------------------------------------------------------------------------- remnants of trees

        void remnant(DisturbanceHooks.Vetoed v) {
            int c = s.idx(v.x(), v.z());
            byte type = s.type[c];
            int age = s.age[c];
            int gy = ground[c];
            if (gy == Integer.MIN_VALUE) return;
            long h = DHash.h(seed, S_OBJ, v.x(), v.z());
            double u0 = DHash.u(h, 0), u1 = DHash.u(h, 1), u2 = DHash.u(h, 2), u3 = DHash.u(h, 3);
            float left = com.github.xandergos.terraindiffusionmc.world.WorldDeadwood.remnants();
            if (left < 1f && DHash.u(h, 9) >= left) return;
            Regime r = regime(c);
            BlockState trunk = v.trunk().hasProperty(RotatedPillarBlock.AXIS) ? v.trunk() : Blocks.SPRUCE_LOG.defaultBlockState();
            int height = Math.max(3, v.height());
            double down = Float.isNaN(s.down[c]) ? 2 * Math.PI * u3 : s.down[c];
            switch (type) {
                case DisturbanceField.BURN -> {
                    if (s.sev[c] == DisturbanceField.SEV_SURFACE || age >= 45) return;
                    BlockState charred = Blocks.DARK_OAK_LOG.defaultBlockState();
                    BlockState weathered = stripped(trunk);
                    // snags fall with a half-life of about 5-6 years; most are down as logs by 15-25 years
                    if (u0 < Math.exp(-age / 8.0)) {
                        int hgt = (int) Math.round(height * (0.6 + 0.3 * u1));
                        snag(v.x(), gy, v.z(), hgt, age < 6 ? charred : weathered);
                        if (age < 8 && !(r != null && r.biomeGround())) charcoal(v.x(), v.z(), h);
                    } else if (age >= 3 && age < 40) {
                        double ang = (u2 < 0.5 ? down : s.dir[c] * (2 * Math.PI / 256)) + Math.toRadians(40) * (2 * u1 - 1);
                        log(v.x(), v.z(), ang, (int) Math.round(height * 0.8), age < 6 ? charred : trunk, age >= 15 && r != null && r.wet());
                    }
                }
                case DisturbanceField.WINDTHROW -> {
                    double wind = (s.dir[c] & 0xFF) * (2 * Math.PI / 256) + Math.toRadians(20) * (DHash.gauss(h, 4) * 0.9);
                    int len = (int) Math.round(height * 0.85);
                    boolean mossy = age >= 15 && r != null && r.wet();
                    if (u0 < 0.3) {
                        // snapped: a stub, the stem lying downwind of it
                        int stub = 1 + (int) (u1 * 3);
                        snag(v.x(), gy, v.z(), stub, stripped(trunk));
                        int sx = v.x() + (int) Math.round(Math.cos(wind) * 2), sz = v.z() + (int) Math.round(Math.sin(wind) * 2);
                        log(sx, sz, wind, Math.max(3, len - stub - 1), trunk, mossy);
                    } else if (log(v.x(), v.z(), wind, len, trunk, mossy) && age < 30) {
                        rootPlate(v.x(), v.z(), wind, h);
                    }
                }
                case DisturbanceField.CHUTE -> {
                    if (s.strength[c] < 50 && u0 < 0.45) snag(v.x(), gy, v.z(), 2 + (int) (u1 * 3), stripped(trunk));
                }
                case DisturbanceField.FAN, DisturbanceField.DEPOSIT, DisturbanceField.SLIDE -> {
                    if (u0 < 0.5) log(v.x(), v.z(), 2 * Math.PI * u1, 2 + (int) (u2 * 3), u3 < 0.5 ? trunk : stripped(trunk), false);
                }
                default -> {
                }
            }
        }

        // -------------------------------------------------------------------------------- debris

        void debris() {
            int sp = 5;
            long ci0 = Math.floorDiv(s.x0, sp), ci1 = Math.floorDiv(s.x0 + 15, sp);
            long cj0 = Math.floorDiv(s.z0, sp), cj1 = Math.floorDiv(s.z0 + 15, sp);
            for (long ci = ci0; ci <= ci1; ci++) for (long cj = cj0; cj <= cj1; cj++) {
                long h = DHash.h(seed, S_LAT + 7, ci, cj);
                int x = (int) (ci * sp + (int) (DHash.u(h, 0) * (sp - 1))), z = (int) (cj * sp + (int) (DHash.u(h, 1) * (sp - 1)));
                if (!s.contains(x, z)) continue;
                int c = s.idx(x, z);
                if (ground[c] == Integer.MIN_VALUE) continue;
                byte type = s.type[c];
                double p = DHash.u(h, 2);
                boolean fan = type == DisturbanceField.FAN, dep = type == DisturbanceField.DEPOSIT && s.age[c] < 40;
                if (!fan && !dep) continue;
                double str = s.strength[c] / 100.0;
                if (p < 0.3 * (fan ? str : 1)) boulder(x, ground[c], z, h);
                else if (p < 0.45 * (fan ? str : 1)) {
                    BlockState wood = woodOf(regime(c));
                    log(x, z, 2 * Math.PI * DHash.u(h, 3), 2 + (int) (DHash.u(h, 4) * 3), DHash.u(h, 5) < 0.5 ? wood : stripped(wood), false);
                }
            }
        }

        BlockState woodOf(Regime r) {
            String[] co = r != null ? r.cohort() : null;
            String t = co != null && co.length > 0 ? co[co.length - 1] : "spruce";
            return switch (t) {
                case "birch", "aspen" -> Blocks.BIRCH_LOG.defaultBlockState();
                case "oak", "alder" -> Blocks.OAK_LOG.defaultBlockState();
                case "rainforest_understory" -> Blocks.JUNGLE_LOG.defaultBlockState();
                default -> Blocks.SPRUCE_LOG.defaultBlockState();
            };
        }

        void boulder(int x, int gy, int z, long h) {
            BlockState rock = localRock(x, gy, z, null);
            if (rock == null) return;
            BlockPos p = new BlockPos(x, gy + 1, z);
            if (!placeable(p)) return;
            setBlock(p, rock);
            if (DHash.u(h, 6) < 0.4) {
                Direction d = Direction.from2DDataValue((int) (DHash.u(h, 7) * 4));
                BlockPos q = p.relative(d);
                int gq = groundY(q.getX(), q.getZ());
                if (gq != Integer.MIN_VALUE && Math.abs(gq - gy) <= 1) {
                    BlockPos qq = new BlockPos(q.getX(), gq + 1, q.getZ());
                    if (placeable(qq)) setBlock(qq, rock);
                }
            }
        }

        /** The column's own rock (strata or slope rock below the soil), else {@code fallback}. */
        BlockState localRock(int x, int gy, int z, BlockState fallback) {
            for (int y = gy; y > gy - 16 && y > level.getMinY(); y--) {
                BlockState st = level.getBlockState(mp.set(x, y, z));
                if (st.is(BlockTags.BASE_STONE_OVERWORLD) || st.is(Blocks.SANDSTONE) || st.is(Blocks.RED_SANDSTONE)
                        || st.is(Blocks.CALCITE) || st.is(Blocks.BASALT) || st.is(Blocks.BLACKSTONE)) return st;
            }
            return fallback;
        }

        // -------------------------------------------------------------------------------- objects

        void snag(int x, int gy, int z, int hgt, BlockState state) {
            BlockState s0 = state.hasProperty(RotatedPillarBlock.AXIS) ? state.setValue(RotatedPillarBlock.AXIS, Direction.Axis.Y) : state;
            for (int y = gy + 1; y <= gy + hgt; y++) {
                BlockPos p = new BlockPos(x, y, z);
                if (!placeable(p)) break;
                setBlock(p, s0);
            }
        }

        /**
         * A fallen stem hugging the ground: each block on the local surface + 1, as a stepped log; refused if a
         * step needs a support gap above one block or a block is not free. On slopes, tried across the slope first.
         */
        boolean log(int x, int z, double ang, int len, BlockState wood, boolean mossy) {
            if (!com.github.xandergos.terraindiffusionmc.world.WorldDeadwood.stems()) return false;
            len = Math.max(2, Math.min(14, len));
            int c = s.contains(x, z) ? s.idx(x, z) : -1;
            if (c >= 0 && s.slope[c] > 0.4 && !Float.isNaN(s.down[c])) {
                // stems on steep ground lie within 30 degrees of the contour (downslope ones slide away)
                double c1 = s.down[c] + Math.PI / 2, c2 = s.down[c] - Math.PI / 2;
                double d1 = Math.IEEEremainder(ang - c1, 2 * Math.PI), d2 = Math.IEEEremainder(ang - c2, 2 * Math.PI);
                double base = Math.abs(d1) <= Math.abs(d2) ? c1 : c2, diff = Math.abs(d1) <= Math.abs(d2) ? d1 : d2;
                double lim = Math.toRadians(30);
                ang = base + Math.max(-lim, Math.min(lim, diff));
            }
            if (living) {
                long h = DHash.h(seed, S_OBJ + 1, x, z);
                int gy = groundY(x, z);
                if (gy == Integer.MIN_VALUE) return false;
                return com.github.xandergos.terraindiffusionmc.trees.LivingTreePlacer.fallen(level, new BlockPos(x, gy + 1, z), wood(wood), (float) ang, len,
                        3f + 5f * (float) DHash.u(h, 0), 0.3f + 0.6f * (float) DHash.u(h, 1), false, mossy, h, (gx, gz) -> {
                            if (Math.abs(gx - (s.x0 + 8)) > 23 || Math.abs(gz - (s.z0 + 8)) > 23) return Integer.MIN_VALUE;
                            int g = groundY(gx, gz);
                            return g == Integer.MIN_VALUE || !naturalGround(level.getBlockState(mp.set(gx, g, gz))) ? Integer.MIN_VALUE : g + 1;
                        });
            }
            for (double tryAng : new double[]{ang, ang + 0.5, ang - 0.5}) {
                if (tryLog(x, z, tryAng, len, wood, mossy)) return true;
            }
            return false;
        }

        boolean tryLog(int x, int z, double ang, int len, BlockState wood, boolean mossy) {
            double dx = Math.cos(ang), dz = Math.sin(ang);
            Direction.Axis axis = Math.abs(dx) >= Math.abs(dz) ? Direction.Axis.X : Direction.Axis.Z;
            int[] px = new int[len], pz = new int[len], py = new int[len];
            int prevG = Integer.MIN_VALUE;
            for (int i = 0; i < len; i++) {
                px[i] = (int) Math.floor(x + 0.5 + i * dx);
                pz[i] = (int) Math.floor(z + 0.5 + i * dz);
                if (Math.abs(px[i] - (s.x0 + 8)) > 23 || Math.abs(pz[i] - (s.z0 + 8)) > 23) return false;
                int g = groundY(px[i], pz[i]);
                if (g == Integer.MIN_VALUE) return false;
                if (prevG != Integer.MIN_VALUE && Math.abs(g - prevG) > 1) return false;
                BlockState below = level.getBlockState(mp.set(px[i], g, pz[i]));
                if (!naturalGround(below)) return false;
                if (!placeable(new BlockPos(px[i], g + 1, pz[i]))) return false;
                py[i] = g + 1;
                prevG = g;
            }
            BlockState st = wood.hasProperty(RotatedPillarBlock.AXIS) ? wood.setValue(RotatedPillarBlock.AXIS, axis) : wood;
            for (int i = 0; i < len; i++) {
                BlockPos p = new BlockPos(px[i], py[i], pz[i]);
                clearPlants(px[i], py[i] - 1, pz[i]);
                setBlock(p, st);
                if (mossy && (i & 1) == 0) {
                    BlockPos up = p.above();
                    if (level.getBlockState(up).isAir()) setBlock(up, Blocks.MOSS_CARPET.defaultBlockState());
                }
            }
            return true;
        }

        /** Upturned root plate at the upwind end of a windthrown stem: soil and roots across the stem, 2-3 tall. */
        void rootPlate(int x, int z, double wind, long h) {
            double bx = x - Math.cos(wind), bz = z - Math.sin(wind);
            double px = -Math.sin(wind), pz = Math.cos(wind);
            int half = DHash.u(h, 5) < 0.5 ? 1 : 2;
            for (int t = -half; t <= half; t++) {
                int cx = (int) Math.floor(bx + 0.5 + t * px), cz = (int) Math.floor(bz + 0.5 + t * pz);
                int g = groundY(cx, cz);
                if (g == Integer.MIN_VALUE) continue;
                int hgt = Math.abs(t) == half ? 1 + (int) (DHash.u(h, 6 + t + 2) * 2) : 2 + (int) (DHash.u(h, 6 + t + 2) * 2);
                for (int y = g + 1; y <= g + hgt; y++) {
                    BlockPos p = new BlockPos(cx, y, cz);
                    if (!placeable(p)) break;
                    double q = DHash.u(h, 12 + y - g + 3 * (t + 2));
                    setBlock(p, q < 0.5 ? Blocks.ROOTED_DIRT.defaultBlockState() : q < 0.8 ? Blocks.COARSE_DIRT.defaultBlockState() : Blocks.DIRT.defaultBlockState());
                }
            }
        }

        /** Charcoal and ash round the base of a burnt snag (clustered, a few blocks per snag). */
        void charcoal(int x, int z, long h) {
            for (int dz = -1; dz <= 1; dz++) for (int dx = -1; dx <= 1; dx++) {
                double q = DHash.u(h, 20 + (dz + 1) * 3 + dx + 1);
                if (q > 0.45) continue;
                int cx = x + dx, cz = z + dz;
                if (!s.contains(cx, cz)) continue;
                int g = ground[s.idx(cx, cz)];
                if (g == Integer.MIN_VALUE) continue;
                setSoil(new BlockPos(cx, g, cz), q < 0.2 ? BLACK_TERRACOTTA.defaultBlockState() : Blocks.COARSE_DIRT.defaultBlockState());
            }
        }

        // -------------------------------------------------------------------------------- block helpers

        /**
         * Top ground block of a column (soil, rock, sand), skipping plants, logs and leaves; MIN_VALUE under water, and where people
         * live: they clear up what burnt or came down between their houses, in their fields and on their roads. Nor beside the ways into caves.
         */
        int groundY(int x, int z) {
            if (com.github.xandergos.terraindiffusionmc.village.SettlementVeto.vetoed(x, z, true)
                    || !(level instanceof net.minecraft.server.level.ServerLevel) && com.github.xandergos.terraindiffusionmc.worldgen.cave.CaveWays.trunk(x, z)) return Integer.MIN_VALUE;
            int hint = s.tileTop(x, z);
            if (hint == Integer.MIN_VALUE) hint = level.getHeight(Heightmap.Types.OCEAN_FLOOR_WG, x, z) - 1;
            int lo = Math.max(level.getMinY(), hint - 12);
            for (int y = Math.min(level.getMaxY(), hint + 8); y >= lo; y--) {
                BlockState st = level.getBlockState(mp.set(x, y, z));
                if (st.isAir()) continue;
                if (!st.getFluidState().isEmpty()) return Integer.MIN_VALUE;
                if (st.is(BlockTags.LOGS) || st.is(BlockTags.LEAVES) || isPlant(st) || !st.blocksMotion()) continue;
                return y;
            }
            return Integer.MIN_VALUE;
        }

        boolean naturalGround(BlockState st) {
            // the dirt tag holds no grass block; worlds from before the setting go on without stems on grass
            boolean before = com.github.xandergos.terraindiffusionmc.world.WorldDeadwood.version() == com.github.xandergos.terraindiffusionmc.world.WorldDeadwood.BEFORE;
            return st.is(before ? BlockTags.DIRT : BlockTags.SUBSTRATE_OVERWORLD) || st.is(BlockTags.BASE_STONE_OVERWORLD) || st.is(BlockTags.SAND) || st.is(Blocks.GRAVEL)
                    || st.is(BlockTags.TERRACOTTA) || st.is(Blocks.SNOW_BLOCK) || st.is(Blocks.CLAY) || st.is(Blocks.SANDSTONE);
        }

        boolean isPlant(BlockState st) {
            if (!st.getFluidState().isEmpty()) return false;
            return st.is(BlockTags.REPLACEABLE_BY_TREES) || st.is(BlockTags.FLOWERS) || st.getBlock() instanceof net.minecraft.world.level.block.SaplingBlock
                    || st.is(Blocks.SWEET_BERRY_BUSH) || st.is(Blocks.BUSH) || st.is(Blocks.DEAD_BUSH);
        }

        boolean placeable(BlockPos p) {
            BlockState st = level.getBlockState(p);
            return st.isAir() || isPlant(st);
        }

        void setBlock(BlockPos p, BlockState st) {
            BlockState old = level.getBlockState(p);
            if (old.hasProperty(BlockStateProperties.DOUBLE_BLOCK_HALF)) {
                BlockPos other = old.getValue(BlockStateProperties.DOUBLE_BLOCK_HALF) == DoubleBlockHalf.LOWER ? p.above() : p.below();
                if (level.getBlockState(other).is(old.getBlock())) level.setBlock(other, Blocks.AIR.defaultBlockState(), 2);
            }
            level.setBlock(p, st, 2);
        }

        /**
         * Replaces the top block only where it is soil ({@code #minecraft:substrate_overworld}: grass, podzol, moss, mud and
         * bare soil) and nothing but plants stands on it. Plants that cannot live on the new ground go.
         */
        void setSoil(BlockPos p, BlockState st) {
            BlockPos up = p.above();
            if (!level.getBlockState(p).is(BlockTags.SUBSTRATE_OVERWORLD) || !placeable(up)) return;
            level.setBlock(p, st, 2);
            BlockState plant = level.getBlockState(up);
            if (!plant.isAir() && !plant.canSurvive(level, up)) clearPlants(p.getX(), p.getY(), p.getZ());
        }

        /** Removes plants standing on the ground block at {@code gy}. */
        void clearPlants(int x, int gy, int z) {
            for (int y = gy + 1; y <= gy + 3; y++) {
                BlockPos p = new BlockPos(x, y, z);
                BlockState st = level.getBlockState(p);
                if (st.isAir()) break;
                if (!isPlant(st)) break;
                level.setBlock(p, Blocks.AIR.defaultBlockState(), 2);
            }
        }

        void plant(BlockPos p, Block b) {
            if (!level.getBlockState(p).isAir()) return;
            BlockState st = b.defaultBlockState();
            if (!st.canSurvive(level, p)) return;
            level.setBlock(p, st, 2);
        }

        void doublePlant(BlockPos p, Block b) {
            if (!level.getBlockState(p).isAir() || !level.getBlockState(p.above()).isAir()) return;
            BlockState st = b.defaultBlockState();
            if (!st.canSurvive(level, p)) return;
            DoublePlantBlock.placeAt(level, st, p, 2);
        }

        BlockState stripped(BlockState log) {
            Identifier id = BuiltInRegistries.BLOCK.getKey(log.getBlock());
            if (id.getPath().startsWith("stripped_")) return log;
            Optional<Block> b = BuiltInRegistries.BLOCK.getOptional(Identifier.fromNamespaceAndPath(id.getNamespace(), "stripped_" + id.getPath()));
            if (b.isEmpty() || b.get() == Blocks.AIR) return log;
            BlockState st = b.get().defaultBlockState();
            return st.hasProperty(RotatedPillarBlock.AXIS) && log.hasProperty(RotatedPillarBlock.AXIS)
                    ? st.setValue(RotatedPillarBlock.AXIS, log.getValue(RotatedPillarBlock.AXIS)) : st;
        }
    }
}
