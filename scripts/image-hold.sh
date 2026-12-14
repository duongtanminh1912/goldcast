#!/bin/sh
# Giu cho image cho mot job dang chay (vi du dien tap rollback) truoc khi no tai image ve.
# ci-cleanup.sh cua job khac doc cac file nay va khong xoa image dang duoc giu cho.
#   add <ten> <release.env>...   ghi moi dong *_IMAGE=... cua cac manifest vao file giu cho
#   release <ten>                bo giu cho (goi trong post cleanup cua job)
# File giu cho qua 180 phut bi bo qua, de job chet giua chung khong giu image mai mai.
set -eu
holds=${GOLDCAST_IMAGE_HOLDS:-${JENKINS_HOME:-/var/jenkins_home}/goldcast-image-holds}
action=${1:?add|release}
name=${2-}
case "$name" in ''|.*|*[!A-Za-z0-9_.-]*) echo "ten giu cho khong hop le: $name" >&2; exit 2;; esac
case "$action" in
  add)
    shift 2
    test "$#" -gt 0 || { echo 'can it nhat mot manifest' >&2; exit 2; }
    mkdir -p "$holds"
    sed -n 's/^[A-Z_]*_IMAGE=//p' "$@" > "$holds/.$name.tmp"
    mv "$holds/.$name.tmp" "$holds/$name"
    echo "giu cho $(wc -l < "$holds/$name" | tr -d ' ') image: $name"
    ;;
  release)
    rm -f "$holds/$name"
    ;;
  *) echo 'dung: add|release' >&2; exit 2;;
esac
