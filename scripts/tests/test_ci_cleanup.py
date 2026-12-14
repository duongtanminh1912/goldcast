"""Don image goldcast cu tren may Jenkins bang docker gia lap."""
import os
from pathlib import Path
import subprocess
import tempfile
import time
import unittest

SCRIPT = Path(__file__).resolve().parents[1] / 'ci-cleanup.sh'
REG = 'ghcr.io/duongtanminh1912'


class CiCleanupTest(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.addCleanup(self.tmp.cleanup)
        self.root = Path(self.tmp.name)
        # Bon build backend (b1 cu nhat), mot frontend; b2 con duoc container dung.
        (self.root / 'images').write_text('\n'.join([
            f'{REG}/goldcast-backend|2026-11-20 10:00:00 +0700|b0|{REG}/goldcast-backend:r0 node:22-alpine',
            f'{REG}/goldcast-backend|2026-11-21 10:00:00 +0700|b1|{REG}/goldcast-backend:r1 {REG}/goldcast-backend@sha256:1',
            f'{REG}/goldcast-backend|2026-11-22 10:00:00 +0700|b2|{REG}/goldcast-backend:r2',
            f'{REG}/goldcast-backend|2026-11-23 10:00:00 +0700|b3|{REG}/goldcast-backend:r3',
            f'{REG}/goldcast-backend|2026-11-24 10:00:00 +0700|b4|{REG}/goldcast-backend:r4',
            f'{REG}/goldcast-backend|2026-11-25 10:00:00 +0700|b5|{REG}/goldcast-backend:r5',
            f'{REG}/goldcast-frontend|2026-11-25 10:00:00 +0700|f1|{REG}/goldcast-frontend:r5',
        ]) + '\n')
        docker = self.root / 'docker'
        docker.write_text('''#!/bin/sh
printf '%s\\n' "$*" >> "$MOCK_ROOT/docker.log"
# Nhu Docker that: xoa ten cuoi cung thi xoa ca image; ten con lai sau do bao "no such image".
case "$1 $2" in
  'image ls') awk -F'|' -v repo="$3" '$1 == repo { print $2 "|" $3 }' "$MOCK_ROOT/images";;
  'image inspect')
    if [ "$3" = --format ]; then awk -F'|' -v id="$5" '$3 == id { print $4 }' "$MOCK_ROOT/images"
    else grep -q "|$3|" "$MOCK_ROOT/images" || exit 1; fi;;
  'image rm')
    case "$3" in *goldcast-backend:r2*) echo 'conflict: image is being used' >&2; exit 1;; esac
    grep -q " $3\\( \\|\$\\)\\||$3\\( \\|\$\\)" "$MOCK_ROOT/images" 2>/dev/null || { echo 'No such image' >&2; exit 1; }
    awk -F'|' -v ref="$3" 'BEGIN { OFS = "|" } { n = split($4, names, " "); kept = "";
        for (i = 1; i <= n; i++) if (names[i] != ref) kept = kept (kept ? " " : "") names[i];
        if (kept == "" && $4 != "") next; $4 = kept; print }' "$MOCK_ROOT/images" > "$MOCK_ROOT/images.new"
    mv "$MOCK_ROOT/images.new" "$MOCK_ROOT/images";;
  'buildx ls') printf '%s\\n' multiarch multiarch0 desktop-linux desktop-linux default;;
  'buildx prune')
    [ "${MOCK_PRUNE_FAILURE:-0}" = 1 ] && exit 1
    case "$*" in *'--builder multiarch0 '*|*'--builder default '*) exit 1;; esac;;
esac
''')
        docker.chmod(0o755)
        self.env = dict(os.environ, MOCK_ROOT=str(self.root), PATH=f'{self.root}:{os.environ["PATH"]}')

    def run_cleanup(self, *args, **env):
        result = subprocess.run(['sh', str(SCRIPT), REG, *args], env=dict(self.env, **env),
                                capture_output=True, text=True)
        log = (self.root / 'docker.log').read_text().splitlines()
        return result, [line for line in log if line.startswith('image rm')]

    def test_newest_builds_stay_and_older_ones_go_by_name(self):
        result, removed = self.run_cleanup('3')
        self.assertEqual(result.returncode, 0, result.stderr)
        self.assertEqual(removed, [
            f'image rm {REG}/goldcast-backend:r2',
            f'image rm {REG}/goldcast-backend:r1',
            f'image rm {REG}/goldcast-backend@sha256:1',
            f'image rm {REG}/goldcast-backend:r0',
        ])
        self.assertNotIn('-f', ' '.join(removed).split())
        self.assertIn('kept ' + REG + '/goldcast-backend b2 (in use or named by another project)', result.stdout)
        # b1 co hai ten: ten thu hai bao loi sau khi image da mat, van phai bao la da xoa.
        self.assertIn('removed ' + REG + '/goldcast-backend b1', result.stdout)
        images = (self.root / 'images').read_text()
        self.assertNotIn('|b1|', images)
        self.assertIn('|b2|', images)
        # b0 cung mang ten cua project khac: chi mat ten goldcast, image va ten kia o lai.
        self.assertIn('|b0|node:22-alpine', images)
        self.assertNotIn(':r0', images)

    def test_other_projects_names_on_a_shared_image_are_never_removed(self):
        _, removed = self.run_cleanup('3')
        self.assertFalse(any('node:22-alpine' in line for line in removed))

    def test_nothing_to_remove_and_failed_cache_prune_never_fail_the_build(self):
        result, removed = self.run_cleanup('10', MOCK_PRUNE_FAILURE='1')
        self.assertEqual(result.returncode, 0)
        self.assertEqual(removed, [])
        self.assertIn('buildx cache prune skipped', result.stdout)

    def test_every_builder_cache_is_capped_not_only_the_current_one(self):
        result, _ = self.run_cleanup('3', '7gb')
        log = (self.root / 'docker.log').read_text()
        self.assertIn('buildx prune -f --builder multiarch --max-used-space 7gb', log)
        self.assertIn('buildx prune -f --builder desktop-linux --max-used-space 7gb', log)
        self.assertEqual(log.count('--builder desktop-linux --max-used-space'), 1)  # ten lap chi chay mot lan
        self.assertIn('capped build cache of multiarch at 7gb', result.stdout)
        self.assertNotIn('of multiarch0', result.stdout)  # ten node, khong phai builder

    def hold(self, name, *lines, age_minutes=0):
        holds = self.root / 'holds'
        holds.mkdir(exist_ok=True)
        path = holds / name
        path.write_text(''.join(line + '\n' for line in lines))
        if age_minutes:
            old = time.time() - age_minutes * 60
            os.utime(path, (old, old))
        return {'GOLDCAST_IMAGE_HOLDS': str(holds)}

    def test_image_held_by_a_running_drill_is_never_removed(self):
        # Drill #8: ci-cleanup removed the old baseline between the drill's pull and its compose up.
        env = self.hold('drill-1-8', f'{REG}/goldcast-backend@sha256:1', f'{REG}/goldcast-frontend@sha256:9')
        result, removed = self.run_cleanup('3', **env)
        self.assertEqual(result.returncode, 0, result.stderr)
        self.assertFalse(any(':r1' in line or '@sha256:1' in line for line in removed), removed)
        self.assertIn('|b1|', (self.root / 'images').read_text())
        self.assertIn(f'kept {REG}/goldcast-backend b1 (held for a running job: {REG}/goldcast-backend@sha256:1)',
                      result.stdout)
        # Holds protect only what they name: the other old builds still go.
        self.assertIn(f'image rm {REG}/goldcast-backend:r0', removed)

    def test_stale_or_unfinished_hold_files_protect_nothing(self):
        env = self.hold('drill-1-7', f'{REG}/goldcast-backend@sha256:1', age_minutes=240)
        self.hold('.drill-1-9.tmp', f'{REG}/goldcast-backend@sha256:1')
        _, removed = self.run_cleanup('3', **env)
        self.assertIn(f'image rm {REG}/goldcast-backend@sha256:1', removed)

    def test_invalid_keep_is_rejected_before_touching_docker(self):
        result = subprocess.run(['sh', str(SCRIPT), REG, 'all'], env=self.env, capture_output=True, text=True)
        self.assertEqual(result.returncode, 2)
        self.assertFalse((self.root / 'docker.log').exists())


if __name__ == '__main__':
    unittest.main()
