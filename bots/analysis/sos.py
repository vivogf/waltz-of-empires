"""Mean SoS of the test seats with a 95% CI. One game = one observation (2v5: mean of its two seats)."""
import csv, math, sys
from collections import defaultdict

def summarize(path):
    rows = list(csv.DictReader(open(path)))
    per_game, per_nation = [], defaultdict(list)
    for r in rows:
        seats = r['test_seats'].split('+')
        vals = [float(r['sos_' + s]) for s in seats]
        per_game.append(sum(vals) / len(vals))
        for s, v in zip(seats, vals):
            per_nation[s].append(v)
    n = len(per_game)
    mean = sum(per_game) / n
    sd = math.sqrt(sum((x - mean) ** 2 for x in per_game) / (n - 1))
    half = 1.96 * sd / math.sqrt(n)
    solos = sum(1 for r in rows if r['winner'])
    test_solos = sum(1 for r in rows if r['winner'] and r['winner'] in r['test_seats'].split('+'))
    think = sorted(float(r['test_think_median']) for r in rows)
    print(f"{path}: n={n} SoS={mean:.1%} CI95=[{mean-half:.1%}, {mean+half:.1%}] "
          f"solos={solos} (test seat {test_solos}) think_median={think[n//2]:.3f}s")
    print("   by nation: " + ", ".join(f"{k} {sum(v)/len(v):.1%}" for k, v in sorted(per_nation.items())))

for p in sys.argv[1:]:
    summarize(p)
