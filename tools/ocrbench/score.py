"""Field-level token recall of OCR text against hand-made ground truth.

This is an engine-independent *proxy*: it checks whether each ground-truth value appears
as a token at all (multiset recall), not whether a parser associated it with the right row.
Row association is measured separately by running the app parser (see README).
"""
import json
import re
from collections import Counter

DIGITS = str.maketrans("۰۱۲۳۴۵۶۷۸۹٠١٢٣٤٥٦٧٨٩", "01234567890123456789")


def tokens(text):
    t = text.translate(DIGITS)
    dates = []
    for y, m, d in re.findall(r"(1[34]\d\d)\s*/\s*(\d{1,2})\s*/\s*(\d{1,2})", t):
        dates.append(f"{y}/{int(m):02d}/{int(d):02d}")
    for d, m, y in re.findall(r"(\d{1,2})\s*/\s*(\d{1,2})\s*/\s*(1[34]\d\d)", t):
        dates.append(f"{y}/{int(m):02d}/{int(d):02d}")
    nums = re.findall(r"(?<![\d/])\d+(?![\d/])", t)
    return Counter(dates), Counter(nums)


def recall(expected: Counter, found: Counter):
    hit = sum(min(n, found[k]) for k, n in expected.items())
    total = sum(expected.values())
    return hit, total


def score(text, gt):
    dates, nums = tokens(text)
    rows = gt["rows"]
    out = {}
    out["dates"] = recall(Counter(r["date"] for r in rows), dates)
    out["serial"] = recall(Counter(r["serial"] for r in rows), nums)
    out["km"] = recall(Counter(r["km"] for r in rows), nums)
    out["hours10"] = recall(Counter(r["hours"] for r in rows if r["hours"] != "0"), nums)
    out["ordinal"] = recall(Counter(r["ordinal"] for r in rows), nums)
    words = text.translate(DIGITS)
    out["origin_dest"] = (sum(words.count(r["origin"]) > 0 for r in rows[:1]) , 1) if False else recall(
        Counter(x for r in rows for x in (r["origin"], r["destination"]) if " " not in x),
        Counter(w for w in re.findall(r"[\u0600-\u06FF]+", words)))
    return out


def fmt(s):
    return "  ".join(f"{k}={h}/{t}" for k, (h, t) in s.items())


if __name__ == "__main__":
    import sys
    gt = json.load(open(sys.argv[1]))
    print(fmt(score(open(sys.argv[2], encoding="utf-8").read(), gt)))
