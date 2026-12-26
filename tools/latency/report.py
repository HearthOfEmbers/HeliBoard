#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-3.0-only
"""Summarize raw Android instrumentation results. Times are in milliseconds."""
import argparse
import csv
import math
import statistics
from pathlib import Path


def read(path):
    lines = path.read_text().splitlines()
    header = "key,hold_ms,editor_ms,draw_ms,frame_ms"
    start = next((i for i, line in enumerate(lines) if line.startswith(header)), None)
    if start is None or "INSTRUMENTATION_CODE: -1" not in lines:
        raise ValueError(f"{path} is not a completed probe run")
    rows = list(csv.DictReader(lines[start:lines.index("", start)]))
    expected = "".join(" " if r["key"] == "space" else r["key"] for r in rows)
    if "INSTRUMENTATION_RESULT: matched=true" not in lines and "INSTRUMENTATION_RESULT: text=" + expected not in lines:
        raise ValueError(f"{path} has different final text. Check layout, caps and autocorrect")
    return rows


def summarize(rows, reference):
    if reference:
        if any(r.get(reference, "NA") == "NA" for r in rows):
            raise ValueError("Missing reference timestamp. Try --from-send or re-run with -e marker 1")
        timing = [float(r[reference]) for r in rows]
        print(f"Median injection to {reference} {statistics.median(timing):.2f} ms")
    for group in ("letter", "space"):
        subset = [r for r in rows if (r["key"] == "space") == (group == "space")]
        if not subset:
            continue
        out = [f"{len(subset):4} {group:6}"]
        for name in ("hold_ms", "editor_ms", "draw_ms", "frame_ms"):
            xs = sorted(float(r[name]) - (float(r[reference]) if reference else 0)
                        for r in subset if r[name] != "NA")
            if not xs:
                out.append("   n/a    n/a")
                continue
            out.append(f"{statistics.median(xs):6.2f} {xs[math.ceil(0.95 * len(xs)) - 1]:6.2f}")
            if len(xs) != len(subset):
                out[-1] += f" ({len(subset) - len(xs)} missing)"
        print("   ".join(out))


def stages(rows):
    """Break down a diagnostic run using timestamps from the IME and editor."""
    for group in ("letter", "space"):
        subset = [r for r in rows if (r["key"] == "space") == (group == "space")]
        if not subset:
            continue
        print(f"\n{len(subset)} {group} events, milliseconds    median      p95")
        for label, start, end in (
                ("Injection return to IME", "send_ms", "ime_down_ms"),
                ("IME to listener", "ime_down_ms", "listener_ms"),
                ("Listener to edit call", "listener_ms", "edit_start_ms"),
                ("Edit call", "edit_start_ms", "edit_sent_ms"),
                ("IME to edit sent", "ime_down_ms", "edit_sent_ms"),
                ("IME full DOWN handler", "ime_down_ms", "ime_end_ms"),
                ("Edit sent to editor", "edit_sent_ms", "editor_ms"),
                ("IME to editor", "ime_down_ms", "editor_ms"),
                ("IME to frame", "ime_down_ms", "frame_ms")):
            times = sorted(float(r[end]) - float(r[start]) for r in subset
                           if r.get(end, "NA") != "NA" and r.get(start, "NA") != "NA")
            if not times:
                raise ValueError("Missing IME timestamps. Use the diagnostic patch and -e timing 1")
            missing = "" if len(times) == len(subset) else f" ({len(subset) - len(times)} missing)"
            print(f"{label:26} {statistics.median(times):8.3f} {times[math.ceil(.95*len(times))-1]:8.3f}{missing}")


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("files", nargs="+", type=Path)
    parser.add_argument("--pool", action="store_true", help="Group runs for the same keyboard and timing")
    ref = parser.add_mutually_exclusive_group()
    ref.add_argument("--stages", action="store_true", help="Show extra timestamps from a diagnostic build")
    ref.add_argument("--from-dispatch", dest="reference", action="store_const", const="dispatch_ms",
                     help="Use the editor's ACTION_OUTSIDE marker as estimated DOWN dispatch")
    ref.add_argument("--from-send", dest="reference", action="store_const", const="send_ms",
                     help="Use the time UiAutomation returns from its asynchronous DOWN injection")
    args = parser.parse_args()
    if not args.stages:
        print("   N key       hold p50/p95    editor p50/p95    draw p50/p95   frame p50/p95")
    def report(rows):
        if args.stages:
            stages(rows)
        else:
            summarize(rows, args.reference)

    if args.pool:
        report([row for path in args.files for row in read(path)])
    else:
        for path in args.files:
            print(path.name)
            report(read(path))
