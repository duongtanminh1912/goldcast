#!/usr/bin/env python3
"""Doi dia chi VPS o moi noi trong repo, lay deploy/vps.env lam nguon.

  python3 deploy/doi-vps.py 203.0.113.10

Khong sua deploy/known_hosts: host key moi phai lay qua kenh tin cay (console cua nha
cung cap) chu khong tin khoa dau tien nhin thay, nen buoc do lam tay (muc 9.3).
"""
import ipaddress
import pathlib
import re
import sys

ROOT = pathlib.Path(__file__).resolve().parents[1]
SOURCE = 'deploy/vps.env'
# Moi file chua dia chi VPS. File khong co (vi du docs/ trong container test cua Jenkins) thi bo qua.
TARGETS = (
    'Jenkinsfile',
    'scripts/backup.py',
    'monitoring/configure.py',
    'monitoring/create-forward-key.py',
    'docs/huong-dan.md',
    'ansible/inventory.example.yml',
)


def read_source(root):
    values = dict(re.findall(r'^(VPS_[A-Z]+)=(\S+)$', (root / SOURCE).read_text(), re.MULTILINE))
    return values['VPS_IP'], values['VPS_USER']


def change(root, new_ip):
    try:
        if ipaddress.ip_address(new_ip).version != 4:
            raise ValueError
    except ValueError:
        raise SystemExit('Can mot dia chi IPv4, vi du 203.0.113.10: ' + new_ip)
    old_ip, _ = read_source(root)
    # Khop ca dia chi, khong khop mot phan cua dia chi dai hon (1.2.3.4 trong 11.2.3.45).
    pattern = re.compile(r'(?<![0-9.])' + re.escape(old_ip) + r'(?![0-9])')
    changed = []
    for name in (SOURCE,) + TARGETS:
        path = root / name
        if not path.is_file():
            continue
        text = path.read_text()
        updated = pattern.sub(new_ip, text)
        if updated != text:
            path.write_text(updated)
            changed.append(name)
    return old_ip, changed


def main(argv):
    if len(argv) != 2:
        raise SystemExit(__doc__)
    old_ip, changed = change(ROOT, argv[1])
    print('Doi %s -> %s trong: %s' % (old_ip, argv[1], ', '.join(changed) or '(khong co gi)'))
    print('Con lai: ghim host key cua %s vao deploy/known_hosts (muc 9.3), roi chay test.' % argv[1])


if __name__ == '__main__':
    main(sys.argv)
