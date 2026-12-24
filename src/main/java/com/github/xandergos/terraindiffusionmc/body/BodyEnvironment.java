package com.github.xandergos.terraindiffusionmc.body;

import com.github.xandergos.terraindiffusionmc.body.core.BodyInputs;
import com.github.xandergos.terraindiffusionmc.body.core.BodyPhysics;
import com.github.xandergos.terraindiffusionmc.body.core.Clothing;
import com.github.xandergos.terraindiffusionmc.body.core.FeltIndex;
import com.github.xandergos.terraindiffusionmc.body.core.Psychro;
import com.github.xandergos.terraindiffusionmc.body.core.Radiant;
import com.github.xandergos.terraindiffusionmc.config.TerrainDiffusionConfig;
import com.github.xandergos.terraindiffusionmc.indoor.IndoorClimate;
import com.github.xandergos.terraindiffusionmc.weather.WeatherService;
import com.github.xandergos.terraindiffusionmc.world.Loaded;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.BlockTags;
import net.minecraft.tags.FluidTags;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Input;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.vehicle.boat.AbstractBoat;
import net.minecraft.world.food.FoodData;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.Heightmap;

import java.util.ArrayList;
import java.util.List;

/**
 * What a player's body feels, sampled from the game (server thread): the air of the weather (or the room indoors),
 * the wind at the body (shelter, draught, the player's own motion), sun or shade, the sky and ground, heat sources,
 * rain and snow, water, armour, activity and food. Everything goes into a {@link BodyInputs}; the rest of the
 * {@link Snapshot} is for {@code /td-body}.
 */
public final class BodyEnvironment {
    private BodyEnvironment() {
    }

    /** Sun ray: blocks looked through toward the sun at most. */
    static final int SUN_RAY = 48;
    /** Insulation of the bedding while sleeping, clo. */
    static final double BEDDING_CLO = 2.0;

    /**
     * How much of the bedding a sleeper keeps on, 0..1: all of it when the core is cooling (below 36.5 degC, fully
     * by 35.5), otherwise less as the air warms past 20 degC (none by 26) or the core rises past 37 (none by 37.5).
     */
    static double beddingShare(double core, double ta) {
        double cold = Mth.clamp((36.5 - core) / 1.0, 0, 1);
        double air = Double.isNaN(ta) ? 1 : Mth.clamp((26 - ta) / 6.0, 0, 1);
        double warmCore = Mth.clamp((37.5 - core) / 0.5, 0, 1);
        return Math.max(cold, air * warmCore);
    }

    /** One sample. */
    public static final class Snapshot {
        public final BodyInputs in = new BodyInputs();
        public Clothing.Outfit outfit;
        public final List<Clothing.Piece> pieces = new ArrayList<>(4);
        public String place = "outdoors";
        public boolean indoor, inWater, sheltered;
        public double outdoorTa = Double.NaN;
        public double openWind, windFactor = 1, moving;
        public double svf, sunFactor, sunAlt, beam, cloud;
        public String sunNote = "";
        public HeatSources.Result heat = HeatSources.Result.NONE;
        public double precip;
        public int ptype;
        public boolean exposed;
        public String activity = "idle";
        public double metTarget;
        public int food = 20;
        public double felt;
        public boolean bedding;
    }

    /**
     * Samples the body's surroundings.
     *
     * @param wet     the body's wetness now (clothing loses insulation when wet)
     * @param vel     the player's velocity, m/s (x, y, z), from its motion over the last update
     * @param metEma  the smoothed activity, MET (NaN: none yet; the target is used)
     */
    static Snapshot sample(ServerPlayer p, double wet, double[] vel, double metEma, double core) {
        Snapshot s = new Snapshot();
        BodyInputs in = s.in;
        ServerLevel level = p.level();
        double x = p.getX(), eye = p.getEyeY(), z = p.getZ();
        BlockPos eyePos = BlockPos.containing(x, eye, z);
        double vx = vel[0], vy = vel[1], vz = vel[2];
        boolean overworld = level.dimension() == Level.OVERWORLD && WeatherService.isActive();

        // the immersion: water (or powder snow) around the body
        double f;
        if (p.isUnderWater()) f = 1;
        else f = Mth.clamp(p.getFluidHeight(FluidTags.WATER) / 1.8, 0, 1);
        s.inWater = f > 0.05;

        double ta, e, gustiness = 0, windU = 0, windV = 0;
        Radiant.Scene scene = new Radiant.Scene();
        WeatherService.AirDetail d = null;
        IndoorClimate.Reading room = null;
        if (overworld) {
            d = WeatherService.airDetail(level, x, eye, z);
            WeatherService.Air a = d.air();
            room = IndoorClimate.readingForPlayer(p);
            s.outdoorTa = a.tempC();
            double eOut = Double.isFinite(d.dewPointC()) ? Psychro.es(d.dewPointC()) : a.humidity() * Psychro.es(a.tempC());
            if (room != null) {
                s.indoor = true;
                s.place = "indoors";
                ta = room.tempC();
                // the room's air: the outdoor air's moisture, plus what a pool or wet blocks in it evaporate
                e = Float.isFinite(room.vapourKPa()) ? room.vapourKPa() : eOut;
                in.rh = Mth.clamp(e / Psychro.es(ta), 0.05, 1);
            } else {
                ta = a.tempC();
                e = eOut;
                in.rh = Mth.clamp(a.humidity(), 0.02, 1);
                if (d.belowGround()) s.place = "underground";
            }
            float factor = WeatherService.feltWindFactor(level, x, eye, z);
            s.windFactor = factor;
            s.openWind = Math.hypot(a.windU(), a.windV());
            s.sheltered = factor < 0.6f;
            windU = a.windU() * factor;
            windV = a.windV() * factor;
            gustiness = a.gustiness();
            // water: the weather's water temperature, a cave pool the ground's, a pool in a room the room's
            double tw;
            if (s.indoor) tw = ta;
            else if (d.belowGround()) tw = d.tClimC();
            else if (d.waterFrozen()) tw = 0;
            else if (Float.isFinite(d.waterTempC())) tw = d.waterTempC();
            else tw = Math.max(0.5, d.tDailyMeanC());
            in.tw = tw;
            s.sunAlt = a.sunAltitudeDeg();
            s.beam = a.directBeam();
            s.cloud = a.cloudCover();
            scene.diffuse = a.diffuse();
            scene.cloud = a.cloudCover();
            s.precip = a.precipRate();
            s.ptype = a.precipType();
        } else {
            boolean nether = level.dimension() == Level.NETHER;
            boolean end = level.dimension() == Level.END;
            ta = nether ? TerrainDiffusionConfig.bodyNetherAirC() : end ? TerrainDiffusionConfig.bodyEndAirC()
                    : TerrainDiffusionConfig.bodyOtherAirC();
            in.rh = nether ? 0.10 : 0.5;
            e = in.rh * Psychro.es(ta);
            in.tw = ta;
            s.place = nether ? "the Nether" : end ? "the End" : level.dimension().identifier().toString();
            s.sunAlt = -90;
            scene.cloud = 1;
        }
        in.ta = ta;

        // powder snow: snow around the body
        if (p.isInPowderSnow) {
            f = Math.max(f, 0.8);
            in.tw = Math.min(ta, 0);
            in.hImm = 20;
        }
        in.fImm = f;

        // the wind at the body: the felt air wind with its gusts, less the player's own motion
        boolean gliding = p.isFallFlying();
        double rx = windU - vx, rz = windV - vz, ry = gliding ? -vy : 0;
        s.moving = Math.sqrt(vx * vx + vz * vz + (gliding ? vy * vy : 0));
        double rel = Math.sqrt(rx * rx + ry * ry + rz * rz);
        in.v = Mth.clamp(FeltIndex.meanWind(rel, gustiness * Math.hypot(windU, windV)), 0.1, 40);
        // water past the body: a current carries a floating body along with it, so only the body's own strokes
        // (movement keys) move it through the water; drifting, the water barely moves past the skin
        Input key = p.getLastClientInput();
        boolean stroking = key.forward() || key.backward() || key.left() || key.right() || key.jump();
        in.vWater = stroking ? Math.min(3, Math.max(0.3, Math.sqrt(vx * vx + vy * vy + vz * vz))) : 0.1;

        // clothing
        Clothing.Slot[] slots = Clothing.Slot.values();
        EquipmentSlot[] eqs = {EquipmentSlot.HEAD, EquipmentSlot.CHEST, EquipmentSlot.LEGS, EquipmentSlot.FEET};
        for (int i = 0; i < 4; i++) {
            Clothing.Piece pc = ClothingTable.piece(p.getItemBySlot(eqs[i]), slots[i]);
            if (pc != null) s.pieces.add(pc);
        }
        s.outfit = Clothing.outfit(s.pieces, TerrainDiffusionConfig.bodyBaseClo(), wet, ta);
        in.clo = s.outfit.clo();
        in.windproof = s.outfit.windproof();
        in.im = s.outfit.im();
        if (p.isSleeping()) {
            // bedding (#70): a duvet is 2 to 3 clo; sleeping is a way to rewarm when not too far gone. Only as much as
            // helps: a sleeper in a warm room with a warm core kicks the covers off (no extra clo, sweat still dries)
            double bed = beddingShare(core, ta);
            if (bed > 0) {
                in.clo += BEDDING_CLO * bed;
                in.windproof += (Math.max(in.windproof, 0.8) - in.windproof) * bed;
                in.im += (Math.min(in.im, 0.3) - in.im) * bed;
                s.bedding = true;
            }
        }

        // radiation: sun or shade, sky, ground, heat sources
        scene.ta = ta;
        scene.alphaK = s.outfit.alphaK();
        scene.sunAltDeg = s.sunAlt;
        if (s.indoor) {
            scene.svf = 0;
            scene.diffuse = 0;
            s.sunNote = "indoors";
        } else if (overworld) {
            scene.svf = level.getBrightness(LightLayer.SKY, eyePos) / 15.0;
            if (s.sunAlt <= 0) s.sunNote = "night";
            else if (d.terrainShaded()) s.sunNote = "behind the hills";
            else if (d.belowGround()) s.sunNote = "underground";
            else if (s.beam < 1) s.sunNote = "clouded over";
            else {
                s.sunFactor = sunRay(level, x, eye, z, s.sunAlt, d.sunAzimuthDeg());
                s.sunNote = s.sunFactor >= 0.99 ? "in the sun" : s.sunFactor <= 0.01 ? "in the shade" : "dappled shade";
            }
            BlockPos below = BlockPos.containing(x, p.getY() - 0.2, z);
            BlockState ground = level.getBlockState(below), feet = level.getBlockState(p.blockPosition());
            boolean snow = d.snowDepthM() > 0.01f || ground.is(Blocks.SNOW_BLOCK) || ground.is(Blocks.POWDER_SNOW)
                    || feet.is(Blocks.SNOW) || ground.is(BlockTags.ICE);
            scene.snow = snow;
            scene.albedo = snow ? 0.8 : f > 0 || !ground.getFluidState().isEmpty() ? 0.06 : ground.is(BlockTags.SAND) ? 0.4 : 0.2;
        } else {
            scene.svf = 0;
            s.sunNote = "no sun here";
        }
        s.svf = scene.svf;
        scene.beam = s.beam * s.sunFactor;
        s.heat = HeatSources.scan(level, x, eye - 0.8, z, ta, TerrainDiffusionConfig.bodyRadius());
        scene.qAbsorbed = s.heat.absorbed();
        in.tmrt = Radiant.tmrt(scene);

        // precipitation on an exposed body
        if (overworld && !s.indoor && s.precip > 0.15) {
            int bx = Mth.floor(x), bz = Mth.floor(z);
            int top = level.getHeight(Heightmap.Types.MOTION_BLOCKING, bx, bz);
            s.exposed = eye >= top;
        }
        double k = switch (s.ptype) {
            case 1 -> 1.0;
            case 2 -> 0.3;
            case 3 -> 0.8;
            case 4 -> 0.5;
            default -> 0;
        };
        double shed = s.outfit.shed();
        in.wetRate = s.exposed ? s.precip * k * (1 - shed) * BodyPhysics.RAIN_SOAK : 0;
        if (p.isInPowderSnow) in.wetRate += 0.3 * 3 * BodyPhysics.RAIN_SOAK;

        // activity and food
        double hs = Math.hypot(vx, vz);
        double met;
        if (p.isSleeping()) {
            met = 0.9;
            s.activity = "sleeping";
        } else if (p.isPassenger()) {
            Entity v = p.getVehicle();
            if (v instanceof AbstractBoat && v.getControllingPassenger() == p && hs > 0.5) {
                met = 3.5;
                s.activity = "rowing";
            } else {
                met = 1.5;
                s.activity = "riding";
            }
        } else if (gliding) {
            met = 1.6;
            s.activity = "gliding";
        } else if (p.isSwimming() || f > 0.5) {
            // from the player's keys, not its displacement: a river current carries a floating body along
            boolean moving = stroking || p.isSwimming();
            met = moving ? 6.0 : 2.0;
            s.activity = moving ? "swimming" : "treading water";
        } else if (p.onClimbable() && vy > 0.5) {
            met = 5.0;
            s.activity = "climbing";
        } else if (p.isSprinting()) {
            met = 7.0;
            s.activity = "sprinting";
        } else if (p.isCrouching()) {
            met = 1.8;
            s.activity = "sneaking";
        } else if (hs > 1.0) {
            met = 3.0;
            s.activity = "walking";
        } else {
            met = 1.2;
            s.activity = "idle";
        }
        if (p.swinging) {
            met += 1.5;
            s.activity += ", working";
        }
        s.metTarget = met;
        in.met = Double.isNaN(metEma) ? met : metEma;
        in.walk = p.isPassenger() ? 0 : Math.min(1.2, hs);
        FoodData fd = p.getFoodData();
        s.food = fd.getFoodLevel();
        if (s.food <= 0) {
            in.mFactor = 0.8;
            in.shivCap = 0.25;
        } else if (s.food <= 6) {
            in.mFactor = 0.9;
            in.shivCap = 0.5;
        }
        if (fd.getSaturationLevel() > 0) in.extraM = 0.1 * BodyPhysics.MET;
        return s;
    }

    /**
     * Share of the sun's beam reaching the eye: a ray toward the sun through at most {@link #SUN_RAY} blocks; an
     * opaque block stops it, leaves pass 30 %, glass 85 %, water 50 %.
     */
    static double sunRay(ServerLevel level, double x, double eye, double z, double altDeg, double azDeg) {
        double alt = Math.toRadians(altDeg), az = Math.toRadians(azDeg);
        double dx = Math.sin(az) * Math.cos(alt), dy = Math.sin(alt), dz = -Math.cos(az) * Math.cos(alt);
        BlockPos.MutableBlockPos m = new BlockPos.MutableBlockPos();
        double t = 1;
        int lx = Integer.MIN_VALUE, ly = 0, lz = 0, maxY = level.getMaxY();
        for (double s = 0.3; s <= SUN_RAY; s += 0.4) {
            double py = eye + dy * s;
            if (py > maxY) break;
            int bx = Mth.floor(x + dx * s), by = Mth.floor(py), bz = Mth.floor(z + dz * s);
            if (bx == lx && by == ly && bz == lz) continue;
            lx = bx;
            ly = by;
            lz = bz;
            if (!Loaded.at(level, m.set(bx, by, bz))) break;
            BlockState b = level.getBlockState(m);
            if (b.isAir()) continue;
            if (b.is(BlockTags.LEAVES)) t *= 0.3;
            else if (b.is(BlockTags.IMPERMEABLE)) t *= 0.85;
            else if (!b.getFluidState().isEmpty() && !b.blocksMotion()) t *= 0.5;
            else if (b.canOcclude() && b.isCollisionShapeFullBlock(level, m)) return 0;
            else if (b.blocksMotion()) t *= 0.5;
            if (t < 0.01) return 0;
        }
        return t;
    }
}
