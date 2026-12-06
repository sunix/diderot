#!/usr/bin/env bash
# Quick diagnostic: ./demo/_common/test-demo-tty-read.sh
set -u
pick_fd() {
  if [[ -t 0 ]]; then echo /dev/fd/0; return; fi
  if [[ -r /dev/tty ]]; then echo /dev/tty; return; fi
  echo "none" >&2
  return 1
}
# Same order as demo-magic.sh _demo_tty_path
fd=$(pick_fd) || exit 1
echo "Using input fd: $fd (stdin tty=$([[ -t 0 ]] && echo yes || echo no))"
echo "Type a few chars; press Enter during the 3s windows to test skip."
for n in 1 2 3 4 5; do
  delay=0.4
  key=
  if IFS= read -r -t "$delay" -n 1 key <"$fd"; then
    printf 'round %s: rc=0 key=%q ord=' "$n" "$key"
    [[ -n "$key" ]] && printf '%d\n' "'$key" || echo "(empty)"
  else
    rc=$?
    printf 'round %s: rc=%s key=%q (timeout)\n' "$n" "$rc" "$key"
  fi
done
echo done