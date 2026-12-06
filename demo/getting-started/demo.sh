#!/usr/bin/env bash
# Router — getting started with diderot (search, add, lock, install).
# Runbook: demo/getting-started/RUNBOOK.md

DEMO_DIR=$(CDPATH= cd -- "$(dirname "$0")" && pwd)

demo_usage() {
	cat <<EOF
Usage: $(basename "$0") [0|help]

  0, demo-0   search a catalog skill, pin in diderot.lock, install to .claude/skills
  help, -h    this help

Examples:
  ./demo.sh
  TYPE_SPEED=80 ./demo.sh 0
  DEMO_MAGIC_NO_TYPE=1 ./demo.sh

From repo root: ./demo/demo.sh
EOF
}

run_demo_0() {
	exec "$DEMO_DIR/demo-0-getting-started.sh"
}

case ${1:-0} in
	0 | demo-0 | start) run_demo_0 ;;
	-h | --help | help) demo_usage; exit 0 ;;
	*)
		echo "[demo] Unknown choice: $1" >&2
		demo_usage >&2
		exit 1
		;;
esac