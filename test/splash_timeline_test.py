#!/usr/bin/env python3
"""Desktop check of SplashView v4 timeline math (mirrors the Java).

Parses timeline constants out of SplashView.java so the test cannot
silently drift from the shipped animation, then samples the Nylon
centre + board state every 1ms for a 360x740dp phone and asserts:
  - v4 phases in order, 2400ms total, no zipper code left,
  - wordmark letters all in by TEXT_END, fade window correct,
  - Nylon pops up below the wordmark at screen centre,
  - board slides in from off-screen right and stops under Nylon,
  - pose cross-fade + standalone board fade are complementary
    (never two full boards),
  - facing right / never mirrored, position + velocity continuity,
  - final frame exactly on the tab-bar skate spot
    (centre 52dp, h-98dp, 40dp tall) for seamless hand-over.
"""
import math
import re

SRC = "src/com/lzg/studentschedule/SplashView.java"
src = open(SRC).read()


def const(name):
    m = re.search(rf"{name}\s*=\s*([0-9.]+)f?;", src)
    assert m, name
    return float(m.group(1))


DUR = int(re.search(r"DURATION_MS\s*=\s*(\d+)", src).group(1))
TEXT_END, POP_END, BOARD_END, ABOARD_END = (
    const("TEXT_END"), const("POP_END"),
    const("BOARD_END"), const("ABOARD_END"))
FADE_START, FADE_END = const("FADE_START"), const("FADE_END")
RIDE_END, SETTLE_END = const("RIDE_END"), const("SETTLE_END")
STAGGER, LETTER_DUR = const("LETTER_STAGGER"), const("LETTER_DUR")

assert DUR == 2400, DUR
assert (TEXT_END, POP_END, BOARD_END, ABOARD_END) == (0.72, 1.18, 1.45, 1.72)
assert (FADE_START, FADE_END, RIDE_END, SETTLE_END) == (1.55, 2.05, 2.28, 2.40)
assert 9 * STAGGER + LETTER_DUR <= TEXT_END + 0.05
for gone in ("curtainPath", "drawTeeth", "drawSlider", "edgeX",
             "nylon_pet_idle", "TURN_END"):
    assert gone not in src, gone
for need in ("nylon_pet_cheer", "nylon_pet_skate", "nylon_skateboard",
             '"Nylon Ease"', "Theme.BG", "Theme.PURPLE_DEEP"):
    assert need in src, need
assert "canvas.scale(-" not in src and "scaleX = -" not in src
assert "canvas.scale(1f, scaleY)" in src

main = open("src/com/lzg/studentschedule/MainActivity.java").read()
assert "skateView.setVisibility(View.INVISIBLE)" in main
assert "skateView.setVisibility(View.VISIBLE)" in main

W, H = 360.0, 740.0
pet_h = min(150.0, min(W, H) * 0.42)
cx = W / 2
baseline = H * 0.36
home_cx, home_cy = cx, baseline + 118
board_w = 112.0
board_cy = home_cy + pet_h * 0.46
aboard_h = 132.0
aboard_cy = board_cy - aboard_h * 0.36
nav_cx, nav_cy = 20 + (W - 40) / 10, H - 98
assert nav_cx == 52.0
assert home_cy > baseline + 100 and home_cx == W / 2


def clamp01(v):
    return max(0.0, min(1.0, v))


def smoother(u):
    u = clamp01(u)
    return u ** 3 * (u * (u * 6 - 15) + 10)


def hermite(t, t0, t1, v0, v1):
    return v0 + (v1 - v0) * smoother((t - t0) / (t1 - t0))


def bump(t, t0, t1):
    if t <= t0 or t >= t1:
        return 0.0
    u = (t - t0) / (t1 - t0)
    return smoother(u * 2) if u < 0.5 else smoother(2 - u * 2)


def pop(u):
    u = clamp01(u)
    return smoother(u) + 0.18 * math.sin(u * math.pi) * (1 - u)


def state(t):
    """(x, y, drawH, boardCx|None, poseMix) in dp; None before pop."""
    pose_mix = smoother((t - 1.56) / (ABOARD_END - 1.56))
    board = None
    if POP_END <= t and pose_mix < 1:
        board = hermite(t, POP_END, BOARD_END, W + board_w * 0.6, home_cx)
    if t < TEXT_END:
        return None
    if t < POP_END:
        u = (t - TEXT_END) / (POP_END - TEXT_END)
        return (home_cx,
                home_cy + (1 - smoother(u)) * 64
                - bump(t, TEXT_END, POP_END) * 10,
                pet_h * (0.55 + 0.45 * pop(u)), board, pose_mix)
    if t < BOARD_END:
        return (home_cx,
                home_cy + bump(t, POP_END, BOARD_END) * 7,
                pet_h, board, pose_mix)
    if t < ABOARD_END:
        return (home_cx,
                hermite(t, BOARD_END, ABOARD_END, home_cy, aboard_cy)
                - bump(t, BOARD_END, ABOARD_END) * 30,
                hermite(t, BOARD_END, ABOARD_END, pet_h, aboard_h),
                board, pose_mix)
    if t < RIDE_END:
        u = clamp01((t - ABOARD_END) / (RIDE_END - ABOARD_END))
        bob = ((1 - math.cos(u * math.pi * 4)) * 0.5
               * bump(t, ABOARD_END, RIDE_END) * 1.5)
        return (hermite(t, ABOARD_END, RIDE_END, home_cx, nav_cx),
                hermite(t, ABOARD_END, RIDE_END, aboard_cy, nav_cy)
                + bob - bump(t, RIDE_END - 0.10, SETTLE_END) * 2,
                hermite(t, ABOARD_END, RIDE_END, aboard_h, 40),
                board, pose_mix)
    return (nav_cx, nav_cy - bump(t, RIDE_END - 0.10, SETTLE_END) * 2,
            40.0, board, pose_mix)


def main_check():
    states = [state(ms / 1000.0) for ms in range(0, 2401)]
    live = [(ms, s) for ms, s in enumerate(states) if s]
    assert live[0][0] == 720
    max_step = max_dv = max_speed = 0.0
    prev_v = None
    for (m0, a), (m1, b) in zip(live, live[1:]):
        step = math.hypot(b[0] - a[0], b[1] - a[1])
        max_step = max(max_step, step)
        v = ((b[0] - a[0]) * 1000, (b[1] - a[1]) * 1000)
        max_speed = max(max_speed, math.hypot(*v))
        if prev_v is not None:
            max_dv = max(max_dv, math.hypot(v[0] - prev_v[0],
                                            v[1] - prev_v[1]))
        prev_v = v
        assert 0.0 <= b[4] <= 1.0
    assert max_step < 2.5, max_step
    assert max_dv < 20.0, max_dv

    assert state(POP_END + 0.001)[3] > W
    assert abs(state(BOARD_END)[3] - home_cx) < 0.01
    assert state(ABOARD_END)[4] == 1.0
    assert state(ABOARD_END + 0.01)[3] is None

    fx, fy, fh, fb, fm = state(SETTLE_END)
    assert abs(fx - nav_cx) < 0.01 and abs(fy - nav_cy) < 0.01
    assert fh == 40.0 and fb is None and fm == 1.0

    print(f"splash v4 timeline OK: letters->{TEXT_END}s pop->{POP_END}s "
          f"board->{BOARD_END}s aboard->{ABOARD_END}s ride->{RIDE_END}s "
          f"settle {SETTLE_END}s, max 1ms step {max_step:.2f}dp, "
          f"max speed {max_speed:.0f}dp/s, max velocity change "
          f"{max_dv:.1f}dp/s per ms, final spot ({fx:.0f},{fy:.0f}) "
          f"40dp facing right, duration {DUR}ms, no zipper code")


if __name__ == "__main__":
    main_check()
