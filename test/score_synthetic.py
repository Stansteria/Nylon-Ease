#!/usr/bin/env python3
"""Score candidates.tsv vs a truth file (ground-truth.txt format).
Usage: score.py <truth.txt> <fixture-name> <candidates.tsv> [--verbose]"""
import re
import sys


def norm(s):
    return re.sub(r"[\s\-–—()（）:：@＠·,，.。]", "", s).lower()


def mins(t):
    h, m = t.split(":")
    return int(h) * 60 + int(m)


def main():
    truth_path, fixture, cand_path = sys.argv[1], sys.argv[2], sys.argv[3]
    verbose = "--verbose" in sys.argv
    truth = []
    with open(truth_path, encoding="utf-8") as f:
        for ln in f:
            ln = ln.strip()
            if not ln or ln.startswith("#"):
                continue
            p = [x.strip() for x in ln.split("|")]
            if p[0] == fixture:
                truth.append(p[1:])
    cands = []
    with open(cand_path, encoding="utf-8") as f:
        for ln in f:
            p = ln.rstrip("\n").split("\t")
            if len(p) >= 5:
                cands.append(p)
    pairs = []
    for ti, t in enumerate(truth):
        for ci, c in enumerate(cands):
            if int(c[1]) == int(t[1]) and abs(mins(c[2]) - mins(t[2])) <= 20:
                pairs.append((abs(mins(c[2]) - mins(t[2])), ti, ci))
    pairs.sort()
    used_t, used_c, match = set(), set(), {}
    for _, ti, ci in pairs:
        if ti not in used_t and ci not in used_c:
            used_t.add(ti); used_c.add(ci); match[ti] = ci
    time_ok = name_ok = room_ok = 0
    time_exact = name_exact = room_exact = 0
    for ti, ci in match.items():
        t, c = truth[ti], cands[ci]
        if abs(mins(c[2]) - mins(t[2])) <= 10 and abs(mins(c[3]) - mins(t[3])) <= 15:
            time_ok += 1
        if norm(t[0]) in norm(c[0]):
            name_ok += 1
        if norm(t[4]) in norm(c[4]):
            room_ok += 1
        if mins(c[2]) == mins(t[2]) and mins(c[3]) == mins(t[3]):
            time_exact += 1
        if norm(t[0]) == norm(c[0]):
            name_exact += 1
        if norm(t[4]) == norm(c[4]):
            room_exact += 1
    m = len(match)
    print(f"{fixture}: expected={len(truth)} detected={len(cands)} "
          f"matched={m} time_exact={time_exact}/{m} time_tol={time_ok}/{m} "
          f"name_exact={name_exact}/{m} name_tol={name_ok}/{m} "
          f"room_exact={room_exact}/{m} room_tol={room_ok}/{m}")
    if verbose:
        for ti, t in enumerate(truth):
            if ti not in match:
                print(f"  MISS truth: {t}")
            else:
                c = cands[match[ti]]
                flag = "" if norm(t[0]) in norm(c[0]) else "  <-- name differs"
                print(f"  ok  wd{c[1]} {c[2]}-{c[3]} {c[0]} @ {c[4]}{flag}")
        for ci, c in enumerate(cands):
            if ci not in used_c:
                print(f"  EXTRA cand: {c[:6]}")


if __name__ == "__main__":
    main()
