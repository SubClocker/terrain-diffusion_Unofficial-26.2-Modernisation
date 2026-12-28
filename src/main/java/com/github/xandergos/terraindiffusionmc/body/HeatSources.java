package com.github.xandergos.terraindiffusionmc.body;

import com.github.xandergos.terraindiffusionmc.body.core.Radiant;
import com.github.xandergos.terraindiffusionmc.world.Loaded;
import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.BlockTags;
import net.minecraft.tags.FluidTags;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.LevelChunkSection;

import java.util.ArrayList;
import java.util.List;

/**
 * Radiant heat from blocks around a body (fires, lava, furnaces, magma, other mods' heaters): every source block within
 * the radius by its flame or surface temperature, emissivity, area and the view factor from the body, the 24
 * strongest with a line of sight (opaque blocks stop long-wave, glass passes 40 %). Sections without a source are
 * skipped by their palette, so the scan costs almost nothing away from fire. Server thread; loaded chunks only.
 */
public final class HeatSources {
    private HeatSources() {
    }

    static final int MAX_RAYS = 24;

    /** One source's contribution: heat absorbed by the body, W/m² of body. */
    public record Source(String name, double distance, double absorbed) {
    }

    /**
     * The scan's result: heat from the sources absorbed by the body (W/m² of body, before the soft limit
     * {@link Radiant#SRC_CAP}) and the strongest few.
     */
    public record Result(double absorbed, List<Source> top) {
        public static final Result NONE = new Result(0, List.of());
    }

    private record Cand(int x, int y, int z, BlockState state, double d, double q) {
    }

    /** Sources around body centre (cx, cy, cz) in air of {@code taC}. */
    public static Result scan(ServerLevel level, double cx, double cy, double cz, double taC, int radius) {
        ClothingTable.Radiant rad = ClothingTable.radiant();
        if (rad == null) return Result.NONE;
        int bx = (int) Math.floor(cx), by = (int) Math.floor(cy), bz = (int) Math.floor(cz);
        int minY = Math.max(level.getMinY(), by - radius), maxY = Math.min(level.getMaxY(), by + radius);
        if (minY > maxY) return Result.NONE;
        List<Cand> cands = new ArrayList<>();
        double r2 = (radius + 0.5) * (radius + 0.5);
        for (int scx = SectionPos.blockToSectionCoord(bx - radius); scx <= SectionPos.blockToSectionCoord(bx + radius); scx++) {
            for (int scz = SectionPos.blockToSectionCoord(bz - radius); scz <= SectionPos.blockToSectionCoord(bz + radius); scz++) {
                LevelChunk chunk = level.getChunkSource().getChunkNow(scx, scz);
                if (chunk == null) continue;
                for (int scy = SectionPos.blockToSectionCoord(minY); scy <= SectionPos.blockToSectionCoord(maxY); scy++) {
                    int idx = level.getSectionIndexFromSectionY(scy);
                    if (idx < 0 || idx >= chunk.getSections().length) continue;
                    LevelChunkSection sec = chunk.getSection(idx);
                    if (sec == null || sec.hasOnlyAir() || !sec.maybeHas(rad::has)) continue;
                    int x0 = Math.max(bx - radius, scx << 4), x1 = Math.min(bx + radius, (scx << 4) + 15);
                    int y0 = Math.max(minY, scy << 4), y1 = Math.min(maxY, (scy << 4) + 15);
                    int z0 = Math.max(bz - radius, scz << 4), z1 = Math.min(bz + radius, (scz << 4) + 15);
                    for (int y = y0; y <= y1; y++) {
                        for (int z = z0; z <= z1; z++) {
                            for (int x = x0; x <= x1; x++) {
                                BlockState s = sec.getBlockState(x & 15, y & 15, z & 15);
                                int id = Block.getId(s);
                                if (id < 0 || id >= rad.has.length || !rad.has[id]) continue;
                                // a horizontal face (lava, magma) radiates from its top
                                double sy = rad.up[id] ? y + 0.9 : y + 0.5;
                                double dx = x + 0.5 - cx, dy = sy - cy, dz = z + 0.5 - cz;
                                double d2 = dx * dx + dy * dy + dz * dz;
                                if (d2 > r2) continue;
                                double d = Math.sqrt(d2);
                                double cos = rad.up[id] ? Math.max(0.25, -dy / Math.max(0.6, d)) : 1;
                                // the body's projected area from the source's direction: small from below or above
                                double q = Radiant.sourceFlux(rad.tempC[id], rad.eps[id], rad.area[id], cos, d, taC)
                                        * Radiant.share(Math.abs(dy) / Math.max(1e-6, d));
                                if (q > 0.1) cands.add(new Cand(x, y, z, s, d, q));
                            }
                        }
                    }
                }
            }
        }
        if (cands.isEmpty()) return Result.NONE;
        cands.sort((a, b) -> Double.compare(b.q, a.q));
        double total = 0;
        List<Source> top = new ArrayList<>();
        BlockPos.MutableBlockPos m = new BlockPos.MutableBlockPos();
        for (int i = 0; i < cands.size() && i < MAX_RAYS; i++) {
            Cand c = cands.get(i);
            double los = lineOfSight(level, cx, cy, cz, c.x, c.y, c.z, m);
            double q = c.q * los;
            if (q <= 0.1) continue;
            total += q;
            if (top.size() < 3) {
                top.add(new Source(BuiltInRegistries.BLOCK.getKey(c.state.getBlock()).getPath(), c.d, q));
            }
        }
        return new Result(total, top);
    }

    /** Long-wave transmission from the body to block (tx, ty, tz): 0 through opaque blocks, 0.4 through glass. */
    static double lineOfSight(ServerLevel level, double cx, double cy, double cz, int tx, int ty, int tz,
                              BlockPos.MutableBlockPos m) {
        double ex = tx + 0.5, ey = ty + 0.5, ez = tz + 0.5;
        double dx = ex - cx, dy = ey - cy, dz = ez - cz, len = Math.sqrt(dx * dx + dy * dy + dz * dz);
        int steps = (int) Math.ceil(len / 0.25);
        double t = 1;
        int lx = Integer.MIN_VALUE, ly = 0, lz = 0;
        int sx = (int) Math.floor(cx), sy = (int) Math.floor(cy), sz = (int) Math.floor(cz);
        for (int i = 1; i < steps; i++) {
            double f = i / (double) steps;
            int x = (int) Math.floor(cx + dx * f), y = (int) Math.floor(cy + dy * f), z = (int) Math.floor(cz + dz * f);
            if (x == lx && y == ly && z == lz) continue;
            lx = x;
            ly = y;
            lz = z;
            if ((x == tx && y == ty && z == tz) || (x == sx && y == sy && z == sz)) continue;
            if (!Loaded.at(level, x, z)) continue;   // (the way to it may cut the corner of a chunk that is not finished)
            BlockState s = level.getBlockState(m.set(x, y, z));
            if (s.isAir() || s.getFluidState().is(FluidTags.LAVA)) continue;   // lava radiates, it does not shade
            if (s.is(BlockTags.IMPERMEABLE)) t *= 0.4;                 // glass
            else if (s.is(BlockTags.LEAVES)) t *= 0.3;
            else if (!s.getFluidState().isEmpty() && !s.blocksMotion()) t *= 0.1;   // water absorbs infrared
            else if (s.isCollisionShapeFullBlock(level, m)) return 0;
            if (t < 0.01) return 0;
        }
        return t;
    }
}
