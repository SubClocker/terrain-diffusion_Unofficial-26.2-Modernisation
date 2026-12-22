package com.github.xandergos.terraindiffusionmc.client.foliage;

import com.google.common.base.Suppliers;
import com.mojang.blaze3d.platform.NativeImage;
import com.mojang.serialization.MapCodec;
import net.minecraft.client.renderer.texture.MipmapStrategy;
import net.minecraft.client.renderer.texture.SpriteContents;
import net.minecraft.client.renderer.texture.atlas.SpriteSource;
import net.minecraft.client.resources.metadata.animation.AnimationMetadataSection;
import net.minecraft.client.resources.metadata.animation.FrameSize;
import net.minecraft.client.resources.metadata.texture.TextureMetadataSection;
import net.minecraft.resources.Identifier;
import net.minecraft.server.packs.resources.Resource;
import net.minecraft.server.packs.resources.ResourceManager;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.io.InputStream;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;

/**
 * Paints the pictures of short grass and of leaf tufts on the block atlas, from the ground and leaf
 * textures of the resource packs in use, each time the game loads its resources: whatever pack is on
 * and whatever its resolution, the added grass is made of its own texels. Listed as a source of the
 * block atlas in {@code assets/minecraft/atlases/blocks.json}.
 */
public final class DetailSprites implements SpriteSource {
    private static final Logger LOG = LoggerFactory.getLogger(DetailSprites.class);
    private static final String MOD = "terrain-diffusion-mc";
    public static final Identifier TYPE = Identifier.fromNamespaceAndPath(MOD, "foliage_detail");
    public static final MapCodec<DetailSprites> CODEC = MapCodec.unit(new DetailSprites());

    /** Pictures of blades for each kind of ground, and of tufts for each leaf texture. */
    static final int BLADES = 3, STALKS = 2, TUFTS = 2;
    /** Finer textures are halved to this side before painting (a tuft is twice as wide). */
    private static final int MAX_SOURCE = 128;
    /** Parts of the names of textures of leaves. */
    private static final List<String> LEAF_WORDS = List.of("leaves", "frond", "needles", "foliage");
    /** The grey blades, for ground whose texture is not one of the known ones. */
    static final Identifier PLAIN = Identifier.fromNamespaceAndPath(MOD, "plain");

    /** What the last loading of resources painted, by name; read when the models are made, just after. */
    private static final Set<Identifier> PAINTED = ConcurrentHashMap.newKeySet();

    private record Texture(int[] px, int side) {
    }

    private DetailSprites() {
    }

    /** The name of picture {@code i} of blades cut from {@code ground} (a block texture, or {@link #PLAIN}). */
    static Identifier blades(Identifier ground, int i) {
        return name("short_grass", ground, i);
    }

    /** The same for blades that stand out of snow (kinds of ground with {@link GroundKind#stalks}). */
    static Identifier stalks(Identifier ground, int i) {
        return name("snowy_grass", ground, i);
    }

    static Identifier tuft(Identifier leaves, int i) {
        return name("leaf_tuft", leaves, i);
    }

    private static Identifier name(String kind, Identifier from, int i) {
        String path = from.getPath().startsWith("block/") ? from.getPath().substring(6) : from.getPath();
        return Identifier.fromNamespaceAndPath(MOD, "block/" + kind + "/" + from.getNamespace() + "/" + path + "_" + i);
    }

    static boolean painted(Identifier name) {
        return PAINTED.contains(name);
    }

    @Override
    public void run(ResourceManager resources, Output output) {
        PAINTED.clear();
        for (GroundKind kind : GroundKind.values()) {
            Optional<Resource> file = resources.getResource(TEXTURE_ID_CONVERTER.idToFile(kind.texture));
            if (file.isEmpty()) continue;
            Supplier<Texture> source = Suppliers.memoize(() -> read(kind.texture, file.get()));
            for (int i = 0; i < BLADES; i++) {
                int picture = i;
                add(output, blades(kind.texture, i), source, false,
                        t -> new Texture(DetailImages.blades(t.px, t.side, kind.blades, 11L + picture), t.side));
                if (kind == GroundKind.GRASS) {
                    add(output, blades(PLAIN, i), source, false,
                            t -> new Texture(DetailImages.blades(DetailImages.neutral(t.px), t.side, kind.blades, 11L + picture), t.side));
                }
            }
            for (int i = 0; kind.stalks && i < STALKS; i++) {
                long seed = 41L + i;
                add(output, stalks(kind.texture, i), source, false,
                        t -> new Texture(DetailImages.blades(t.px, t.side, DetailImages.Blades.STALKS, seed), t.side));
            }
        }
        Map<Identifier, Resource> leaves = new TreeMap<>(resources.listResources("textures/block",
                f -> f.getPath().endsWith(".png") && LEAF_WORDS.stream().anyMatch(f.getPath()::contains)));
        for (Map.Entry<Identifier, Resource> e : leaves.entrySet()) {
            Identifier texture = TEXTURE_ID_CONVERTER.fileToId(e.getKey());
            String path = texture.getPath();
            // bamboo's leaves are parts of a stalk, and _n, _s and _e are shader packs' maps
            if (path.contains("bamboo") || path.endsWith("_n") || path.endsWith("_s") || path.endsWith("_e")) continue;
            Supplier<Texture> source = Suppliers.memoize(() -> read(texture, e.getValue()));
            for (int i = 0; i < TUFTS; i++) {
                long seed = 77L + i + texture.hashCode() * 31L;
                add(output, tuft(texture, i), source, true, t -> new Texture(DetailImages.tuft(t.px, t.side, seed), 2 * t.side));
            }
        }
    }

    private static void add(Output output, Identifier name, Supplier<Texture> source, boolean leaves,
                            java.util.function.UnaryOperator<Texture> paint) {
        PAINTED.add(name);
        output.add(name, loader -> {
            try {
                Texture from = source.get();
                if (from == null) return null;
                Texture t = paint.apply(from);
                NativeImage image = new NativeImage(t.side, t.side, false);
                for (int y = 0; y < t.side; y++) {
                    for (int x = 0; x < t.side; x++) image.setPixel(x, y, t.px[y * t.side + x]);
                }
                TextureMetadataSection smaller = new TextureMetadataSection(false, false,
                        leaves ? MipmapStrategy.DARK_CUTOUT : MipmapStrategy.CUTOUT, 0f);
                return new SpriteContents(name, new FrameSize(t.side, t.side), image, Optional.empty(), List.of(), Optional.of(smaller));
            } catch (RuntimeException e) {
                LOG.warn("Could not paint {}", name, e);
                return null;
            }
        });
    }

    /** The first frame of a texture, a square with a side of a power of two; null if it cannot be read. */
    private static Texture read(Identifier texture, Resource file) {
        try (InputStream in = file.open(); NativeImage image = NativeImage.read(in)) {
            int w = image.getWidth(), h = image.getHeight();
            Optional<AnimationMetadataSection> animation = file.metadata().getSection(AnimationMetadataSection.TYPE);
            FrameSize frame = animation.map(a -> a.calculateFrameSize(w, h)).orElse(new FrameSize(w, Math.min(w, h)));
            int side = Math.max(1, Integer.highestOneBit(Math.max(frame.width(), frame.height())));
            int[] px = new int[side * side];
            for (int y = 0; y < side; y++) {
                for (int x = 0; x < side; x++) {
                    px[y * side + x] = image.getPixel(Math.min(w - 1, x * frame.width() / side), Math.min(h - 1, y * frame.height() / side));
                }
            }
            return new Texture(DetailImages.shrink(px, side, MAX_SOURCE), DetailImages.shrunkSide(side, MAX_SOURCE));
        } catch (IOException | RuntimeException e) {
            LOG.warn("Could not read {} for the short grass and leaf tufts", texture, e);
            return null;
        }
    }

    /** The mean colour of a block texture (0xFFRRGGBB), or white if there is none. */
    static int meanColour(ResourceManager resources, Identifier texture) {
        Optional<Resource> file = resources.getResource(TEXTURE_ID_CONVERTER.idToFile(texture));
        Texture t = file.isEmpty() ? null : read(texture, file.get());
        return t == null ? 0xFFFFFFFF : DetailImages.meanColour(t.px);
    }

    @Override
    public MapCodec<DetailSprites> codec() {
        return CODEC;
    }
}
