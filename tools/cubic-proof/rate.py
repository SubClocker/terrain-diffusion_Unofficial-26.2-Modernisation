# The rule of Rock.tick(), step by step, with a clock: how near does missing rock come? python3 -I rate.py
import random
NEAR, AT_ONCE, ALWAYS_TOP = 3, 48, -5  # sections above -5 are always there
def gap(p, s): return max(0, max((s << 4) - p, p - (s << 4) - 15))
def run(v, start, kept, ticks, tick_ms, making, columns=None, seed=1, threads=1, jitter=None, skip=60, lag=0.0, lose=1):
    """v: blocks a tick; kept(x,y,z): there anyway; making(rnd): ms for one section; columns(x,z,time in s): is it loaded"""
    rnd = random.Random(seed); made = set(); asked = {}; free = [0.0] * threads
    pos = list(start); before = None; now = 0.0; closest = 99; n = 0; most = 0; since = {}; wait = []; owed = 0
    for k in range(ticks):
        for q in [q for q, t in asked.items() if t <= now]:
            del asked[q]; made.add(q)
            if q in since: wait.append(now - since.pop(q))
        here = [int(c // 1) for c in pos]; step = [0, 0, 0] if before is None else [a - b for a, b in zip(here, before)]; before = here
        at = [c >> 4 for c in here]; to = [(c + max(-48, min(48, 8 * s))) >> 4 for c, s in zip(here, step)]
        pts = [at] if at == to else [at, to, [(a + b) >> 1 for a, b in zip(at, to)]]
        dist = lambda x, y, z: min((x - p[0]) ** 2 + (y - p[1]) ** 2 + (z - p[2]) ** 2 for p in pts)
        made = {q for q in made if dist(*q) <= (NEAR + 1) ** 2}
        want = []
        for x in range(min(at[0], to[0]) - NEAR, max(at[0], to[0]) + NEAR + 1):
            for z in range(min(at[2], to[2]) - NEAR, max(at[2], to[2]) + NEAR + 1):
                if columns and not columns(x, z, now / 1000): continue
                for y in range(min(at[1], to[1]) - NEAR, max(at[1], to[1]) + NEAR + 1):
                    if y > ALWAYS_TOP or (x, y, z) in made or kept(x, y, z, here): continue
                    d = dist(x, y, z)
                    if d <= NEAR * NEAR: want.append((d, (x, y, z)))
        if k > skip:
            for d, (x, y, z) in want: closest = min(closest, max(gap(here[0], x), gap(here[1], y), gap(here[2], z)))
        want.sort(key=lambda w: w[0])
        for d, q in want:
            since.setdefault(q, now)
            if len(asked) >= AT_ONCE: break
            if q in asked: continue
            i = min(range(threads), key=lambda j: free[j]); free[i] = max(free[i], now) + making(rnd); asked[q] = free[i]; n += 1
        most = max(most, len(asked))
        now += tick_ms if jitter is None else jitter(rnd)
        # the server hears of the player's steps unevenly: now and then of none in a tick (or in `lose` ticks) and of all of them in the next
        if owed == 0 and rnd.random() < lag: owed = lose + 1
        if owed > 1: owed -= 1; missed = globals().setdefault('_m', [0]); missed[0] += 1
        else:
            m = 1 + (globals().get('_m', [0])[0] if owed == 1 else 0); owed = 0; globals()['_m'] = [0]
            pos = [a + b * m for a, b in zip(pos, v)]
    w = sorted(wait)
    return closest, n / (now / 1000), most, w[len(w) // 2], w[-1]
shaft = lambda x, y, z, h: abs(x) <= 1 and abs(z) <= 1                       # falling: the shaft and all beside it are kept
dug = lambda x, y, z, h: abs(x) <= 1 and abs(z) <= 1 and y >= (h[1] >> 4) - 1  # digging: only what is dug already
none = lambda x, y, z, h: False
even = lambda ms: (lambda r: ms)
def stalls(mean, work=0.32):  # most sections at full speed, one in ten waits for a core
    return lambda r: work + (r.expovariate(1 / ((mean - work) * 10)) if r.random() < 0.1 else 0)
def long_ticks(mean): return lambda r: r.choice((0.6, 0.8, 0.8, 1, 1, 1, 1.2, 1.6)) * mean
paths = {'fall 78.4 m/s': ((0, -3.92, 0), (1.5, -100, 1.5), shaft, 700), 'digging 80 m/s': ((0, -4, 0), (1.5, -100, 1.5), dug, 600),
         'slanting 40 m/s': ((1.6, 1, .7), (-50.5, -7018, -58.5), none, 300), 'back 80 m/s': ((-3.2, -2, -1.4), (429, -5000, 151), none, 400), 'flight 35 m/s': ((1.75, 0, 0), (20000.5, -300, 6000.5), none, 400)}
def line(name, tick, making, **k):
    v, s, kept, t = paths[name]; r = [run(v, s, kept, t, tick, making, seed=i, **k) for i in range(3)]
    return f"nearest {min(x[0] for x in r)}-{max(x[0] for x in r)} m, {r[0][1]:.0f} sections a second, wanted until there: middle {r[0][3]:.0f} ms, at most {max(x[4] for x in r):.0f}"
if __name__ == '__main__':
    import sys
    measured = {'fall 78.4 m/s': '25-29', 'digging 80 m/s': '18-25', 'slanting 40 m/s': '24', 'back 80 m/s': '25-29', 'flight 35 m/s': '30'}
    tps = {'fall 78.4 m/s': 110, 'digging 80 m/s': 87, 'slanting 40 m/s': 103, 'back 80 m/s': 120, 'flight 35 m/s': 105}
    if sys.argv[1] == 'check':
        for lag, lose in ((0, 1), (.05, 1), (.2, 1), (.05, 2), (.05, 3)):
            globals()['_m'] = [0]
            print(f"steps not heard of in {lag:.0%} of ticks, {lose} at a time: " + '; '.join(f"{n} {line(n, tps[n], stalls(2.04), lag=lag, lose=lose).split(',')[0][8:]} (measured {measured[n]})" for n in paths), flush=True)
    else:
        lag, lose = float(sys.argv[2]), int(sys.argv[3])
        for name in paths:
            for what, m in (('loaded, 2.04 ms', stalls(2.04)), ('half free, 1 ms', stalls(1.0)), ('free, 0.32 ms', even(0.32))):
                print(f'  {name:16} {what:20}: {line(name, 50, m, lag=lag, lose=lose)}', flush=True)
