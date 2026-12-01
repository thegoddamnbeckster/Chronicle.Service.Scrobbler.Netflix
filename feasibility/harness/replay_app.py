"""Feasibility only: replay one probe-app log (speech and session lines share the TV clock).

Usage: python replay_app.py <log> [<log> ...]
The session positions here were read by the app itself through notification access.
"""
import re, sys
from pathlib import Path
from tracker import Tracker

LINE = re.compile(r'\d\d-\d\d (\d\d):(\d\d):(\d\d\.\d+) I/NfProbe(Tts|Session)\(\s*\d+\): (.*)')

for name in sys.argv[1:]:
    events, samples = [], []
    for line in Path(name).read_text(encoding='utf-8', errors='replace').splitlines():
        m = LINE.match(line)
        if not m:
            continue
        t = int(m[1]) * 3600 + int(m[2]) * 60 + float(m[3])
        if m[4] == 'Tts':
            s = re.match(r'netflix(?: \(spoken\))?: (.*)', m[5])
            if s:
                events.append((t, s[1]))
        else:
            s = re.search(r'com\.netflix\.ninja state=(\d) position=\d+ live=(\d+)', m[5])
            if s:
                samples.append((t, int(s[1]), int(s[2]) / 1000))

    def position_at(t):
        before = [s for s in samples if s[0] <= t + 1.0]
        if not before or before[-1][1] not in (2, 3):
            return None
        when, state, pos = before[-1]
        return state, pos + (t - when if state == 3 else 0)

    tracker = Tracker(position_at)
    for t, text in events:
        tracker.say(t, text)
    tracker.settle(10 ** 9)
    print('==', Path(name).name)
    for v in tracker.viewings:
        print(' title=%r episode=%s length=%s' % (v.title, v.episode, v.length))
        print(' estimates=%s' % v.estimates)
