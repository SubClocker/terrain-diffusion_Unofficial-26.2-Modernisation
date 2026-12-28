package com.github.xandergos.terraindiffusionmc.client.surf;

/**
 * Self-checking test (run its main with the client's resources on the class path): the surf's mesh is built whatever the sea does,
 * from ripples to a storm's waves and in wind off the land and onto it, off a sandy coast, a coast with rock walls and an island, looked at from the beach, from the water and
 * from above, by a new mesh and by one that has drawn all the seas before. All its numbers are finite and its triangles are made of
 * vertices it has. (A mistake there does not stop the game, but the surf is off for the rest of the session.)
 * An argument, 0 to 2: that shore only.
 */
public class SurfSeasCheck {
    private static final int N = SurfField.N;
    private static int bad, built, most;

    public static void main(String[] args) {
        SurfMesh used = new SurfMesh();
        double[] p = {1715534, 1956319};
        for (int shore = 0; shore < 3; shore++) {
            if (args.length > 0 && !args[0].equals("" + shore)) continue;
            int before = bad;
            for (double[] sea : new double[][]{{0.2, 2.5}, {0.6, 4}, {1.2, 6}, {1.8, 10}, {2.7, 8.2}, {4.5, 11}, {7, 13}, {10, 16}}) {
                for (double dir : new double[]{0, 25, 65}) {
                    SurfField f = field(shore, p, sea[0], sea[1], dir);
                    f.follow(null);
                    for (double[] eye : new double[][]{{20, 1.6}, {-12, 3}, {5, 25}}) {
                        String what = String.format("shore %d, waves of %.1f m and %.1f s from %.0f degrees, seen from %.0f, height %.0f", shore, sea[0], sea[1], dir, eye[0], eye[1]);
                        // (wind off the land, onto it, none)
                        float wind = dir == 0 ? -14 : dir == 25 ? 14 : 0;
                        build(what + ", new mesh", new SurfMesh(), f, p, eye, sea[1], wind);
                        build(what + ", used mesh", used, f, p, eye, sea[1], wind);
                    }
                }
            }
            System.out.printf("%s shore %d%n", bad == before ? "PASS" : "FAIL", shore);
        }
        System.out.printf("%s: %d meshes, at most %d vertices%n", bad == 0 ? "PASS" : bad + " FAILED", built, most);
        System.exit(bad == 0 ? 0 : 1);
    }

    private static void build(String what, SurfMesh m, SurfField f, double[] p, double[] eye, double tp, float wind) {
        try {
            m.setField(f);
            m.shoreU = wind;
            SurfTrain t = new SurfTrain(5);
            double[] span = f.span();
            t.crests(f.sea.tp(), f.sea.g(), f.sea.spread());
            t.advance(30 - span[1], 64 + tp - span[0], f.sea.hs(), f.sea.tp(), 0);
            for (int k = 0; k < 5; k++) {
                m.build(t, 58 + k * tp / 4.7, p[0] + eye[0], eye[1], p[1], 0f, 96, true);
                built++;
                most = Math.max(most, m.vertexCount);
                for (int i = 0; i < m.vertexCount * SurfMesh.STRIDE; i++) {
                    if (!Float.isFinite(m.vertices[i])) throw new IllegalStateException("value " + i % SurfMesh.STRIDE + " of vertex " + i / SurfMesh.STRIDE + " is " + m.vertices[i]);
                }
                for (int i = 0; i < m.indexCount; i++) {
                    if (m.indices[i] < 0 || m.indices[i] >= m.vertexCount) throw new IllegalStateException("index " + m.indices[i] + " of " + m.vertexCount + " vertices");
                }
            }
        } catch (RuntimeException e) {
            if (bad++ < 12) System.out.println("FAIL " + what + ": " + e + (e.getStackTrace().length > 0 ? " at " + e.getStackTrace()[0] : ""));
        }
    }

    /** 0: a coast of sand; 1: the same with rock walls of 6 blocks on half of it; 2: an island. */
    private static SurfField field(int shore, double[] p, double hs, double tp, double dir) {
        float[] ground = new float[N * N];
        for (int j = 0; j < N; j++) {
            for (int i = 0; i < N; i++) {
                double x = i + 0.5 - N / 2, z = j + 0.5 - N / 2, d = shore == 2 ? Math.hypot(x, z) - 24 : 24 - x;
                d += 3 * SurfField.noise((x + 500) / 11, (z + 300) / 11, 3);
                double land = shore == 1 && SurfField.noise(z / 30, 4.3, 8) > 0 ? 6 - 0.2 * d : 1 - 0.12 * d;
                ground[j * N + i] = (float) (Math.floor(d > 0 ? Math.max(-14, -0.09 * d) - 0.1 : land) + 0.111);
            }
        }
        return new SurfField((int) p[0] - N / 2, (int) p[1] - N / 2, ground, new SurfField.Sea(hs, tp, Math.toRadians(dir), 6, 9.81, 3.75), null, 0.8, p[0], p[1], 100);
    }
}
