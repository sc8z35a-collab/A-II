"""Offline AudioFlinger reports must not treat ambiguous/missing evidence as a match."""
import contextlib
import io
import unittest

from verify_audio_flinger import compare_snapshots, parse_active_media_track


TRACK = "  42 yes 12345 67 0x0 0x1 0x3 48000 3 1 2 0.00 0.00 0.00"
DUMP = f"""Output thread 0x1234 type 0 (MIXER)
Standby: no
Sample rate: 48000 Hz
HAL format: 0x1 (AUDIO_FORMAT_PCM_16_BIT)
Output flags: 0x2
{TRACK}
"""


class AudioFlingerTest(unittest.TestCase):
    def compare(self, left, right):
        ref, app = (parse_active_media_track(text, [12345]) for text in (left, right))
        self.assertIsNotNone(ref)
        self.assertIsNotNone(app)
        with contextlib.redirect_stdout(io.StringIO()):
            return compare_snapshots(ref, app)

    def test_equal_track_with_different_pid_also_active(self):
        other = TRACK.replace("12345", "67890")
        self.assertTrue(self.compare(DUMP, DUMP + other))
        self.assertIsNone(parse_active_media_track(DUMP + other))

    def test_ambiguous_pid_rejects_same_and_different_threads(self):
        self.assertIsNone(parse_active_media_track(DUMP + TRACK, [12345]))
        self.assertIsNone(parse_active_media_track(DUMP + DUMP, [12345]))
        self.assertIsNone(parse_active_media_track(DUMP, []))

    def test_two_unknowns_never_pass(self):
        for field in ("type 0 (MIXER)", "Output flags: 0x2", "0x0 0x1 0x3"):
            incomplete = DUMP.replace(field, "")
            self.assertFalse(self.compare(incomplete, incomplete))

    def test_empty_flags_and_unparsed_competing_track_fail_closed(self):
        incomplete = DUMP.replace("Output flags: 0x2", "Output flags:")
        self.assertFalse(self.compare(incomplete, incomplete))
        self.assertIsNone(parse_active_media_track(DUMP + "42 YES 12345 68 unreadable", [12345]))
        self.assertIsNone(parse_active_media_track(DUMP.replace("Standby: no", "Standby: YES")))

    def test_rate_and_gain_mismatches(self):
        self.assertFalse(self.compare(DUMP, DUMP.replace("48000", "176400")))
        self.assertFalse(self.compare(DUMP, DUMP.replace("0.00", "-0.50")))

    def test_inactive_or_wrong_pid_is_not_selected(self):
        self.assertIsNone(parse_active_media_track(DUMP, [54321]))
        self.assertIsNone(parse_active_media_track(DUMP.replace("Standby: no", "Standby: yes")))


if __name__ == "__main__":
    unittest.main()
