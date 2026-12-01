"""Feasibility only: join spoken phrases and media-session positions into one viewing."""
from collections import deque
from dataclasses import dataclass, field
from phrases import classify

AGREE = 15          # seconds: two length estimates must agree this closely
TITLE_WINDOW = 1.5  # seconds after a control hint in which the title is spoken
SETTLE = 6          # seconds before the media session can be trusted after a change


@dataclass
class Viewing:
    started: float
    title: str = ''
    year: int = 0
    episode: tuple = None
    estimates: list = field(default_factory=list)
    ended: float = 0.0

    @property
    def length(self):
        """Median of the largest group of agreeing estimates.

        One settled estimate is enough: a film played straight through is only
        told its time left once.
        """
        best = []
        for e in self.estimates:
            group = sorted(x for x in self.estimates if abs(x - e) <= AGREE)
            if len(group) > len(best):
                best = group
        return best[len(best) // 2] if best else None


class Tracker:
    def __init__(self, position_at):
        self.position_at = position_at   # time -> (state, seconds) or None
        self.viewings, self.current = [], None
        self.details, self.hint_at, self.state = None, -10, None
        self.scrubbing, self.heard = False, deque(maxlen=60)
        self.pending = None   # (time, seconds remaining, session state expected)

    def _year_for(self, title):
        """Year from the browse row that named this title, if one was spoken."""
        heard = list(self.heard)
        for i in range(len(heard) - 1, -1, -1):
            if heard[i] == ('other', title):
                after = heard[i + 1:i + 9]
                if ('kind', 'Movie') in after:
                    rest = after[after.index(('kind', 'Movie')) + 1:]
                    return next((v for k, v in rest[:2] if k == 'year'), 0)
        return 0

    def settle(self, now):
        """Pair a held time-remaining with the position once it has caught up.

        Netflix speaks before the media session moves after a start or a seek, so
        reading the position at the moment of the phrase gives a wrong length.
        """
        if not self.pending or now < self.pending[0] + SETTLE or not self.current:
            return
        t, left, expect = self.pending
        self.pending = None
        pos = self.position_at(t + SETTLE)
        if pos and pos[0] == expect:
            played = SETTLE if expect == 3 else 0
            self.current.estimates.append(round(pos[1] - played + left))

    def say(self, t, text):
        kind, value = classify(text)
        self.settle(t)
        if kind in ('playing', 'paused', 'skipped', 'scrub', 'end', 'loading', 'browse'):
            self.pending = None   # something changed before the position settled
        if kind in ('browse', 'profiles'):
            self.current, self.details = None, None
        elif kind == 'details':
            self.details = value
        elif kind == 'loading' and (self.current is None or self.current.ended):
            self.current = Viewing(started=t)
            self.viewings.append(self.current)
        elif kind == 'scrub':
            self.scrubbing = True
        v = self.current
        if v is None or v.ended:
            if kind in ('other', 'kind', 'year'):
                self.heard.append((kind, value))
            return
        if kind == 'playing':
            self.scrubbing = False
        elif kind == 'hint':
            self.hint_at = t
        elif kind == 'episode':
            if v.episode and v.episode[:2] != value[:2]:
                # next episode started without a new 'Loading video'
                self.current, self.pending = Viewing(started=t, title=v.title), None
                self.viewings.append(self.current)
            self.current.episode = value
        elif kind == 'end':
            v.ended = t
        elif kind == 'other' and t - self.hint_at <= TITLE_WINDOW:
            v.title, self.hint_at = value, -10
            v.year = self._year_for(value)
        elif kind == 'remaining' and self.state in ('playing', 'paused') and not self.scrubbing:
            self.pending = (t, value, 3 if self.state == 'playing' else 2)
        self.state = kind
