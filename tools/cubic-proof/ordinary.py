#!/usr/bin/env python3
"""Compares the ordinary worlds that Ordinary.java wrote down: ordinary.py <run folder> <name> <name> ...
First the worlds of one game against each other (what the game itself varies), then the games. A chunk counts as steady only if it is
equal in all worlds of each game. Where blocks differ, the kinds of block and the height are named."""
import collections, gzip, re, struct, sys
d, names = sys.argv[1], sys.argv[2:]
WHAT = ['blocks', 'biomes', 'sky light', 'block light', 'blocks (client)', 'biomes (client)', 'sky light (client)', 'block light (client)']
kind = [re.sub(r'^Block\{(.*?)\}.*', r'\1', l.strip()) for l in open(f'{d}/ordinary_names.txt')]
def sums(n):
    r = {}
    for l in open(f'{d}/ordinary_{n}.txt'):
        q = l.split(); r[q[0], q[1]] = q[2:]
    return r
def blocks(n):
    b = gzip.open(f'{d}/ordinary_{n}.blocks.gz').read(); i = 0; r = {}
    while i < len(b):
        k, = struct.unpack_from('>H', b, i); key = b[i + 2:i + 2 + k].decode(); i += 2 + k
        c, = struct.unpack_from('>i', b, i); r[tuple(key.split())] = struct.unpack_from(f'>{c}i', b, i + 4); i += 4 + 4 * c
    return r
S = {n: sums(n) for n in names}; B = {n: blocks(n) for n in names}
def game(n): return n.split('_')[0]
def against(a, b, only=None):
    keys = [k for k in S[a] if only is None or k in only]
    n = [sum(S[a][k][i] != S[b].get(k, [None] * 8)[i] for k in keys) for i in range(8)]
    print(f'{a} against {b}: {len(keys)} chunks;', ', '.join(f'{x} differ in {w}' for x, w in zip(n, WHAT)))
    c = collections.Counter(); ys = []; at = set()
    for k in keys:
        for i, (p, q) in enumerate(zip(B[a][k], B[b][k])):
            if p != q: c[f'{kind[p]} / {kind[q]}'] += 1; ys.append((i >> 8) - 64); at.add(k)
    if ys: print(f'   {len(ys)} blocks, y {min(ys)} to {max(ys)}, chunks {sorted(at)[:12]}:', ', '.join(f'{v} {k}' for k, v in c.most_common(12)))
steady = set(S[names[0]])
for g in dict.fromkeys(map(game, names)):
    m = [n for n in names if game(n) == g]
    for n in m[1:]:
        against(m[0], n); steady = {k for k in steady if S[m[0]][k] == S[n].get(k)}
print(f'steady in every game: {len(steady)} of {len(S[names[0]])} chunks')
m = list(dict.fromkeys(map(game, names)))
for g in m[1:]:
    a, b = next(n for n in names if game(n) == m[0]), next(n for n in names if game(n) == g)
    print('all chunks:   ', end=''); against(a, b)
    print('steady chunks:', end=''); against(a, b, steady)
