"""Feasibility only: classify the phrases Netflix on Android TV speaks (English)."""
import re

# S3: E1 "Name", with straight or curly quotes
EPISODE = re.compile(r'^S(\d+)\s*:\s*E(\d+)\b\s*["“]?(.*?)["”]?$')
YEAR = re.compile(r'^(19|20)\d\d$')
RUNTIME = re.compile(r'^(\d+h( \d+m)?|\d+m)$')
UNIT = {'hour': 3600, 'minute': 60, 'second': 1}


def duration_words(text):
    """'1 hour, 23 minutes, 14 seconds' -> 4994. None if it holds no time."""
    found = re.findall(r'(\d+)\s*(hour|minute|second)s?', text)
    if not found:
        return None
    return sum(int(n) * UNIT[u] for n, u in found)


def classify(text):
    t = ' '.join(text.split())
    low = t.lower()
    if low.startswith('on the details screen for '):
        return 'details', t[len('on the details screen for '):]
    if low == 'loading video':
        return 'loading', None
    if low == 'playing':
        return 'playing', None
    if low == 'paused':
        return 'paused', None
    if low.startswith('end of playback'):
        return 'end', None
    if low.endswith('remaining'):
        secs = duration_words(low)
        return ('remaining', secs) if secs is not None else ('other', t)
    if low.startswith('skipped '):
        return 'skipped', duration_words(low)
    if low.startswith('press ok to resume'):
        return 'scrub', None
    if low.startswith('press ok to pause') or low.startswith('move down for playback'):
        return 'hint', None
    if low.startswith('press '):
        return 'prompt', None
    if low in ('on the profile selection screen', 'choose a profile'):
        return 'profiles', None
    if low.startswith('on the browse screen'):
        return 'browse', None
    m = EPISODE.match(t)
    if m:
        return 'episode', (int(m.group(1)), int(m.group(2)), m.group(3))
    if t in ('Movie', 'Show'):
        return 'kind', t
    if YEAR.match(t):
        return 'year', int(t)
    if RUNTIME.match(t):
        return 'runtime', t
    return 'other', t
