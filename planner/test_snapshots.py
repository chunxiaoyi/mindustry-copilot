import unittest
import snapshots


class SnapshotTests(unittest.TestCase):
    def setUp(self):
        self.data = dict(version=1, game="160.9", map=dict(width=3, height=2),
                         spawns=[[0, 0]], cores=[], buildings=[], waves=[],
                         rules=dict(defaultTeam="sharded", bannedBlocks=[], polygonCoreProtection=False,
                                    enemyCoreBuildRadius=0, buildCostMultiplier=1, deconstructRefundMultiplier=0.5))
        for layer in ("floor", "overlay", "wall"):
            self.data[layer] = dict(palette=["air", "stone"], rows=[[0, 1, 1, 2], [1, 3]])

    def test_static(self):
        counts, missing = snapshots.check(self.data)
        self.assertEqual(counts["needs_live"], 1)
        self.assertIn("live.items", missing)
        self.assertIn("live.power.made", missing)

    def test_unknown_not_zero(self):
        self.data["live"] = {"items": {"sand": 0}, "perMinute": {"lead": -60}, "power": {"made": 0}}
        _, missing = snapshots.check(self.data)
        self.assertNotIn("live.power.made", missing)
        self.assertIn("live.power.used", missing)

    def test_version(self):
        for v in (True, 0, 2):
            self.data["version"] = v
            with self.assertRaises(ValueError):
                snapshots.check(self.data)

    def test_bad_rows(self):
        for row in ([0, 1], [0, 3, 1], [1, 0, 0, 3], [1, -1, 0, 4], [2, 3], [True, 3], [0, 3.0]):
            self.data["overlay"]["rows"][1] = row
            with self.assertRaisesRegex(ValueError, "overlay"):
                snapshots.check(self.data)

    def test_positions(self):
        self.data["spawns"] = [[3, 0]]
        with self.assertRaises(ValueError):
            snapshots.check(self.data)

    def test_unknown_links(self):
        self.data["buildings"] = [dict(x=2, y=1, block="test", rot=5, team="sharded",
                                       link=[[-1, -1], [3, 1], [1, 0]])]
        counts, _ = snapshots.check(self.data)
        for name in ("outside_link", "non_direction_rot", "unlinked_marker"):
            self.assertEqual(counts[name], 1)

    def test_live_values(self):
        for bad in ({"items": {"lead": -1}}, {"power": {"battery": 1.1}},
                    {"perMinute": {"lead": float("nan")}}):
            self.data["live"] = bad
            with self.assertRaises(ValueError):
                snapshots.check(self.data)
