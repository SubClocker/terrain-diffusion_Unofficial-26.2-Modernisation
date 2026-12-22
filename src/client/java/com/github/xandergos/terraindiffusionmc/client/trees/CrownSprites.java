package com.github.xandergos.terraindiffusionmc.client.trees;

import com.github.xandergos.terraindiffusionmc.trees.core.CrownPaint;
import com.google.common.base.Suppliers;
import com.mojang.blaze3d.platform.NativeImage;
import com.mojang.serialization.MapCodec;
import net.minecraft.client.renderer.texture.MipmapStrategy;
import net.minecraft.client.renderer.texture.SpriteContents;
import net.minecraft.client.renderer.texture.atlas.SpriteSource;
import net.minecraft.client.resources.metadata.animation.FrameSize;
import net.minecraft.client.resources.metadata.texture.TextureMetadataSection;
import net.minecraft.resources.Identifier;
import net.minecraft.server.packs.resources.ResourceManager;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.io.InputStream;
import java.util.List;
import java.util.Optional;
import java.util.function.Supplier;

/**
 * Paints the pictures of palm leaves, fern fronds and palm bark on the block atlas, from the jungle leaves and the
 * jungle log of the resource packs in use, each time the game loads its resources ({@link CrownPaint}). Listed as a
 * source of the block atlas in {@code assets/minecraft/atlases/blocks.json}.
 */
public final class CrownSprites implements SpriteSource {
    private static final Logger LOG = LoggerFactory.getLogger(CrownSprites.class);
    public static final Identifier TYPE = id("tree_crowns");
    public static final MapCodec<CrownSprites> CODEC = MapCodec.unit(new CrownSprites());
    /** Pictures of {@link com.github.xandergos.terraindiffusionmc.trees.core.CrownMesh}, by number. */
    static final Identifier[] CROWN = {id("block/palm_feather"), id("block/palm_fan"), id("block/rosette_sword"), id("block/fern_pinnae"),
            id("block/palm_bunch"), id("block/palm_nut"), id("block/palm_stalk"), id("block/shrub_sprig"), id("block/shrub_needles"),
            id("block/shrub_bloom"), id("block/cactus_pad")};
    private static final int MAX_SIDE = 128;

    /** Whether the resource packs in use have birch leaves in colours of their own instead of the game's grey. */
    static volatile boolean birchPainted;

    private record Texture(int[] px, int side) {
    }

    private CrownSprites() {
    }

    private static Identifier id(String path) {
        return Identifier.fromNamespaceAndPath("terrain-diffusion-mc", path);
    }

    @Override
    public void run(ResourceManager resources, Output output) {
        birchPainted = painted(read(resources, "block/birch_leaves"));
        Supplier<Texture> leaves = Suppliers.memoize(() -> read(resources, "block/jungle_leaves")), log = Suppliers.memoize(() -> read(resources, "block/jungle_log"));
        for (int i = 0; i < CROWN.length; i++) {
            int kind = i;
            add(output, CROWN[i], true, () -> CrownPaint.paint(kind, leaves.get().px, leaves.get().side, leaves.get().side));
        }
        add(output, id("block/palm_bark"), false, () -> CrownPaint.bark(log.get().px, log.get().side, log.get().side, false));
        add(output, id("block/palm_boots"), false, () -> CrownPaint.bark(log.get().px, log.get().side, log.get().side, true));
    }

    /** Whether a texture is more than a grey that waits for its tint: the mean colour is clearly no grey. */
    private static boolean painted(Texture t) {
        long r = 0, g = 0, b = 0, n = 0;
        for (int c : t.px) {
            if ((c >>> 24) < 128) continue;
            r += c >> 16 & 255;
            g += c >> 8 & 255;
            b += c & 255;
            n++;
        }
        long most = Math.max(r, Math.max(g, b)), least = Math.min(r, Math.min(g, b));
        return n > 0 && most > 0 && most - least > most * 0.12;
    }

    private static void add(Output output, Identifier name, boolean cutout, Supplier<int[]> paint) {
        output.add(name, loader -> {
            try {
                int[] px = paint.get();
                int side = (int) Math.round(Math.sqrt(px.length));
                NativeImage image = new NativeImage(side, side, false);
                for (int y = 0; y < side; y++) for (int x = 0; x < side; x++) image.setPixel(x, y, px[y * side + x]);
                Optional<TextureMetadataSection> meta = cutout ? Optional.of(new TextureMetadataSection(false, false, MipmapStrategy.CUTOUT, 0f)) : Optional.empty();
                return new SpriteContents(name, new FrameSize(side, side), image, Optional.empty(), List.of(), meta);
            } catch (RuntimeException e) {
                LOG.warn("Could not paint {}", name, e);
                return null;
            }
        });
    }

    /** The first frame of a texture as a square whose side is a power of two; plain grey if there is none. */
    private static Texture read(ResourceManager resources, String name) {
        Identifier file = TEXTURE_ID_CONVERTER.idToFile(Identifier.withDefaultNamespace(name));
        try (InputStream in = resources.open(file); NativeImage image = NativeImage.read(in)) {
            int w = image.getWidth(), frame = Math.min(w, image.getHeight()), side = Math.min(MAX_SIDE, Integer.highestOneBit(Math.max(1, frame)));
            int[] px = new int[side * side];
            for (int y = 0; y < side; y++) for (int x = 0; x < side; x++) px[y * side + x] = image.getPixel(x * w / side, y * frame / side);
            return new Texture(px, side);
        } catch (IOException | RuntimeException e) {
            LOG.warn("Could not read {}", file, e);
            int[] px = new int[256];
            java.util.Arrays.fill(px, 0xFF808080);
            return new Texture(px, 16);
        }
    }

    @Override
    public MapCodec<CrownSprites> codec() {
        return CODEC;
    }
}
