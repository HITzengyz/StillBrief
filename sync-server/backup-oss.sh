#!/bin/sh
# Run on the server under the user that can read the SQLite database.
set -eu
umask 077
cd "$(dirname "$0")"
case "${1:-}" in
  oss://?*) destination=${1%/} ;;
  *) echo "用法: ./backup-oss.sh oss://<bucket>/stillbrief" >&2; exit 2 ;;
esac
command -v ossutil >/dev/null || { echo "请先在服务器上配置 ossutil" >&2; exit 1; }
folder=$(mktemp -d)
trap 'rm -rf "$folder"' EXIT
python3 -B server.py --data "${PLAN_DATA:-./data}" --export "$folder"
if ! find "$folder" -name '*.json' | grep -q .; then exit 0; fi
ossutil cp "$folder/" "$destination/$(date -u +%Y%m%dT%H%M%SZ)/" -r
