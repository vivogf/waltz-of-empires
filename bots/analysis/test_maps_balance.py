import unittest

from maps_balance import mean_ci, stable_rows, summarize, validate, wilson


class BalanceTests(unittest.TestCase):
    def test_wilson_extremes(self):
        self.assertAlmostEqual(wilson(0, 120)[2], 0.0310202710559)
        self.assertAlmostEqual(wilson(120, 120)[1], 0.968979728944)

    def test_sample_mean(self):
        self.assertEqual(mean_ci([0.5] * 120), (0.5, 0.5, 0.5))
        mean, lo, hi = mean_ci([0, 1])
        self.assertEqual((mean, lo, hi), (0.5, 0, 1))

    def test_draw_is_survival_not_every_unwon_game(self):
        rows = [
            {"game": "0", "seed": "6000000", "winner": "", "end_year": "31", "sc_A": "8", "sc_B": "0"},
            {"game": "1", "seed": "6000001", "winner": "B", "end_year": "10", "sc_A": "1", "sc_B": "9"},
        ]
        got = summarize(rows, 10)
        self.assertEqual(got["powers"]["A"]["draw"][0], 0.5)
        self.assertEqual(got["powers"]["B"]["draw"][0], 0)
        self.assertEqual(got["powers"]["B"]["solo"][0], 0.5)
        self.assertAlmostEqual(got["powers"]["A"]["share"][0], 0.45)
        self.assertEqual(got["mostFavoured"], ["A", "B"])

    def test_repro_ignores_only_timing_and_row_order(self):
        a = [{"game": "1", "winner": "A", "secs": "1"}, {"game": "0", "winner": "", "secs": "2"}]
        b = [{"game": "0", "winner": "", "secs": "4"}, {"game": "1", "winner": "A", "secs": "3"}]
        self.assertEqual(stable_rows(a), stable_rows(b))
        b[0]["winner"] = "A"
        self.assertNotEqual(stable_rows(a), stable_rows(b))

    def test_validate_requires_complete_unique_seeded_games(self):
        meta = {"id": "test", "nations": ["A", "B"], "lastYear": 30, "totalSCs": 10}
        rows = [{"game": str(g), "seed": str(6000000 + g), "winner": "",
                 "end_year": "31", "sc_A": "5", "sc_B": "5"} for g in range(120)]
        validate(rows, meta)
        with self.assertRaises(AssertionError):
            validate(rows[:-1], meta)
        for key, bad in [("game", "1"), ("seed", "0"), ("winner", "foreign"),
                         ("end_year", "30"), ("sc_A", "6")]:
            changed = [dict(r) for r in rows]
            changed[0][key] = bad
            with self.assertRaises(AssertionError):
                validate(changed, meta)


if __name__ == "__main__":
    unittest.main()
