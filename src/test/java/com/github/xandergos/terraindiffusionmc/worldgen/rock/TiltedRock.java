package com.github.xandergos.terraindiffusionmc.worldgen.rock;

import java.util.List;

/**
 * Rock whose answers are known by heart, to try caves and cliffs on: limestone, shale and sandstone in turn, each 100 m
 * thick, tilted evenly, and one normal fault that has dropped the pile above it by {@code slip} along its dip. One set of
 * upright joints, one every 50 m of x, 1000 m long. No world is needed.
 */
public final class TiltedRock implements RockField {
    private static final RockKind[] PILE = {RockKind.LIMESTONE, RockKind.SHALE, RockKind.SANDSTONE};
    public static final double THICK = 100.0;

    private final double[] up, across, down = new double[3];
    private final double slip;

    /** Dip (degrees) and where to (degrees clockwise from north) of the layers and of the fault, which runs through (0, 0, 0). */
    public TiltedRock(double dip, double towards, double faultDip, double faultTowards, double slip) {
        up = normal(dip, towards);
        across = normal(faultDip, faultTowards);
        this.slip = slip;
        double h = Math.hypot(across[0], across[2]);
        down[0] = h == 0 ? 0 : across[0] / h * across[1];
        down[1] = -h;
        down[2] = h == 0 ? 0 : across[2] / h * across[1];
    }

    private static double[] normal(double dip, double towards) {
        double d = Math.toRadians(dip), t = Math.toRadians(towards);
        return new double[]{Math.sin(d) * Math.sin(t), Math.cos(d), -Math.sin(d) * Math.cos(t)};
    }

    private final RockFault fault = new RockFault() {
        @Override
        public Kind kind() {
            return Kind.NORMAL;
        }

        @Override
        public double slip() {
            return slip;
        }

        @Override
        public double age() {
            return 10;
        }

        @Override
        public double distance(double x, double y, double z) {
            return across[0] * x + across[1] * y + across[2] * z;
        }

        @Override
        public void normal(double x, double y, double z, double[] out) {
            System.arraycopy(across, 0, out, 0, 3);
        }

        @Override
        public double[] trace(double y) {
            double h = Math.hypot(across[0], across[2]);
            if (h == 0) return new double[0];
            double ux = across[0] / h, uz = across[2] / h, o = -across[1] * y / h, far = 100_000;
            return new double[]{o * ux - far * uz, o * uz + far * ux, o * ux + far * uz, o * uz - far * ux};
        }
    };

    @Override
    public void at(double x, double y, double z, int parts, Rock out) {
        double d = fault.distance(x, y, z), s = d > 0 ? slip : 0;
        double height = up[0] * (x - s * down[0]) + up[1] * (y - s * down[1]) + up[2] * (z - s * down[2]);
        if ((parts & KIND) != 0) {
            int layer = (int) Math.floor(height / THICK);
            out.kind = PILE[Math.floorMod(layer, PILE.length)];
            out.layer = layer;
            out.age = 300 - layer;
            out.hard = out.kind.mass.hard;
            out.dissolves = out.kind.dissolves;
            out.above = (float) (height - layer * THICK);
            out.thick = (float) THICK;
        }
        if ((parts & PLANE) != 0) {
            out.layered = true;
            out.nx = (float) up[0];
            out.ny = (float) up[1];
            out.nz = (float) up[2];
        }
        if ((parts & JOINTS) != 0) {
            out.joints = 1;
            out.jointNormal[0] = 1f;
            out.jointNormal[1] = out.jointNormal[2] = 0f;
            out.jointSpacing[0] = 50f;
            out.jointNumber[0] = (int) Math.rint(x / 50);
            out.jointDistance[0] = (float) (50.0 * out.jointNumber[0] - x);
            out.jointLength[0] = 1000f;
        }
        if ((parts & FAULT) != 0) {
            boolean near = Math.abs(d) <= FAULT_REACH;
            out.fault = near ? fault : null;
            out.faultDistance = near ? (float) Math.abs(d) : Float.POSITIVE_INFINITY;
            out.broken = (float) Math.max(0, 1 - Math.abs(d) / 10);
        }
    }

    @Override
    public List<RockFault> faults(double x0, double z0, double x1, double z1) {
        return List.of(fault);
    }
}
