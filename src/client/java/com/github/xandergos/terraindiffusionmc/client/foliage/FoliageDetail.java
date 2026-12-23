package com.github.xandergos.terraindiffusionmc.client.foliage;

import com.github.xandergos.terraindiffusionmc.client.ClientSettings;
import com.github.xandergos.terraindiffusionmc.mixin.client.SpriteSourcesAccessor;
import com.github.xandergos.terraindiffusionmc.weather.snow.SnowCoverPayload;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.model.loading.v1.ModelLoadingPlugin;
import net.fabricmc.fabric.api.client.model.loading.v1.ModelModifier;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.block.BlockAndTintGetter;
import net.minecraft.client.renderer.block.dispatch.BlockStateModel;
import net.minecraft.client.renderer.block.dispatch.BlockStateModelPart;
import net.minecraft.client.renderer.chunk.RenderSectionRegion;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.client.resources.model.ModelBaker;
import net.minecraft.client.resources.model.geometry.BakedQuad;
import net.minecraft.client.resources.model.sprite.Material;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.LeavesBlock;
import net.minecraft.world.level.block.state.BlockState;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.List;

/**
 * Short grass on the ground, shaggy leaves on the trees and snow on the roofs: extra quads in the blocks' own models,
 * made while chunk sections are built. Nothing is placed in the world: no blocks, no outline, no
 * collision, nothing on the server. The models of the ground blocks ({@link GroundKind}) and of all
 * leaves are wrapped when they are made; the quads go through Fabric's renderer interface, so they are
 * the same in the game's own renderer and in Sodium.
 */
public final class FoliageDetail {
    private static final Logger LOG = LoggerFactory.getLogger(FoliageDetail.class);

    /** The settings the section builders read: replaced as a whole when one changes. */
    record Options(boolean grass, boolean leaves, float grassDensity, float grassHeight, float leafDensity, boolean roofSnow) {
    }

    private static volatile Options options = new Options(true, true, 1f, 1f, 1f, true);

    private FoliageDetail() {
    }

    public static void init() {
        SpriteSourcesAccessor.terrainDiffusion$mapper().put(DetailSprites.TYPE, DetailSprites.CODEC);
        readSettings();
        ModelLoadingPlugin.register(plugin -> {
            SnowCapModel.forget();
            FlowerModel.forget();
            plugin.modifyBlockModelAfterBake()
                    .register(ModelModifier.WRAP_LAST_PHASE, (model, context) -> wrap(model, context.state(), context.baker()));
        });
        ClientPlayNetworking.registerGlobalReceiver(SnowCoverPayload.TYPE, (snow, context) -> WinterSections.told(snow));
        ClientPlayConnectionEvents.DISCONNECT.register((handler, mc) -> mc.execute(() -> WinterSections.told(null)));
        ClientTickEvents.END_CLIENT_TICK.register(FoliageDetail::tick);
    }

    static Options options() {
        return options;
    }

    private static void readSettings() {
        options = new Options(ClientSettings.shortGrass(), ClientSettings.shaggyLeaves(), ClientSettings.shortGrassDensity() / 100f,
                ClientSettings.shortGrassHeight() / 100f, ClientSettings.shaggyLeavesDensity() / 100f, ClientSettings.roofSnow());
        DetailSections.range(ClientSettings.foliageDetailDistance() * 16.0);
    }

    /** Ticks left until changed settings are taken: a slider being dragged changes them many times. */
    private static int waiting;

    /** A setting changed: it is taken, and the world's sections built again, when none has for a third of a second. */
    public static void settingsChanged() {
        waiting = 7;
    }

    private static void tick(Minecraft mc) {
        if (waiting > 0 && --waiting == 0) {
            readSettings();
            if (mc.level != null) mc.levelExtractor.allChanged();
        }
        DetailSections.tick(mc);
        WinterSections.tick(mc);
    }

    /** Whether this is the view of the world that a chunk section is built from (not a falling block, a map or a far-terrain mod). */
    public static boolean building(BlockAndTintGetter level) {
        return level instanceof RenderSectionRegion || SODIUM_SLICE != null && SODIUM_SLICE.isInstance(level);
    }

    private static final Class<?> SODIUM_SLICE = sodiumSlice();

    private static Class<?> sodiumSlice() {
        try {
            return Class.forName("net.caffeinemc.mods.sodium.client.world.LevelSlice", false, FoliageDetail.class.getClassLoader());
        } catch (ClassNotFoundException | LinkageError e) {
            return null;
        }
    }

    // ------------------------------------------------------------------ wrapping the models

    private static BlockStateModel wrap(BlockStateModel model, BlockState state, ModelBaker baker) {
        try {
            GroundKind kind = GroundKind.of(state.getBlock());
            if (kind != null) return ground(model, state, kind, baker);
            if (isLeaves(state.getBlock())) return FlowerModel.wrap(leaves(model, baker), state);
            SnowCaps.Kind roof = SnowCaps.kind(state);
            if (roof != null) return SnowCapModel.wrap(model, state, roof, parts(model), sprite(baker, SNOW));
        } catch (RuntimeException e) {
            LOG.warn("No added grass or leaves on {}", state, e);
        }
        return FlowerModel.wrap(model, state);
    }

    /** Leaf blocks by class or by name: tags are not known yet when models are made (they decide when sections are built). */
    private static boolean isLeaves(Block block) {
        return block instanceof LeavesBlock || BuiltInRegistries.BLOCK.getKey(block).getPath().contains("leaves");
    }

    private static BlockStateModel ground(BlockStateModel model, BlockState state, GroundKind kind, ModelBaker baker) {
        BakedQuad.MaterialInfo top = null;
        for (BlockStateModelPart part : parts(model)) {
            for (BakedQuad q : part.getQuads(Direction.UP)) {
                // a tinted layer over an untinted one is the grass of the two
                if (top == null || q.materialInfo().isTinted() && !top.isTinted()) top = q.materialInfo();
            }
        }
        int tint = top == null ? -1 : top.tintIndex();
        Identifier from = kind.texture;
        int colour = 0xFFFFFF;
        Identifier shown = top == null ? kind.texture : top.sprite().contents().name();
        // a pack that draws the top from a texture of its own, in its own colours: grey blades in that colour
        if (tint < 0 && !shown.equals(kind.texture) && kind == GroundKind.GRASS && !state.getValueOrElse(
                net.minecraft.world.level.block.state.properties.BlockStateProperties.SNOWY, false)) {
            from = DetailSprites.PLAIN;
            colour = DetailImages.scaled(DetailSprites.meanColour(Minecraft.getInstance().getResourceManager(), shown),
                    255f / DetailImages.NEUTRAL_MEAN);
        }
        TextureAtlasSprite[] pictures = new TextureAtlasSprite[DetailSprites.BLADES];
        for (int i = 0; i < pictures.length; i++) {
            pictures[i] = sprite(baker, DetailSprites.blades(from, i));
            if (pictures[i] == null) return model;
        }
        TextureAtlasSprite[] stalks = new TextureAtlasSprite[kind.stalks ? DetailSprites.STALKS : 0];
        for (int i = 0; i < stalks.length; i++) {
            stalks[i] = sprite(baker, DetailSprites.stalks(kind.texture, i));
            if (stalks[i] == null) return model;
        }
        return new GrassModel(model, kind, pictures, stalks, tint, colour);
    }

    private static BlockStateModel leaves(BlockStateModel model, ModelBaker baker) {
        BakedQuad.MaterialInfo leaf = null;
        search:
        for (BlockStateModelPart part : parts(model)) {
            for (int d = 0; d <= 6; d++) {
                for (BakedQuad q : part.getQuads(d == 6 ? null : Direction.values()[d])) {
                    BakedQuad.MaterialInfo m = q.materialInfo();
                    if (leaf == null) leaf = m;
                    if (DetailSprites.painted(DetailSprites.tuft(m.sprite().contents().name(), 0))) {
                        leaf = m;
                        break search;
                    }
                }
            }
        }
        if (leaf == null) return model;
        Identifier texture = leaf.sprite().contents().name();
        TextureAtlasSprite[] pictures = new TextureAtlasSprite[DetailSprites.TUFTS];
        for (int i = 0; i < pictures.length; i++) {
            pictures[i] = sprite(baker, DetailSprites.tuft(texture, i));
            // a texture nothing was painted from: the leaf texture itself, on smaller cards
            if (pictures[i] == null) return new LeafModel(model, new TextureAtlasSprite[]{leaf.sprite()}, 0.6f, leaf.tintIndex());
        }
        return new LeafModel(model, pictures, 1f, leaf.tintIndex());
    }

    private static List<BlockStateModelPart> parts(BlockStateModel model) {
        List<BlockStateModelPart> parts = new ArrayList<>();
        model.collectParts(RandomSource.create(42L), parts);
        return parts;
    }

    /** The resource pack's own snow. */
    private static final Identifier SNOW = Identifier.withDefaultNamespace("block/snow");

    private static TextureAtlasSprite sprite(ModelBaker baker, Identifier name) {
        if (!name.equals(SNOW) && !DetailSprites.painted(name)) return null;
        TextureAtlasSprite s = baker.materials().get(new Material(name), () -> "terrain-diffusion-mc foliage detail").sprite();
        return s.contents().name().equals(name) ? s : null;
    }
}
