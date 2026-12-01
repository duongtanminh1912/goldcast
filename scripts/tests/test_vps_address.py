"""deploy/vps.env la nguon duy nhat cua dia chi VPS; moi noi khac phai khop.

Chi doc file nam trong danh sach tar cua Jenkins (scripts monitoring deploy Jenkinsfile),
de test cung xanh trong container G1 cua Jenkins.
"""
import importlib.util
import pathlib
import re
import shutil
import tempfile
import unittest

ROOT = pathlib.Path(__file__).resolve().parents[2]
spec = importlib.util.spec_from_file_location('doi_vps', ROOT / 'deploy/doi-vps.py')
doi_vps = importlib.util.module_from_spec(spec)
spec.loader.exec_module(doi_vps)

# File test doc duoc trong container Jenkins; docs/ va ansible/ khong co o do.
CHECKED = ('Jenkinsfile', 'scripts/backup.py', 'monitoring/configure.py', 'monitoring/create-forward-key.py')
SCANNED = ('Jenkinsfile', 'scripts', 'monitoring', 'deploy')
USER_AT_IP = re.compile(r'\b[a-z][a-z0-9_-]*@((?:[0-9]{1,3}\.){3}[0-9]{1,3})\b')


def problems(root):
    ip, user = doi_vps.read_source(root)
    found = []
    jenkins = re.search(r"VPS = '([^']+)'", (root / 'Jenkinsfile').read_text())
    if not jenkins or jenkins.group(1) != user + '@' + ip:
        found.append('Jenkinsfile: VPS khong phai %s@%s' % (user, ip))
    for name in CHECKED[1:]:
        if "default='%s@%s'" % (user, ip) not in (root / name).read_text():
            found.append(name + ': mac dinh --host khong phai %s@%s' % (user, ip))
    hosts = [line.split()[0] for line in (root / 'deploy/known_hosts').read_text().splitlines()
             if line.strip() and not line.startswith('#')]
    if not any(ip in entry.split(',') for entry in hosts):
        found.append('deploy/known_hosts: chua ghim host key cho ' + ip)
    for top in SCANNED:
        base = root / top
        files = [base] if base.is_file() else [p for p in base.rglob('*') if p.is_file()]
        for path in files:
            if 'tests' in path.relative_to(root).parts or path.suffix in ('.pyc',):
                continue
            try:
                text = path.read_text()
            except (UnicodeDecodeError, OSError):
                continue
            for match in USER_AT_IP.finditer(text):
                if match.group(1) != ip:
                    found.append('%s: dia chi la %s' % (path.relative_to(root), match.group(0)))
    return found


class VpsAddressTest(unittest.TestCase):
    def test_every_place_matches_the_single_source(self):
        self.assertEqual([], problems(ROOT))

    def copy(self, tmp):
        root = pathlib.Path(tmp)
        for name in ('deploy/vps.env', 'deploy/known_hosts') + CHECKED:
            (root / name).parent.mkdir(parents=True, exist_ok=True)
            shutil.copy(ROOT / name, root / name)
        return root

    def test_a_stale_copy_is_reported(self):
        with tempfile.TemporaryDirectory() as tmp:
            root = self.copy(tmp)
            path = root / 'scripts/backup.py'
            ip, _ = doi_vps.read_source(root)
            path.write_text(path.read_text().replace(ip, '198.51.100.7'))
            self.assertTrue(any('scripts/backup.py' in p for p in problems(root)), problems(root))

    def test_changing_the_address_rewrites_every_copy_but_not_the_host_key(self):
        with tempfile.TemporaryDirectory() as tmp:
            root = self.copy(tmp)
            pinned = (root / 'deploy/known_hosts').read_text()
            old, changed = doi_vps.change(root, '203.0.113.10')
            self.assertEqual(sorted(changed), sorted(('deploy/vps.env',) + CHECKED))
            self.assertEqual(('203.0.113.10', 'deploy'), doi_vps.read_source(root))
            self.assertEqual(pinned, (root / 'deploy/known_hosts').read_text())
            # Chi con thieu host key: dung loi nhac ghim khoa, khong con ban sao cu nao.
            self.assertEqual(['deploy/known_hosts: chua ghim host key cho 203.0.113.10'], problems(root))
            self.assertEqual([], doi_vps.change(root, '203.0.113.10')[1], 'chay lai khong doi gi')

    def test_only_whole_addresses_are_replaced(self):
        with tempfile.TemporaryDirectory() as tmp:
            root = self.copy(tmp)
            ip, _ = doi_vps.read_source(root)
            longer = (root / 'scripts/backup.py')
            longer.write_text(longer.read_text() + '# 1%s9\n' % ip)
            doi_vps.change(root, '203.0.113.10')
            self.assertIn('1%s9' % ip, longer.read_text())

    def test_rejects_anything_but_ipv4(self):
        with tempfile.TemporaryDirectory() as tmp:
            root = self.copy(tmp)
            for bad in ('goldcast.click', '300.1.1.1', '::1', '1.2.3.4; rm -rf /'):
                with self.assertRaises(SystemExit):
                    doi_vps.change(root, bad)
            self.assertEqual(doi_vps.read_source(ROOT), doi_vps.read_source(root))


if __name__ == '__main__':
    unittest.main()
