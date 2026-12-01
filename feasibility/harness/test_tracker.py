"""Feasibility only. Run: python -m unittest -v test_tracker"""
import unittest
from phrases import classify
from tracker import Tracker


def run(script, position=100):
    # playing until 9 s, then paused; the position advances only while playing
    tr = Tracker(lambda t: (3, position + t - 1.1) if t < 9 else (2, position + 1))
    for t, text in script:
        tr.say(t, text)
    tr.settle(10 ** 9)
    return tr.viewings


START = [(0, 'Loading video'), (1, 'Playing'), (1.1, '10 minutes,  remaining'),
         (2, 'Press ok to pause'), (2.1, 'Some Film'),
         (9, 'Paused'), (9.1, '10 minutes, 1 second remaining')]


class Phrases(unittest.TestCase):
    def test_times(self):
        self.assertEqual(classify('1 hour, 23 minutes, 14 seconds remaining'), ('remaining', 4994))
        self.assertEqual(classify('10 minutes,  remaining'), ('remaining', 600))
        self.assertEqual(classify('Skipped back , 2 minutes, 10 seconds'), ('skipped', 130))
        self.assertEqual(classify('Skipped back , , 50 seconds'), ('skipped', 50))

    def test_episode(self):
        self.assertEqual(classify('S3: E1 "No M\u00e1s"'), ('episode', (3, 1, 'No M\u00e1s')))
        self.assertEqual(classify('S3: E2 \u201cCaballo\u201d'), ('episode', (3, 2, 'Caballo')))


class Tracking(unittest.TestCase):
    def test_movie(self):
        [v] = run(START)
        self.assertEqual((v.title, v.episode, v.length), ('Some Film', None, 702))

    def test_straight_through_play_needs_one_estimate(self):
        [v] = run(START[:5])
        self.assertEqual(v.length, 700)

    def test_unsettled_estimate_is_dropped(self):
        [v] = run(START[:3] + [(2, 'Paused')])
        self.assertIsNone(v.length)

    def test_seek_preview_is_ignored(self):
        [v] = run(START + [(20, 'Skipped forward 5 minutes'), (20.1, '4 minutes remaining'),
                           (20.2, 'Press OK to resume playing')])
        self.assertEqual(v.estimates, [700, 702])

    def test_episode_flagged(self):
        [v] = run([(0, 'Loading video'), (1, 'Playing'), (2, 'Press ok to pause'),
                   (2.1, 'Some Show'), (2.2, 'S3: E1 "Name"')])
        self.assertEqual((v.title, v.episode), ('Some Show', (3, 1, 'Name')))

    def test_next_episode_is_a_new_viewing(self):
        a, b = run([(0, 'Loading video'), (1, 'Playing'), (2, 'Press ok to pause'),
                    (2.1, 'Some Show'), (2.2, 'S3: E1 "One"'), (9, 'Paused'),
                    (9.1, '1 minute remaining'), (30, 'S3: E2 "Two"')])
        self.assertEqual((a.episode[:2], b.episode[:2], b.title, b.length),
                         ((3, 1), (3, 2), 'Some Show', None))

    def test_suggestion_after_end_is_not_the_title(self):
        [v] = run(START + [(600, 'End of playback. On the "suggested for you" screen.'),
                           (600.1, 'Other Film')])
        self.assertEqual(v.title, 'Some Film')

    def test_profile_names_ignored(self):
        self.assertEqual(run([(0, 'On the profile selection screen'), (1, 'A Name')]), [])

    def test_year_from_browse_row(self):
        row = [(-9, 'On the browse screen. x'), (-8.9, 'In the Spotlight row'),
               (-8.8, 'Some Film'), (-8.7, 'A description.'), (-8.6, 'Movie'),
               (-8.5, 'Fantasy'), (-8.4, '2012'), (-8.3, '1h 39m')]
        [v] = run(row + START)
        self.assertEqual(v.year, 2012)


if __name__ == '__main__':
    unittest.main()
