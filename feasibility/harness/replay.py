"""Feasibility only: replay captured SHIELD logs through tracker.py.

Usage: python replay.py <raw folder> <boot epoch s> <utc offset h> <pc-minus-tv seconds>
Raw captures are never committed: they hold viewing history and profile names.
"""
import json, re, sys
from datetime import datetime, timezone, timedelta
from pathlib import Path
from tracker import Tracker

raw = Path(sys.argv[1]); boot = float(sys.argv[2]); tz = float(sys.argv[3]); skew = float(sys.argv[4])
midnight = datetime(2026, 11, 29)


def secs(clock):
    h, m, s = clock.split(':')
    return int(h) * 3600 + int(m) * 60 + float(s)


def tv_clock(elapsed_ms):
    d = datetime.fromtimestamp(boot + elapsed_ms / 1000, timezone.utc) + timedelta(hours=tz)
    return (d.replace(tzinfo=None) - midnight).total_seconds()


samples = []   # (tv seconds, state, position seconds)
for line in (raw / 'upstairs-monitor.jsonl').read_text(encoding='utf-8-sig').splitlines():
    m = re.search(r'state=(\d), position=(\d+).*?updated=(\d+)', line)
    if m:
        samples.append((tv_clock(int(m[3])), int(m[1]), int(m[2]) / 1000))
for line in (raw / 'end-of-movie.jsonl').read_text(encoding='utf-8-sig').splitlines():
    m = re.search(r'(\d\d:\d\d:\d\d).*?state=(\d), position=(\d+)', line)
    if m:
        samples.append((secs(m[1]) - skew, int(m[2]), int(m[3]) / 1000))
samples.sort()


def position_at(t):
    near = [s for s in samples if s[0] <= t + 1.0]
    if not near or t - near[-1][0] > 12:
        return None
    when, state, pos = near[-1]
    if state not in (2, 3):
        return None
    return state, pos + (max(0, t - when) if state == 3 else 0)


for name in ('logcat-tts.txt', 'logcat-end.txt'):
    tr = Tracker(position_at)
    for line in (raw / name).read_text(encoding='utf-16', errors='replace').splitlines():
        m = re.match(r'\d\d-\d\d (\d\d:\d\d:\d\d\.\d+) I/NfProbeTts\(\s*\d+\): netflix(?: \(spoken\))?: (.*)', line)
        if m:
            tr.say(secs(m[1]), m[2])
    tr.settle(10 ** 9)
    print('==', name)
    for v in tr.viewings:
        print(' title=%r year=%s episode=%s length=%s' % (v.title, v.year or None, v.episode, v.length))
        print(' estimates=%s' % v.estimates)
        if v.ended:
            p = position_at(v.ended)
            if p and v.length:
                print(' end screen at %.0f s = %.1f%%' % (p[1], 100 * p[1] / v.length))
        if v.length:
            hit = next((s for s in samples if s[0] >= v.started and s[1] == 3 and s[2] >= .9 * v.length), None)
            if hit:
                print(' 90%% (%.0f s) first sampled at position %.0f' % (.9 * v.length, hit[2]))
