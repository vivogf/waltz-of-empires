"""Sweep summary: per-config SoS and paired difference vs the base config (same seed and seat)."""
import csv, glob, math, os, sys

d = sys.argv[1] if len(sys.argv) > 1 else 'results/sweep'
base_name = 'c20_s10_d1'

def load(p):
    out = {}
    for r in csv.DictReader(open(p)):
        out[r['seed']] = (float(r['sos_' + r['test_seats']]), float(r['test_think_median']))
    return out

def ci(xs):
    n = len(xs); m = sum(xs) / n
    sd = math.sqrt(sum((x - m) ** 2 for x in xs) / (n - 1))
    return m, 1.96 * sd / math.sqrt(n)

data = {os.path.basename(p)[:-4]: load(p) for p in sorted(glob.glob(f'{d}/*.csv'))}
base = data[base_name]
print(f"{'config':12} {'n':>4} {'SoS':>7} {'±':>6} {'diff vs base':>13} {'CI95':>17} {'move p50':>9}")
for name, g in data.items():
    m, h = ci([v[0] for v in g.values()])
    seeds = sorted(set(g) & set(base))
    dm, dh = ci([g[s][0] - base[s][0] for s in seeds])
    t = sorted(v[1] for v in g.values())[len(g) // 2]
    print(f"{name:12} {len(g):4} {m:7.1%} {h:6.1%} {dm:+13.1%} [{dm-dh:+6.1%}, {dm+dh:+6.1%}] {t:8.2f}s")
