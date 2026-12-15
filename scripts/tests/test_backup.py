import importlib.util
import os
from pathlib import Path
import subprocess
import tempfile
import unittest
from unittest import mock

SCRIPT = Path(__file__).resolve().parents[1] / 'backup.py'


def load_backup():
    spec = importlib.util.spec_from_file_location('goldcast_backup', SCRIPT)
    module = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(module)
    return module


# Fake docker that behaves like the postgres image while it initialises: the
# socket-only init server answers pg_isready at once, but the database and the
# TCP listener only appear after READY_AFTER calls.
FAKE_DOCKER = '''#!/bin/sh
n=$(($(cat "$STATE" 2>/dev/null || echo 0) + 1)); echo $n > "$STATE"
echo "$*" >> "$CALLS"
case "$*" in *pg_isready*) exit 0;; esac
case "$*" in *"-h 127.0.0.1"*) [ "$n" -ge "$READY_AFTER" ] && { echo 1; exit 0; };; esac
echo 'FATAL:  database "restorecheck" does not exist' >&2; exit 2
'''


class BackupTest(unittest.TestCase):
    def test_backup_cannot_store_secrets_inside_checkout(self):
        result = subprocess.run(['python3', str(SCRIPT), '--key', '/nonexistent',
                                 '--destination', str(SCRIPT.parent)], capture_output=True, text=True)
        self.assertNotEqual(result.returncode, 0)
        self.assertIn('outside the Git checkout', result.stderr)
        self.assertNotIn('Capturing', result.stdout)

    def test_public_destination_is_rejected_before_ssh(self):
        with tempfile.TemporaryDirectory() as directory:
            path = Path(directory)
            path.chmod(0o755)
            result = subprocess.run(['python3', str(SCRIPT), '--key', '/nonexistent',
                                     '--destination', directory], capture_output=True, text=True)
            self.assertNotEqual(result.returncode, 0)
            self.assertIn('mode 700', result.stderr)
            self.assertEqual(list(path.iterdir()), [])



class RestoreReadinessTest(unittest.TestCase):
    def run_wait(self, ready_after, attempts):
        backup = load_backup()
        with tempfile.TemporaryDirectory() as directory:
            path = Path(directory)
            docker = path / 'docker'
            docker.write_text(FAKE_DOCKER)
            docker.chmod(0o755)
            env = {'PATH': f'{directory}:{os.environ["PATH"]}', 'STATE': str(path / 'state'),
                   'CALLS': str(path / 'calls'), 'READY_AFTER': str(ready_after)}
            with mock.patch.dict(os.environ, env):
                try:
                    backup.wait_for_restore_database('c', attempts=attempts, delay=0)
                    return None, (path / 'calls').read_text().splitlines()
                except RuntimeError as error:
                    return error, (path / 'calls').read_text().splitlines()

    def test_waits_for_the_final_tcp_server_not_the_init_server(self):
        error, calls = self.run_wait(ready_after=3, attempts=10)
        self.assertIsNone(error)
        self.assertEqual(len(calls), 3)
        self.assertTrue(all('-h 127.0.0.1' in call and 'SELECT 1' in call for call in calls))
        self.assertFalse(any('pg_isready' in call for call in calls))

    def test_gives_up_when_the_database_never_appears(self):
        error, calls = self.run_wait(ready_after=99, attempts=4)
        self.assertIn('did not become ready', str(error))
        self.assertEqual(len(calls), 4)
