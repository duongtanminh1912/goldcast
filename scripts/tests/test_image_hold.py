"""Giu cho image cho job dang chay: scripts/image-hold.sh."""
import os
from pathlib import Path
import subprocess
import tempfile
import unittest

SCRIPT = Path(__file__).resolve().parents[1] / 'image-hold.sh'
FIXTURE = Path(__file__).resolve().parents[1] / 'fixtures' / 'rollback-baseline.env'


class ImageHoldTest(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.addCleanup(self.tmp.cleanup)
        self.root = Path(self.tmp.name)
        self.holds = self.root / 'holds'
        self.env = dict(os.environ, GOLDCAST_IMAGE_HOLDS=str(self.holds))

    def run_hold(self, *args):
        return subprocess.run(['sh', str(SCRIPT), *args], env=self.env, capture_output=True, text=True,
                              cwd=self.root)

    def test_add_records_every_image_of_every_manifest_and_release_removes_it(self):
        candidate = self.root / 'release.env'
        candidate.write_text('RELEASE_ID=abc-1\nBACKEND_IMAGE=reg/b@sha256:1\nFRONTEND_IMAGE=reg/f@sha256:2\n')
        result = self.run_hold('add', 'drill-7-8', str(candidate), str(FIXTURE))
        self.assertEqual(result.returncode, 0, result.stderr)
        lines = (self.holds / 'drill-7-8').read_text().splitlines()
        baseline = [line.split('=', 1)[1] for line in FIXTURE.read_text().splitlines() if '_IMAGE=' in line]
        self.assertEqual(lines, ['reg/b@sha256:1', 'reg/f@sha256:2', *baseline])
        self.assertEqual(len(baseline), 2)
        self.assertFalse(any(p.name.startswith('.') for p in self.holds.iterdir()))
        self.assertEqual(self.run_hold('release', 'drill-7-8').returncode, 0)
        self.assertFalse((self.holds / 'drill-7-8').exists())

    def test_release_of_a_missing_hold_is_not_an_error(self):
        self.assertEqual(self.run_hold('release', 'drill-7-9').returncode, 0)

    def test_names_that_could_escape_the_directory_are_rejected(self):
        for name in ('../x', 'a/b', '.hidden', ''):
            result = self.run_hold('add', name, str(FIXTURE))
            self.assertEqual(result.returncode, 2, name)
        self.assertFalse(self.holds.exists())


if __name__ == '__main__':
    unittest.main()
