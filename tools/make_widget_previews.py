#!/usr/bin/env python3
"""Generate widget previewImage PNGs (res/drawable-nodpi/).

Some OEM launchers (vivo OriginOS etc.) skip widgets in the picker when
only previewLayout is declared, so every widget also ships a rendered
preview image that matches the light-purple style.
"""
import os
from PIL import Image, ImageDraw, ImageFont

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
OUT = os.path.join(ROOT, "res", "drawable-nodpi")
os.makedirs(OUT, exist_ok=True)
REG = os.path.join(ROOT, "res", "font", "nylon_regular.ttf")
BOLD = os.path.join(ROOT, "res", "font", "nylon_bold.ttf")

# v0.9 frosted translucent light-purple widgets: dark ink text on #E8E0F8 family.
WHITE = (30, 26, 44, 255)          # primary text (ink)
PURE_WHITE = (255, 255, 255, 255)  # "+" glyph only
LAV = (84, 76, 108, 255)
DIM = (110, 99, 144, 255)
GOLD = (138, 100, 20, 255)
CORAL = (91, 52, 143, 255)         # purple "+" button


def font(size, bold=False):
    return ImageFont.truetype(BOLD if bold else REG, size)


def canvas(w, h):
    # Soft wallpaper-like backdrop so translucency reads in the picker.
    img = Image.new("RGBA", (w, h), (0, 0, 0, 0))
    d = ImageDraw.Draw(img)
    for y in range(h):
        t = y / max(1, h - 1)
        r = int(214 + (168 - 214) * t)
        g = int(204 + (150 - 204) * t)
        b = int(238 + (214 - 238) * t)
        d.line([(0, y), (w, y)], fill=(r, g, b, 255))
    return img


def card(img, box, radius=52):
    overlay = Image.new("RGBA", img.size, (0, 0, 0, 0))
    d = ImageDraw.Draw(overlay)
    # Frosted light purple ~55% alpha, matching widget_bg.xml (v0.9).
    d.rounded_rectangle(box, radius=radius, fill=(237, 230, 250, 150))
    # Top sheen with a fading gradient (no hard edge).
    x0, y0, x1, y1 = box
    sheen_h = int((y1 - y0) * 0.5)
    grad = Image.new("L", (1, sheen_h))
    for yy in range(sheen_h):
        grad.putpixel((0, yy), int(30 * (1 - yy / sheen_h)))
    grad = grad.resize((x1 - x0 - 4, sheen_h))
    mask = Image.new("L", img.size, 0)
    md = ImageDraw.Draw(mask)
    md.rounded_rectangle(box, radius=radius, fill=255)
    sheen = Image.new("RGBA", img.size, (255, 255, 255, 0))
    sheen.paste(Image.new("RGBA", grad.size, (255, 255, 255, 255)),
                (x0 + 2, y0 + 2), grad)
    # Clip sheen to the card shape.
    clipped = Image.new("RGBA", img.size, (0, 0, 0, 0))
    clipped.paste(sheen, (0, 0), mask)
    overlay.alpha_composite(clipped)
    img.alpha_composite(overlay)
    return ImageDraw.Draw(img)


def plus(d, cx, cy, r=30):
    d.ellipse([cx - r, cy - r, cx + r, cy + r], fill=CORAL)
    d.line([(cx - 13, cy), (cx + 13, cy)], fill=PURE_WHITE, width=6)
    d.line([(cx, cy - 13), (cx, cy + 13)], fill=PURE_WHITE, width=6)


def dot(d, x, y, color, r=8):
    d.ellipse([x - r, y - r, x + r, y + r], fill=color)


def save(img, name):
    path = os.path.join(OUT, name)
    img.save(path)
    print(name, img.size, os.path.getsize(path))


# ---- 待办 2x2 ----
img = canvas(440, 440)
d = card(img, [24, 24, 416, 416])
d.ellipse([52, 58, 82, 88], outline=(255, 107, 138, 255), width=5)
d.text((98, 52), "高数习题册", font=font(34, True), fill=WHITE)
d.text((98, 100), "今天 23:00", font=font(24), fill=LAV)
d.text((356, 44), "2", font=font(56, True), fill=GOLD, anchor="ra")
d.text((356, 108), "条待办", font=font(24), fill=LAV, anchor="ra")
d.ellipse([54, 176, 80, 202], outline=DIM, width=4)
d.text((96, 168), "预习数据结构第三章", font=font(30), fill=WHITE)
plus(d, 356, 356)
save(img, "widget_preview_todo.png")

# ---- 我的课程表 2x4 ----
img = canvas(440, 720)
d = card(img, [24, 24, 416, 696])
# v0.12 header: date on its own line, prev/next buttons
# flanking the count line — roomy at 2-cell width.
d.text((220, 56), "12月24日 周三", font=font(36, True), fill=GOLD, anchor="ma")
d.rounded_rectangle([52, 116, 120, 184], radius=34, fill=(255, 255, 255, 110))
d.rounded_rectangle([320, 116, 388, 184], radius=34, fill=(255, 255, 255, 110))
d.text((86, 124), "‹", font=font(54, True), fill=CORAL, anchor="ma")
d.text((354, 124), "›", font=font(54, True), fill=CORAL, anchor="ma")
d.text((220, 134), "今天 · 4节课", font=font(27), fill=LAV, anchor="ma")
rows = [("高等数学", "08:00–09:40", "教学一楼 201", (59, 111, 181, 255)),
        ("大学英语", "10:00–11:40", "外语楼 305", (196, 84, 130, 255)),
        ("数据结构", "14:00–15:40", "实验楼 402", (30, 124, 78, 255)),
        ("大学物理", "16:00–17:40", "理科楼 108", (166, 104, 24, 255))]
y = 216
for name, tm, room, col in rows:
    dot(d, 66, y + 20, col)
    d.text((94, y), name, font=font(33, True), fill=WHITE)
    d.text((94, y + 46), tm, font=font(25), fill=LAV)
    d.text((94, y + 82), room, font=font(25), fill=DIM)
    y += 122
save(img, "widget_preview_timetable.png")

# ---- 日程（今日可滚动列表）4x2 ----
img = canvas(760, 380)
d = card(img, [24, 24, 736, 356])
d.text((52, 46), "日程", font=font(34, True), fill=WHITE)
d.text((140, 52), "今天 12月23日 周三", font=font(28, True), fill=GOLD)
d.text((700, 56), "3 项 · 可上下滑动", font=font(24), fill=LAV, anchor="ra")
rows = [("组会", "14:00–15:00 · 实验室", (59, 111, 181, 255), False),
        ("图书馆讲座", "16:00–17:30 · 报告厅", (196, 84, 130, 255), False),
        ("社团宣讲", "19:00–20:30 · 学生活动中心", (30, 124, 78, 255), True)]
y = 122
for name, meta, col, past in rows:
    dot(d, 62, y + 20, DIM if past else col)
    d.text((88, y), name, font=font(32, True), fill=DIM if past else WHITE)
    d.text((700, y + 6), meta, font=font(25), fill=DIM if past else LAV,
           anchor="ra")
    y += 72
plus(d, 676, 296, 28)
save(img, "widget_preview_schedule.png")

# ---- 今日安排 4x2 ----
img = canvas(760, 380)
d = card(img, [24, 24, 736, 356])
d.text((52, 48), "12月23日 周三", font=font(36, True), fill=WHITE)
d.text((52, 98), "今日 4 节课 · 待办 2 项", font=font(26), fill=LAV)
rows = [("高等数学", "08:00–09:40 · 教学一楼 201", (59, 111, 181, 255)),
        ("大学英语", "10:00–11:40 · 外语楼 305", (196, 84, 130, 255))]
y = 168
for name, meta, col in rows:
    dot(d, 62, y + 18, col)
    d.text((88, y), name, font=font(32, True), fill=WHITE)
    d.text((88, y + 44), meta, font=font(25), fill=LAV)
    y += 92
plus(d, 676, 296, 28)
save(img, "widget_preview_today.png")

# ---- 下一节课 2x2 ----
img = canvas(440, 440)
d = card(img, [24, 24, 416, 416])
d.rounded_rectangle([52, 52, 168, 104], radius=26, fill=(91, 52, 143, 38))
d.text((110, 62), "下一节", font=font(28, True), fill=LAV, anchor="ma")
dot(d, 196, 78, (59, 111, 181, 255), 9)
d.text((52, 140), "高等数学", font=font(46, True), fill=WHITE)
d.text((52, 208), "08:00–09:40", font=font(30), fill=LAV)
d.text((52, 252), "教学一楼 201", font=font(30), fill=LAV)
d.text((52, 330), "还有 25 分钟开始", font=font(30, True), fill=GOLD)
save(img, "widget_preview_next.png")
