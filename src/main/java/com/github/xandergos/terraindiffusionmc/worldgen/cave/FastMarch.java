package com.github.xandergos.terraindiffusionmc.worldgen.cave;

import java.util.Arrays;

/**
 * Travel time through a box of cells from one of them: |grad T| = 1 / speed, solved outwards from the earliest cell on (fast
 * marching, Sethian 1996, first order). A cell of speed 0 is never entered. The way back from any cell reached goes from
 * neighbour to earlier neighbour and always ends at the start: the time has no other hollow.
 */
final class FastMarch {
    final int nx, ny, nz;
    final double hx, hy;
    /** Travel time per cell, infinite where nothing came. Index (y * nz + z) * nx + x. */
    final double[] time;
    private final boolean[] done;
    private int[] heap = new int[1024];
    private final int[] at;
    private int n;

    /** nx * ny * nz cells, hx wide and long, hy high. */
    FastMarch(int nx, int ny, int nz, double hx, double hy) {
        this.nx = nx;
        this.ny = ny;
        this.nz = nz;
        this.hx = hx;
        this.hy = hy;
        time = new double[nx * ny * nz];
        done = new boolean[time.length];
        at = new int[time.length];
    }

    int index(int x, int y, int z) {
        return (y * nz + z) * nx + x;
    }

    /** From cell {@code start}; {@code speed} as {@link #time}. */
    void run(double[] speed, int start) {
        Arrays.fill(time, Double.POSITIVE_INFINITY);
        Arrays.fill(done, false);
        Arrays.fill(at, -1);
        n = 0;
        time[start] = 0;
        push(start);
        while (n > 0) {
            int c = pop();
            done[c] = true;
            int x = c % nx, z = c / nx % nz, y = c / (nx * nz);
            if (x > 0) look(speed, c - 1, x - 1, y, z);
            if (x < nx - 1) look(speed, c + 1, x + 1, y, z);
            if (z > 0) look(speed, c - nx, x, y, z - 1);
            if (z < nz - 1) look(speed, c + nx, x, y, z + 1);
            if (y > 0) look(speed, c - nx * nz, x, y - 1, z);
            if (y < ny - 1) look(speed, c + nx * nz, x, y + 1, z);
        }
    }

    private void look(double[] speed, int c, int x, int y, int z) {
        if (done[c] || !(speed[c] > 0)) return;
        double a = Math.min(x > 0 ? known(c - 1) : Double.POSITIVE_INFINITY, x < nx - 1 ? known(c + 1) : Double.POSITIVE_INFINITY);
        double b = Math.min(z > 0 ? known(c - nx) : Double.POSITIVE_INFINITY, z < nz - 1 ? known(c + nx) : Double.POSITIVE_INFINITY);
        double v = Math.min(y > 0 ? known(c - nx * nz) : Double.POSITIVE_INFINITY, y < ny - 1 ? known(c + nx * nz) : Double.POSITIVE_INFINITY);
        double t = solve(a, b, v, 1 / speed[c]);
        if (t < time[c]) {
            time[c] = t;
            if (at[c] < 0) push(c);
            else up(at[c]);
        }
    }

    private double known(int c) {
        return done[c] ? time[c] : Double.POSITIVE_INFINITY;
    }

    /** The time of a cell whose earliest neighbours along the three axes have these: with as many of them as agree. */
    private double solve(double a, double b, double v, double slow) {
        double wa = 1 / (hx * hx), wb = wa, wv = 1 / (hy * hy), q;
        if (a > b) {   // (the first two weigh the same)
            q = a;
            a = b;
            b = q;
        }
        if (b > v) {
            q = b;
            b = v;
            v = q;
            q = wb;
            wb = wv;
            wv = q;
            if (a > b) {
                q = a;
                a = b;
                b = q;
                q = wa;
                wa = wb;
                wb = q;
            }
        }
        double out = a + slow / Math.sqrt(wa);
        if (!(b < out)) return out;
        double sw = wa + wb, st = wa * a + wb * b, stt = wa * a * a + wb * b * b, d = st * st - sw * (stt - slow * slow);
        if (d < 0) return out;
        out = (st + Math.sqrt(d)) / sw;
        if (!(v < out)) return out;
        sw += wv;
        st += wv * v;
        stt += wv * v * v;
        d = st * st - sw * (stt - slow * slow);
        return d < 0 ? out : (st + Math.sqrt(d)) / sw;
    }

    /** The earliest of the up to 26 cells round c whose time is earlier than its own and between which water can pass; -1 at the start. */
    int back(int c) {
        int x = c % nx, z = c / nx % nz, y = c / (nx * nz), best = -1;
        double steepest = 0;
        for (int dy = -1; dy <= 1; dy++)
            for (int dz = -1; dz <= 1; dz++)
                for (int dx = -1; dx <= 1; dx++) {
                    int px = x + dx, py = y + dy, pz = z + dz;
                    if (px < 0 || py < 0 || pz < 0 || px >= nx || py >= ny || pz >= nz) continue;
                    int p = index(px, py, pz);
                    if (!(time[p] < time[c])) continue;
                    // round a corner of closed rock there is no way: both cells beside a slanting step must be open
                    if (dx != 0 && time[index(px, y, z)] == Double.POSITIVE_INFINITY || dz != 0 && time[index(x, y, pz)] == Double.POSITIVE_INFINITY
                            || dy != 0 && time[index(x, py, z)] == Double.POSITIVE_INFINITY) continue;
                    double s = (time[c] - time[p]) / Math.sqrt((dx * dx + dz * dz) * hx * hx + dy * dy * hy * hy);
                    if (s > steepest) {
                        steepest = s;
                        best = p;
                    }
                }
        return best;
    }

    private void push(int c) {
        if (n == heap.length) heap = Arrays.copyOf(heap, 2 * n);
        heap[n] = c;
        at[c] = n;
        up(n++);
    }

    private int pop() {
        int c = heap[0], last = heap[--n];
        at[c] = -1;
        if (n > 0) {
            int i = 0;
            while (true) {
                int k = 2 * i + 1;
                if (k >= n) break;
                if (k + 1 < n && before(heap[k + 1], heap[k])) k++;
                if (!before(heap[k], last)) break;
                heap[i] = heap[k];
                at[heap[i]] = i;
                i = k;
            }
            heap[i] = last;
            at[last] = i;
        }
        return c;
    }

    private void up(int i) {
        int c = heap[i];
        while (i > 0) {
            int p = (i - 1) / 2;
            if (!before(c, heap[p])) break;
            heap[i] = heap[p];
            at[heap[i]] = i;
            i = p;
        }
        heap[i] = c;
        at[c] = i;
    }

    /** By time, then by place, so that equal times come out the same whatever went before. */
    private boolean before(int a, int b) {
        return time[a] < time[b] || time[a] == time[b] && a < b;
    }
}
