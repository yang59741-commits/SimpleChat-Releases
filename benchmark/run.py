"""Run the chat baseline profile, frame budget check, or an emulator smoke test."""

import argparse
import json
import math
import os
from pathlib import Path
import re
import shutil
import statistics
import subprocess
import sys
from datetime import datetime


ROOT = Path(__file__).resolve().parents[1]
RUNNER = "com.simplechat.benchmark/androidx.test.runner.AndroidJUnitRunner"
FRAME_CASES = ("streamCode", "streamText", "streamMixed", "scroll", "open")
BENCHMARK_CLASS = "com.simplechat.benchmark.ChatFrameBenchmark"
REPORT_NAME = "com.simplechat.benchmark-benchmarkData.json"
WORK_DEFINITION = ("Same paired application frames as AndroidX FrameTimingQuery 1.4.1. "
                   "Work is doFrame duration minus main-thread postAndWait, plus DrawFrame duration "
                   "minus RenderThread eglSwapBuffers*; clipped overlapping waits on each track count once. "
                   "This sum of thread wall durations includes scheduling delays and may include concurrent work. "
                   "Buffer Stuffing is the matched application actual timeline's jank type; denominator is frames "
                   "with a reported jank type. Percentiles pool frames across iterations; indices are zero-based.")


def budget_counts(samples):
    over_120 = sum(value >= 8.33 for value in samples)
    over_60 = sum(value >= 16.7 for value in samples)
    return {"frameCount": len(samples), "atOrAbove8_33": over_120, "atOrAbove16_7": over_60,
            "atOrAbove8_33Percent": 100 * over_120 / len(samples),
            "atOrAbove16_7Percent": 100 * over_60 / len(samples)}


def check_frame_budget(report, cases=FRAME_CASES):
    results = {}
    for row in report["benchmarks"]:
        name = row["name"]
        if name in cases and row["className"].endswith(".ChatFrameBenchmark"):
            metric = row["sampledMetrics"]["frameDurationCpuMs"]
            if len(metric["runs"]) != 5 or not all(metric["runs"]):
                raise ValueError(f"Incomplete frame samples for {name}")
            samples = [value for run in metric["runs"] for value in run]
            counts = row["frameDurationCpuBudget"] = budget_counts(samples)
            print(f"{name}: frameDurationCpuMs >=8.33 ms {counts['atOrAbove8_33']}/{len(samples)} "
                  f"({counts['atOrAbove8_33Percent']:.1f}%), >=16.7 ms {counts['atOrAbove16_7']}/{len(samples)} "
                  f"({counts['atOrAbove16_7Percent']:.1f}%)")
            results[name] = metric["P95"]
    if results.keys() != set(cases):
        raise ValueError(f"Missing benchmark cases: {set(cases) - results.keys()}")
    for name, p95 in sorted(results.items()):
        comparison = "below" if p95 < 16.7 else "at or above"
        suffix = " (observed only)" if name == "open" else ""
        print(f"{name}: frameDurationCpuMs P95 = {p95:.3f} ms, {comparison} 16.7 ms{suffix}")
    return all(math.isfinite(p95) and 0 < p95 < 16.7 for name, p95 in results.items() if name != "open")


def completed_with_processor_failure(log, token):
    return (
        f"INSTRUMENTATION_STATUS: simplechatCompletedJourney={token}" in log.splitlines()
        and "Trace with processing error: Failed to connect to localhost/127.0.0.1:9001" in log
        and "at androidx.benchmark.traceprocessor.TraceProcessor.loadTrace(" in log
        and re.search(r"^1\) .*\njava\.net\.ConnectException: Failed to connect to localhost/127\.0\.0\.1:9001", log, re.M)
        and re.search(r"^Tests run: 1,\s+Failures: 1\s*$", log, re.M)
    )


def instrument(adb, selector, remote, output, emulator, single_iteration=False, completion_token=None):
    output.mkdir(parents=True)
    command = ["shell", "am", "instrument", "-w", "-r", "-e", "class", selector,
               "-e", "additionalTestOutputDir", remote]
    if emulator:
        command += ["-e", "androidx.benchmark.suppressErrors", "EMULATOR"]
    if single_iteration:
        command += ["-e", "fixtureIterations", "1"]
    if completion_token:
        command += ["-e", "fixtureCompletionToken", completion_token]
    print(f"Running {selector} -> {output}", flush=True)
    log_file = output / "instrumentation.txt"
    with log_file.open("w", encoding="utf-8") as log:
        result = adb(*command, RUNNER, stdout=log, required=False)
    log_text = log_file.read_text(encoding="utf-8", errors="replace")
    completed = result.returncode == 0 and re.search(r"^OK \(1 tests?\)\s*$", log_text, re.MULTILINE)
    # Even when the instrumentation process aborts, earlier traces may already be on disk.
    transfer = adb("pull", remote + "/.", str(output), required=False)
    if not completed:
        if (result.returncode != 0 or not completion_token or
                not completed_with_processor_failure(log_text, completion_token)):
            print(log_text)
            raise RuntimeError(f"{selector} did not complete. See {log_file}")
        print(f"Journey finished; on-device trace analysis failed. See {log_file}")
    transfer.check_returncode()
    return bool(completed)


def percentile(ordered, percent):
    position = (len(ordered) - 1) * percent / 100
    low = math.floor(position)
    return ordered[low] + (ordered[math.ceil(position)] - ordered[low]) * (position - low)


def sampled_metric(runs, percentiles):
    ordered = sorted(value for run in runs for value in run)
    return {**{p: percentile(ordered, int(p[1:])) for p in percentiles}, "runs": runs}


def work_stats(frames):
    work = sorted(f.work_ms for f in frames)
    classified = sum(f.stuffed is not None for f in frames)
    stuffed = sum(f.stuffed is True for f in frames)
    return {**budget_counts(work), "P50": percentile(work, 50), "P95": percentile(work, 95),
            "max": work[-1],
            "bufferStuffingCount": stuffed, "classifiedFrameCount": classified,
            "bufferStuffingPercent": 100 * stuffed / classified if classified else None}


def work_report(iterations):
    result = work_stats([f for _, frames in iterations for f in frames])
    result["runs"] = []
    for trace, frames in iterations:
        slow = []
        for i, f in enumerate(frames):
            if f.work_ms >= 16.7:
                slow.append({
                    "index": i, "frameId": f.ui.frame, "uiStartNs": f.ui.start, "renderStartNs": f.render.start,
                    "uiMs": f.ui.duration / 1e6, "postAndWaitMs": f.post_wait / 1e6,
                    "renderMs": f.render.duration / 1e6, "eglSwapMs": f.swap_wait / 1e6,
                    "uiWorkMs": (f.ui.duration - f.post_wait) / 1e6,
                    "renderWorkMs": (f.render.duration - f.swap_wait) / 1e6,
                    "workMs": f.work_ms, "frameDurationCpuMs": f.cpu_ms, "bufferStuffing": f.stuffed,
                })
        result["runs"].append({"trace": trace, **work_stats(frames), "overBudgetFrames": slow})
    return result


def add_native_work(report, output, processor, api_level):
    from frame_trace import read_frames, timing_metrics

    for row in report["benchmarks"]:
        runs = []
        if "iterations" in row:
            traces = [part["trace"] for part in row["iterations"]]
        else:
            traces = [t["filename"] for t in row["profilerOutputs"] if t["type"] == "PerfettoTrace"]
        if len(traces) != 5:
            raise ValueError(f"Expected five measurement traces for {row['name']}, got {len(traces)}")
        for i, trace in enumerate(traces):
            frames = read_frames(processor, output / trace, api_level)
            cpu, overrun = timing_metrics(frames)
            for key, values in (("frameDurationCpuMs", cpu), ("frameOverrunMs", overrun)):
                if values and sorted(values) != sorted(row["sampledMetrics"][key]["runs"][i]):
                    raise ValueError(f"Host and AndroidX {key} samples differ in {trace}")
            runs.append((trace, frames))
        row["applicationWorkMs"] = work_report(runs)
    report["applicationWorkDefinition"] = WORK_DEFINITION


def find_processor():
    name = "trace_processor_shell.exe" if os.name == "nt" else "trace_processor_shell"
    candidates = [os.environ.get("TRACE_PROCESSOR_SHELL"), ROOT / "benchmark/build/analysis" / name,
                  shutil.which(name)]
    return next((Path(p) for p in candidates if p and Path(p).is_file()), None)


def merge_single_iterations(rows):
    """Combine all measured frames, preserving the five original per-iteration runs."""
    merged = dict(rows[0])
    for key in ("totalRunTimeNs", "repeatIterations", "warmupIterations", "thermalThrottleSleepSeconds"):
        merged[key] = sum(row[key] for row in rows)
    merged["profilerOutputs"] = [trace for row in rows for trace in row["profilerOutputs"]]
    merged["sampledMetrics"] = {}
    for key, metric in rows[0]["sampledMetrics"].items():
        runs = [run for row in rows for run in row["sampledMetrics"][key]["runs"]]
        merged["sampledMetrics"][key] = sampled_metric(runs, [p for p in metric if re.fullmatch(r"P\d+", p)])
    merged["metrics"] = {}
    for key in rows[0]["metrics"]:
        values = [value for row in rows for value in row["metrics"][key]["runs"]]
        mean = statistics.mean(values)
        merged["metrics"][key] = {
            "minimum": min(values), "maximum": max(values), "median": statistics.median(values),
            "coefficientOfVariation": statistics.stdev(values) / mean if mean else 0,
            "runs": values,
        }
    return merged


def measure_host_frames(adb, remote, output, emulator, processor, api_level, require_native=False,
                        cases=FRAME_CASES):
    from frame_trace import read_frames, timing_metrics

    metric_source = "AndroidX FrameTimingMetric (verified with host Perfetto)" if require_native else "Host Perfetto FrameTimingMetric"
    combined = {"metricSource": metric_source, "apiLevel": api_level, "benchmarks": [],
                "applicationWorkDefinition": WORK_DEFINITION}
    for case in cases:
        runs = {"frameDurationCpuMs": [], "frameOverrunMs": []}
        evidence = []
        work = []
        for i in range(5):
            rejected = []
            max_attempts = 4 if require_native else 1
            for attempt in range(1, max_attempts + 1):
                part = f"{case}-{i + 1}"
                if attempt > 1:
                    part += f"-attempt-{attempt}"
                directory = output / part
                passed = instrument(adb, f"{BENCHMARK_CLASS}#{case}", f"{remote}-{part}", directory,
                                    emulator, single_iteration=True, completion_token=f"{output.name}-{part}")
                traces = list(directory.glob(f"ChatFrameBenchmark_{case}_iter000_*.perfetto-trace"))
                if len(traces) != 1 or traces[0].stat().st_size == 0:
                    raise ValueError(f"Expected one complete {case} measurement trace in {directory}")
                trace = traces[0]
                frames = read_frames(processor, trace, api_level)
                cpu, overrun = timing_metrics(frames)
                samples = {"frameDurationCpuMs": cpu}
                if api_level >= 31:
                    samples["frameOverrunMs"] = overrun
                if (not cpu or not all(math.isfinite(x) and x > 0 for x in cpu)
                        or api_level >= 31 and (len(overrun) != len(cpu) or not all(map(math.isfinite, overrun)))):
                    raise ValueError(f"Invalid application frame timing samples in {trace}")
                if passed or not require_native:
                    break
                rejected.append(trace.relative_to(output).as_posix())
                if attempt == max_attempts:
                    raise RuntimeError(f"{case} iteration {i + 1}: no native report after {max_attempts} "
                                       f"trace processor failures. Preserved attempts: {rejected}")
                print(f"{case} iteration {i + 1}: repeating the completed journey for a native result.", flush=True)
            work.append((trace.relative_to(output).as_posix(), frames))
            if passed:
                raw = json.loads((directory / REPORT_NAME).read_text(encoding="utf-8"))
                [row] = raw["benchmarks"]
                if row["name"] != case or row["className"] != BENCHMARK_CLASS or row["repeatIterations"] != 1:
                    raise ValueError(f"Unexpected native benchmark result in {directory}")
                for key, values in samples.items():
                    [native] = row["sampledMetrics"][key]["runs"]
                    if sorted(native) != sorted(values):
                        raise ValueError(f"Host and AndroidX {key} samples differ in {directory}")
                    if require_native:
                        samples[key] = native
                combined.setdefault("context", raw["context"])
            for key, values in samples.items():
                runs[key].append(values)
            entry = {"trace": trace.relative_to(output).as_posix(),
                     "nativeResult": "passed" if passed else "traceProcessorFailure"}
            if rejected:
                entry["rejectedTraceProcessorAttempts"] = rejected
            evidence.append(entry)
        combined["benchmarks"].append({
            "name": case, "className": BENCHMARK_CLASS, "repeatIterations": 5, "iterations": evidence,
            "applicationWorkMs": work_report(work),
            "sampledMetrics": {k: sampled_metric(v, ("P50", "P90", "P95", "P99")) for k, v in runs.items() if v},
        })
    return combined


def measure_frames(adb, remote, output, emulator, cases=FRAME_CASES):
    combined = {"benchmarks": []}
    for case in cases:
        # AndroidX 1.4.1's on-device trace processor can crash after several long emulator traces.
        batches = 5 if emulator and case in ("streamText", "streamMixed") else 1
        rows = []
        for index in range(batches):
            part = case if batches == 1 else f"{case}-{index + 1}"
            directory = output / part
            instrument(adb, f"{BENCHMARK_CLASS}#{case}", f"{remote}-{part}", directory,
                       emulator, single_iteration=batches > 1)
            raw = json.loads((directory / REPORT_NAME).read_text(encoding="utf-8"))
            [row] = raw["benchmarks"]
            iterations = 5 // batches
            samples = row["sampledMetrics"]["frameDurationCpuMs"]["runs"]
            if (row["className"] != BENCHMARK_CLASS or row["name"] != case or
                    row["repeatIterations"] != iterations or len(samples) != iterations or not all(samples)):
                raise ValueError(f"Unexpected benchmark result in {directory / REPORT_NAME}")
            for trace in row["profilerOutputs"]:
                trace["filename"] = (Path(part) / trace["filename"]).as_posix()
                if batches > 1 and trace["type"] == "PerfettoTrace":
                    trace["label"] = f"Trace Iteration {index}"
            combined.setdefault("context", raw["context"])
            rows.append(row)
        combined["benchmarks"].append(rows[0] if batches == 1 else merge_single_iterations(rows))
    return combined


def report_frame_budget(report, serial, emulator, cases=FRAME_CASES):
    passed = check_frame_budget(report, cases=cases)
    work_results = []
    for row in report["benchmarks"]:
        if work := row.get("applicationWorkMs"):
            work_results.append(work["atOrAbove16_7"] == 0)
            print(f"{row['name']}: application work P50/P95/max = {work['P50']:.3f}/"
                  f"{work['P95']:.3f}/{work['max']:.3f} ms, "
                  f">=8.33 ms {work['atOrAbove8_33']}/{work['frameCount']}, >=16.7 ms "
                  f"{work['atOrAbove16_7']}/{work['frameCount']}, Buffer Stuffing "
                  f"{work['bufferStuffingCount']}/{work['classifiedFrameCount']}")
    device_kind = "emulator" if emulator else "physical device"
    print(f"{device_kind} ({serial}): scroll/stream P95 < 16.7 ms: {passed}")
    work_passed = len(work_results) == len(cases) and all(work_results)
    print("All measured application work < 16.7 ms: " +
          (str(work_passed) if len(work_results) == len(cases) else "unverified"))
    return passed and work_passed


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("action", choices=["profile", "check", "smoke"])
    parser.add_argument("--serial", required=True, help="An explicit adb device serial")
    parser.add_argument("--no-build", action="store_true", help="Measure the APKs already assembled for this variant")
    parser.add_argument("--trace-processor", type=Path, metavar="PATH",
                        help="Analyze five independent single-iteration traces per scenario with host Perfetto")
    parser.add_argument("--require-native", action="store_true",
                        help="Require AndroidX/host agreement for every iteration; retry isolated on-device "
                             "trace processor failures up to three times, preserving each attempt")
    parser.add_argument("--cases", nargs="+", default=list(FRAME_CASES),
                        help="Benchmark cases to run (default: %(default)s)")
    args = parser.parse_args()
    if args.require_native and not args.trace_processor:
        parser.error("--require-native requires --trace-processor PATH")
    if args.trace_processor and (args.action == "profile" or not args.trace_processor.is_file()):
        parser.error("--trace-processor requires a local Perfetto executable and the check or smoke action")
    windows = os.name == "nt"
    bundled_adb = ROOT / "tools" / "android-sdk" / "platform-tools" / ("adb.exe" if windows else "adb")
    adb_path = shutil.which("adb") or str(bundled_adb)
    def adb(*command, stdout=None, required=True):
        return subprocess.run([adb_path, "-s", args.serial, *command], check=required,
                              text=True, encoding="utf-8", errors="replace",
                              stdout=stdout, stderr=subprocess.STDOUT if stdout is not None else None)

    emulator = args.serial.startswith("emulator-") or any(
        adb("shell", "getprop", key, stdout=subprocess.PIPE).stdout.strip() == "1"
        for key in ("ro.kernel.qemu", "ro.boot.qemu")
    )
    if emulator:
        print(f"Emulator {args.serial}: timings describe this virtual device only.")
    profile = args.action == "profile"
    variant = "benchmarkProfile" if profile else "benchmark"
    build = variant[0].upper() + variant[1:]
    wrapper = ROOT / ("gradlew.bat" if windows else "gradlew")
    env = os.environ.copy()
    bundled_java = next((ROOT / "tools" / "jdk21").glob("jdk-*"), None)
    if bundled_java and "JAVA_HOME" not in env:
        env["JAVA_HOME"] = str(bundled_java)
    if not args.no_build:
        subprocess.run([str(wrapper), "-PskipReleaseSigning=true", ":app:assemble" + build, ":benchmark:assemble" + build], cwd=ROOT,
                       env=env, check=True)
    for module in ("app", "benchmark"):
        apk_dir = ROOT / module / "build" / "outputs" / "apk" / variant
        listing = json.loads((apk_dir / "output-metadata.json").read_text(encoding="utf-8"))
        [element] = listing["elements"]
        adb("install", "-r", "-t", str(apk_dir / element["outputFile"]))

    stamp = datetime.now().strftime("%Y%m%d-%H%M%S-%f")
    output = ROOT / "benchmark" / "build" / "reports" / f"{args.action}-{stamp}"
    remote = "/sdcard/Android/media/com.simplechat.benchmark/" + stamp
    print(f"Output: {output}", flush=True)
    if profile:
        baseline_out = output / "baseline"
        instrument(adb, "com.simplechat.benchmark.ChatProfile#generate", remote + "-baseline", baseline_out, emulator)
        [rules] = list(baseline_out.glob("*-baseline-prof.txt"))
        text = rules.read_text(encoding="utf-8")
        if "Lcom/simplechat/app/ui/chat/" not in text:
            raise ValueError("The profile does not contain the measured chat path")
        startup_out = output / "startup"
        instrument(adb, "com.simplechat.benchmark.ChatProfile#generateStartup",
                   remote + "-startup", startup_out, emulator)
        [startup] = list(startup_out.glob("*-startup-prof.txt"))
        startup_text = startup.read_text(encoding="utf-8")
        if "Lcom/simplechat/app/" not in startup_text:
            raise ValueError("The startup profile does not contain the measured app path")

        main = ROOT / "app" / "src" / "main"
        target = main / "baseline-prof.txt"
        startup_target = main / "baselineProfiles" / "startup-prof.txt"
        startup_target.parent.mkdir(parents=True, exist_ok=True)
        target.write_bytes(rules.read_bytes())
        startup_target.write_bytes(startup.read_bytes())
        print(f"Recorded {len(text.splitlines())} baseline rules in {target}")
        print(f"Recorded {len(startup_text.splitlines())} startup rules in {startup_target}")
    else:
        cases = tuple(args.cases)
        if args.trace_processor:
            api_level = int(adb("shell", "getprop", "ro.build.version.sdk", stdout=subprocess.PIPE).stdout.strip())
            report = measure_host_frames(adb, remote, output, emulator, args.trace_processor.resolve(),
                                         api_level, require_native=args.require_native, cases=cases)
        else:
            report = measure_frames(adb, remote, output, emulator, cases=cases)
            processor = find_processor()
            if processor:
                api_level = int(adb("shell", "getprop", "ro.build.version.sdk", stdout=subprocess.PIPE).stdout.strip())
                add_native_work(report, output, processor, api_level)
            else:
                report["applicationWorkUnavailable"] = (
                    "Install the official Perfetto trace_processor_shell on PATH, set TRACE_PROCESSOR_SHELL, "
                    "or pass --trace-processor PATH to collect application work metrics.")
                print(report["applicationWorkUnavailable"], file=sys.stderr)
        passed = report_frame_budget(report, args.serial, emulator, cases=cases)
        (output / REPORT_NAME).write_text(json.dumps(report, indent=2), encoding="utf-8")
        if args.action == "check" and not passed:
            return 1
    return 0


if __name__ == "__main__":
    sys.exit(main())
