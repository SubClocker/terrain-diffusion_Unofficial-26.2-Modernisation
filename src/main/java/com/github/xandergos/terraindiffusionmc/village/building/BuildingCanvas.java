package com.github.xandergos.terraindiffusionmc.village.building;

import com.github.xandergos.terraindiffusionmc.village.BlockSink;
import net.minecraft.core.Direction;
import net.minecraft.world.level.block.BedBlock;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BedPart;

/**
 * A building's drawing surface in its own frame (see {@link BuildingSite}): turns coordinates and directional block
 * states from the north-facing frame designs draw in to the plot's facing, and writes only the blocks of the chunk
 * being generated.
 */
public final class BuildingCanvas {
    private final BuildingSite site;
    private final BlockSink sink;
    private final Rotation rotation;
    private int beds;
    /** Places with a use, {lx, ly, lz, kind} (see {@link BuildingCatalogue#places}). */
    final java.util.List<int[]> places = new java.util.ArrayList<>();
    /** For checks: the cells {lx, ly, lz} in which the design set animals, how many of these had to be smaller, and how many were left out. */
    final java.util.List<int[]> stands = new java.util.ArrayList<>();
    int narrowed, leftOut;
    /** For checks: keeps the design's own buffer after it is drawn. */
    boolean traced;
    Kit kit;
    /** Walking cells outside the doors, {lx, lz, kind} (see {@link BuildingCatalogue#doors}). */
    final java.util.List<int[]> doors = new java.util.ArrayList<>();

    public BuildingCanvas(BuildingSite site, BlockSink sink) {
        this.site = site;
        this.sink = sink;
        this.rotation = switch (site.facing()) {
            case EAST -> Rotation.CLOCKWISE_90;
            case SOUTH -> Rotation.CLOCKWISE_180;
            case WEST -> Rotation.COUNTERCLOCKWISE_90;
            default -> Rotation.NONE;
        };
    }

    public BuildingSite site() {
        return site;
    }

    /** Sets a block at local (lx, ly, lz); the state is drawn as if the front faced north. */
    public void set(int lx, int ly, int lz, BlockState state) {
        sink.set(site.worldX(lx, lz), site.groundY() + ly, site.worldZ(lx, lz), state.rotate(rotation));
    }

    /** A sign with up to four lines of text, the same frame as {@link #set}. */
    public void sign(int lx, int ly, int lz, BlockState state, String[] lines) {
        sink.sign(site.worldX(lx, lz), site.groundY() + ly, site.worldZ(lx, lz), state.rotate(rotation), lines);
    }

    /** The block at local (lx, ly, lz), turned back to the north-facing frame (air outside the chunk). */
    public BlockState get(int lx, int ly, int lz) {
        int wx = site.worldX(lx, lz), wz = site.worldZ(lx, lz);
        if (!sink.writable(wx, wz)) return Blocks.AIR.defaultBlockState();
        return sink.get(wx, site.groundY() + ly, wz).rotate(inverse());
    }

    /** Fills the local box between two corners (inclusive). */
    public void fill(int x0, int y0, int z0, int x1, int y1, int z1, BlockState state) {
        for (int y = Math.min(y0, y1); y <= Math.max(y0, y1); y++)
            for (int z = Math.min(z0, z1); z <= Math.max(z0, z1); z++)
                for (int x = Math.min(x0, x1); x <= Math.max(x0, x1); x++) set(x, y, z, state);
    }

    /** A direction of the north-facing frame turned to the world. */
    public Direction turn(Direction local) {
        return rotation.rotate(local);
    }

    /**
     * A bed with its foot at (lx, ly, lz) and its head one block towards {@code headward} (north-facing frame), and a
     * villager who lives in it.
     */
    public void bed(int lx, int ly, int lz, Direction headward, BlockState bedBlock) { bed(lx, ly, lz, headward, bedBlock, true); }

    /** The same; {@code lived}: false for a bed nobody sleeps in, which does not count. */
    void bed(int lx, int ly, int lz, Direction headward, BlockState bedBlock, boolean lived) {
        int hx = lx + headward.getStepX(), hz = lz + headward.getStepZ();
        BlockState foot = bedBlock.setValue(BedBlock.FACING, headward).setValue(BedBlock.PART, BedPart.FOOT);
        set(lx, ly, lz, foot);
        set(hx, ly, hz, foot.setValue(BedBlock.PART, BedPart.HEAD));
        if (!lived) return;
        beds++;
        villager(hx, ly, hz, null);   // beside the pillow the floor is always free
    }

    /** A job-site block; in a building without beds, also the villager who works there. */
    public void workstation(int lx, int ly, int lz, BlockState state, String profession) {
        set(lx, ly, lz, state);
        if (site.type().beds(site.variant()) == 0) {
            // stand beside it, on the side nearer the door
            villager(lx, ly, Math.max(0, lz - 1), profession);
        }
    }

    /** A villager standing at local (lx, ly, lz) (only from the chunk holding that column). */
    public void villager(int lx, int ly, int lz, String profession) {
        int wx = site.worldX(lx, lz), wz = site.worldZ(lx, lz);
        if (sink.writable(wx, wz)) sink.spawnVillager(wx + 0.5, site.groundY() + ly, wz + 0.5, profession);
    }

    /** An animal (entity id, e.g. "horse", "chicken") standing at local (lx, ly, lz), {@code dx} and {@code dz} (less than 1) from the middle of that cell. */
    public void animal(int lx, int ly, int lz, double dx, double dz, String type) {
        int wx = site.worldX(lx, lz), wz = site.worldZ(lx, lz);
        double x = wx + 0.5 + (site.worldX(lx + 1, lz) - wx) * dx + (site.worldX(lx, lz + 1) - wx) * dz;
        double z = wz + 0.5 + (site.worldZ(lx + 1, lz) - wz) * dx + (site.worldZ(lx, lz + 1) - wz) * dz;
        if (sink.writable((int) Math.floor(x), (int) Math.floor(z))) sink.spawnAnimal(x, site.groundY() + ly, z, type);
    }

    /** A small fruit tree with its foot at local (lx, ly, lz); true where it stands as a living tree, whichever chunk asks. */
    public boolean tree(int lx, int ly, int lz, Tradition of, long seed) {
        var t = com.github.xandergos.terraindiffusionmc.village.KeptTree.garden(site.worldX(lx, lz), site.groundY() + ly, site.worldZ(lx, lz), of, seed);
        return t != null && sink.plant(t);
    }

    /** Records the walking cell just outside a door or cart opening (kinds of {@link BuildingCatalogue#doors}). */
    public void doorAt(int lx, int lz, int kind) {
        doors.add(new int[]{lx, lz, kind});
    }

    /** Beds drawn so far by this canvas (all chunks count the same beds; for statistics). */
    public int beds() {
        return beds;
    }

    private Rotation inverse() {
        return switch (rotation) {
            case CLOCKWISE_90 -> Rotation.COUNTERCLOCKWISE_90;
            case COUNTERCLOCKWISE_90 -> Rotation.CLOCKWISE_90;
            default -> rotation;
        };
    }
}
