#!/usr/bin/env python3
"""
Turns the CSV files from the app's Beacon check screen into a test report (Markdown).

Two kinds of input (the script recognises them by their header):
  * RSSI recordings  (foodcompass-rssi-*.csv)  time_ms,elapsed_s,event,uuid,major,minor,zone,rssi,label
  * Zone test results (zone-tests-*.csv)       test,expected_zone,condition,...,result

What the report answers (GitHub issues):
  #155 BLE positioning accuracy  - zone test pass rate, accuracy per zone, confusion matrix,
                                    RSSI per distance and the fitted path-loss model
  #191 interference              - RSSI and accuracy per condition (clear / person / shelf / pocket)
  #192 walking                   - which zone the app heard strongest at every tape mark
  #193 reliability               - readings per second, gaps > 2 s and longest gap per beacon

Usage:
  python3 tools/analyze_ble_tests.py zone-tests-*.csv foodcompass-rssi-*.csv > ble-test-report.md
Only the Python standard library is used.
"""
import csv
import math
import re
import statistics
import sys
from collections import Counter, defaultdict

GAP_MS = 2_000          # a beacon silent for longer than this counts as a gap
MARK_WINDOW_MS = 1_500  # readings this close to a tape mark decide "strongest zone at the mark"


def median(values):
    return statistics.median(values) if values else None


def fmt(value, digits=0, unit=""):
    if value is None:
        return "–"
    text = f"{value:.{digits}f}" if isinstance(value, float) else str(value)
    return f"{text}{unit}"


def read_rows(path):
    with open(path, newline="", encoding="utf-8") as f:
        return list(csv.DictReader(f))


# --- Zone tests ------------------------------------------------------------------------------------

def zone_test_section(rows):
    out = ["## Zone tests (#155, #191)", ""]
    if not rows:
        return out + ["No zone test files given.", ""]
    passed = sum(r["result"] == "PASS" for r in rows)
    windows = sum(int(r["windows"]) for r in rows)
    correct = sum(int(r["correct"]) for r in rows)
    out += [
        f"**{passed} of {len(rows)} tests passed** · {correct} of {windows} seconds showed the right zone "
        f"(**{100 * correct / windows:.0f} %**)." if windows else "No windows recorded.",
        "",
        "Pass rule: the expected zone is confirmed in ≥ 80 % of the 1 s windows and its beacon leads by ≥ 4 dB (median).",
        "",
        "| # | Expected | Condition | Accuracy | Found after | Median RSSI | Lead | Other answers | Result |",
        "|---|---|---|---|---|---|---|---|---|",
    ]
    for r in rows:
        out.append(
            f"| {r['test']} | {r['expected_zone']} | {r['condition']} | {r['accuracy_pct']} % | "
            f"{r['first_correct_s'] or 'never'}{' s' if r['first_correct_s'] else ''} | "
            f"{r['median_rssi'] or '–'} dBm | {r['median_margin_db'] or '–'} dB | {r['answers']} | **{r['result']}** |"
        )
    out.append("")

    def group_table(key, title):
        groups = defaultdict(list)
        for r in rows:
            groups[r[key]].append(r)
        lines = [f"### {title}", "", f"| {key.replace('_', ' ').title()} | Tests | Passed | Accuracy | Median lead |",
                 "|---|---|---|---|---|"]
        for name, runs in sorted(groups.items()):
            w = sum(int(r["windows"]) for r in runs)
            c = sum(int(r["correct"]) for r in runs)
            leads = [int(r["median_margin_db"]) for r in runs if r["median_margin_db"]]
            lines.append(f"| {name} | {len(runs)} | {sum(r['result'] == 'PASS' for r in runs)} | "
                         f"{100 * c / w:.0f} % | {fmt(median(leads), 1, ' dB')} |" if w else f"| {name} | {len(runs)} | 0 | – | – |")
        return lines + [""]

    out += group_table("expected_zone", "Per zone")
    out += group_table("condition", "Per condition (interference, #191)")

    # Confusion matrix: expected zone (rows) × what the app answered (columns), in seconds.
    matrix = defaultdict(Counter)
    for r in rows:
        for part in r["answers"].split():
            answer, _, count = part.rpartition("=")
            matrix[r["expected_zone"]][answer] += int(count)
    answers = sorted({a for c in matrix.values() for a in c}, key=lambda a: (not a.startswith("Z"), a))
    out += ["### Confusion matrix (seconds)", "", "| Expected \\ App said | " + " | ".join(answers) + " |",
            "|---|" + "---|" * len(answers)]
    for expected in sorted(matrix):
        out.append(f"| **{expected}** | " + " | ".join(
            f"**{matrix[expected][a]}**" if a == expected else str(matrix[expected][a] or "") for a in answers) + " |")
    return out + [""]


# --- RSSI recordings ----------------------------------------------------------------------------------

def rssi_section(files):
    out = ["## RSSI recordings", ""]
    if not files:
        return out + ["No RSSI recordings given.", ""]
    for path, rows in files:
        readings = [r for r in rows if r["event"] == "reading" and r["rssi"]]
        marks = [r for r in rows if r["event"] == "mark"]
        notes = [r for r in rows if r["event"] == "note"]
        if not readings:
            out += [f"### {path}", "", "No readings.", ""]
            continue
        t0, t1 = int(rows[0]["time_ms"]), int(rows[-1]["time_ms"])
        out += [f"### {path}", "", f"{len(readings)} readings · {len(marks)} marks · {len(notes)} notes · "
                f"{(t1 - t0) / 1000:.0f} s", ""]
        out += reliability(readings, t0, t1)
        out += per_label(readings)
        if marks:
            out += walk(readings, marks)
    return out


def beacon_name(r):
    return r["zone"] or f"minor {r['minor']}"


def reliability(readings, t0, t1):
    """#193: how often every beacon is heard and how long it goes silent."""
    by_beacon = defaultdict(list)
    for r in readings:
        by_beacon[beacon_name(r)].append(int(r["time_ms"]))
    lines = ["#### Reliability per beacon (#193)", "",
             "| Beacon | Readings | Per second | Gaps > 2 s | Longest gap |", "|---|---|---|---|---|"]
    span = max(1, (t1 - t0) / 1000)
    for name in sorted(by_beacon):
        times = sorted(by_beacon[name])
        steps = [b - a for a, b in zip([t0] + times, times + [t1])]
        gaps = [s for s in steps if s > GAP_MS]
        lines.append(f"| {name} | {len(times)} | {len(times) / span:.1f} | {len(gaps)} | {max(steps) / 1000:.1f} s |")
    return lines + ["", "Battery life cannot be measured in a short test: compare the per-second rate of the same beacon "
                        "week by week; a falling rate or more gaps is the first sign of a weak battery.", ""]


def per_label(readings):
    """RSSI per label (distance or condition) and beacon; fits the path-loss model on labels like '2 m'."""
    groups = defaultdict(list)
    for r in readings:
        label = re.sub(r"^mark \d+ · ", "", r["label"] or "").strip() or "(no label)"
        groups[(label, beacon_name(r))].append(int(r["rssi"]))
    lines = ["#### RSSI per label (#155 static test, #191 conditions)", "",
             "| Label | Beacon | n | Median | Std dev | Min | Max |", "|---|---|---|---|---|---|---|"]
    for (label, name), values in sorted(groups.items()):
        sd = statistics.pstdev(values) if len(values) > 1 else 0.0
        lines.append(f"| {label} | {name} | {len(values)} | {median(values):.0f} dBm | {sd:.1f} dB | "
                     f"{min(values)} | {max(values)} |")
    lines.append("")

    # Path-loss fit: RSSI = P1m − 10·n·log10(d) over labels that are a distance ("1 m", "2.5m").
    # The label is the distance to the beacon being measured: the strongest one for that label.
    measured = {}
    for (label, _), values in groups.items():
        if median(values) > measured.get(label, -999):
            measured[label] = median(values)
    points = []
    for label, rssi in measured.items():
        m = re.fullmatch(r"(\d+(?:[.,]\d+)?)\s*m", label)
        if m:
            d = float(m.group(1).replace(",", "."))
            if d > 0:
                points.append((math.log10(d), rssi))
    if len({p[0] for p in points}) >= 2:
        xs, ys = zip(*points)
        mx, my = statistics.mean(xs), statistics.mean(ys)
        slope = sum((x - mx) * (y - my) for x, y in points) / sum((x - mx) ** 2 for x in xs)
        p1m, n = my - slope * mx, -slope / 10
        lines += [f"Fitted path-loss model: **RSSI = {p1m:.0f} dBm − 10 · {n:.2f} · log10(d)** "
                  f"(app hint uses −59 dBm and n = 2.0; update ZoneProof if these differ a lot).", ""]
    return lines


def walk(readings, marks):
    """#192: strongest zone (median RSSI per beacon) within ±1.5 s of every tape mark."""
    lines = ["#### Walk test: strongest zone at every tape mark (#192)", "",
             "| Mark | Time | Strongest | 2nd | Lead |", "|---|---|---|---|---|"]
    for mark in marks:
        t = int(mark["time_ms"])
        near = defaultdict(list)
        for r in readings:
            if abs(int(r["time_ms"]) - t) <= MARK_WINDOW_MS:
                near[beacon_name(r)].append(int(r["rssi"]))
        ranked = sorted(((median(v), k) for k, v in near.items()), reverse=True)
        first = ranked[0] if ranked else None
        second = ranked[1] if len(ranked) > 1 else None
        lines.append(f"| {mark['label'].split(' · ')[0]} | {float(mark['elapsed_s']):.1f} s | "
                     f"{f'{first[1]} ({first[0]:.0f})' if first else '–'} | "
                     f"{f'{second[1]} ({second[0]:.0f})' if second else '–'} | "
                     f"{f'{first[0] - second[0]:.0f} dB' if first and second else '–'} |")
    return lines + ["", "Compare the strongest zone with the zone each mark is taped in.", ""]


def main(paths):
    if not paths:
        print(__doc__, file=sys.stderr)
        return 2
    zone_tests, recordings = [], []
    for path in paths:
        rows = read_rows(path)
        if rows and "expected_zone" in rows[0]:
            zone_tests += rows
        elif rows and "rssi" in rows[0]:
            recordings.append((path, rows))
        else:
            print(f"Skipped {path}: not a Food Compass test file", file=sys.stderr)
    report = ["# Food Compass – BLE zone test report", ""]
    report += zone_test_section(zone_tests)
    report += rssi_section(recordings)
    print("\n".join(report))
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
