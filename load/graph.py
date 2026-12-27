"""Draws docs/images/isolation.svg from load/isolation.csv. Needs nothing but Python."""

import csv
import math
from collections import defaultdict
from pathlib import Path

HERE = Path(__file__).parent
RUNS = [  # name in the file, name in the legend, colour
    ("all healthy", "All endpoints healthy", "#257de0"),
    ("two in trouble", "One hangs, one answers 500", "#f47230"),
    ("without protection", "The same without limits and breaks", "#00b894"),
]
WIDTH, HEIGHT = 900, 440
LEFT, RIGHT, TOP, BOTTOM = 72, 20, 96, 48
LOW, HIGH = 10, 100_000

rows = defaultdict(list)
with open(HERE / "isolation.csv", encoding="utf-8") as file:
    for row in csv.DictReader(file):
        rows[row["run"]].append((int(row["second"]), max(LOW, float(row["p99"]))))
last = max(second for run in rows.values() for second, _ in run)


def x(second):
    return LEFT + (WIDTH - LEFT - RIGHT) * second / last


def y(millis):
    share = (math.log10(millis) - math.log10(LOW)) / (math.log10(HIGH) - math.log10(LOW))
    return HEIGHT - BOTTOM - (HEIGHT - TOP - BOTTOM) * share


out = [
    f'<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 {WIDTH} {HEIGHT}" role="img" '
    'font-family="system-ui, sans-serif" font-size="14" fill="#666666">',
    "<title>Time until a healthy endpoint has a message, p99 for each second</title>",
    f'<rect width="{WIDTH}" height="{HEIGHT}" fill="#ffffff"/>',
    '<text x="20" y="30" font-size="17" font-weight="600" fill="#191919">'
    "Time until a healthy endpoint has a message, p99</text>",
]
place = 20
for _, name, colour in RUNS:
    out.append(f'<path d="M{place} 57h18" stroke="{colour}" stroke-width="3" stroke-linecap="round"/>')
    out.append(f'<text x="{place + 26}" y="62">{name}</text>')
    place += 60 + 7.2 * len(name)
for millis, name in [(10, "10 ms"), (100, "100 ms"), (1_000, "1 s"), (10_000, "10 s"), (100_000, "100 s")]:
    out.append(f'<path d="M{LEFT} {y(millis):.1f}H{WIDTH - RIGHT}" stroke="#e4e4e4"/>')
    out.append(f'<text x="{LEFT - 10}" y="{y(millis) + 5:.1f}" text-anchor="end">{name}</text>')
for second in range(0, last + 1, 5):
    out.append(f'<text x="{x(second):.1f}" y="{HEIGHT - BOTTOM + 22}" text-anchor="middle">{second}</text>')
out.append(f'<text x="{WIDTH - RIGHT}" y="{HEIGHT - 8}" text-anchor="end">Second in which the event was accepted</text>')
for run, _, colour in RUNS:
    line = " ".join(f"{x(second):.1f},{y(p99):.1f}" for second, p99 in sorted(rows[run]))
    out.append(
        f'<polyline points="{line}" fill="none" stroke="{colour}" stroke-width="2" '
        'stroke-linejoin="round" stroke-linecap="round"/>'
    )
out.append("</svg>")
target = HERE.parent / "docs" / "images" / "isolation.svg"
target.parent.mkdir(exist_ok=True)
target.write_text("\n".join(out) + "\n", encoding="utf-8", newline="\n")
