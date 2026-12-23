#!/usr/bin/env python3
"""Compares the worlds that Ordinary.java wrote down: ordinary.py <run folder> <name> <name> [<name> <name> ...], pair by pair.
A name is that of one world, for instance base_1. With -s <name> <name> first: only chunks that are equal in these two (what the
game itself keeps the same from world to world) count as steady. Where blocks differ, the kinds of block and the height are named."""
import collections, gzip, os, re, sys
import numpy as np
a = sys.argv[1:]; d = a.pop(0); steady = None
WHAT = ['blocks', 'biomes', 'sky light', 'block light', 'blocks (client)', 'biomes (client)', 'sky light (client)', 'block light (client)']
kind = [re.sub(r'^Block\{(.*?)\}.*', r'\1', l.strip()) for l in open(f'{d}/ordinary_names.txt')]
def sums(n): return {(q[0], q[1]): q[2:] for q in map(str.split, open(f'{d}/ordinary_{n}.txt'))}
def blocks(n):
    with gzip.open(f'{d}/ordinary_{n}.blocks.gz') as f:
        while h := f.read(2):
            k = f.read(int.from_bytes(h, 'big')).decode(); lo = int.from_bytes(f.read(4), 'big', signed=True); c = int.from_bytes(f.read(4), 'big')
            yield tuple(k.split()), lo, np.frombuffer(f.read(2 * c), '>u2')
def read_only(A):  # a finished chunk opened from the disk has no state before its decorations: the game hands out the finished one, in every chunk of such a world
    return bool(A) and all(len(q) == 6 and q[4] == q[0] and q[5] == q[1] for q in A.values())
def against(a, b):
    A, B = sums(a), sums(b); keys = [k for k in A if k in B]; use = [k for k in keys if steady is None or k in steady]
    for name, ks in (('all', keys), ('steady', use)) if steady is not None else (('all', keys),):
        w8 = WHAT if not keys or len(A[keys[0]]) == 8 else WHAT[:4] + ['blocks before decorations', 'biomes before decorations']  # -Dtd.run=fixed
        n = [sum(A[k][i] != B[k][i] for k in ks) for i in range(len(w8))]
        only = [x for x, X in ((a, A), (b, B)) if read_only(X)]
        if only: n, w8 = n[:4], w8[:4]
        print(f'{a} against {b}: {len(ks)} {name} chunks;', ', '.join(f'{x} differ in {w}' for x, w in zip(n, w8)) + (f', before decorations: not made here ({" and ".join(only)} only read from the disk)' if only else ''))
    bad = {k for k in keys if A[k][0] != B[k][0]}
    if bad:
        c = collections.Counter(); ys = []; P = {k: q for k, _, q in blocks(a) if k in bad}
        for k, lo, q in blocks(b):
            if k in bad:
                for i in np.nonzero(P[k] != q)[0]: c[f'{kind[P[k][i]]} / {kind[q[i]]}'] += 1; ys.append(int(i >> 8) + lo)
        print(f'   {len(ys)} blocks, y {min(ys)} to {max(ys)}, chunks {sorted(bad)[:12]}:', ', '.join(f'{v} {k}' for k, v in c.most_common(12)))
    return {k for k in keys if A[k] == B[k]}
if a[0] == '-s':
    steady = against(a[1], a[2]); a = a[3:]; print(f'steady: {len(steady)} chunks')
for x, y in zip(a[::2], a[1::2]): against(x, y)
for n in dict.fromkeys(a):  # what each run wrote about its world
    if os.path.exists(f'{d}/ordinary_{n}.info'): print(n, '|', ' | '.join(l.strip() for l in open(f'{d}/ordinary_{n}.info')))
