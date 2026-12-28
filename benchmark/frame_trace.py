"""Read FrameTimingMetric samples from a captured trace with the host Perfetto CLI."""

import csv
import io
from pathlib import Path
import subprocess
from typing import NamedTuple


class _Slice(NamedTuple):
    frame: int | None
    start: int
    duration: int
    track: int
    jank: str

    @property
    def end(self):
        return self.start + self.duration


def _by_frame(slices, frame):
    # AndroidX binary-searches each time-ordered list. Keep its choice for duplicate IDs.
    low, high = 0, len(slices) - 1
    while low <= high:
        middle = (low + high) // 2
        item = slices[middle]
        if item.frame < frame:
            low = middle + 1
        elif item.frame > frame:
            high = middle - 1
        else:
            return item
    return None


PACKAGE = "com.simplechat.app.publicedition.benchmark"

TARGET_PROCESSES = f"""
    SELECT upid FROM process
    WHERE name = '{PACKAGE}' OR name LIKE '{PACKAGE}:%'
       OR name = substr('{PACKAGE}', -15)
"""

_QUERY = f"""
WITH target AS ({TARGET_PROCESSES}), frames(kind, name, ts, dur, track, jank) AS (
    SELECT CASE WHEN s.name LIKE 'DrawFrame%' THEN 'render'
                WHEN s.name = 'postAndWait' OR s.name GLOB 'eglSwapBuffers*' THEN 'wait'
                ELSE 'ui' END, s.name, s.ts, s.dur, s.track_id, ''
    FROM slice s JOIN thread_track t ON s.track_id = t.id
        JOIN thread USING (utid) JOIN process USING (upid) JOIN target USING (upid)
    WHERE (thread.tid = process.pid AND ((s.name LIKE 'Choreographer#doFrame%' AND s.name NOT LIKE '%resynced%')
                                             OR s.name = 'postAndWait'))
       OR (thread.name = 'RenderThread' AND (s.name LIKE 'DrawFrame%' OR s.name GLOB 'eglSwapBuffers*'))
    UNION
    SELECT 'actual', a.name, a.ts, a.dur, -1, COALESCE(a.jank_type, '') FROM actual_frame_timeline_slice a JOIN target USING (upid)
    UNION
    SELECT 'expected', e.name, e.ts, e.dur, -1, '' FROM expected_frame_timeline_slice e JOIN target USING (upid)
)
SELECT kind, name, ts, dur, track, jank FROM frames WHERE dur > 0 ORDER BY ts
"""


def _wait_ns(frame, waits):
    # Clip to this frame and take the union (a driver can nest EGL swap slices).
    cursor = frame.start
    duration = 0
    for wait in waits.get(frame.track, ()):
        if wait.start >= frame.end:
            break
        stop = min(frame.end, wait.end)
        start = max(cursor, wait.start)
        if stop > start:
            duration += stop - start
            cursor = stop
    return duration


class Frame(NamedTuple):
    ui: _Slice
    render: _Slice
    post_wait: int
    swap_wait: int
    overrun: int | None
    stuffed: bool | None

    @property
    def cpu_ms(self):
        return (self.render.end - self.ui.start) / 1_000_000

    @property
    def work_ms(self):
        return (self.ui.duration - self.post_wait + self.render.duration - self.swap_wait) / 1_000_000


def read_frames(binary: Path, trace: Path, api_level: int = 35) -> list[Frame]:
    """Match AndroidX FrameTimingQuery 1.4.1 and retain the contributing thread slices."""
    result = subprocess.run(
        [str(binary), "query", "--format", "csv", "--quiet", str(trace), _QUERY],
        check=True, stdout=subprocess.PIPE, text=True, encoding="utf-8",
    )
    groups = {kind: [] for kind in ("ui", "render", "actual", "expected")}
    waits = {}
    for row in csv.DictReader(io.StringIO(result.stdout)):
        kind = row["kind"]
        frame = None
        if kind != 'wait' and api_level >= 31:
            parts = row["name"].split()
            frame = int(parts[0] if kind in ("actual", "expected") else parts[1])
        item = _Slice(frame, int(row["ts"]), int(row["dur"]), int(row["track"]), row["jank"])
        if kind == 'wait':
            waits.setdefault(item.track, []).append(item)
        else:
            groups[kind].append(item)

    frames = []
    for render in groups["render"]:
        if api_level < 31:
            ui = next((s for s in groups["ui"] if s.start <= render.start <= s.end), None)
            if ui:
                frames.append(Frame(ui, render, _wait_ns(ui, waits), _wait_ns(render, waits), None, None))
            continue
        ui = _by_frame(groups["ui"], render.frame)
        if ui is None:
            continue
        # Match AndroidX's b/279088460 workaround when actual and UI frame IDs disagree.
        # An actual slice must cover the middle of the UI frame, and is consumed only once.
        midpoint = ui.start + ui.duration // 2
        actuals = groups["actual"]
        index = next((
            i for i in reversed(range(len(actuals)))
            if actuals[i].start < ui.start + 50_000 and actuals[i].start <= midpoint <= actuals[i].end
        ), None)
        if index is None:
            continue
        actual = actuals.pop(index)
        expected = _by_frame(groups["expected"], actual.frame)
        if expected is not None:
            frames.append(Frame(ui, render, _wait_ns(ui, waits), _wait_ns(render, waits),
                                max(actual.end, render.end) - expected.end,
                                "Buffer Stuffing" in actual.jank if actual.jank else None))
    if not frames:
        raise ValueError(f"No complete application frames in {trace.name}")
    return frames


def timing_metrics(frames):
    return [f.cpu_ms for f in frames], [f.overrun / 1_000_000 for f in frames if f.overrun is not None]


def frame_metrics(binary: Path, trace: Path, api_level: int = 35) -> tuple[list[float], list[float]]:
    return timing_metrics(read_frames(binary, trace, api_level))
