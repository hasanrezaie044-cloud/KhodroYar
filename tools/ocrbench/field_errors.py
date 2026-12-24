"""Field-level errors and row alignment of OCR text against hand-made ground truth.

usage: field_errors.py GT.json TEXT [TEXT ...]

For every ground-truth row, it finds the text line that carries that row's date. When a
date occurs more than once, it uses the ordinal (row number) on the same line to tell them
apart. It then checks each field (date, serial, km, hours, origin, destination) separately:

  * found-on-row: the value is on the row's own line, so a parser can associate it.
  * found-elsewhere: the value is in the text but not on that line. This is an alignment
    error: a nearest-number parser would attach it to the wrong row.
  * missing: the value is nowhere in the text.

An error is anything other than found-on-row. A row is aligned when its date line exists and
every non-empty field is on that line. This is an engine-independent proxy. It does not run
the app parser, and FastOCR's own counting rule (19 / 8 errors) may differ; both are reported
side by side, never mixed.
"""
import json
import re
import sys
from collections import Counter

DIGITS = str.maketrans("۰۱۲۳۴۵۶۷۸۹٠١٢٣٤٥٦٧٨٩", "01234567890123456789")
ARABIC = str.maketrans({"ي": "ی", "ك": "ک", "ە": "ه", "\u200c": " "})
DATE = re.compile(r"(1[34]\d\d)\s*[/\-.]\s*(\d{1,2})\s*[/\-.]\s*(\d{1,2})")
FIELDS = ["date", "serial", "km", "hours", "origin", "destination"]


def norm(text):
    return text.translate(DIGITS).translate(ARABIC)


def line_dates(line):
    return [f"{y}/{int(m):02d}/{int(d):02d}" for y, m, d in DATE.findall(line)]


def numbers(line):
    return re.findall(r"(?<![\d/])\d+(?![\d/])", DATE.sub(" ", line))


def has(line, field, value):
    if value in ("", None):
        return True
    if field == "date":
        return value in line_dates(line)
    if field in ("origin", "destination"):
        return value in line
    return value in numbers(line)


def evaluate(gt, text):
    lines = [norm(l) for l in text.splitlines() if l.strip()]
    full = "\n".join(lines)
    by_date = {}
    for i, l in enumerate(lines):
        for d in line_dates(l):
            by_date.setdefault(d, []).append(i)
    used = Counter()
    per = {f: Counter() for f in FIELDS}
    aligned = 0
    rows = []
    for row in gt["rows"]:
        cand = by_date.get(row["date"], [])
        # Same date on several rows: prefer a line with the ordinal, then the next unused one.
        pick = next((i for i in cand if row["ordinal"] in numbers(lines[i]) and used[i] == 0), None)
        if pick is None:
            pick = next((i for i in cand if used[i] == 0), None)
        if pick is not None:
            used[pick] += 1
        status = {}
        for f in FIELDS:
            v = row.get(f, "")
            if pick is not None and has(lines[pick], f, v):
                status[f] = "row"
            elif v and (has(full, f, v) if f in ("origin", "destination", "date") else v in numbers(full)):
                status[f] = "elsewhere"
            else:
                status[f] = "missing" if v else "row"
            per[f][status[f]] += 1
        ok = pick is not None and all(s == "row" for s in status.values())
        aligned += ok
        rows.append((row["ordinal"], pick is not None, status))
    return per, aligned, rows


def main():
    gt = json.load(open(sys.argv[1], encoding="utf-8"))
    n = len(gt["rows"])
    print(f"ground truth rows: {n}  (fields per row: {', '.join(FIELDS)})")
    for path in sys.argv[2:]:
        per, aligned, rows = evaluate(gt, open(path, encoding="utf-8").read())
        errors = sum(c["elsewhere"] + c["missing"] for c in per.values())
        print(f"\n{path.rsplit('/', 1)[-1]}: field errors={errors}/{n * len(FIELDS)}  rows aligned={aligned}/{n}")
        for f in FIELDS:
            c = per[f]
            print(f"  {f:12s} on-row={c['row']:3d}  elsewhere={c['elsewhere']:3d}  missing={c['missing']:3d}")
        bad = [o for o, found, s in rows if not found]
        if bad:
            print("  rows without a date line:", " ".join(bad))


if __name__ == "__main__":
    main()
