#!/usr/bin/env python3
"""Slice hand-drawn Nylon sticker sheets into transparent PNG assets.

Sheets (assets-src/nylon-handdrawn/):
  ...68b11909...webp  8 time-of-day icons, 4x2 grid
  ...dd6bb771...webp  6 poses, 3x2 grid

Method: flood-fill background removal from the borders (the sheet bg is
near-white lavender; character interiors like the rice bowl / book pages
are enclosed by ink lines so they survive), then connected components
to locate each character, grid-cell assignment, tight crop with margin,
alpha feathering, and placement on a uniform square canvas.
"""
import glob
import os
import sys

import numpy as np
from PIL import Image, ImageFilter
from scipy import ndimage

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
SRC = os.path.join(ROOT, "assets-src", "nylon-handdrawn")
OUT_RES = os.path.join(ROOT, "res", "drawable-nodpi")
OUT_SRC = os.path.join(ROOT, "assets-src", "nylon-handdrawn", "sliced")

ICON_NAMES = ["sleepy", "reading", "eating", "laptop",
              "fun", "library", "bedtime", "allnight"]
POSE_NAMES = ["idle", "laptop", "homework", "happy", "skate", "fire"]
# v0.9 extra poses
POSE2_NAMES = ["bike", "curling", "peek", "alarm", "mail", "cheer"]
POSE3_NAMES = ["stretch", "books", "think", "wave", "run", "milktea"]


def bg_mask(rgb):
    """Near-white / very light lavender pixels = candidate background."""
    r, g, b = rgb[..., 0].astype(int), rgb[..., 1].astype(int), rgb[..., 2].astype(int)
    mx = np.maximum(np.maximum(r, g), b)
    mn = np.minimum(np.minimum(r, g), b)
    # light and low saturation
    return (mn > 225) & (mx - mn < 28)


def remove_background(rgb):
    """Return alpha array: 0 where border-connected background."""
    cand = bg_mask(rgb)
    lab, n = ndimage.label(cand)
    border = set(np.unique(np.concatenate(
        [lab[0, :], lab[-1, :], lab[:, 0], lab[:, -1]]))) - {0}
    bg = np.isin(lab, list(border))
    alpha = np.where(bg, 0, 255).astype(np.uint8)
    return alpha


def find_cells(alpha, cols, rows):
    """Assign foreground components to grid cells; return bbox per cell."""
    fg = alpha > 0
    # close small gaps so a character + its props stay one component
    fg_closed = ndimage.binary_closing(fg, structure=np.ones((9, 9)))
    lab, n = ndimage.label(fg_closed)
    h, w = alpha.shape
    cells = {}
    objs = ndimage.find_objects(lab)
    for i, sl in enumerate(objs, start=1):
        if sl is None:
            continue
        ys, xs = sl
        area = int((lab[sl] == i).sum())
        if area < 400:  # sparkle / noise, still kept via cell bbox below
            pass
        cy = (ys.start + ys.stop) / 2
        cx = (xs.start + xs.stop) / 2
        # character band: rows are the two sticker rows; map y by
        # splitting at the largest empty horizontal gap
        col = min(cols - 1, int(cx * cols / w))
        cells.setdefault(col, []).append((area, xs, ys))
    return cells


def row_bands(alpha, rows):
    """Find `rows` horizontal bands containing foreground."""
    fg_rows = (alpha > 0).sum(axis=1)
    idx = np.where(fg_rows > 5)[0]
    if len(idx) == 0:
        return [(0, alpha.shape[0])]
    # split at largest gaps
    gaps = []
    start = idx[0]
    prev = idx[0]
    bands = []
    for y in idx[1:]:
        if y - prev > 30:
            bands.append((start, prev + 1))
            start = y
        prev = y
    bands.append((start, prev + 1))
    # merge smallest-gap neighbours until `rows` bands
    while len(bands) > rows:
        gaps = [bands[i + 1][0] - bands[i][1] for i in range(len(bands) - 1)]
        k = int(np.argmin(gaps))
        bands[k:k + 2] = [(bands[k][0], bands[k + 1][1])]
    return bands


def slice_sheet(path, cols, rows, names, out_size, fill=0.92):
    im = Image.open(path).convert("RGB")
    rgb = np.asarray(im)
    alpha = remove_background(rgb)
    bands = row_bands(alpha, rows)
    assert len(bands) == rows, (path, bands)
    h, w = alpha.shape
    # connected components on closed foreground; each component belongs
    # to the cell containing its centroid, so neighbour fragments that
    # poke into this cell's window are masked out entirely.
    fg_closed = ndimage.binary_closing(alpha > 0, structure=np.ones((9, 9)))
    lab, n = ndimage.label(fg_closed)
    comp_cell = {}
    for i, sl in enumerate(ndimage.find_objects(lab), start=1):
        if sl is None:
            continue
        ys, xs = sl
        m = lab[sl] == i
        if m.sum() < 25:
            continue
        cy = ys.start + np.where(m)[0].mean()
        cx = xs.start + np.where(m)[1].mean()
        row = min(range(rows), key=lambda r: 0 if bands[r][0] - 40 <= cy <= bands[r][1] + 40 else 1)
        # choose band containing cy, else nearest
        containing = [r for r in range(rows) if bands[r][0] - 40 <= cy <= bands[r][1] + 40]
        if containing:
            row = containing[0]
        else:
            row = min(range(rows), key=lambda r: min(abs(cy - bands[r][0]), abs(cy - bands[r][1])))
        col = min(cols - 1, max(0, int(cx * cols / w)))
        comp_cell[i] = (row, col)
    results = []
    for r in range(rows):
        for c in range(cols):
            name = names[r * cols + c]
            keep = [i for i, cell in comp_cell.items() if cell == (r, c)]
            mask = np.isin(lab, keep)
            ys, xs = np.where(mask & (alpha > 0))
            assert len(xs) > 0, name
            m = 14
            bx0 = max(0, xs.min() - m); bx1 = min(w, xs.max() + 1 + m)
            by0 = max(0, ys.min() - m); by1 = min(h, ys.max() + 1 + m)
            crop_rgb = rgb[by0:by1, bx0:bx1]
            crop_a = np.where(mask[by0:by1, bx0:bx1],
                              alpha[by0:by1, bx0:bx1], 0).astype(np.uint8)
            a_im = Image.fromarray(crop_a)
            a_im = a_im.filter(ImageFilter.MinFilter(3))
            a_im = a_im.filter(ImageFilter.GaussianBlur(1.1))
            rgba = np.dstack([crop_rgb, np.asarray(a_im)])
            char = Image.fromarray(rgba, "RGBA")
            canvas = Image.new("RGBA", (out_size, out_size), (0, 0, 0, 0))
            target = int(out_size * fill)
            scale = min(target / char.width, target / char.height)
            nw, nh = max(1, round(char.width * scale)), max(1, round(char.height * scale))
            char = char.resize((nw, nh), Image.LANCZOS)
            canvas.alpha_composite(char, ((out_size - nw) // 2,
                                          (out_size - nh) // 2))
            results.append((name, canvas, (bx1 - bx0, by1 - by0)))
            print(f"  {name}: bbox {bx1-bx0}x{by1-by0} -> {nw}x{nh} comps={len(keep)}")
    return results


def main():
    os.makedirs(OUT_SRC, exist_ok=True)
    sheets = sorted(glob.glob(os.path.join(SRC, "*.webp")))
    icon_sheet = [s for s in sheets if "68b11909" in s][0]
    pose_sheet = [s for s in sheets if "dd6bb771" in s][0]

    print("icons:")
    icons = slice_sheet(icon_sheet, 4, 2, ICON_NAMES, 512, fill=0.94)
    print("poses:")
    poses = slice_sheet(pose_sheet, 3, 2, POSE_NAMES, 512, fill=0.94)
    extra = []
    for tag, names in [("f815ace8", POSE2_NAMES), ("85cac08a", POSE3_NAMES)]:
        sheet = [s for s in sheets if tag in s]
        if sheet:
            print(f"extra poses {tag}:")
            extra += slice_sheet(sheet[0], 3, 2, names, 512, fill=0.94)

    for name, img, _ in icons:
        img.save(os.path.join(OUT_SRC, f"icon_{name}.png"))
        # adaptive-icon foreground: extra safe-zone padding
        fg = Image.new("RGBA", (512, 512), (0, 0, 0, 0))
        small = img.resize((348, 348), Image.LANCZOS)
        fg.alpha_composite(small, (82, 82))
        fg.save(os.path.join(OUT_RES, f"nylon_icon_{name}_fg.png"))

    # legacy launcher mipmaps (square + round) at all densities,
    # hand-drawn Nylon on light-purple ground
    from PIL import ImageDraw as _ID
    for name, img, _ in icons:
        for dens, size in [("mdpi",48),("hdpi",72),("xhdpi",96),
                           ("xxhdpi",144),("xxxhdpi",192)]:
            d = os.path.join(ROOT, "res", f"mipmap-{dens}")
            os.makedirs(d, exist_ok=True)
            bg = Image.new("RGBA", (size, size), (227, 215, 247, 255))
            ch = img.resize((int(size*0.92), int(size*0.92)), Image.LANCZOS)
            bg.alpha_composite(ch, ((size-ch.width)//2, (size-ch.height)//2))
            bg.convert("RGB").save(os.path.join(d, f"ic_nylon_{name}.png"))
            mask = Image.new("L", (size*4, size*4), 0)
            _ID.Draw(mask).ellipse([0, 0, size*4, size*4], fill=255)
            mask = mask.resize((size, size), Image.LANCZOS)
            rnd = Image.new("RGBA", (size, size), (0,0,0,0))
            rnd.paste(bg, (0,0), mask)
            rnd.save(os.path.join(d, f"ic_nylon_{name}_round.png"))
            if name == "laptop":
                bg.convert("RGB").save(os.path.join(d, "ic_launcher.png"))
                rnd.save(os.path.join(d, "ic_launcher_round.png"))
    for name, img, _ in poses:
        img.save(os.path.join(OUT_SRC, f"pose_{name}.png"))
    # pet / skate / settings assets (same drawable names as v0.6)
    pose_map = {"idle": "nylon_pet_idle", "laptop": "nylon_pet_laptop",
                "homework": "nylon_pet_homework", "happy": "nylon_pet_happy",
                "skate": "nylon_pet_skate", "fire": "nylon_pet_fire"}
    for name, img, _ in poses:
        img.save(os.path.join(OUT_RES, pose_map[name] + ".png"))
    for name, img, _ in extra:
        img.save(os.path.join(OUT_SRC, f"pose_{name}.png"))
        img.save(os.path.join(OUT_RES, f"nylon_pet_{name}.png"))

    # contact sheet on light purple + checker-ish white for edge check
    all_imgs = [(f"icon {n}", i) for n, i, _ in icons] + \
               [(f"pose {n}", i) for n, i, _ in poses] + \
               [(f"pose {n}", i) for n, i, _ in extra]
    cols, cell = 4, 300
    rows = (len(all_imgs) + cols - 1) // cols
    sheet = Image.new("RGB", (cols * cell, rows * (cell + 28)), (232, 224, 248))
    from PIL import ImageDraw
    d = ImageDraw.Draw(sheet)
    for i, (label, img) in enumerate(all_imgs):
        x = (i % cols) * cell
        y = (i // cols) * (cell + 28)
        # white half to reveal white fringe
        d.rectangle([x + cell // 2, y, x + cell, y + cell], fill=(255, 255, 255))
        thumb = img.resize((cell, cell), Image.LANCZOS)
        sheet.paste(thumb, (x, y), thumb)
        d.text((x + 8, y + cell + 6), label, fill=(60, 40, 100))
    sheet.save(os.path.join(OUT_SRC, "contact-sheet.png"))
    print("contact sheet:", os.path.join(OUT_SRC, "contact-sheet.png"))


if __name__ == "__main__":
    main()
