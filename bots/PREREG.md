# Preregistration: DumbBot + search vs DumbBot, Classical

Written 2026-10-29, before the main runs. Thresholds below do not change after the results are known.

## Setup

- Engine: godip, commit cd24442 (classical variant). Games end at a solo or after Winter 1915.
- DumbBot: Go port of diplomacy/research `dumbbot_ruleset.py`. Deviations: unowned SCs are one more power (DAIDE "UNO"); a unit weighs only destinations of its own type; retreats skip destinations godip rejects. No convoys (as in the reference).
- Search bot, in movement phases only: 20 DumbBot candidates for itself × 10 DumbBot samples of the opponents. Rollout: 1 extra movement phase, all DumbBot. Score: own SCs plus up to 1 point of DumbBot position value. Opponent samples and rollout seeds are shared across candidates.
- Known bias: the search's opponent model is exactly the real opponents (DumbBot). This favours the search bot, so the result is an upper bound for play against humans.
- Metric: sum-of-squares score (SoS) of the test seat(s). A solo gives 1 to the winner and 0 to everyone else. One game is one observation; for 2v5 the observation is the mean of the two seats. CI95 = mean ± 1.96·sd/√n.
- Seeds: game g uses seed 1000000 + g. Runs: `bin/run -exp 1v6 -games 504` and `bin/run -exp 2v5 -games 504`.

## Calibration (already run, results/check/)

| Check | Expected | Got |
|---|---|---|
| A/A, 7 DumbBots, 504 games | ≈ 14.3% | 15.2% [14.2, 16.2] |
| Search with 1 candidate | identical to DumbBot | identical games |
| 1 DumbBot vs 6 random | ≫ 14.3% | 95.0%, 431 solos |
| Search move time, median | ≤ 2 s | 0.21–0.50 s |

## Experiment 1: 1 search bot vs 6 DumbBots (7 powers × 72 = 504 games)

- PASS: SoS ≥ 30%, CI95 lower bound > 20%, and median move time ≤ 2 s. Next step: search is the bot core.
- FAIL: SoS < 20%. Next step: distillation with a value net.
- 20–30%: tune the search (candidates, samples, depth, score). Do not change the path.

## Experiment 2: 2 search bots vs 5 DumbBots (42 ordered pairs × 12 = 504 games)

- SUCCESS: mean SoS of the two search seats ≥ 25% with CI95 lower bound > 18%.
- FAIL: mean < 18%.
- Between: inconclusive; report it as is.

## Stop point

504 games each, no early stopping, no looking at partial results to decide whether to continue.

## Results (2026-10-29, results/main/)

- Experiment 1 (1v6): SoS 24.4% [22.9, 25.8], 4 solos, median move 0.29 s. Band 20–30% → tune the search, keep the path.
- Experiment 2 (2v5): SoS 21.5% [20.7, 22.3] per seat, 1 solo. Between 18% and 25% → inconclusive.
- Reference: the same seats under the A/A run (all DumbBot) score 15.2%.

# Preregistration 2: search tuning sweep (written 2026-10-29, before the sweep)

- Grid: candidates {20, 40} × opponent samples {10, 20} × rollout depth {1, 2} = 8 configs. Base = 20/10/1.
- Each config: 1v6, 168 games (7 powers × 24), seeds 2000000 + g. The seeds are the same for every config, so games pair by seed and seat.
- Metric: SoS of the search seat. Primary comparison: per-game paired difference against the base config, CI95 = mean ± 1.96·sd/√168.
- Expected noise: about ±2.5 pp on a single config mean; the paired difference should be tighter.
- Eligible configs: median move time ≤ 2 s.
- Decision:
  - Winner = the eligible config with the highest mean SoS.
  - If the winner's paired-difference CI95 lower bound is > 0: confirm the winner with 504 new games (seeds 3000000 + g) and judge that run by the Experiment 1 thresholds (PASS ≥ 30% with lower bound > 20%).
  - If no config beats base by that rule: more compute is not the lever. The next step is to change the score function or the opponent model, not the budget.
- Stop point: all 8 × 168 games, no early stopping.

## Results of the sweep (2026-10-29, results/sweep/)

- All 8 configs: SoS 23.9–27.6%. Paired difference vs base, every CI95 crosses 0 (best: 40/20/2, +1.8% [−1.2, +4.7]).
- Per the rule: no config beats base, so more compute is not the lever. No confirmation run.
- Cause found after the sweep (measured, 1400 movement decisions, 10 games to 1910): DumbBot sampling gives few distinct order sets. Distinct of 20 samples: p10/p50/p90 = 1/3/6; of 40 samples: 1/3/7. The search mostly chooses among ~3 options.
