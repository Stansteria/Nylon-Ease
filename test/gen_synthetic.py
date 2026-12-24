#!/usr/bin/env python3
"""Generate synthetic timetable images + ground truth for recognition
robustness testing. Usage: gen_synthetic.py <outdir>
Writes <outdir>/<variant>.jpg and <outdir>/truth.txt
(format matches test/ground-truth.txt). Images are NOT committed;
regenerate on demand.
"""
import os
import sys

from PIL import Image, ImageDraw, ImageFont

FONT = "/usr/share/fonts/opentype/noto/NotoSansCJK-Regular.ttc"
FONTB = "/usr/share/fonts/opentype/noto/NotoSansCJK-Bold.ttc"

W, H = 1000, 1720
SLOTS = [("08:00", "09:40"), ("10:00", "11:40"), ("14:00", "15:40"),
         ("16:00", "17:40"), ("19:00", "20:40")]
# name, weekday, slot, room-core, room-display
COURSES = [
    ("高等数学", 1, 0, "A101", "教学楼A101"),
    ("大学英语", 1, 1, "305", "外语楼305"),
    ("数据结构", 2, 0, "402", "实验楼402"),
    ("线性代数", 2, 2, "B110", "教学楼B110"),
    ("大学物理", 3, 0, "201", "南海楼201"),
    ("电路分析", 3, 3, "208", "实验楼208"),
    ("概率统计", 4, 1, "C306", "教学楼C306"),
    ("操作系统", 4, 2, "501", "机房501"),
    ("思政课", 5, 0, "B312", "教学楼B312"),
    ("大学体育", 5, 3, "操场", "操场"),
]
EXTRA_WEEKEND = [
    ("艺术鉴赏", 6, 1, "D201", "教学楼D201"),
    ("创新创业", 7, 2, "E105", "教学楼E105"),
]
PALETTES = {
    "pastel": [(248, 187, 208), (197, 225, 165), (179, 229, 252),
               (255, 224, 178), (209, 196, 233), (200, 230, 201),
               (255, 249, 196), (178, 223, 219)],
    "pale": [(252, 228, 236), (227, 242, 253), (232, 245, 233),
             (255, 248, 225), (243, 229, 245), (224, 242, 241),
             (255, 243, 224), (237, 231, 246)],
    "dark": [(31, 78, 121), (123, 45, 38), (20, 83, 45), (74, 35, 90),
             (125, 102, 8), (14, 77, 100), (100, 30, 22), (27, 79, 114)],
    "saturated": [(255, 87, 34), (0, 150, 136), (63, 81, 181),
                  (233, 30, 99), (255, 152, 0), (76, 175, 80),
                  (156, 39, 176), (0, 188, 212)],
    "gray": [(224, 224, 224), (189, 189, 189), (238, 238, 238),
             (207, 216, 220), (215, 215, 215), (200, 200, 200)],
    "white": [(255, 255, 255)],
}
WD_ZH = ["周一", "周二", "周三", "周四", "周五", "周六", "周日"]


def font(size, bold=False):
    return ImageFont.truetype(FONTB if bold else FONT, size)


def wrap(draw, text, fnt, max_w):
    lines, cur = [], ""
    for ch in text:
        if draw.textlength(cur + ch, font=fnt) > max_w and cur:
            lines.append(cur)
            cur = ch
        else:
            cur += ch
    if cur:
        lines.append(cur)
    return lines


def render(name, palette="pastel", text_color=(40, 40, 40), cols=5,
           courses=None, header="zhou", gutter="stacked", gap=10,
           gridlines=False, name_size=30, room_size=23, extra=False,
           english=False, title=True, radius=14, same_color_pair=False,
           border=None):
    courses = courses if courses is not None else COURSES
    img = Image.new("RGB", (W, H), (250, 250, 252))
    d = ImageDraw.Draw(img)
    gutter_w = 96
    grid_x0 = gutter_w + 6
    grid_top = 196 if title else 92
    col_w = (W - grid_x0 - 8) / cols
    row_h = (H - grid_top - 16) / len(SLOTS)
    if title:
        d.text((W // 2, 44), "第7周课程表", font=font(38, True),
               fill=(30, 30, 30), anchor="mm")
    # headers
    hy = grid_top - 52
    for c in range(cols):
        cx = grid_x0 + col_w * (c + 0.5)
        if header == "zhou":
            d.text((cx, hy), WD_ZH[c], font=font(30, True),
                   fill=(50, 50, 50), anchor="mm")
        elif header == "xingqi":
            d.text((cx, hy), "星期" + "一二三四五六日"[c],
                   font=font(28, True), fill=(50, 50, 50), anchor="mm")
        elif header == "single":
            d.text((cx, hy), "一二三四五六日"[c], font=font(30, True),
                   fill=(50, 50, 50), anchor="mm")
        elif header == "en":
            d.text((cx, hy), ["Mon", "Tue", "Wed", "Thu", "Fri", "Sat",
                              "Sun"][c], font=font(28, True),
                   fill=(50, 50, 50), anchor="mm")
        elif header == "zhou-date":
            d.text((cx, hy - 6), WD_ZH[c] + " 12/23", font=font(24, True),
                   fill=(50, 50, 50), anchor="mm")
        elif header == "none":
            pass
    # gutter
    for s, (st, en) in enumerate(SLOTS):
        top = grid_top + s * row_h
        if gutter == "stacked":
            d.text((gutter_w // 2, top + 26), str(2 * s + 1),
                   font=font(26, True), fill=(90, 90, 90), anchor="mm")
            d.text((gutter_w // 2, top + 62), st, font=font(23),
                   fill=(90, 90, 90), anchor="mm")
            d.text((gutter_w // 2, top + 94), en, font=font(23),
                   fill=(90, 90, 90), anchor="mm")
        elif gutter == "topbottom":
            d.text((gutter_w // 2, top + 30), st, font=font(24),
                   fill=(90, 90, 90), anchor="mm")
            d.text((gutter_w // 2, top + row_h - 34), en, font=font(24),
                   fill=(90, 90, 90), anchor="mm")
        elif gutter == "startonly":
            d.text((gutter_w // 2, top + 30), st, font=font(24),
                   fill=(90, 90, 90), anchor="mm")
        elif gutter == "section":
            d.text((gutter_w // 2, top + row_h / 2),
                   "%d-%d节" % (2 * s + 1, 2 * s + 2), font=font(25),
                   fill=(90, 90, 90), anchor="mm")
    # gridlines under blocks
    if gridlines:
        for c in range(cols + 1):
            x = grid_x0 + c * col_w
            d.line([(x, grid_top), (x, grid_top + len(SLOTS) * row_h)],
                   fill=(170, 170, 170), width=2)
        for s in range(len(SLOTS) + 1):
            y = grid_top + s * row_h
            d.line([(grid_x0, y), (W - 8, y)], fill=(170, 170, 170), width=2)
    pal = PALETTES[palette]
    truth = []
    for i, (cname, wd, slot, room_core, room_disp) in enumerate(courses):
        x0 = grid_x0 + (wd - 1) * col_w + gap / 2
        x1 = grid_x0 + wd * col_w - gap / 2
        y0 = grid_top + slot * row_h + gap / 2
        y1 = grid_top + (slot + 1) * row_h - gap / 2
        if same_color_pair and cname in ("高等数学", "大学英语"):
            # touching, same colour, stacked in column 1 slots 0-1
            color = pal[0]
            if cname == "高等数学":
                y1 = grid_top + row_h
            else:
                y0 = grid_top + row_h
        else:
            color = pal[i % len(pal)]
        if radius > 0:
            d.rounded_rectangle([x0, y0, x1, y1], radius=radius, fill=color,
                                outline=border, width=2 if border else 1)
        else:
            d.rectangle([x0, y0, x1, y1], fill=color, outline=border,
                        width=2 if border else 1)
        st, en = SLOTS[slot]
        if english and i % 2 == 0:
            code = ["MATH 2010", "CS 2101", "PHYS 1110", "ENGL 1001",
                    "ECON 2020"][i // 2 % 5]
            lines = [(code + " - L01", 24, True), ("Lecture", 22, False),
                     (st + " - " + en, 22, False),
                     ("Room " + room_core, 22, False)]
            truth_name = code.replace(" ", "")
        else:
            lines = [(ln, name_size, True)
                     for ln in wrap(d, cname, font(name_size, True),
                                    x1 - x0 - 18)]
            lines += [("@" + ln, room_size, False)
                      for ln in wrap(d, room_disp, font(room_size),
                                     x1 - x0 - 30)]
            if extra:
                lines += [("张伟老师", room_size, False),
                          ("1-16周", room_size, False)]
            truth_name = cname
        ty = y0 + 16
        for text, size, bold in lines:
            d.text((x0 + 10, ty), text, font=font(size, bold),
                   fill=text_color, anchor="la")
            ty += size + 10
        truth.append((truth_name, wd, st, en, room_core))
    return img, truth


def main():
    outdir = sys.argv[1]
    os.makedirs(outdir, exist_ok=True)
    variants = {}

    def add(name, img, truth):
        variants[name] = (img, truth)

    base, bt = render("base")
    add("01-base-pastel", base, bt)
    add("02-pale", *render("pale", palette="pale"))
    add("03-dark", *render("dark", palette="dark",
                           text_color=(255, 255, 255)))
    add("04-saturated", *render("sat", palette="saturated",
                                text_color=(255, 255, 255)))
    add("05-touching-grid", *render("touch", gap=0, radius=0,
                                    gridlines=True))
    add("06-seven-col", *render("seven", cols=7,
                                courses=COURSES + EXTRA_WEEKEND,
                                name_size=26, room_size=20))
    add("07-mixed-en", *render("en", english=True))
    add("08-tilt2", base.rotate(2.0, resample=Image.BICUBIC,
                                fillcolor=(250, 250, 252)), bt)
    add("08b-tilt4", base.rotate(4.0, resample=Image.BICUBIC,
                                 fillcolor=(250, 250, 252)), bt)
    add("09-jpeg-low", base.resize((int(W * 0.45), int(H * 0.45)),
                                   Image.LANCZOS), bt)
    add("10-small-font", *render("small", name_size=20, room_size=17,
                                 extra=True))
    add("11-white-grid", *render("white", palette="white", gap=0, radius=0,
                                 gridlines=True, border=(150, 150, 150)))
    add("11b-gray-blocks", *render("gray", palette="gray"))
    add("12-section-gutter", *render("sec", gutter="section"))
    add("13-startonly-gutter", *render("start", gutter="startonly"))
    add("14-header-date-topcrop", *render("hd", header="zhou-date",
                                          title=False))
    gap_courses = [c for c in COURSES if c[1] in (1, 3, 5)]
    add("15-noheader-gapcols", *render("nh", header="none",
                                       courses=gap_courses))
    add("16-stacked-samecolor", *render("stack", same_color_pair=True))
    add("17-gutter-topbottom", *render("tb", gutter="topbottom"))
    add("18-header-en", *render("hen", header="en"))
    add("19-header-single", *render("hs", header="single"))
    add("20-touching-nogrid", *render("tn", gap=0, radius=0,
                                      palette="saturated",
                                      text_color=(255, 255, 255)))
    add("24-pastel-whitetext", *render("pwt",
                                       text_color=(255, 255, 255)))

    with open(os.path.join(outdir, "truth.txt"), "w", encoding="utf-8") as tf:
        for name, (img, truth) in variants.items():
            q = 35 if name == "09-jpeg-low" else 88
            img.save(os.path.join(outdir, name + ".jpg"), quality=q)
            for tname, wd, st, en, room in truth:
                tf.write("%s | %s | %d | %s | %s | %s\n"
                         % (name, tname, wd, st, en, room))
            print(name, img.size, "courses=", len(truth))


if __name__ == "__main__":
    main()
