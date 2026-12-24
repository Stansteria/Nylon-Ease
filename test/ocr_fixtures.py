#!/usr/bin/env python3
"""Desktop OCR stand-in for ML Kit in the fixture test (RapidOCR).

Usage:
  ocr_fixtures.py whole <image> <lines.tsv>
  ocr_fixtures.py crops <dir>          # crop-N.png -> crop-N.txt
"""
import glob
import os
import sys

from rapidocr_onnxruntime import RapidOCR

engine = RapidOCR()


def ocr_lines(path):
    result, _ = engine(path)
    lines = []
    for box, text, conf in result or []:
        xs = [p[0] for p in box]
        ys = [p[1] for p in box]
        lines.append((text.replace("\t", " "), int(min(xs)), int(min(ys)),
                      int(max(xs)), int(max(ys)), conf))
    lines.sort(key=lambda l: (l[2], l[1]))
    return lines


def main():
    mode = sys.argv[1]
    if mode == "whole":
        lines = ocr_lines(sys.argv[2])
        with open(sys.argv[3], "w", encoding="utf-8") as f:
            for text, l, t, r, b, _ in lines:
                f.write(f"{text}\t{l}\t{t}\t{r}\t{b}\n")
        print(f"whole lines={len(lines)}")
    elif mode == "crops":
        for png in sorted(glob.glob(os.path.join(sys.argv[2], "crop-*.png"))):
            lines = ocr_lines(png)
            txt = png[:-4] + ".txt"
            with open(txt, "w", encoding="utf-8") as f:
                f.write("\n".join(l[0] for l in lines))
        print("crops done")


if __name__ == "__main__":
    main()
