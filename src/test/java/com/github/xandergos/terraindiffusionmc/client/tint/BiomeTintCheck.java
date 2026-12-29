package com.github.xandergos.terraindiffusionmc.client.tint;

import com.github.xandergos.terraindiffusionmc.client.ClientSettings;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mojang.serialization.JsonOps;
import com.mojang.serialization.Lifecycle;
import net.minecraft.SharedConstants;
import net.minecraft.client.renderer.BiomeColors;
import net.minecraft.core.Holder;
import net.minecraft.core.MappedRegistry;
import net.minecraft.core.RegistrationInfo;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.level.ColorResolver;
import net.minecraft.world.level.DryFoliageColor;
import net.minecraft.world.level.FoliageColor;
import net.minecraft.world.level.GrassColor;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.biome.BiomeSpecialEffects.GrassColorModifier;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.lang.reflect.Field;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.TreeSet;

/**
 * The colours the biomes give to grass, leaves and water, through the very resolvers the game asks: every
 * biome of the mod and vanilla's swamp, mangrove swamp and dark forest, alone and beside others, with the
 * colour blend off, natural and wide. A blended colour must lie between the darkest and the lightest of
 * the biomes' own there; in particular none may be darker than a tenth of them.
 *
 * <p>(The game gives a swamp's grass with its top byte filled, a negative number. Read as "no colour
 * known" it made the grass of three biomes black.)
 */
public final class BiomeTintCheck {
    private static final String MOD = "terrain-diffusion-mc", BIOMES = "/worldgen/biome/";
    private static final String[] VANILLA = {"swamp", "mangrove_swamp", "dark_forest", "plains"};
    /** Beside which a biome is looked at: ordinary ones of the mod's and the game's, and swamps. */
    private static final List<String> BESIDE = List.of("minecraft:plains", MOD + ":tropical_rainforest", MOD + ":deepwater_swamp", MOD + ":mangrove_forest", "minecraft:swamp");
    private static final String[] CHANNELS = {"grass", "foliage", "dry foliage", "water"};
    /** Chunks each side that hold colours, and that are looked at. */
    private static final int HELD = 7, LOOKED = 3;
    /** Steps of 255 a blended colour may lie outside (rounding on the way there and back). */
    private static final int ROUNDING = 2;

    private static final ColorResolver[] own = {BiomeColors.GRASS_COLOR_RESOLVER, BiomeColors.FOLIAGE_COLOR_RESOLVER, BiomeColors.DRY_FOLIAGE_COLOR_RESOLVER, BiomeColors.WATER_COLOR_RESOLVER};
    private static final Map<String, Holder<Biome>> biomes = new TreeMap<>();

    /** Columns looked at, colours outside, colours darker than a tenth, and the biomes with a fault. */
    private static final class Count {
        long seen, outside, dark;
        final Map<String, String> where = new TreeMap<>();
    }

    public static void main(String[] args) throws Exception {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
        GrassColor.init(colours("grass"));
        FoliageColor.init(colours("foliage"));
        DryFoliageColor.init(colours("dry_foliage"));
        read();
        boolean bad = biomes.size() < 150;
        System.out.println(biomes.size() + " biomes");
        TreeSet<String> modifiers = new TreeSet<>();
        for (var e : biomes.entrySet()) {
            var m = e.getValue().value().getSpecialEffects().grassColorModifier();
            if (m != GrassColorModifier.NONE) modifiers.add(e.getKey() + " (" + m.getSerializedName() + ")");
        }
        System.out.println("whose grass is changed by the game's own rule: " + modifiers);
        for (ClientSettings.ColourBlend blend : new ClientSettings.ColourBlend[]{ClientSettings.ColourBlend.OFF, ClientSettings.ColourBlend.NATURAL, ClientSettings.ColourBlend.WIDE}) {
            for (boolean linear : blend == ClientSettings.ColourBlend.WIDE ? new boolean[]{true, false} : new boolean[]{true}) {
                set("colourBlend", blend);
                set("blendLinear", linear);
                Count c = all(own, false);
                System.out.println("blend " + blend + (linear ? "" : ", not in linear light") + ": " + c.seen + " colours, outside their biomes' own " + c.outside + ", darker than a tenth " + c.dark);
                for (var e : c.where.entrySet()) System.out.println("  " + e.getKey() + ": " + e.getValue());
                bad |= c.outside > 0 || c.dark > 0 || c.seen == 0;
            }
        }
        // the check itself: a swamp whose grass comes out black, as it did, must be found
        ColorResolver black = (b, x, z) -> swamp(b) ? 0xFF000000 : own[0].getColor(b, x, z);
        Count planted = all(new ColorResolver[]{black, own[1], own[2], own[3]}, true);
        System.out.println("planted: black grass in the swamps, found " + planted.dark + " times in " + planted.where.size() + " pairs");
        bad |= planted.dark == 0;
        System.out.println(bad ? "BiomeTintCheck FAIL" : "BiomeTintCheck PASS");
        System.exit(bad ? 1 : 0);
    }

    /** Every biome (or only the swamps) alone, and with its border to each of {@link #BESIDE} running through the middle. */
    private static Count all(ColorResolver[] from, boolean swamps) {
        Count c = new Count();
        TintField.install(from[0], from[1], from[2], from[3]);
        TintResolver[] asked = new TintResolver[4];
        for (int k = 0; k < 4; k++) asked[k] = new TintResolver(k, from[k]);
        for (var e : biomes.entrySet()) {
            if (swamps && !swamp(e.getValue().value())) continue;
            pair(c, asked, e.getKey(), e.getValue(), e.getKey(), e.getValue());
            for (String other : BESIDE) {
                if (!other.equals(e.getKey())) pair(c, asked, e.getKey(), e.getValue(), other, biomes.get(other));
            }
        }
        return c;
    }

    private static boolean swamp(Biome b) {
        return b.getSpecialEffects().grassColorModifier() == GrassColorModifier.SWAMP;
    }

    private static void pair(Count c, TintResolver[] asked, String aName, Holder<Biome> a, String bName, Holder<Biome> b) {
        TintField.reset();
        for (int cz = -HELD; cz <= HELD; cz++)
            for (int cx = -HELD; cx <= HELD; cx++) {
                Holder<Biome> h = cx < 0 ? a : b;
                TintField.sampleChunk(cx, cz, (qx, qz) -> h);
            }
        int[] low = new int[3], high = new int[3];
        for (int k = 0; k < 4; k++) {
            // (a swamp's grass has two colours, by the place: the range is of all that is looked at)
            for (int i = 0; i < 3; i++) {
                low[i] = 255;
                high[i] = 0;
            }
            for (int x = -16 * LOOKED; x < 16 * LOOKED; x++)
                for (int z = 0; z < 16; z++) {
                    range(own[k].getColor(a.value(), x, z), low, high);
                    range(own[k].getColor(b.value(), x, z), low, high);
                }
            for (int x = -16 * LOOKED; x < 16 * LOOKED; x++)
                for (int z = 0; z < 16; z += 5) {
                    int got = asked[k].getColor((x < 0 ? a : b).value(), x, z);
                    c.seen++;
                    boolean out = false, dark = true;
                    for (int i = 0; i < 3; i++) {
                        int v = got >> 16 - 8 * i & 255;
                        out |= v < low[i] - ROUNDING || v > high[i] + ROUNDING;
                        dark &= v * 10 < low[i] || low[i] == 0 && v == 0;
                    }
                    if (out) c.outside++;
                    if (dark) c.dark++;
                    if (out || dark) {
                        c.where.putIfAbsent(aName + (aName.equals(bName) ? " alone" : " beside " + bName) + ", " + CHANNELS[k], String.format(
                                "first at x %d z %d: %06x, its biomes' own lie between %02x%02x%02x and %02x%02x%02x", x, z, got & 0xFFFFFF, low[0], low[1], low[2], high[0], high[1], high[2]));
                    }
                }
        }
    }

    private static void range(int colour, int[] low, int[] high) {
        for (int i = 0; i < 3; i++) {
            int v = colour >> 16 - 8 * i & 255;
            low[i] = Math.min(low[i], v);
            high[i] = Math.max(high[i], v);
        }
    }

    private static void read() throws Exception {
        MappedRegistry<Biome> registry = new MappedRegistry<>(Registries.BIOME, Lifecycle.stable());
        List<String> names = new ArrayList<>();
        for (var b : com.github.xandergos.terraindiffusionmc.worldgen.TDBiome.values()) {
            if (b.key.identifier().getNamespace().equals(MOD)) names.add(b.key.identifier().toString());
        }
        for (String v : VANILLA) names.add("minecraft:" + v);
        for (String name : new TreeSet<>(names)) {
            Identifier id = Identifier.parse(name);
            JsonObject all;
            try (InputStream in = BiomeTintCheck.class.getResourceAsStream("/data/" + id.getNamespace() + BIOMES + id.getPath() + ".json")) {
                if (in == null) throw new IllegalStateException("no file for " + name);
                all = JsonParser.parseReader(new InputStreamReader(in, StandardCharsets.UTF_8)).getAsJsonObject();
            }
            JsonObject some = new JsonObject();   // (what has to do with colours)
            for (String key : new String[]{"has_precipitation", "temperature", "temperature_modifier", "downfall", "effects"}) {
                if (all.has(key)) some.add(key, all.get(key));
            }
            Biome biome = Biome.NETWORK_CODEC.parse(JsonOps.INSTANCE, some).getOrThrow();
            biomes.put(name, registry.register(ResourceKey.create(Registries.BIOME, id), biome, RegistrationInfo.BUILT_IN));
        }
        registry.freeze();
    }

    private static int[] colours(String name) throws Exception {
        try (InputStream in = BiomeTintCheck.class.getResourceAsStream("/assets/minecraft/textures/colormap/" + name + ".png")) {
            BufferedImage image = ImageIO.read(in);
            return image.getRGB(0, 0, 256, 256, null, 0, 256);
        }
    }

    private static void set(String name, Object value) throws Exception {
        Field f = ClientSettings.class.getDeclaredField(name);   // (the setter would write the player's file and draw the world anew)
        f.setAccessible(true);
        f.set(null, value);
    }
}
