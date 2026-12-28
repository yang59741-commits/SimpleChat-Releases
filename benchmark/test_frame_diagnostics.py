"""Checks that scheduling coverage and submission cadence preserve trace boundaries."""

import sqlite3
import unittest
from types import SimpleNamespace

from run import work_stats
from frame_trace import TARGET_PROCESSES

from frame_diagnostics import (
    APP_STATES,
    ThreadStates,
    binder,
    cadence,
    reveal_batches,
    aggregate_batches,
    length,
    without_waits,
)


class FrameDiagnosticsTest(unittest.TestCase):
    def test_distinct_frame_budgets_include_boundary(self):
        frames = [SimpleNamespace(work_ms=value, stuffed=None) for value in (8.32, 8.33, 16.69, 16.7)]
        stats = work_stats(frames)
        self.assertEqual(stats["atOrAbove8_33"], 3)
        self.assertEqual(stats["atOrAbove16_7"], 1)
        self.assertEqual(stats["atOrAbove8_33Percent"], 75.0)
        self.assertEqual(stats["atOrAbove16_7Percent"], 25.0)

    def test_trace_filters_public_benchmark_process_and_its_workers(self):
        package = "com.simplechat.app.publicedition.benchmark"
        names = [package, package + ":render", package[-15:], "com.simplechat.app.benchmark", "com.simplechat.benchmark"]
        with sqlite3.connect(":memory:") as db:
            db.execute("CREATE TABLE process(upid INTEGER, name TEXT)")
            db.executemany("INSERT INTO process VALUES (?,?)", enumerate(names))
            self.assertEqual(db.execute(TARGET_PROCESSES + " ORDER BY upid").fetchall(), [(0,), (1,), (2,)])

    def test_nested_waits_and_scheduler_gaps(self):
        states = ThreadStates([(5, 9, "Running"), (9, 10, "R+"), (13, 20, "D/io_wait=1")])
        sliced = states.clip(7, 16)
        self.assertEqual(
            {k: length(v) for k, v in sliced.items()}, {"Running": 2, "R+": 1, "untraced": 3, "D/io_wait=1": 3}
        )
        self.assertEqual(list(without_waits(7, 16, [(0, 8), (9, 12), (10, 11), (15, 25)])), [(8, 9), (12, 15)])
        self.assertEqual(length([(7, 10), (9, 16)]), 9)

    def test_open_scheduler_state_ends_at_next_switch_before_window_clipping(self):
        with sqlite3.connect(":memory:") as db:
            db.executescript("""
                CREATE TABLE m AS SELECT 10 a, 30 b;
                CREATE TABLE app_tracks AS SELECT 1 utid UNION SELECT 2;
                CREATE TABLE thread_state(id, utid, ts, dur, state, io_wait, blocked_function);
                INSERT INTO thread_state VALUES
                    (0,1,1,-1,'R',NULL,NULL), (1,1,5,10,'S',NULL,NULL),
                    (2,1,15,-1,'D',1,NULL), (3,2,16,-1,'Running',NULL,NULL),
                    (4,1,21,-1,'Running',NULL,NULL);
            """)
            rows = db.execute(APP_STATES + " ORDER BY utid,ts")
            self.assertEqual([row[:4] for row in rows],
                             [(1, 1, 10, 15), (2, 1, 15, 21), (4, 1, 21, 30), (3, 2, 16, 30)])
        with self.assertRaises(ValueError):
            ThreadStates([(10, 16, "Running"), (15, 25, "S")])

    def test_frame_submissions_in_disjoint_reveal_windows(self):
        metric = cadence([0, 10, 20, 30, 40, 50, 60, 70], 10, [(0, 10), (5, 25), (45, 65)])
        self.assertEqual(metric["submitted"], 5)
        self.assertEqual(metric["durationNs"], 45)
        self.assertEqual(metric["adjacentPairs"], 3)
        self.assertEqual(metric["singlePeriodPairs"], 3)
        self.assertIsNone(cadence([0, 10], None, [(0, 20)])["singlePeriodPairs"])

    def test_batch_rate_counts_unmatched_updates_but_never_crosses_reveal_gaps(self):
        windows = [(5, 30), (40, 60)]
        frames = [(1, 0, 10), (1, 0, 10), (1, 10, 20), (1, 20, 30), (1, 40, 49), (1, 50, 60)]
        marks = [(1, 4), (1, 5), (1, 10), (1, 11), (1, 40), (1, 49), (1, 60)]
        metric = reveal_batches(windows, marks, frames)
        self.assertEqual((metric["batchCount"], metric["batchesOutsideMatchedFrames"]), (5, 1))
        self.assertEqual((metric["framesWithBatch"], metric["framesWithoutBatch"]), (3, 2))
        self.assertEqual((metric["adjacentWithBatchPairs"], metric["adjacentMixedPairs"]), (1, 2))
        self.assertEqual(metric["maxConsecutiveWithBatch"], 2)
        self.assertEqual(metric["batchesPerSecond"], 5e9 / 45)
        self.assertIsNone(reveal_batches(windows, [], frames))
        self.assertIsNone(aggregate_batches([{"streamBatches": None}]))
        pooled = aggregate_batches([{"streamBatches": metric}, {"streamBatches": metric}])
        self.assertEqual(pooled["maxConsecutiveWithBatch"], 2)
        self.assertEqual(pooled["batchCount"], 10)

    def test_unidentified_binder_is_not_counted_as_observer(self):
        raw = [
            dict(
                transaction_id=1,
                interface="IContentService",
                method_name="registerContentObserver",
                aidl_name="AIDL::java::IContentService::registerContentObserver::server",
            ),
            dict(transaction_id=2, interface=None, method_name=None, aidl_name=None, transaction_code="0x02"),
        ]
        result = binder(raw)
        self.assertEqual(result["registerContentObserver"], 1)
        self.assertEqual(result["unregisterContentObserver"], 0)
        self.assertEqual(result["unidentified"], [raw[1]])


if __name__ == "__main__":
    unittest.main()
