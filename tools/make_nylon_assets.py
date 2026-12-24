#!/usr/bin/env python3
"""Draw Nylon (尼龙) mascot assets for Nylon Ease v0.6 with PIL primitives.

Original fan-art style redraw (no cropping of reference images):
light-purple round little devil, deep-purple horns/spikes/tail,
yellow fierce-cute eyes, pink blush.

Outputs to ../assets-src/nylon/ relative to this script.
Everything is drawn at 3x and downscaled for smooth edges.
"""
import math
import os
from contextlib import contextmanager

from PIL import Image, ImageDraw, ImageFont

SS = 3  # supersample factor

# ---------------------------------------------------------------- palette
BODY = (201, 168, 245, 255)       # #C9A8F5 light purple
BODY_DARK = (178, 140, 232, 255)  # shaded limbs / feet
BELLY = (227, 208, 255, 255)
DEEP = (107, 63, 160, 255)        # #6B3FA0 horns / spikes / tail
DEEP_DARK = (82, 44, 128, 255)
OUTLINE = (66, 34, 102, 255)      # deep purple outline
EYE_YELLOW = (255, 205, 55, 255)
PUPIL = (38, 20, 58, 255)
BLUSH = (244, 140, 182, 150)
WHITE = (255, 255, 255, 255)
CREAM = (255, 248, 231, 255)
INK_SOFT = (122, 96, 160, 255)
CORAL = (244, 108, 96, 255)
CORAL_DARK = (214, 76, 70, 255)
TEAL = (64, 178, 178, 255)
TEAL_DARK = (38, 140, 146, 255)
MUSTARD = (250, 190, 64, 255)
MINT = (126, 231, 184, 255)
PINK = (248, 140, 190, 255)
SCREEN = (46, 34, 78, 255)
SCREEN_EDGE = (88, 70, 140, 255)
BROWN = (122, 78, 48, 255)

FONT_CANDIDATES = [
    "/usr/share/fonts/opentype/noto/NotoSansCJK-Bold.ttc",
    "/usr/share/fonts/opentype/noto/NotoSansCJK-Regular.ttc",
    "/usr/share/fonts/truetype/dejavu/DejaVuSans-Bold.ttf",
]


def load_font(size):
    for path in FONT_CANDIDATES:
        if os.path.exists(path):
            try:
                return ImageFont.truetype(path, size)
            except Exception:
                pass
    return ImageFont.load_default()


# ---------------------------------------------------------------- canvas
class Canvas:
    """Draw in final-pixel coordinates; internally supersampled."""

    def __init__(self, w, h):
        self.w, self.h = w, h
        self.img = Image.new("RGBA", (w * SS, h * SS), (0, 0, 0, 0))
        self.d = ImageDraw.Draw(self.img)

    def _p(self, pts):
        return [(x * SS, y * SS) for x, y in pts]

    def _b(self, box):
        return [v * SS for v in box]

    @contextmanager
    def blend(self):
        """Draw with real alpha blending (blush, glow, highlights)."""
        overlay = Image.new("RGBA", self.img.size, (0, 0, 0, 0))
        old = self.d
        self.d = ImageDraw.Draw(overlay)
        try:
            yield
        finally:
            self.d = old
            self.img.alpha_composite(overlay)
            self.d = ImageDraw.Draw(self.img)

    def ellipse(self, box, fill=None, outline=None, width=1):
        self.d.ellipse(self._b(box), fill=fill, outline=outline,
                       width=max(1, int(width * SS)))

    def circle(self, cx, cy, r, fill=None, outline=None, width=1):
        self.ellipse([cx - r, cy - r, cx + r, cy + r], fill, outline, width)

    def rrect(self, box, rad, fill=None, outline=None, width=1):
        self.d.rounded_rectangle(self._b(box), radius=rad * SS, fill=fill,
                                 outline=outline, width=max(1, int(width * SS)))

    def poly(self, pts, fill=None, outline=None, width=1):
        if fill is not None:
            self.d.polygon(self._p(pts), fill=fill)
        if outline is not None:
            self.line(list(pts) + [pts[0]], outline, width)

    def line(self, pts, fill, width=1):
        pts = list(pts)
        self.d.line(self._p(pts), fill=fill, width=max(1, int(width * SS)),
                    joint="curve")
        r = width / 2
        for x, y in (pts[0], pts[-1]):  # round caps
            self.circle(x, y, r, fill=fill)

    def arc(self, box, start, end, fill, width=1):
        self.d.arc(self._b(box), start, end, fill=fill,
                   width=max(1, int(width * SS)))

    def pieslice(self, box, start, end, fill=None, outline=None, width=1):
        self.d.pieslice(self._b(box), start, end, fill=fill, outline=outline,
                        width=max(1, int(width * SS)))

    def text(self, xy, s, size, fill, anchor="mm", stroke=0, stroke_fill=None):
        self.d.text((xy[0] * SS, xy[1] * SS), s, font=load_font(int(size * SS)),
                    fill=fill, anchor=anchor, stroke_width=int(stroke * SS),
                    stroke_fill=stroke_fill)

    def finish(self):
        return self.img.resize((self.w, self.h), Image.LANCZOS)


# ---------------------------------------------------------------- geometry
def quad(p0, p1, p2, n=24):
    pts = []
    for i in range(n + 1):
        t = i / n
        x = (1 - t) ** 2 * p0[0] + 2 * (1 - t) * t * p1[0] + t ** 2 * p2[0]
        y = (1 - t) ** 2 * p0[1] + 2 * (1 - t) * t * p1[1] + t ** 2 * p2[1]
        pts.append((x, y))
    return pts


def cubic(p0, p1, p2, p3, n=32):
    pts = []
    for i in range(n + 1):
        t = i / n
        mt = 1 - t
        x = mt**3 * p0[0] + 3 * mt**2 * t * p1[0] + 3 * mt * t**2 * p2[0] + t**3 * p3[0]
        y = mt**3 * p0[1] + 3 * mt**2 * t * p1[1] + 3 * mt * t**2 * p2[1] + t**3 * p3[1]
        pts.append((x, y))
    return pts


def rot_pts(pts, cx, cy, deg):
    a = math.radians(deg)
    ca, sa = math.cos(a), math.sin(a)
    return [(cx + (x - cx) * ca - (y - cy) * sa,
             cy + (x - cx) * sa + (y - cy) * ca) for x, y in pts]


def ellipse_pts(cx, cy, rx, ry, deg=0, n=48, a0=0, a1=360):
    pts = []
    for i in range(n + 1):
        t = math.radians(a0 + (a1 - a0) * i / n)
        pts.append((cx + rx * math.cos(t), cy + ry * math.sin(t)))
    if deg:
        pts = rot_pts(pts, cx, cy, deg)
    return pts


def blob_pts(cx, cy, rx, ry, n=72):
    """Round squarish body, slightly flattened bottom, narrower top."""
    pts = []
    exp = 2.35
    for i in range(n):
        t = 2 * math.pi * i / n
        co, si = math.cos(t), math.sin(t)
        x = math.copysign(abs(co) ** (2 / exp), co)
        y = math.copysign(abs(si) ** (2 / exp), si)
        if si < 0:
            x *= 1 - 0.05 * (-si)          # gentle taper toward the top
        if y > 0.78:
            y = 0.78 + (y - 0.78) * 0.55   # flatten the sitting bottom
        pts.append((cx + rx * x, cy + ry * y))
    return pts


def rrect_pts(cx, cy, w, h, rad, deg=0):
    pts = []
    corners = [(cx + w / 2 - rad, cy - h / 2 + rad, -90),
               (cx + w / 2 - rad, cy + h / 2 - rad, 0),
               (cx - w / 2 + rad, cy + h / 2 - rad, 90),
               (cx - w / 2 + rad, cy - h / 2 + rad, 180)]
    for ccx, ccy, a0 in corners:
        for i in range(9):
            t = math.radians(a0 + 90 * i / 8)
            pts.append((ccx + rad * math.cos(t), ccy + rad * math.sin(t)))
    if deg:
        pts = rot_pts(pts, cx, cy, deg)
    return pts


def sparkle_pts(cx, cy, r, squash=1.0):
    pts = []
    for i in range(8):
        ang = math.radians(-90 + 45 * i)
        rad = r if i % 2 == 0 else r * 0.30
        pts.append((cx + rad * math.cos(ang), cy + rad * squash * math.sin(ang)))
    return pts


def heart_pts(cx, cy, s):
    pts = []
    for i in range(48):
        t = 2 * math.pi * i / 48
        x = 16 * math.sin(t) ** 3
        y = (13 * math.cos(t) - 5 * math.cos(2 * t)
             - 2 * math.cos(3 * t) - math.cos(4 * t))
        pts.append((cx + x * s / 16, cy - y * s / 16))
    return pts


def crescent_pts(cx, cy, r):
    """Crescent opening to the right: outer arc bulges left, inner arc
    (offset circle) cuts back through the middle."""
    pts = []
    for i in range(33):  # outer: top-right -> top -> left -> bottom -> bottom-right
        t = math.radians(-55 - 250 * i / 32)
        pts.append((cx + r * math.cos(t), cy + r * math.sin(t)))
    icx, ir = cx + r * 0.35, r * 0.85
    for i in range(33):  # inner: bottom tip -> left -> top tip
        t = math.radians(72 + 216 * i / 32)
        pts.append((icx + ir * math.cos(t), cy + ir * math.sin(t)))
    return pts


# ---------------------------------------------------------------- character
def draw_tail(c, cx, cy, rx, ry, side=1, lift=0.0):
    sx, sy = cx + side * rx * 0.82, cy + ry * 0.52
    tip = (cx + side * rx * 1.17, cy - ry * (0.02 + lift))
    path = cubic((sx, sy),
                 (cx + side * rx * 1.16, cy + ry * 0.62),
                 (cx + side * rx * 1.22, cy + ry * 0.18),
                 tip)
    w = rx * 0.085
    c.line(path, OUTLINE, w + rx * 0.045)
    c.line(path, DEEP, w)
    # spade / arrow tip
    tx, ty = tip
    spade = [(tx, ty - rx * 0.165),
             (tx + side * rx * 0.145, ty + rx * 0.02),
             (tx + side * rx * 0.03, ty + rx * 0.05),
             (tx + side * rx * 0.05, ty + rx * 0.17),
             (tx - side * rx * 0.10, ty + rx * 0.10),
             (tx - side * rx * 0.14, ty - rx * 0.02)]
    c.poly(spade, fill=DEEP, outline=OUTLINE, width=rx * 0.035)


def draw_horn(c, cx, cy, rx, ry, side):
    base_out = (cx + side * rx * 0.75, cy - ry * 0.62)
    base_in = (cx + side * rx * 0.36, cy - ry * 0.90)
    tip = (cx + side * rx * 0.93, cy - ry * 1.12)
    outer = quad(base_out, (cx + side * rx * 0.96, cy - ry * 0.84), tip)
    inner = quad(tip, (cx + side * rx * 0.58, cy - ry * 0.96), base_in)
    pts = outer + inner[1:]
    c.poly(pts, fill=DEEP, outline=OUTLINE, width=rx * 0.04)
    # inner shading streak
    streak = quad((cx + side * rx * 0.74, cy - ry * 0.72),
                  (cx + side * rx * 0.86, cy - ry * 0.88),
                  (cx + side * rx * 0.92, cy - ry * 1.00))
    c.line(streak, DEEP_DARK, rx * 0.035)


def draw_spikes(c, cx, cy, rx, ry):
    # three back spikes along the top between the horns
    for ang_deg, size in ((-118, 0.155), (-90, 0.19), (-62, 0.155)):
        a = math.radians(ang_deg)
        bx, by = cx + rx * 0.88 * math.cos(a), cy + ry * 0.92 * math.sin(a)
        tx, ty = cx + rx * (0.88 + size) * math.cos(a), cy + ry * (0.92 + size) * math.sin(a)
        px, py = -math.sin(a), math.cos(a)  # perpendicular
        bw = rx * 0.11
        pts = [(bx - px * bw, by - py * bw), (tx, ty), (bx + px * bw, by + py * bw)]
        c.poly(pts, fill=DEEP, outline=OUTLINE, width=rx * 0.035)
    # two little cheek spikes on the right, like the reference
    for fy, size in ((0.02, 0.15), (0.34, 0.12)):
        bx, by = cx + rx * 0.94, cy + ry * fy
        pts = [(bx - rx * 0.04, by - ry * 0.13),
               (bx + rx * size, by + ry * 0.05),
               (bx - rx * 0.05, by + ry * 0.15)]
        c.poly(pts, fill=DEEP, outline=OUTLINE, width=rx * 0.032)


def draw_body(c, cx, cy, rx, ry, spikes=True):
    draw_horn(c, cx, cy, rx, ry, -1)
    draw_horn(c, cx, cy, rx, ry, 1)
    if spikes:
        draw_spikes(c, cx, cy, rx, ry)
    c.poly(blob_pts(cx, cy, rx, ry), fill=BODY, outline=OUTLINE,
           width=max(7, rx * 0.038))
    # belly patch
    c.ellipse([cx - rx * 0.46, cy + ry * 0.14, cx + rx * 0.46, cy + ry * 0.86],
              fill=BELLY)
    with c.blend():  # soft top-left highlight
        hl = ellipse_pts(cx - rx * 0.42, cy - ry * 0.55, rx * 0.26, ry * 0.12, deg=-24)
        c.poly(hl, fill=(255, 255, 255, 48))


def draw_feet(c, cx, cy, rx, ry, spread=0.42, dy=0.97):
    for side in (-1, 1):
        fx, fy = cx + side * rx * spread, cy + ry * dy
        c.ellipse([fx - rx * 0.27, fy - rx * 0.115, fx + rx * 0.27, fy + rx * 0.115],
                  fill=BODY_DARK, outline=OUTLINE, width=rx * 0.035)
        for t in (-0.09, 0.03):
            c.line([(fx + rx * t, fy - rx * 0.055), (fx + rx * t, fy + rx * 0.03)],
                   OUTLINE, rx * 0.026)


def draw_arm(c, sx, sy, angle_deg, length, width):
    """Stubby arm from shoulder (sx, sy) toward angle (0=right, 90=down)."""
    a = math.radians(angle_deg)
    ex, ey = sx + length * math.cos(a), sy + length * math.sin(a)
    mx, my = (sx + ex) / 2, (sy + ey) / 2
    pts = ellipse_pts(mx, my, length / 2 + width * 0.28, width / 2, deg=angle_deg)
    c.poly(pts, fill=BODY, outline=OUTLINE, width=max(6, width * 0.13))
    # two toe ticks near the paw end
    for off in (-0.16, 0.16):
        px, py = -math.sin(a) * width * off, math.cos(a) * width * off
        c.line([(ex + px - math.cos(a) * width * 0.20,
                 ey + py - math.sin(a) * width * 0.20),
                (ex + px + math.cos(a) * width * 0.06,
                 ey + py + math.sin(a) * width * 0.06)],
               OUTLINE, width * 0.085)
    return ex, ey


def draw_paw(c, x, y, r):
    c.ellipse([x - r, y - r * 0.82, x + r, y + r * 0.82],
              fill=BODY, outline=OUTLINE, width=r * 0.20)
    for t in (-0.38, 0.0, 0.38):
        c.line([(x + r * t, y - r * 0.62), (x + r * t, y - r * 0.18)],
               OUTLINE, r * 0.15)


def _eye_almond(c, ex, ey, a, b, side, look, lid=0.0):
    ang = 17 * side  # inner corner dips down -> fierce
    pts = ellipse_pts(ex, ey, a, b, deg=ang)
    c.poly(pts, fill=EYE_YELLOW, outline=OUTLINE, width=a * 0.16)
    px, py = ex - side * a * 0.10 + look[0], ey + b * 0.10 + look[1]
    c.ellipse([px - a * 0.30, py - b * 0.62, px + a * 0.30, py + b * 0.62],
              fill=PUPIL)
    c.circle(px - a * 0.12, py - b * 0.28, a * 0.11, fill=WHITE)
    if lid > 0:  # droopy upper lid in body colour
        top = ellipse_pts(ex, ey, a * 1.02, b * 1.02, deg=ang, a0=180, a1=360)
        # rotate the arc endpoints' chord: build lid polygon from arc + chord
        lid_pts = top + [(ex + a, ey + b * lid), (ex - a, ey + b * lid)]
        lid_pts = rot_pts(lid_pts, ex, ey, 0)
        c.poly(lid_pts, fill=BODY)
        lid_line = rot_pts([(ex - a * 0.98, ey + b * lid),
                            (ex, ey + b * (lid + 0.22)),
                            (ex + a * 0.98, ey + b * lid)], ex, ey, ang)
        c.line(quad(lid_line[0], lid_line[1], lid_line[2]), OUTLINE, a * 0.17)


def draw_face(c, cx, cy, rx, ry, eyes="angry", mouth="w", look=(0, 0),
              bags=False, face_dx=0):
    fx = cx + face_dx
    eye_y = cy - ry * 0.06
    eye_dx = rx * 0.37
    a, b = rx * 0.175, ry * 0.115
    # blush first (under eyes/mouth)
    with c.blend():
        for side in (-1, 1):
            bx, by = fx + side * rx * 0.60, cy + ry * 0.20
            c.poly(ellipse_pts(bx, by, rx * 0.165, ry * 0.085, deg=side * -8),
                   fill=BLUSH)
    for side in (-1, 1):
        ex = fx + side * eye_dx
        mode = eyes
        if eyes == "wink":
            mode = "angry" if side < 0 else "closed_down"
        if mode == "angry":
            _eye_almond(c, ex, eye_y, a, b, side, look)
        elif mode == "half":
            _eye_almond(c, ex, eye_y, a, b, side, (look[0], look[1] + b * 0.35),
                        lid=0.05)
        elif mode == "tired":
            _eye_almond(c, ex, eye_y, a, b * 0.92, side,
                        (look[0], look[1] + b * 0.30), lid=0.18)
        elif mode == "sparkle":
            _eye_almond(c, ex, eye_y, a * 1.05, b * 1.25, side, look)
            c.poly(sparkle_pts(ex + a * 0.34, eye_y - b * 0.55, a * 0.30),
                   fill=WHITE)
        elif mode in ("closed_down", "closed_up"):
            bow = ry * 0.10 if mode == "closed_down" else -ry * 0.13
            pts = quad((ex - a * 0.95, eye_y - bow * 0.4),
                       (ex, eye_y + bow),
                       (ex + a * 0.95, eye_y - bow * 0.4))
            c.line(pts, OUTLINE, rx * 0.045)
            # little lash tick at the outer corner
            c.line([(ex + side * a * 0.95, eye_y - bow * 0.4),
                    (ex + side * a * 1.18, eye_y - bow * 0.4 - ry * 0.05)],
                   OUTLINE, rx * 0.04)
        # fierce brow, slanting down toward the nose
        if mode in ("angry", "half", "tired", "sparkle"):
            brow_y = eye_y - b - ry * 0.085
            c.line([(ex + side * a * 1.05, brow_y - ry * 0.055),
                    (ex - side * a * 0.92, brow_y + ry * 0.075)],
                   OUTLINE, rx * 0.05)
        if bags or mode == "tired":
            bag = quad((ex - a * 0.8, eye_y + b * 1.25),
                       (ex, eye_y + b * 1.75),
                       (ex + a * 0.8, eye_y + b * 1.25))
            c.line(bag, (150, 108, 205, 255), rx * 0.038)
    _draw_mouth(c, fx, cy + ry * 0.34, rx, ry, mouth)


def _draw_mouth(c, mx, my, rx, ry, mouth):
    w = rx * 0.045
    if mouth == "w":
        for side in (-1, 1):
            pts = quad((mx + side * rx * 0.13, my - ry * 0.02),
                       (mx + side * rx * 0.065, my + ry * 0.075),
                       (mx, my - ry * 0.01))
            c.line(pts, OUTLINE, w)
    elif mouth == "fang":
        pts = quad((mx - rx * 0.14, my - ry * 0.03),
                   (mx + rx * 0.02, my + ry * 0.07),
                   (mx + rx * 0.16, my - ry * 0.055))
        c.line(pts, OUTLINE, w)
        fang = [(mx + rx * 0.055, my + ry * 0.028),
                (mx + rx * 0.135, my - ry * 0.012),
                (mx + rx * 0.085, my + ry * 0.115)]
        c.poly(fang, fill=WHITE, outline=OUTLINE, width=w * 0.75)
    elif mouth == "yawn":
        c.ellipse([mx - rx * 0.13, my - ry * 0.10, mx + rx * 0.13, my + ry * 0.16],
                  fill=(122, 46, 79, 255), outline=OUTLINE, width=w)
        c.pieslice([mx - rx * 0.115, my - ry * 0.02, mx + rx * 0.115, my + ry * 0.155],
                   15, 165, fill=PINK)
    elif mouth == "open_smile":
        pts = ellipse_pts(mx, my - ry * 0.03, rx * 0.17, ry * 0.15,
                          a0=8, a1=172)
        c.poly(pts, fill=(122, 46, 79, 255), outline=OUTLINE, width=w)
        tongue = ellipse_pts(mx, my + ry * 0.045, rx * 0.105, ry * 0.075,
                             a0=0, a1=180)
        c.poly(tongue, fill=PINK)
        fang = [(mx - rx * 0.145, my - ry * 0.015),
                (mx - rx * 0.06, my - ry * 0.03),
                (mx - rx * 0.105, my + ry * 0.075)]
        c.poly(fang, fill=WHITE, outline=OUTLINE, width=w * 0.7)
    elif mouth == "o":
        c.circle(mx, my, rx * 0.055, fill=(122, 46, 79, 255),
                 outline=OUTLINE, width=w * 0.8)
    elif mouth == "flat":
        pts = [(mx - rx * 0.11, my), (mx - rx * 0.04, my + ry * 0.03),
               (mx + rx * 0.04, my - ry * 0.03), (mx + rx * 0.11, my)]
        c.line(pts, OUTLINE, w)
    elif mouth == "eat":
        c.ellipse([mx - rx * 0.115, my - ry * 0.075, mx + rx * 0.115, my + ry * 0.13],
                  fill=(122, 46, 79, 255), outline=OUTLINE, width=w)
        c.pieslice([mx - rx * 0.10, my, mx + rx * 0.10, my + ry * 0.125],
                   10, 170, fill=PINK)
        fang = [(mx + rx * 0.03, my - ry * 0.06),
                (mx + rx * 0.10, my - ry * 0.045),
                (mx + rx * 0.06, my + ry * 0.035)]
        c.poly(fang, fill=WHITE, outline=OUTLINE, width=w * 0.7)


# ---------------------------------------------------------------- props
def sparkle(c, x, y, r, fill=MUSTARD, outline=OUTLINE):
    c.poly(sparkle_pts(x, y, r), fill=fill,
           outline=outline, width=max(3, r * 0.14) if outline else 1)


def heart(c, x, y, s, fill=PINK):
    c.poly(heart_pts(x, y, s), fill=fill, outline=OUTLINE, width=max(4, s * 0.14))


def steam(c, x, y, s=1.0, color=(168, 196, 235, 255)):
    for dx in (-26, 22):
        pts = cubic((x + dx * s, y), (x + (dx - 20) * s, y - 34 * s),
                    (x + (dx + 20) * s, y - 58 * s), (x + dx * s, y - 92 * s))
        c.line(pts, color, 11 * s)


def motion_lines(c, x, y, s=1.0, side=-1, color=DEEP):
    for i, dy in enumerate((-46, 0, 46)):
        ln = (86 - abs(i - 1) * 22) * s
        c.line([(x, y + dy * s), (x + side * ln, y + dy * s)], color, 13 * s)


def prop_sleep_cap(c, cx, cy, rx, ry):
    """Floppy night cap tilted to the left, pompom at the tip."""
    brim_y = cy - ry * 0.72
    cone = (quad((cx + rx * 0.52, brim_y - ry * 0.06),
                 (cx + rx * 0.10, cy - ry * 1.42),
                 (cx - rx * 0.98, cy - ry * 1.22)) +
            quad((cx - rx * 0.98, cy - ry * 1.22),
                 (cx - rx * 0.62, cy - ry * 0.98),
                 (cx - rx * 0.60, brim_y))[1:])
    c.poly(cone, fill=DEEP, outline=OUTLINE, width=rx * 0.04)
    for sx, sy, sr in ((-0.30, -1.08, 0.075), (0.08, -0.94, 0.06), (-0.66, -1.14, 0.055)):
        sparkle(c, cx + rx * sx, cy + ry * sy, rx * sr, fill=MUSTARD, outline=None)
    # brim band
    band = rrect_pts(cx - rx * 0.03, brim_y, rx * 1.20, ry * 0.24, ry * 0.12, deg=-7)
    c.poly(band, fill=(240, 232, 255, 255), outline=OUTLINE, width=rx * 0.04)
    c.circle(cx - rx * 1.00, cy - ry * 1.20, rx * 0.15,
             fill=(240, 232, 255, 255), outline=OUTLINE, width=rx * 0.038)


def prop_open_book(c, cx, cy, w, cover=TEAL_DARK):
    h = w * 0.62
    # cover peeking out behind pages
    for side in (-1, 1):
        pts = [(cx, cy - h * 0.42),
               (cx + side * w * 0.52, cy - h * 0.34),
               (cx + side * w * 0.52, cy + h * 0.44),
               (cx, cy + h * 0.54)]
        c.poly(pts, fill=cover, outline=OUTLINE, width=w * 0.028)
    for side in (-1, 1):
        top = quad((cx, cy - h * 0.40),
                   (cx + side * w * 0.26, cy - h * 0.50),
                   (cx + side * w * 0.475, cy - h * 0.33))
        bottom = quad((cx + side * w * 0.475, cy + h * 0.40),
                      (cx + side * w * 0.26, cy + h * 0.30),
                      (cx, cy + h * 0.50))
        page = top + [(cx + side * w * 0.475, cy + h * 0.40)] + bottom[1:]
        c.poly(page, fill=CREAM, outline=OUTLINE, width=w * 0.022)
        for i in range(3):  # text lines
            ly = cy - h * 0.18 + i * h * 0.20
            ln = quad((cx + side * w * 0.09, ly),
                      (cx + side * w * 0.27, ly - h * 0.045),
                      (cx + side * w * (0.40 - (i % 2) * 0.07), ly + h * 0.015))
            c.line(ln, INK_SOFT, w * 0.020)
    c.line([(cx, cy - h * 0.40), (cx, cy + h * 0.50)], OUTLINE, w * 0.024)
    # bookmark ribbon
    rib = [(cx + w * 0.16, cy + h * 0.34), (cx + w * 0.24, cy + h * 0.32),
           (cx + w * 0.24, cy + h * 0.66), (cx + w * 0.20, cy + h * 0.58),
           (cx + w * 0.16, cy + h * 0.66)]
    c.poly(rib, fill=CORAL, outline=OUTLINE, width=w * 0.018)


def prop_bowl(c, cx, cy, w):
    """Rice bowl; cy is the rim centre."""
    # rice mound
    for dx, dy, r in ((-0.30, -0.02, 0.20), (0.0, -0.10, 0.24), (0.30, -0.02, 0.20)):
        c.circle(cx + dx * w, cy + dy * w, r * w, fill=WHITE,
                 outline=OUTLINE, width=w * 0.024)
    c.ellipse([cx - w * 0.46, cy - w * 0.13, cx + w * 0.46, cy + w * 0.13],
              fill=WHITE)
    # a little egg / topping
    c.circle(cx - w * 0.10, cy - w * 0.16, w * 0.085, fill=MUSTARD,
             outline=OUTLINE, width=w * 0.018)
    sparkle(c, cx + w * 0.22, cy - w * 0.14, w * 0.045, fill=TEAL, outline=None)
    # bowl body
    body = ellipse_pts(cx, cy, w * 0.50, w * 0.40, a0=0, a1=180)
    c.poly(body, fill=CORAL, outline=OUTLINE, width=w * 0.028)
    stripe = ellipse_pts(cx, cy + w * 0.02, w * 0.455, w * 0.345, a0=18, a1=162)
    c.line(stripe, CREAM, w * 0.045)
    sparkle(c, cx, cy + w * 0.20, w * 0.07, fill=CREAM, outline=None)
    # rim + foot
    c.ellipse([cx - w * 0.50, cy - w * 0.075, cx + w * 0.50, cy + w * 0.075],
              fill=CORAL_DARK, outline=OUTLINE, width=w * 0.024)
    foot = [(cx - w * 0.20, cy + w * 0.385), (cx + w * 0.20, cy + w * 0.385),
            (cx + w * 0.16, cy + w * 0.47), (cx - w * 0.16, cy + w * 0.47)]
    c.poly(foot, fill=CORAL_DARK, outline=OUTLINE, width=w * 0.022)


def prop_laptop(c, cx, cy, w, mode="code"):
    """Laptop seen from the front; cy is the screen centre."""
    sw, sh = w, w * 0.68
    c.rrect([cx - sw / 2, cy - sh / 2, cx + sw / 2, cy + sh / 2], w * 0.055,
            fill=SCREEN_EDGE, outline=OUTLINE, width=w * 0.028)
    ix, iy = sw * 0.055, sh * 0.07
    c.rrect([cx - sw / 2 + ix, cy - sh / 2 + iy, cx + sw / 2 - ix, cy + sh / 2 - iy],
            w * 0.035, fill=SCREEN)
    inner_w = sw - 2 * ix
    if mode == "code":
        rows = [(0.34, MINT, 0.00), (0.52, PINK, 0.10), (0.40, MUSTARD, 0.10),
                (0.58, (150, 200, 255, 255), 0.20), (0.30, MINT, 0.10),
                (0.46, CREAM, 0.00)]
        for i, (frac, col, indent) in enumerate(rows):
            ly = cy - sh * 0.32 + i * sh * 0.125
            x0 = cx - inner_w * 0.42 + indent * inner_w
            c.line([(x0, ly), (x0 + frac * inner_w * 0.78, ly)], col, w * 0.038)
        c.text((cx + inner_w * 0.33, cy + sh * 0.30), "</>", w * 0.13, MINT)
    elif mode == "study":
        # document page + chart bars
        c.rrect([cx - inner_w * 0.42, cy - sh * 0.34, cx - inner_w * 0.02,
                 cy + sh * 0.34], w * 0.02, fill=CREAM)
        for i in range(4):
            ly = cy - sh * 0.20 + i * sh * 0.15
            c.line([(cx - inner_w * 0.36, ly),
                    (cx - inner_w * (0.10 + (i % 2) * 0.06), ly)],
                   INK_SOFT, w * 0.030)
        for i, bh in enumerate((0.22, 0.38, 0.30, 0.50)):
            bx = cx + inner_w * (0.10 + i * 0.095)
            c.rrect([bx, cy + sh * 0.34 - bh * sh, bx + inner_w * 0.062,
                     cy + sh * 0.34], w * 0.012,
                    fill=[TEAL, MUSTARD, PINK, MINT][i])
    # base / keyboard deck
    by = cy + sh / 2
    deck = [(cx - sw * 0.46, by), (cx + sw * 0.46, by),
            (cx + sw * 0.56, by + w * 0.13), (cx - sw * 0.56, by + w * 0.13)]
    c.poly(deck, fill=(150, 128, 205, 255), outline=OUTLINE, width=w * 0.026)
    c.line([(cx - sw * 0.30, by + w * 0.065), (cx + sw * 0.30, by + w * 0.065)],
           DEEP_DARK, w * 0.030)


def prop_controller(c, cx, cy, w):
    h = w * 0.52
    for side in (-1, 1):  # grips
        grip = ellipse_pts(cx + side * w * 0.40, cy + h * 0.34,
                           w * 0.17, h * 0.42, deg=side * 32)
        c.poly(grip, fill=DEEP, outline=OUTLINE, width=w * 0.026)
    c.rrect([cx - w * 0.50, cy - h * 0.52, cx + w * 0.50, cy + h * 0.52],
            h * 0.52, fill=DEEP, outline=OUTLINE, width=w * 0.028)
    # D-pad
    dx, dy, s = cx - w * 0.31, cy - h * 0.10, w * 0.075
    plus = [(dx - s * 0.38, dy - s), (dx + s * 0.38, dy - s),
            (dx + s * 0.38, dy - s * 0.38), (dx + s, dy - s * 0.38),
            (dx + s, dy + s * 0.38), (dx + s * 0.38, dy + s * 0.38),
            (dx + s * 0.38, dy + s), (dx - s * 0.38, dy + s),
            (dx - s * 0.38, dy + s * 0.38), (dx - s, dy + s * 0.38),
            (dx - s, dy - s * 0.38), (dx - s * 0.38, dy - s * 0.38)]
    c.poly(plus, fill=(52, 32, 86, 255), outline=OUTLINE, width=w * 0.016)
    # action buttons
    bx, by = cx + w * 0.32, cy - h * 0.12
    for (ox, oy), col in zip([(0, -1), (1, 0), (0, 1), (-1, 0)],
                             [MUSTARD, CORAL, MINT, (150, 200, 255, 255)]):
        c.circle(bx + ox * w * 0.085, by + oy * w * 0.085, w * 0.052,
                 fill=col, outline=OUTLINE, width=w * 0.016)
    # joysticks
    for side in (-1, 1):
        jx, jy = cx + side * w * 0.14, cy + h * 0.24
        c.circle(jx, jy, w * 0.075, fill=(52, 32, 86, 255),
                 outline=OUTLINE, width=w * 0.016)
        c.circle(jx - w * 0.02, jy - w * 0.02, w * 0.028, fill=(120, 95, 175, 255))
    sparkle(c, cx, cy - h * 0.24, w * 0.045, fill=MUSTARD, outline=None)


def prop_lamp(c, x, base_y, h):
    """Desk lamp; shade tips toward +x (over the character)."""
    top_y = base_y - h
    with c.blend():  # warm glow
        c.circle(x + h * 0.19, top_y + h * 0.16, h * 0.30,
                 fill=(255, 214, 110, 70))
    c.line([(x, base_y - h * 0.04), (x + h * 0.05, top_y + h * 0.30)],
           OUTLINE, h * 0.075)
    c.line([(x, base_y - h * 0.04), (x + h * 0.05, top_y + h * 0.30)],
           TEAL_DARK, h * 0.045)
    c.line([(x + h * 0.05, top_y + h * 0.30), (x + h * 0.16, top_y + h * 0.10)],
           OUTLINE, h * 0.070)
    c.line([(x + h * 0.05, top_y + h * 0.30), (x + h * 0.16, top_y + h * 0.10)],
           TEAL_DARK, h * 0.042)
    c.circle(x + h * 0.05, top_y + h * 0.30, h * 0.045, fill=MUSTARD,
             outline=OUTLINE, width=h * 0.02)
    # shade: trapezoid tilted toward the desk
    sx, sy = x + h * 0.19, top_y + h * 0.13
    shade = rot_pts([(sx - h * 0.13, sy - h * 0.16), (sx + h * 0.13, sy - h * 0.16),
                     (sx + h * 0.24, sy + h * 0.16), (sx - h * 0.24, sy + h * 0.16)],
                    sx, sy, 14)
    c.poly(shade, fill=MUSTARD, outline=OUTLINE, width=h * 0.028)
    bulb = rot_pts([(sx, sy + h * 0.16)], sx, sy, 14)[0]
    c.circle(bulb[0], bulb[1], h * 0.055, fill=(255, 240, 190, 255),
             outline=OUTLINE, width=h * 0.018)
    c.ellipse([x - h * 0.17, base_y - h * 0.055, x + h * 0.17, base_y + h * 0.035],
              fill=TEAL_DARK, outline=OUTLINE, width=h * 0.026)


def prop_book_stack(c, cx, base_y, w):
    books = [(w, w * 0.30, TEAL, -3), (w * 0.88, w * 0.28, CORAL, 2),
             (w * 0.76, w * 0.26, MUSTARD, -2)]
    y = base_y
    for bw, bh, col, deg in books:
        cy = y - bh / 2
        c.poly(rrect_pts(cx, cy, bw, bh, bh * 0.22, deg=deg),
               fill=col, outline=OUTLINE, width=w * 0.030)
        pages = rrect_pts(cx + bw * 0.06, cy, bw * 0.80, bh * 0.52, bh * 0.18, deg=deg)
        c.poly(pages, fill=CREAM)
        spine = rot_pts([(cx - bw * 0.36, cy - bh * 0.5),
                         (cx - bw * 0.36, cy + bh * 0.5)], cx, cy, deg)
        c.line(spine, OUTLINE, w * 0.022)
        y -= bh * 0.96


def prop_coffee(c, cx, cy, w):
    """Mug; cy is the centre."""
    h = w * 1.05
    c.arc([cx + w * 0.30, cy - h * 0.28, cx + w * 0.78, cy + h * 0.28],
          -80, 80, OUTLINE, w * 0.16)
    c.arc([cx + w * 0.30, cy - h * 0.28, cx + w * 0.78, cy + h * 0.28],
          -80, 80, CORAL, w * 0.095)
    c.rrect([cx - w * 0.42, cy - h * 0.5, cx + w * 0.42, cy + h * 0.5],
            w * 0.14, fill=CORAL, outline=OUTLINE, width=w * 0.05)
    c.ellipse([cx - w * 0.42, cy - h * 0.62, cx + w * 0.42, cy - h * 0.38],
              fill=BROWN, outline=OUTLINE, width=w * 0.045)
    c.ellipse([cx - w * 0.20, cy - h * 0.565, cx + w * 0.05, cy - h * 0.47],
              fill=(170, 122, 82, 255))
    sparkle(c, cx, cy + h * 0.08, w * 0.17, fill=CREAM, outline=None)
    steam(c, cx, cy - h * 0.66, s=w / 150)


def prop_moon(c, cx, cy, r):
    c.poly(crescent_pts(cx, cy, r), fill=MUSTARD, outline=OUTLINE,
           width=max(5, r * 0.09))
    sparkle(c, cx + r * 0.95, cy - r * 0.55, r * 0.30, fill=MUSTARD)
    sparkle(c, cx + r * 0.55, cy + r * 0.75, r * 0.20, fill=DEEP)


def prop_pillow(c, cx, cy, w, h):
    c.rrect([cx - w / 2, cy - h / 2, cx + w / 2, cy + h / 2], h * 0.42,
            fill=(240, 232, 255, 255), outline=OUTLINE, width=h * 0.05)
    # dashed stitching
    inset = h * 0.16
    x0, x1 = cx - w / 2 + inset, cx + w / 2 - inset
    y0, y1 = cy - h / 2 + inset, cy + h / 2 - inset
    dash, gap = 26, 18
    x = x0
    while x < x1:
        for yy in (y0, y1):
            c.line([(x, yy), (min(x + dash, x1), yy)], (190, 165, 230, 255), 6)
        x += dash + gap
    y = y0
    while y < y1:
        for xx in (x0, x1):
            c.line([(xx, y), (xx, min(y + dash, y1))], (190, 165, 230, 255), 6)
        y += dash + gap


def prop_blanket(c, cx, top_y, w, h):
    top = []
    for i in range(25):
        t = i / 24
        x = cx - w / 2 + w * t
        y = top_y + math.sin(t * math.pi) * -h * 0.16 + math.sin(t * math.pi * 3) * h * 0.03
        top.append((x, y))
    pts = top + [(cx + w / 2, top_y + h * 0.72)]
    pts += ellipse_pts(cx + w / 2 - h * 0.28, top_y + h * 0.72, h * 0.28, h * 0.28,
                       a0=0, a1=90)[1:]
    pts += [(cx - w / 2 + h * 0.28, top_y + h)]
    pts += ellipse_pts(cx - w / 2 + h * 0.28, top_y + h * 0.72, h * 0.28, h * 0.28,
                       a0=90, a1=180)[1:]
    c.poly(pts, fill=DEEP, outline=OUTLINE, width=w * 0.022)
    fold = [(x, y + h * 0.20) for x, y in top[2:-2]]
    c.line(fold, DEEP_DARK, w * 0.018)
    for dx, dy, r, col in ((-0.34, 0.52, 0.045, MUSTARD), (-0.08, 0.68, 0.035, CREAM),
                           (0.20, 0.50, 0.05, MUSTARD), (0.38, 0.72, 0.035, CREAM),
                           (0.02, 0.38, 0.03, CREAM)):
        sparkle(c, cx + dx * w, top_y + dy * h, r * w, fill=col, outline=None)


def prop_notebook(c, cx, cy, w, deg=-6):
    h = w * 0.78
    c.poly(rrect_pts(cx, cy, w, h, w * 0.045, deg=deg),
           fill=WHITE, outline=OUTLINE, width=w * 0.026)
    # spiral rings along the top edge
    for i in range(6):
        lx = cx - w * 0.38 + i * w * 0.152
        ring = rot_pts([(lx, cy - h * 0.47)], cx, cy, deg)[0]
        c.circle(ring[0], ring[1], w * 0.032, fill=None,
                 outline=(150, 160, 190, 255), width=w * 0.018)
    # ruled lines + red margin
    for i in range(4):
        ly = cy - h * 0.26 + i * h * 0.19
        seg = rot_pts([(cx - w * 0.36, ly),
                       (cx + w * (0.36 - (i % 2) * 0.14), ly)], cx, cy, deg)
        c.line(seg, (178, 196, 235, 255), w * 0.020)
    margin = rot_pts([(cx - w * 0.40, cy - h * 0.42),
                      (cx - w * 0.40, cy + h * 0.42)], cx, cy, deg)
    c.line(margin, (244, 160, 170, 255), w * 0.018)
    # writing squiggle + big check
    squig = []
    for i in range(13):
        t = i / 12
        squig.append((cx - w * 0.30 + t * w * 0.44,
                      cy - h * 0.26 + math.sin(t * math.pi * 5) * h * 0.035))
    c.line(rot_pts(squig, cx, cy, deg), INK_SOFT, w * 0.022)
    check = rot_pts([(cx + w * 0.16, cy + h * 0.16),
                     (cx + w * 0.26, cy + h * 0.30),
                     (cx + w * 0.42, cy - h * 0.02)], cx, cy, deg)
    c.line(check, TEAL_DARK, w * 0.045)


def prop_pencil(c, x, y, length, deg):
    """Pencil pointing down-left toward (x, y) tip; deg = shaft direction."""
    a = math.radians(deg)
    ux, uy = math.cos(a), math.sin(a)       # from tip toward eraser
    px, py = -uy, ux
    w = length * 0.13
    tip_end = (x + ux * length * 0.20, y + uy * length * 0.20)
    body_end = (x + ux * length * 0.86, y + uy * length * 0.86)
    eraser_end = (x + ux * length, y + uy * length)
    wood = [(x, y),
            (tip_end[0] + px * w / 2, tip_end[1] + py * w / 2),
            (tip_end[0] - px * w / 2, tip_end[1] - py * w / 2)]
    c.poly(wood, fill=(245, 214, 165, 255), outline=OUTLINE, width=w * 0.14)
    lead = [(x, y),
            (x + ux * length * 0.075 + px * w * 0.20,
             y + uy * length * 0.075 + py * w * 0.20),
            (x + ux * length * 0.075 - px * w * 0.20,
             y + uy * length * 0.075 - py * w * 0.20)]
    c.poly(lead, fill=PUPIL)
    shaft = [(tip_end[0] + px * w / 2, tip_end[1] + py * w / 2),
             (body_end[0] + px * w / 2, body_end[1] + py * w / 2),
             (body_end[0] - px * w / 2, body_end[1] - py * w / 2),
             (tip_end[0] - px * w / 2, tip_end[1] - py * w / 2)]
    c.poly(shaft, fill=MUSTARD, outline=OUTLINE, width=w * 0.14)
    c.line([(tip_end[0], tip_end[1]), (body_end[0], body_end[1])],
           (222, 158, 40, 255), w * 0.22)
    ferrule = [(body_end[0] + px * w / 2, body_end[1] + py * w / 2),
               (body_end[0] + ux * length * 0.05 + px * w / 2,
                body_end[1] + uy * length * 0.05 + py * w / 2),
               (body_end[0] + ux * length * 0.05 - px * w / 2,
                body_end[1] + uy * length * 0.05 - py * w / 2),
               (body_end[0] - px * w / 2, body_end[1] - py * w / 2)]
    c.poly(ferrule, fill=(190, 196, 214, 255), outline=OUTLINE, width=w * 0.12)
    eraser = [(body_end[0] + ux * length * 0.05 + px * w / 2,
               body_end[1] + uy * length * 0.05 + py * w / 2),
              (eraser_end[0] + px * w * 0.42, eraser_end[1] + py * w * 0.42),
              (eraser_end[0] - px * w * 0.42, eraser_end[1] - py * w * 0.42),
              (body_end[0] + ux * length * 0.05 - px * w / 2,
               body_end[1] + uy * length * 0.05 - py * w / 2)]
    c.poly(eraser, fill=PINK, outline=OUTLINE, width=w * 0.12)
    return eraser_end


def prop_skateboard(c, cx, cy, w):
    """Deck centred at (cx, cy); wheels below."""
    hw = w / 2
    deck_top = []
    for i in range(25):
        t = i / 24
        x = cx - hw + w * t
        lift = (abs(t - 0.5) * 2) ** 6 * w * 0.055
        deck_top.append((x, cy - lift))
    deck = deck_top + [(x, y + w * 0.045) for x, y in reversed(deck_top)]
    c.poly(deck, fill=CORAL, outline=OUTLINE, width=w * 0.020)
    grip = [(x, y + w * 0.012) for x, y in deck_top[2:-2]]
    c.line(grip, (52, 32, 86, 255), w * 0.020)
    stripe = [(x, y + w * 0.034) for x, y in deck_top[3:-3]]
    c.line(stripe, MUSTARD, w * 0.014)
    for side in (-1, 1):
        wx = cx + side * w * 0.32
        c.rrect([wx - w * 0.035, cy + w * 0.040, wx + w * 0.035, cy + w * 0.085],
                w * 0.012, fill=(150, 156, 175, 255), outline=OUTLINE,
                width=w * 0.012)
        c.circle(wx, cy + w * 0.125, w * 0.052, fill=CREAM,
                 outline=OUTLINE, width=w * 0.016)
        c.circle(wx, cy + w * 0.125, w * 0.020, fill=TEAL_DARK)


# ---------------------------------------------------------------- scenes
def icon_canvas():
    return Canvas(1024, 1024)


def music_note(c, x, y, s=1.0, color=DEEP):
    c.poly(ellipse_pts(x, y, 26 * s, 19 * s, deg=-18), fill=color,
           outline=OUTLINE, width=5 * s)
    c.line([(x + 23 * s, y - 6 * s), (x + 23 * s, y - 78 * s)], color, 10 * s)
    flag = quad((x + 23 * s, y - 78 * s), (x + 62 * s, y - 66 * s),
                (x + 56 * s, y - 30 * s))
    flag += quad((x + 56 * s, y - 30 * s), (x + 44 * s, y - 52 * s),
                 (x + 23 * s, y - 56 * s))[1:]
    c.poly(flag, fill=color, outline=OUTLINE, width=4 * s)


def scene_sleepy():
    c = icon_canvas()
    cx, cy, rx, ry = 512, 475, 242, 228
    draw_tail(c, cx, cy, rx, ry)
    draw_body(c, cx, cy, rx, ry, spikes=False)
    draw_feet(c, cx, cy, rx, ry)
    draw_face(c, cx, cy, rx, ry, eyes="half", mouth="yawn", look=(0, 6))
    prop_sleep_cap(c, cx, cy, rx, ry)
    # paw rubbing one eye, other arm drooping
    draw_arm(c, cx - rx * 0.84, cy + ry * 0.46, -78, 104, 74)
    draw_arm(c, cx + rx * 0.84, cy + ry * 0.38, 58, 118, 74)
    for x, y, s in ((726, 336, 50), (786, 264, 68), (842, 186, 86)):
        c.text((x, y), "Z", s, DEEP, stroke=3, stroke_fill=OUTLINE)
    sparkle(c, 268, 300, 26, fill=DEEP)
    return c.finish()


def scene_reading():
    c = icon_canvas()
    cx, cy, rx, ry = 512, 448, 242, 228
    draw_tail(c, cx, cy, rx, ry)
    draw_body(c, cx, cy, rx, ry)
    draw_face(c, cx, cy, rx, ry, eyes="angry", mouth="w", look=(0, 12))
    prop_open_book(c, cx, 680, 448)
    draw_paw(c, cx - 210, 698, 42)
    draw_paw(c, cx + 210, 698, 42)
    sparkle(c, 252, 262, 28, fill=MUSTARD)
    sparkle(c, 772, 300, 22, fill=DEEP)
    return c.finish()


def scene_eating():
    c = icon_canvas()
    cx, cy, rx, ry = 512, 432, 242, 228
    draw_tail(c, cx, cy, rx, ry)
    draw_body(c, cx, cy, rx, ry)
    draw_face(c, cx, cy, rx, ry, eyes="sparkle", mouth="eat", look=(10, 10))
    prop_bowl(c, cx, 672, 424)
    steam(c, 330, 596, s=0.9, color=(110, 165, 228, 255))
    steam(c, 700, 590, s=0.8, color=(110, 165, 228, 255))
    # chopsticks lifting a bite toward the mouth
    for off in (-11, 11):
        c.line([(566 + off * 0.4, 514 + off), (718, 618 + off)], BROWN, 11)
    c.circle(560, 508, 27, fill=WHITE, outline=OUTLINE, width=7)
    c.circle(551, 499, 8, fill=(240, 232, 255, 255))
    draw_paw(c, cx - 198, 696, 42)
    draw_paw(c, 672, 596, 40)
    heart(c, 268, 300, 34)
    sparkle(c, 768, 272, 26, fill=MUSTARD)
    return c.finish()


def scene_laptop_icon():
    c = icon_canvas()
    cx, cy, rx, ry = 512, 428, 242, 228
    draw_tail(c, cx, cy, rx, ry)
    draw_body(c, cx, cy, rx, ry)
    draw_face(c, cx, cy, rx, ry, eyes="angry", mouth="fang", look=(0, 12))
    prop_laptop(c, cx, 656, 428, mode="study")
    draw_paw(c, cx - 208, 792, 40)
    draw_paw(c, cx + 208, 792, 40)
    sparkle(c, 256, 268, 26, fill=TEAL)
    sparkle(c, 770, 300, 30, fill=MUSTARD)
    return c.finish()


def scene_fun():
    c = icon_canvas()
    cx, cy, rx, ry = 512, 445, 242, 228
    draw_tail(c, cx, cy, rx, ry, lift=0.25)
    draw_body(c, cx, cy, rx, ry)
    draw_face(c, cx, cy, rx, ry, eyes="sparkle", mouth="open_smile", look=(0, 8))
    prop_controller(c, cx, 682, 484)
    draw_paw(c, cx - 234, 668, 42)
    draw_paw(c, cx + 234, 668, 42)
    music_note(c, 742, 322, 1.0)
    sparkle(c, 262, 282, 30, fill=MUSTARD)
    heart(c, 292, 392, 26)
    return c.finish()


def scene_library():
    c = icon_canvas()
    cx, cy, rx, ry = 556, 442, 222, 212
    prop_lamp(c, 258, 836, 448)
    prop_book_stack(c, 752, 848, 200)
    draw_body(c, cx, cy, rx, ry)
    draw_face(c, cx, cy, rx, ry, eyes="angry", mouth="w", look=(0, 12))
    prop_open_book(c, cx - 16, 694, 400, cover=DEEP)
    draw_paw(c, cx - 194, 710, 40)
    draw_paw(c, cx + 164, 710, 40)
    sparkle(c, 742, 262, 26, fill=MUSTARD)
    return c.finish()


def scene_bedtime():
    c = icon_canvas()
    cx, cy, rx, ry = 512, 452, 236, 222
    prop_pillow(c, cx, 462, 636, 368)
    draw_body(c, cx, cy, rx, ry, spikes=False)
    draw_face(c, cx, cy, rx, ry, eyes="closed_down", mouth="w")
    prop_blanket(c, cx, 632, 556, 212)
    draw_paw(c, cx - 196, 664, 40)
    draw_paw(c, cx + 196, 664, 40)
    prop_moon(c, 762, 232, 66)
    sparkle(c, 262, 238, 26, fill=DEEP)
    return c.finish()


def scene_allnight():
    c = icon_canvas()
    cx, cy, rx, ry = 472, 434, 236, 222
    draw_body(c, cx, cy, rx, ry)
    draw_face(c, cx, cy, rx, ry, eyes="tired", mouth="flat", look=(0, 10),
              bags=True)
    prop_laptop(c, 452, 664, 416, mode="code")
    draw_paw(c, 452 - 202, 798, 38)
    prop_coffee(c, 736, 738, 142)
    draw_paw(c, 452 + 202, 798, 38)
    prop_moon(c, 226, 262, 50)
    sparkle(c, 770, 300, 26, fill=DEEP)
    sparkle(c, 716, 392, 18, fill=MUSTARD)
    return c.finish()


def scene_pet_idle():
    c = Canvas(800, 800)
    cx, cy, rx, ry = 382, 408, 252, 242
    draw_tail(c, cx, cy, rx, ry)
    draw_body(c, cx, cy, rx, ry)
    draw_feet(c, cx, cy, rx, ry)
    draw_arm(c, cx - rx * 0.86, cy + ry * 0.30, 122, 128, 80)
    draw_arm(c, cx + rx * 0.86, cy + ry * 0.30, 58, 128, 80)
    draw_face(c, cx, cy, rx, ry, eyes="wink", mouth="fang")
    sparkle(c, 668, 178, 34, fill=DEEP)
    sparkle(c, 120, 250, 22, fill=MUSTARD)
    return c.finish()


def scene_pet_happy():
    c = Canvas(800, 800)
    cx, cy, rx, ry = 400, 432, 248, 238
    draw_tail(c, cx, cy, rx, ry, lift=0.35)
    draw_body(c, cx, cy, rx, ry)
    draw_feet(c, cx, cy, rx, ry, spread=0.48)
    draw_arm(c, cx - rx * 0.84, cy + ry * 0.16, -128, 152, 82)
    draw_arm(c, cx + rx * 0.84, cy + ry * 0.16, -52, 152, 82)
    draw_face(c, cx, cy, rx, ry, eyes="closed_up", mouth="open_smile")
    heart(c, 132, 196, 42)
    heart(c, 676, 168, 34)
    sparkle(c, 196, 104, 28, fill=MUSTARD)
    sparkle(c, 618, 282, 24, fill=TEAL)
    sparkle(c, 128, 330, 20, fill=DEEP)
    # happy bounce arcs under the feet
    for fx in (cx - rx * 0.48, cx + rx * 0.48):
        c.arc([fx - 62, cy + ry * 1.02, fx + 62, cy + ry * 1.02 + 56],
              15, 165, DEEP, 11)
    return c.finish()


def scene_pet_laptop():
    c = Canvas(800, 800)
    cx, cy, rx, ry = 400, 332, 242, 228
    draw_tail(c, cx, cy, rx, ry)
    draw_body(c, cx, cy, rx, ry)
    draw_face(c, cx, cy, rx, ry, eyes="angry", mouth="fang", look=(0, 12))
    prop_laptop(c, cx, 564, 448, mode="code")
    draw_paw(c, cx - 214, 702, 42)
    draw_paw(c, cx + 214, 702, 42)
    motion_lines(c, 128, 626, s=0.8, side=-1)
    motion_lines(c, 672, 626, s=0.8, side=1)
    sparkle(c, 128, 210, 26, fill=MUSTARD)
    sparkle(c, 682, 176, 30, fill=DEEP)
    return c.finish()


def scene_pet_homework():
    c = Canvas(800, 800)
    cx, cy, rx, ry = 398, 340, 244, 230
    draw_tail(c, cx, cy, rx, ry)
    draw_body(c, cx, cy, rx, ry)
    draw_face(c, cx, cy, rx, ry, eyes="angry", mouth="w", look=(12, 12))
    prop_notebook(c, 378, 598, 430, deg=-6)
    prop_pencil(c, 505, 590, 240, deg=-52)
    draw_paw(c, 582, 502, 42)   # gripping the pencil
    draw_paw(c, 202, 626, 42)   # steadying the notebook
    sparkle(c, 128, 216, 26, fill=TEAL)
    heart(c, 684, 300, 28)
    return c.finish()


def scene_pet_skate():
    c = Canvas(1000, 700)
    cx, cy, rx, ry = 515, 288, 226, 206
    motion_lines(c, 196, 452, s=1.0, side=-1, color=(168, 140, 220, 255))
    draw_tail(c, cx, cy, rx, ry, side=-1, lift=-0.52)
    draw_body(c, cx, cy, rx, ry)
    # balance arms: one swept back-up, one reaching forward
    draw_arm(c, cx - rx * 0.82, cy + ry * 0.22, -146, 150, 76)
    draw_arm(c, cx + rx * 0.82, cy + ry * 0.22, -34, 148, 76)
    draw_face(c, cx, cy, rx, ry, eyes="angry", mouth="fang",
              look=(14, 0), face_dx=30)
    prop_skateboard(c, 515, 556, 648)
    # stubby legs down to the deck + feet planted on it
    draw_arm(c, 450, 452, 94, 88, 66)
    draw_arm(c, 590, 452, 70, 96, 66)
    for fx, deg in ((438, -6), (628, 4)):
        c.poly(ellipse_pts(fx, 544, 58, 24, deg=deg), fill=BODY_DARK,
               outline=OUTLINE, width=8)
        for t in (-18, 2):
            c.line([(fx + t, 528), (fx + t, 546)], OUTLINE, 6)
    sparkle(c, 838, 150, 30, fill=MUSTARD)
    sparkle(c, 140, 170, 24, fill=DEEP)
    heart(c, 868, 262, 28)
    return c.finish()


ASSETS = [
    ("icon_sleepy.png", "06–09 刚睡醒", scene_sleepy),
    ("icon_reading.png", "09–11 看书学习", scene_reading),
    ("icon_eating.png", "11–13 干饭", scene_eating),
    ("icon_laptop.png", "13–17 电脑学习", scene_laptop_icon),
    ("icon_fun.png", "17–19 娱乐", scene_fun),
    ("icon_library.png", "19–23 图书馆自习", scene_library),
    ("icon_bedtime.png", "23–01 准备睡觉", scene_bedtime),
    ("icon_allnight.png", "01–06 通宵改代码", scene_allnight),
    ("pet_idle.png", "桌宠 · 待机眨眼", scene_pet_idle),
    ("pet_happy.png", "桌宠 · 被戳开心", scene_pet_happy),
    ("pet_laptop.png", "桌宠 · 敲代码", scene_pet_laptop),
    ("pet_homework.png", "桌宠 · 写作业", scene_pet_homework),
    ("pet_skate.png", "滑板尼龙", scene_pet_skate),
]


def contact_sheet(images, labels):
    cols, cell_w, cell_h, pad, header = 4, 440, 492, 28, 116
    rows = 4
    sheet = Image.new("RGB", (cols * cell_w + pad * 2,
                              header + rows * cell_h + pad),
                      (243, 238, 255))
    d = ImageDraw.Draw(sheet)
    d.text((pad + 6, 26), "Nylon Ease v0.6 · 尼龙资产总览",
           font=load_font(44), fill=(66, 34, 102))
    d.text((pad + 6, 86), "透明底 · PIL 代码绘制 · 图标 1024×1024 / 桌宠 800×800 / 滑板 1000×700",
           font=load_font(24), fill=(122, 96, 160))
    # layout: 8 icons, 4 pets, then skate spanning 2 cols + palette cell
    slots = [(i % 4, i // 4, 1) for i in range(12)] + [(0, 3, 2)]
    for (img, (fname, label)), (col, row, span) in zip(
            zip(images, labels), slots):
        x = pad + col * cell_w
        y = header + row * cell_h
        w = cell_w * span - 16
        d.rounded_rectangle([x + 8, y + 8, x + w + 8, y + cell_h - 12],
                            radius=28, fill=(255, 255, 255),
                            outline=(214, 196, 242), width=3)
        thumb = img.copy()
        thumb.thumbnail((w - 48, cell_h - 108), Image.LANCZOS)
        sheet.paste(thumb, (x + 8 + (w - thumb.width) // 2,
                            y + 18 + (cell_h - 108 - thumb.height) // 2), thumb)
        d.text((x + 8 + w // 2, y + cell_h - 62), label,
               font=load_font(30), fill=(66, 34, 102), anchor="mm")
        d.text((x + 8 + w // 2, y + cell_h - 28), fname,
               font=load_font(21), fill=(140, 118, 178), anchor="mm")
    # palette cell (bottom right, spans 2 cols)
    x = pad + 2 * cell_w
    y = header + 3 * cell_h
    w = cell_w * 2 - 16
    d.rounded_rectangle([x + 8, y + 8, x + w + 8, y + cell_h - 12],
                        radius=28, fill=(255, 255, 255),
                        outline=(214, 196, 242), width=3)
    d.text((x + 44, y + 52), "配色", font=load_font(34), fill=(66, 34, 102))
    swatches = [("身体 #C9A8F5", BODY), ("角/刺/尾 #6B3FA0", DEEP),
                ("描边 #422266", OUTLINE), ("眼睛 #FFCD37", EYE_YELLOW),
                ("腮红 #F48CB6", (244, 140, 182, 255))]
    for i, (name, col) in enumerate(swatches):
        sy = y + 118 + i * 66
        d.rounded_rectangle([x + 44, sy, x + 124, sy + 46], radius=12,
                            fill=col[:3], outline=(214, 196, 242), width=2)
        d.text((x + 146, sy + 23), name, font=load_font(27),
               fill=(80, 58, 118), anchor="lm")
    return sheet


def main():
    out_dir = os.path.join(os.path.dirname(os.path.abspath(__file__)),
                           "..", "assets-src", "nylon")
    out_dir = os.path.normpath(out_dir)
    os.makedirs(out_dir, exist_ok=True)
    images, labels = [], []
    for fname, label, fn in ASSETS:
        img = fn()
        path = os.path.join(out_dir, fname)
        img.save(path)
        images.append(img)
        labels.append((fname, label))
        print(f"{fname:20s} {img.width}x{img.height}  "
              f"alpha-bbox={img.getchannel('A').getbbox()}")
    sheet = contact_sheet(images, labels)
    sheet.save(os.path.join(out_dir, "contact-sheet.png"))
    print(f"{'contact-sheet.png':20s} {sheet.width}x{sheet.height}")


if __name__ == "__main__":
    main()
