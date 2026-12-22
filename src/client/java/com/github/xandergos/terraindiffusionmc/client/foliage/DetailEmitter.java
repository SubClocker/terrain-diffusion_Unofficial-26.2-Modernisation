package com.github.xandergos.terraindiffusionmc.client.foliage;

import net.fabricmc.fabric.api.client.renderer.v1.mesh.QuadEmitter;
import net.fabricmc.fabric.api.client.renderer.v1.mesh.ShadeMode;
import net.fabricmc.fabric.api.util.TriState;
import net.minecraft.client.renderer.chunk.ChunkSectionLayer;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;

import java.util.concurrent.atomic.LongAdder;

/** Hands the added quads to the renderer that builds the chunk section. */
final class DetailEmitter implements DetailQuads {
    private static final ThreadLocal<DetailEmitter> OF_THREAD = ThreadLocal.withInitial(DetailEmitter::new);
    /** Quads handed over since the start (for measurements). */
    static final LongAdder GRASS = new LongAdder(), LEAVES = new LongAdder();

    private QuadEmitter emitter;
    private TextureAtlasSprite[] pictures;
    private int tint;

    static DetailEmitter with(QuadEmitter emitter, TextureAtlasSprite[] pictures, int tint) {
        DetailEmitter e = OF_THREAD.get();
        e.emitter = emitter;
        e.pictures = pictures;
        e.tint = tint;
        return e;
    }

    @Override
    public void put(Quad q) {
        QuadEmitter e = emitter;
        TextureAtlasSprite s = pictures[q.picture];
        // with Sodium the shade travels beside the colour, as that of its own quads does (shader packs want them apart)
        boolean apart = DetailVertexData.available();
        DetailVertexData data = apart ? DetailVertexData.ofThread() : null;
        for (int i = 0; i < 4; i++) {
            e.pos(i, q.x[i], q.y[i], q.z[i]);
            e.uv(i, s.getU(q.u[i]), s.getV(q.v[i]));
            e.color(i, 0xFF000000 | (apart ? q.colour[i] : DetailImages.scaled(q.colour[i], q.ao[i])));
            e.lightmap(i, q.light[i]);
            if (apart) data.shade[i] = q.ao[i];
        }
        e.tintIndex(q.tinted ? tint : -1);
        e.cullFace(null);
        e.chunkLayer(ChunkSectionLayer.CUTOUT);
        // the light is worked out already (DetailLight)
        e.ambientOcclusion(TriState.FALSE);
        e.diffuseShade(false);
        e.shadeMode(ShadeMode.VANILLA);
        e.tag(q.plant ? DetailVertexData.PLANT : DetailVertexData.TUFT);
        e.emit();
        (q.plant ? GRASS : LEAVES).increment();
    }
}
