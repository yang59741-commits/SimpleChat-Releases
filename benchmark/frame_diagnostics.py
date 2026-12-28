"""Diagnose the measured app frames in an existing SimpleChat Macrobenchmark report."""

import argparse
from bisect import bisect_right
from collections import Counter, defaultdict
import csv
import io
import json
from pathlib import Path
import re
import subprocess

from frame_trace import PACKAGE, read_frames
from run import find_processor, percentile, REPORT_NAME

# A trace can start with an unfinished runnable state followed by real switches.
# Bound open states before clipping to measureBlock, using the next state of that thread.
APP_STATES = """
WITH states AS (
    SELECT id, utid, ts, state, io_wait, blocked_function,
           CASE WHEN dur=-1 THEN LEAD(ts) OVER (PARTITION BY utid ORDER BY ts,id)
                ELSE ts+dur END AS stop_ts
    FROM thread_state WHERE utid IN (SELECT utid FROM app_tracks) AND dur!=0
)
SELECT id, utid, MAX(ts,a) ts, MIN(COALESCE(stop_ts,b),b) end_ts, state, io_wait, blocked_function
FROM states JOIN m ON ts<b AND COALESCE(stop_ts,b)>MAX(ts,a)
"""

# Each result set has a unique first column. csv.reader preserves newlines inside quoted fields.
SQL = f"""
INCLUDE PERFETTO MODULE android.binder;
CREATE PERFETTO TABLE m AS SELECT ts a,ts+dur b FROM slice WHERE name='measureBlock' AND dur>0;
CREATE PERFETTO TABLE app_tracks AS
SELECT tt.id track, t.utid, t.tid=p.pid main, t.name thread_name FROM thread_track tt
JOIN thread t USING(utid) JOIN process p USING(upid)
WHERE p.name='{PACKAGE}' AND (t.tid=p.pid OR t.name='RenderThread');
CREATE PERFETTO TABLE app_states AS {APP_STATES};
SELECT a window_start,b FROM m;
SELECT name trace_issue,severity,idx,value FROM stats WHERE severity IN ('error','data_loss') AND value>0;
SELECT DISTINCT s.name period_name FROM slice s,m WHERE s.ts>=a AND s.ts<b AND s.name GLOB 'onComposerHalVsync 0 *ns';
SELECT DISTINCT e.ts submitted_ts FROM expected_frame_timeline_slice e
JOIN actual_frame_timeline_slice f ON f.upid=e.upid AND f.surface_frame_token=e.surface_frame_token
JOIN process p ON p.upid=e.upid JOIN m ON e.ts>=a AND e.ts<b
WHERE p.name='{PACKAGE}' AND f.layer_name GLOB '*com.simplechat.app.MainActivity*' ORDER BY e.ts;
SELECT s.ts reveal_ts,s.dur FROM slice s JOIN process_track pt ON pt.id=s.track_id
JOIN process p ON pt.upid=p.upid JOIN m ON s.ts<b AND (s.dur=-1 OR s.ts+s.dur>a)
WHERE p.name='{PACKAGE}' AND (s.name='SimpleChat.streamReveal' OR s.name GLOB 'SimpleChat.streamReveal:*');
SELECT s.ts batch_ts,s.track_id track FROM slice s JOIN app_tracks t ON t.track=s.track_id AND t.main
JOIN m ON s.ts>=a AND s.ts<b WHERE s.name='SimpleChat.streamBatch' AND s.dur>=0 ORDER BY s.ts;
SELECT s.id transaction_id,s.ts, s.name raw_kind, tx.interface,tx.method_name,tx.aidl_name,tx.server_process,
       EXTRACT_ARG(s.arg_set_id,'code') transaction_code,EXTRACT_ARG(s.arg_set_id,'destination process') dest_pid
FROM slice s JOIN app_tracks t ON t.track=s.track_id AND t.main JOIN m ON s.ts>=a AND s.ts<b
LEFT JOIN android_binder_txns tx ON tx.binder_txn_id=s.id
WHERE s.name IN ('binder transaction','binder transaction async') ORDER BY s.ts;
SELECT t.track state_track, t.utid,t.main,st.ts,st.end_ts, st.state, st.io_wait,
       st.blocked_function,st.id
FROM app_states st JOIN app_tracks t USING(utid) ORDER BY t.track,st.ts;
SELECT t.track wait_track,s.ts, s.ts+s.dur end_ts FROM app_tracks t JOIN slice s ON s.track_id=t.track
JOIN m ON s.ts<b AND s.dur>0 AND s.ts+s.dur>a
WHERE (t.main AND s.name='postAndWait') OR (NOT t.main AND s.name GLOB 'eglSwapBuffers*');
SELECT st.id io_id,s.name,s.depth,MAX(s.ts,st.ts) ts,MIN(s.ts+s.dur,st.end_ts) end_ts
FROM app_states st JOIN app_tracks t USING(utid)
JOIN slice s ON s.track_id=t.track AND s.dur>0 AND s.ts<st.end_ts AND s.ts+s.dur>st.ts
WHERE t.main AND st.state GLOB 'D*' AND st.io_wait=1 ORDER BY st.id,s.depth;
SELECT s.name event_name,t.main,t.track,s.ts,MIN(s.ts+s.dur,b)-s.ts dur,COALESCE(parent.name,'') parent
FROM slice s JOIN app_tracks t ON t.track=s.track_id JOIN m ON s.ts>=a AND s.ts<b
LEFT JOIN slice parent ON parent.id=s.parent_id WHERE s.dur>=0 AND (
 s.name IN ('flush layers','CircleOp','ShadowCircularRRectOp','PathStencilCoverOp','WebViewChromium.init',
            'AwContents.constructor','shader_compile','driver_compile_shader')
 OR s.name GLOB 'Texture upload*' OR lower(s.name) GLOB '*fbo*'
 OR lower(s.name) GLOB '*framebuffer*' OR lower(s.name) GLOB '*renderbuffer*'
 OR s.name GLOB '*saveLayer*' OR s.name GLOB 'drawLayer*' OR s.name GLOB '*SW Layer*WebView*'
 OR (s.name GLOB '*buildDrawingCache*' AND s.name GLOB '*WebView*'))
ORDER BY s.ts;
"""
HEADERS = {
    "trace_issue",
    "window_start",
    "period_name",
    "submitted_ts",
    "reveal_ts",
    "batch_ts",
    "transaction_id",
    "state_track",
    "wait_track",
    "io_id",
    "event_name",
}
NULL = "[NULL]"


def query(binary, trace):
    result = subprocess.run(
        [str(binary), "query", "--format", "csv", "--quiet", str(trace), SQL],
        check=True,
        capture_output=True,
        encoding="utf8",
    )
    groups = {}
    for row in csv.reader(io.StringIO(result.stdout)):
        if not row:
            continue
        if row[0] in HEADERS:
            header = row
            group = groups.setdefault(header[0], [])
        else:
            group.append(dict(zip(header, (None if v == NULL else v for v in row), strict=True)))
    if groups.keys() != HEADERS or len(groups["window_start"]) != 1:
        raise ValueError(f"Expected exactly one complete measureBlock and all query tables in {trace}")
    return groups


def union(intervals):
    merged = []
    for a, b in sorted(intervals):
        if b <= a:
            continue
        if merged and a <= merged[-1][1]:
            merged[-1] = (merged[-1][0], max(b, merged[-1][1]))
        else:
            merged.append((a, b))
    return merged


def length(intervals):
    return sum(b - a for a, b in union(intervals))


def state_key(row):
    state = row["state"]
    if state.startswith("D"):
        return state + "/io_wait=" + (row["io_wait"] or "unknown")
    return state


class ThreadStates:
    def __init__(self, records):
        self.records = records
        self.ends = [b for _, b, _ in records]
        if any(b > c for (_, b, _), (c, _, _) in zip(records, records[1:])):
            raise ValueError("Overlapping scheduler states for the same thread")

    def clip(self, a, b):
        result = defaultdict(list)
        if b <= a:
            return result
        i = bisect_right(self.ends, a)
        cursor = a
        while i < len(self.records):
            start, end, key = self.records[i]
            if start >= b:
                break
            start, end = max(a, start), min(b, end)
            if cursor < start:
                result["untraced"].append((cursor, start))
            result[key].append((start, end))
            cursor = end
            i += 1
        if cursor < b:
            result["untraced"].append((cursor, b))
        return result


def without_waits(start, end, waits):
    cursor = start
    for a, b in waits:
        if b <= cursor:
            continue
        if a >= end:
            break
        if a > cursor:
            yield cursor, a
        cursor = max(cursor, b)
    if cursor < end:
        yield cursor, end


def scheduled(frames, data, start, end):
    intervals = defaultdict(list)
    io = {}
    for row in data["state_track"]:
        a, b = int(row["ts"]), int(row["end_ts"])
        key = state_key(row)
        intervals[int(row["state_track"])].append((a, b, key))
        if row["main"] == "1" and row["state"].startswith("D") and row["io_wait"] == "1":
            io[int(row["id"])] = dict(
                startNs=a, durationNs=b - a, blockedFunction=row["blocked_function"], slices=[]
            )
    for row in data["io_id"]:
        io[int(row["io_id"])]["slices"].append(
            dict(name=row["name"], depth=int(row["depth"]), startNs=int(row["ts"]), endNs=int(row["end_ts"]))
        )
    indices = {track: ThreadStates(vals) for track, vals in intervals.items()}
    wait_lists = defaultdict(list)
    for row in data["wait_track"]:
        wait_lists[int(row["wait_track"])].append((int(row["ts"]), int(row["end_ts"])))
    waits = {track: union(values) for track, values in wait_lists.items()}
    merged = {"ui": defaultdict(list), "rt": defaultdict(list)}
    work_merged = {"ui": defaultdict(list), "rt": defaultdict(list)}
    output = []
    for i, f in enumerate(frames):
        pair = dict(index=i, vsyncId=f.ui.frame)
        running = []
        work_running = []
        for side, sl in (("ui", f.ui), ("rt", f.render)):
            a, b = max(start, sl.start), min(end, sl.end)
            index = indices.get(sl.track)
            states = index.clip(a, b) if index else {"untraced": [(a, b)]}
            sizes = {}
            for name, spans in states.items():
                sizes[name] = length(spans)
                merged[side][name].extend(spans)
            measured = max(0, b - a)
            if sum(sizes.values()) != measured:
                raise ValueError("Frame thread states fail to partition its measured interval")
            work = Counter()
            for left, right in without_waits(a, b, waits.get(sl.track, ())):
                outside = index.clip(left, right) if index else {"untraced": [(left, right)]}
                work_running.extend(outside.get("Running", []))
                for name, spans in outside.items():
                    work[name] += length(spans)
                    work_merged[side][name].extend(spans)
            native_wait = f.post_wait if side == "ui" else f.swap_wait
            if measured == sl.duration and sum(work.values()) != sl.duration - native_wait:
                raise ValueError("State accounting differs from run.py's application work interval")
            pair[side] = dict(
                startNs=sl.start,
                durationNs=sl.duration,
                measuredNs=measured,
                stateNs=sizes,
                outsideWaitStateNs=dict(work),
            )
            running.extend(states.get("Running", []))
        pair["runningThreadNs"] = sum(pair[side]["stateNs"].get("Running", 0) for side in ("ui", "rt"))
        pair["runningWallUnionNs"] = length(running)
        pair["outsideWaitRunningThreadNs"] = sum(
            pair[s]["outsideWaitStateNs"].get("Running", 0) for s in ("ui", "rt")
        )
        pair["outsideWaitRunningWallUnionNs"] = length(work_running)
        output.append(pair)
    summary = {side: {name: length(spans) for name, spans in states.items()} for side, states in merged.items()}
    return dict(
        frameCount=len(output),
        stateNs=summary,
        outsideWaitStateNs={side: {k: length(v) for k, v in state.items()} for side, state in work_merged.items()},
        runningWallUnionNs=length(merged["ui"].get("Running", []) + merged["rt"].get("Running", [])),
        frames=output,
        mainIoWait=list(io.values()),
    )


def binder(rows):
    methods = Counter()
    observer = Counter()
    unknown = []
    if len({r["transaction_id"] for r in rows}) != len(rows):
        raise ValueError("A raw Binder transaction mapped to more than one AIDL record")
    for row in rows:
        if row["interface"] and row["method_name"] and row["aidl_name"]:
            methods[row["aidl_name"]] += 1
            if row["interface"] == "IContentService" and row["method_name"] in (
                "registerContentObserver",
                "unregisterContentObserver",
            ):
                observer[row["method_name"]] += 1
        else:
            unknown.append(row)
    return dict(
        rawTransactionCount=len(rows),
        aidlMethodCounts=dict(methods),
        registerContentObserver=observer["registerContentObserver"],
        unregisterContentObserver=observer["unregisterContentObserver"],
        unidentifiedCount=len(unknown),
        unidentified=unknown,
    )


def event_kind(name):
    if name.startswith("Texture upload"):
        match = re.search(r"\b(\d+)x(\d+)\b", name)
        if not match:
            return "textureUploadUnknownSize", name
        w, h = map(int, match.groups())
        kind = (
            "tallBubbleSizeUpload"
            if 872 <= w <= 888 and h > 1800
            else "otherLargeUpload"
            if w * h >= 512 * 512
            else "otherSmallUpload"
        )
        return kind, f"{w}x{h}"
    if name.startswith("drawLayer"):
        return "drawLayer", name
    if "saveLayer" in name:
        return "saveLayer", name
    lower = name.lower()
    if any(term in lower for term in ("framebuffer", "renderbuffer", "fbo")):
        return "framebufferCalls", name
    return name, name


def events(rows):
    result = {}
    for row in rows:
        side = "ui" if row["main"] == "1" else "rt"
        name, detail = event_kind(row["event_name"])
        key = f"{side}/{name}"
        e = result.setdefault(
            key, dict(count=0, maxNs=0, intervals=defaultdict(list), names=Counter(), parents=Counter())
        )
        ts, dur = int(row["ts"]), int(row["dur"])
        e["count"] += 1
        e["maxNs"] = max(e["maxNs"], dur)
        e["intervals"][row["track"]].append((ts, ts + dur))
        e["names"][detail] += 1
        e["parents"][row["parent"] or "(none)"] += 1
    for e in result.values():
        e["threadUnionNs"] = sum(length(spans) for spans in e.pop("intervals").values())
    for label in (
        "ui/WebViewChromium.init",
        "ui/AwContents.constructor",
        "rt/tallBubbleSizeUpload",
        "rt/ShadowCircularRRectOp",
        "rt/PathStencilCoverOp",
        "rt/flush layers",
        "rt/shader_compile",
        "rt/framebufferCalls",
        "rt/CircleOp",
    ):
        result.setdefault(label, dict(count=0, maxNs=0, threadUnionNs=0, names={}, parents={}))
    return result


def cadence(stamps, period, windows):
    windows = union(windows)
    exposure = sum(b - a for a, b in windows)
    pairs = []
    count = 0
    for a, b in windows:
        selected = [t for t in stamps if a <= t < b]
        count += len(selected)
        pairs.extend(v - u for u, v in zip(selected, selected[1:]))
    single = sum(0.75 * period <= dt <= 1.25 * period for dt in pairs) if period else None
    return dict(
        durationNs=exposure,
        submitted=count,
        submissionFps=count * 1e9 / exposure if exposure else None,
        adjacentPairs=len(pairs),
        singlePeriodPairs=single,
        singlePeriodFraction=single / len(pairs) if single is not None and pairs else None,
    )


def reveal_batches(windows, marks, ui_frames):
    """Attribute batch starts only to intersecting AndroidX-matched UI thread slices."""
    windows = union(windows)
    if not windows or not marks:
        return None
    batches = [(track, t) for track, t in marks if any(a <= t < b for a, b in windows)]
    duration = length(windows)
    result = dict(
        durationNs=duration,
        batchCount=len(batches),
        batchesPerSecond=len(batches) * 1e9 / duration,
        batchesOutsideMatchedFrames=len(batches),
        framesWithBatch=0,
        framesWithoutBatch=0,
        adjacentWithBatchPairs=0,
        adjacentWithoutBatchPairs=0,
        adjacentMixedPairs=0,
        maxConsecutiveWithBatch=0,
        maxConsecutiveWithoutBatch=0,
    )
    previous = None
    streak = 0
    for track, start, end in sorted(set(ui_frames)):
        segments = {i for i, (a, b) in enumerate(windows) if a < end and start < b}
        if not segments:
            continue
        count = sum(track == thread and start <= t < end for thread, t in batches)
        has_batch = count > 0
        result["framesWithBatch" if has_batch else "framesWithoutBatch"] += 1
        result["batchesOutsideMatchedFrames"] -= count
        adjacent = previous and previous[0] == track and not previous[1].isdisjoint(segments)
        if adjacent:
            if previous[2] != has_batch:
                result["adjacentMixedPairs"] += 1
            else:
                result["adjacentWithBatchPairs" if has_batch else "adjacentWithoutBatchPairs"] += 1
        streak = streak + 1 if adjacent and previous[2] == has_batch else 1
        longest = "maxConsecutiveWithBatch" if has_batch else "maxConsecutiveWithoutBatch"
        result[longest] = max(result[longest], streak)
        previous = track, segments, has_batch
    return result


def aggregate_batches(runs):
    observed = [r["streamBatches"] for r in runs if r["streamBatches"] is not None]
    if not observed:
        return None
    result = {}
    for key in observed[0]:
        if key.startswith("maxConsecutive"):
            result[key] = max(x[key] for x in observed)
        elif key != "batchesPerSecond":
            result[key] = sum(x[key] for x in observed)
    result["availableRuns"] = len(observed)
    result["batchesPerSecond"] = result["batchCount"] * 1e9 / result["durationNs"]
    return result


def analyze(binary, trace, api):
    data = query(binary, trace)
    m = data["window_start"][0]
    a, b = int(m["window_start"]), int(m["b"])
    periods = sorted(
        {int(re.fullmatch(r"onComposerHalVsync 0 (\d+)ns", r["period_name"])[1]) for r in data["period_name"]}
    )
    period = periods[0] if len(periods) == 1 else None
    stamps = [int(r["submitted_ts"]) for r in data["submitted_ts"]]
    reveal = [(int(r["reveal_ts"]), int(r["dur"])) for r in data["reveal_ts"]]
    windows = [(max(a, t), min(b, t + d)) for t, d in reveal if d > 0]
    frames = read_frames(binary, trace, api)
    mid = (b - a) // 5
    rates = {
        "whole": cadence(stamps, period, [(a, b)]),
        "middle60pct": cadence(stamps, period, [(a + mid, b - mid)]),
        "streamReveal": cadence(stamps, period, windows) if windows else None,
    }
    return dict(
        measureBlock=dict(startNs=a, endNs=b),
        traceHealthIssues=data["trace_issue"],
        periodCandidatesNs=periods,
        streamRevealSlices=[dict(startNs=t, durationNs=d) for t, d in reveal],
        cadence=rates,
        streamBatches=reveal_batches(
            windows,
            [(int(r["track"]), int(r["batch_ts"])) for r in data["batch_ts"]],
            [(f.ui.track, f.ui.start, f.ui.end) for f in frames],
        ),
        binder=binder(data["transaction_id"]),
        events=events(data["event_name"]),
        scheduling=scheduled(frames, data, a, b),
    )


def summarize(runs):
    out = {}
    for field in (
        "rawTransactionCount",
        "registerContentObserver",
        "unregisterContentObserver",
        "unidentifiedCount",
    ):
        out[field] = sum(r["binder"][field] for r in runs)
    out["aidlMethodCounts"] = sum_counters(r["binder"]["aidlMethodCounts"] for r in runs)
    gpu = {}
    for key in sorted({k for r in runs for k in r["events"]}):
        items = [r["events"][key] for r in runs if key in r["events"]]
        gpu[key] = dict(
            count=sum(g["count"] for g in items),
            maxNs=max(g["maxNs"] for g in items),
            threadUnionNs=sum(g["threadUnionNs"] for g in items),
            names=sum_counters(g["names"] for g in items),
        )
    rates = {}
    for key in ("whole", "middle60pct", "streamReveal"):
        windows = [r["cadence"][key] for r in runs if r["cadence"][key] is not None]
        duration = sum(x["durationNs"] for x in windows)
        count = sum(x["submitted"] for x in windows)
        pairs = sum(x["adjacentPairs"] for x in windows)
        single = (
            sum(x["singlePeriodPairs"] for x in windows)
            if windows and all(x["singlePeriodPairs"] is not None for x in windows)
            else None
        )
        rates[key] = dict(
            availableRuns=len(windows),
            durationNs=duration,
            submitted=count,
            submissionFps=count * 1e9 / duration if duration else None,
            adjacentPairs=pairs,
            singlePeriodPairs=single,
            singlePeriodFraction=single / pairs if single is not None and pairs else None,
        )
    all_frames = [
        f for r in runs for f in r["scheduling"]["frames"] if f["ui"]["measuredNs"] or f["rt"]["measuredNs"]
    ]
    distributions = {}
    for key in (
        "runningThreadNs",
        "runningWallUnionNs",
        "outsideWaitRunningThreadNs",
        "outsideWaitRunningWallUnionNs",
    ):
        values = sorted(f[key] for f in all_frames)
        if values:
            distributions[key] = {
                "P50": percentile(values, 50),
                "P95": percentile(values, 95),
                "max": values[-1],
                "atOrAbove8_33ms": sum(v >= 8_330_000 for v in values),
                "atOrAbove16_7ms": sum(v >= 16_700_000 for v in values),
            }
    scheduling = dict(
        perFrame=distributions,
        frameCount=sum(r["scheduling"]["frameCount"] for r in runs),
        runningWallUnionNs=sum(r["scheduling"]["runningWallUnionNs"] for r in runs),
        stateNs={side: sum_counters(r["scheduling"]["stateNs"][side] for r in runs) for side in ("ui", "rt")},
        outsideWaitStateNs={
            side: sum_counters(r["scheduling"]["outsideWaitStateNs"][side] for r in runs) for side in ("ui", "rt")
        },
        mainIoWaitCount=sum(len(r["scheduling"]["mainIoWait"]) for r in runs),
        mainIoWaitNs=sum(d["durationNs"] for r in runs for d in r["scheduling"]["mainIoWait"]),
    )
    return dict(binder=out, events=gpu, cadence=rates, streamBatches=aggregate_batches(runs), scheduling=scheduling)


def sum_counters(counters):
    total = Counter()
    for c in counters:
        total.update(c)
    return dict(total)


def main():
    p = argparse.ArgumentParser(description=__doc__)
    p.add_argument("report", type=Path, help="run.py combined JSON or its report directory")
    p.add_argument("--output", required=True, type=Path)
    p.add_argument("--trace-processor", type=Path, default=find_processor())
    args = p.parse_args()
    if not args.trace_processor or not args.trace_processor.is_file():
        p.error("Supply --trace-processor PATH or set TRACE_PROCESSOR_SHELL")
    source = args.report / REPORT_NAME if args.report.is_dir() else args.report
    report = json.loads(source.read_text(encoding="utf8"))
    api = report.get("apiLevel") or report.get("context", {}).get("build", {}).get("version", {}).get("sdk")
    if not api:
        p.error("Missing API level in report")
    diagnostics = {
        "sourceReport": str(source),
        "apiLevel": api,
        "definitions": {
            "scope": f"Package {PACKAGE}; one complete AndroidX measureBlock per trace. Times are ns in Perfetto's clock.",
            "streamBatches": "Completed main-thread SimpleChat.streamBatch slice starts in the union of completed streamReveal intervals. Batch rate measures UI text updates, not screen presentations. Each unique AndroidX-matched doFrame that overlaps a reveal window is counted once. Left-inclusive/right-exclusive attribution; starts outside a matched frame remain separate. Streaks count neighboring matched doFrames sharing a track and reveal interval, not necessarily neighboring display VSYNC slots. No cross-trace pairs; missing marks give null.",
            "binder": "Raw main-thread outbound transaction/async slices starting in measureBlock, joined by slice ID to android_binder_txns. Only exact decoded IContentService methods count; unknown transactions are listed. Counts do not identify which library registered an observer.",
            "events": "App UI/RenderThread slices starting inside measureBlock, durations clipped at its end. Per-kind wall times union nested spans per thread; do not add categories. Framebuffer calls include ordinary display bindings; allocation, attachment and layer indicators remain distinguishable by exact names. 872–888px wide, >1800px tall uploads are geometry candidates only. Other large = at least 512×512 pixels in area.",
            "scheduling": "Every AndroidX-matched frame, UI doFrame and RT DrawFrame scheduler states clipped to measureBlock. Running is actual on-CPU; R/R+ are runnable queues, D states split by io_wait, S is sleeping. Unknown gaps marked untraced. stateNs includes framework waits; outsideWaitStateNs excludes the union of main postAndWait or RT eglSwapBuffers* just as run.py does. Per-frame runningThreadNs adds CPU time on the two threads, even when concurrent. Totals union overlapping spans within each thread. UI and RT can run simultaneously: runningWallUnionNs counts such overlap once. IO contexts list all overlapping slices (including doFrame) with clipped time/depth; nested slice durations must not be added.",
            "cadence": "Distinct MainActivity expected timestamps paired with actual submissions. FPS = submissions/exposure, not presented FPS. Middle excludes outer fifths. Single pairs are 0.75–1.25 nominal HAL periods apart; variable/missing periods give null. streamReveal unions completed process async intervals intersected with measureBlock; absence is unmeasured. No adjacency across disjoint intervals or traces.",
        },
        "cases": {},
    }
    for row in report["benchmarks"]:
        paths = (
            [it["trace"] for it in row["iterations"]]
            if "iterations" in row
            else [part["filename"] for part in row["profilerOutputs"] if part["type"] == "PerfettoTrace"]
        )
        runs = []
        for i, rel in enumerate(paths):
            print(f"{row['name']} {i+1}/{len(paths)}", flush=True)
            result = analyze(args.trace_processor, source.parent / rel, int(api))
            native = row["sampledMetrics"]["frameDurationCpuMs"]["runs"][i]
            measured = sorted(
                (f["rt"]["startNs"] + f["rt"]["durationNs"] - f["ui"]["startNs"]) / 1e6
                for f in result["scheduling"]["frames"]
            )
            if measured != sorted(native):
                raise ValueError(f"Frame pairing differs from source report in {rel}")
            runs.append(dict(trace=rel, **result))
        diagnostics["cases"][row["name"]] = dict(summary=summarize(runs), runs=runs)
    args.output.parent.mkdir(parents=True, exist_ok=True)
    args.output.write_text(json.dumps(diagnostics, ensure_ascii=False, indent=2), encoding="utf8")


if __name__ == "__main__":
    main()
