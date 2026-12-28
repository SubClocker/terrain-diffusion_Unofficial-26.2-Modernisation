package com.github.xandergos.terraindiffusionmc.worldgen.rock;

/** A sill: melt that spread between two beds, a flat lens of dolerite. It lies with the beds and is bent with them later. */
final class RockSill extends RockEvent {
    final double cx, cz, radius, thick, above;
    final int pile, stage;

    /** @param stage the stage on whose top it lies, {@code above} (m) that */
    RockSill(double age, long id, double cx, double cz, double radius, double thick, int pile, int stage, double above) {
        super(age, id);
        this.cx = cx;
        this.cz = cz;
        this.radius = radius;
        this.thick = thick;
        this.pile = pile;
        this.stage = stage;
        this.above = above;
    }

    @Override
    boolean reaches(Box b) {
        return b.x0 <= cx + radius && b.x1 >= cx - radius && b.z0 <= cz + radius && b.z1 >= cz - radius;
    }

    @Override
    boolean undo(RockWalk w) {
        double dx = w.x - cx, dz = w.z - cz, r = (dx * dx + dz * dz) / (radius * radius);
        if (r >= 1) return false;
        w.place();
        double h = w.y - w.map(pile * RockMaps.PILE + RockMaps.BASE);
        if (h <= w.map(pile * RockMaps.PILE + RockMaps.RELIEF)) return false;
        double d = Math.abs(h - w.map(RockMaps.TOPS + stage) - above) - 0.5 * thick * (1 - r);
        if (d <= 0) return true;
        double bake = 0.4 * thick * (1 - r);
        if (d < bake && 1 - d / bake > w.baked) {
            w.baked = 1 - d / bake;
            w.bakedAge = age;
        }
        return false;
    }
}
