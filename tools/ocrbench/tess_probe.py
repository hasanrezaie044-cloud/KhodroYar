"""Local Tesseract proxy probe (NOT FastOCR). Measures whether an engine finds text at all
and how many Jalali-date / numeric tokens survive, for the exact bitmap the app would send.

usage: tess_probe.py TESSDATA image.png [dpi] [psm]
"""
import re
import sys
import time

import tesserocr
from PIL import Image

DIGITS = str.maketrans("۰۱۲۳۴۵۶۷۸۹٠١٢٣٤٥٦٧٨٩", "01234567890123456789")
DATE = re.compile(r"1[34]\d\d\s*[/\-.]\s*\d{1,2}\s*[/\-.]\s*\d{1,2}")


def probe(tessdata, path, dpi=72, psm=3, lang="fas+eng"):
    img = Image.open(path)
    t = time.time()
    with tesserocr.PyTessBaseAPI(path=tessdata, lang=lang, psm=psm) as api:
        api.SetImage(img)
        api.SetSourceResolution(int(dpi))
        text = api.GetUTF8Text()
        confs = [c for c in api.AllWordConfidences() if c >= 0]
    plain = text.translate(DIGITS)
    words = [w for w in text.split() if w.strip()]
    return {
        "image": path.rsplit("/", 1)[-1], "size": img.size, "dpi": dpi, "psm": psm,
        "chars": len(text.strip()), "words": len(words),
        "mean_conf": round(sum(confs) / len(confs), 1) if confs else 0,
        "dates": len(DATE.findall(plain)), "digits": sum(ch.isdigit() for ch in plain),
        "seconds": round(time.time() - t, 1), "text": text,
    }


if __name__ == "__main__":
    r = probe(sys.argv[1], sys.argv[2], *(int(a) for a in sys.argv[3:5]))
    print({k: v for k, v in r.items() if k != "text"})
