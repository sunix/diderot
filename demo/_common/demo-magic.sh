#!/usr/bin/env bash
#
# demo-magic.sh — fork for diderot (no pv dependency)
#
# Based on demo-magic.sh by Paxton Hare (2015-2022). Simulates typing for live
# demos: p / pe / pei / cmd / repl. TYPE_SPEED controls chars/sec (bash sleep).
#
# Source from a demo script:
#   . "$(dirname "$0")/../_common/demo-magic.sh"
#
# Disable typing: unset TYPE_SPEED, or export TYPE_SPEED= before sourcing, or
# DEMO_MAGIC_NO_TYPE=1
#
# pe / cmd / repl exit the demo on command failure unless DEMO_CONTINUE_ON_ERROR=1
#
# During simulated typing, Enter completes the line immediately (skips trailing wait).

# Chars/sec (visible text only; ANSI sequences are printed instantly).
TYPE_SPEED=${TYPE_SPEED:-40}

NO_WAIT=${NO_WAIT:-false}
NO_WAIT_DISPLAY_CMD=${NO_WAIT_DISPLAY_CMD:-false}
PROMPT_TIMEOUT=0
SHOW_CMD_NUMS=false

BLACK=$'\033[0;30m'
BLUE=$'\033[0;34m'
GREEN=$'\033[0;32m'
GREY=$'\033[0;90m'
CYAN=$'\033[0;36m'
RED=$'\033[0;31m'
PURPLE=$'\033[0;35m'
BROWN=$'\033[0;33m'
WHITE=$'\033[0;37m'
BOLD=$'\033[1m'
COLOR_RESET=$'\033[0m'

C_NUM=0

DEMO_PROMPT=${DEMO_PROMPT:-$' '}
DEMO_CMD_COLOR=$BOLD
DEMO_COMMENT_COLOR=$GREY

usage() {
  echo -e ""
  echo -e "Usage: demo-magic.sh [options]  (usually sourced, not executed)"
  echo -e "  -h  help"
  echo -e "  -d  disable simulated typing"
  echo -e "  -n  no wait for ENTER"
  echo -e "  -c  show command numbers"
  echo -e "  -wN max seconds before auto-proceed (e.g. -w5)"
  echo -e ""
}

# Where keyboard input goes: on WSL / IDE terminals, prefer stdin over /dev/tty.
_demo_tty_path() {
  if [[ -t 0 ]]; then
    echo /dev/fd/0
    return 0
  fi
  if [[ -r /dev/tty ]]; then
    echo /dev/tty
    return 0
  fi
  return 1
}

wait() {
  local tty
  tty=$(_demo_tty_path 2>/dev/null) || true
  if [[ -n "${tty:-}" ]]; then
    if [[ "$PROMPT_TIMEOUT" == "0" ]]; then
      IFS= read -rs <"$tty" || true
    else
      IFS= read -rst "$PROMPT_TIMEOUT" <"$tty" || true
    fi
    return 0
  fi
  if [[ "$PROMPT_TIMEOUT" == "0" ]]; then
    read -rs || true
  else
    read -rst "$PROMPT_TIMEOUT" || true
  fi
}

_demo_type_enter_key() {
  local key=$1
  [[ "$key" == $'\n' || "$key" == $'\r' ]]
}

# allow_empty=1 : timed read on WSL may return success with an empty key for Enter.
_demo_type_user_wants_skip() {
  local key=$1
  local allow_empty=${2:-0}
  _demo_type_enter_key "$key" && return 0
  [[ "$allow_empty" = 1 && -z "$key" ]] && return 0
  [[ "${DEMO_TYPE_SKIP_ANY_KEY:-}" = 1 && -n "$key" ]] && return 0
  return 1
}

_demo_type_delay_sec() {
  local rate=$(( TYPE_SPEED + (-2 + RANDOM % 5) ))
  (( rate < 1 )) && rate=1
  awk -v r="$rate" 'BEGIN { if (r > 0) printf "%.4f", 1/r; else print "0" }'
}

_demo_type_sleep_plain() {
  local delay=$1
  awk -v d="$delay" 'BEGIN { if (d+0 > 0) system(sprintf("sleep %s", d)) }'
}

DEMO_TYPE_STTY_SAVE=

_demo_type_tty_set_cbreak() {
  local tty=$1
  DEMO_TYPE_STTY_SAVE=
  [[ -z "$tty" ]] && return 1
  if ! DEMO_TYPE_STTY_SAVE=$(stty -g <"$tty" 2>/dev/null); then
    return 1
  fi
  # min 1 (not 0): min 0 time 0 makes read -t 0 spin forever in drain loops on WSL.
  stty -echo -icanon min 1 time 0 <"$tty" 2>/dev/null || {
    DEMO_TYPE_STTY_SAVE=
    return 1
  }
  return 0
}

_demo_type_tty_restore() {
  local tty=$1
  [[ -z "${DEMO_TYPE_STTY_SAVE:-}" || -z "$tty" ]] && return 0
  stty "$DEMO_TYPE_STTY_SAVE" <"$tty" 2>/dev/null || true
  DEMO_TYPE_STTY_SAVE=
}

# After skip: drop pending bytes (call only after stty restore — never in cbreak min 0).
_demo_type_drain_tty() {
  local tty=$1 k n=0
  [[ -z "$tty" ]] && return 0
  while (( n < 64 )); do
    k=
    if ! IFS= read -r -t 0 -n 1 -s k <"$tty" 2>/dev/null; then
      break
    fi
    [[ -n "$k" ]] || break
    ((n++))
  done
}

# Enter already in kernel buffer (e.g. pressed during printf).
_demo_type_try_immediate_skip() {
  local tty=$1 key
  key=
  if ! IFS= read -r -t 0 -n 1 -s key <"$tty" 2>/dev/null; then
    return 1
  fi
  _demo_type_user_wants_skip "$key" 0
}

# After printing a character: wait delay or Enter (poll in ~20ms slices). Return 0 to flush rest.
_demo_type_wait_char() {
  local delay=$1
  local tty=${2:-}
  local key elapsed=0 chunk=0.02 remaining

  [[ "${DEMO_SKIP_TYPE_INTERRUPT:-}" = 1 ]] && { _demo_type_sleep_plain "$delay"; return 1; }
  if [[ -z "$tty" ]]; then
    tty=$(_demo_tty_path 2>/dev/null) || tty=
  fi
  if [[ -z "$tty" ]]; then
    _demo_type_sleep_plain "$delay"
    return 1
  fi
  if awk -v d="$delay" 'BEGIN { exit (d + 0 > 0 ? 1 : 0) }'; then
    _demo_type_sleep_plain "$delay"
    return 1
  fi

  _demo_type_try_immediate_skip "$tty" && return 0

  while awk -v e="$elapsed" -v d="$delay" 'BEGIN { exit !(e + 0 < d + 0) }'; do
    remaining=$(awk -v e="$elapsed" -v d="$delay" -v c="$chunk" 'BEGIN {
      r = d - e; if (r <= 0) { print 0; exit }
      if (r < c) printf "%.4f", r; else printf "%.4f", c
    }')
    [[ "$remaining" == 0 || "$remaining" == 0.0000 ]] && break
    key=
    if IFS= read -r -t "$remaining" -n 1 -s key <"$tty" && _demo_type_user_wants_skip "$key" 1; then
      return 0
    fi
    elapsed=$(awk -v e="$elapsed" -v r="$remaining" 'BEGIN { printf "%.4f", e + r }')
  done
  return 1
}

# Print string with optional typewriter effect (no pv). CSI color codes: no delay.
# Return 0 when finished normally, 1 when user pressed Enter to skip (flush rest).
_demo_print_typed() {
  local text=$1
  if [[ -z "${TYPE_SPEED:-}" ]] || [[ "${DEMO_MAGIC_NO_TYPE:-}" = 1 ]]; then
    printf '%b' "$text"
    return 0
  fi
  local i=0 len=${#text} c seq delay tty
  tty=$(_demo_tty_path 2>/dev/null) || tty=
  if [[ -n "$tty" ]] && _demo_type_tty_set_cbreak "$tty"; then
    trap '_demo_type_tty_restore "$tty"' RETURN
  fi
  while (( i < len )); do
    c=${text:i:1}
    if [[ "$c" == $'\033' ]]; then
      seq=$'\033'
      ((i++))
      while (( i < len )); do
        c=${text:i:1}
        seq+=$c
        ((i++))
        [[ "$c" == 'm' ]] && break
      done
      printf '%b' "$seq"
      continue
    fi
    printf '%s' "$c"
    ((i++))
    delay=$(_demo_type_delay_sec)
    if _demo_type_wait_char "$delay" "$tty"; then
      printf '%b' "${text:i}"
      _demo_type_tty_restore "$tty"
      trap - RETURN
      _demo_type_drain_tty "$tty"
      return 1
    fi
  done
  _demo_type_tty_restore "$tty"
  trap - RETURN
  return 0
}

p() {
  local cmd
  if [[ ${1:0:1} == "#" ]]; then
    cmd=$DEMO_COMMENT_COLOR$1$COLOR_RESET
  else
    cmd=$DEMO_CMD_COLOR$1$COLOR_RESET
  fi

  x=$(PS1="$DEMO_PROMPT" "$BASH" --norc -i </dev/null 2>&1 | sed -n '${s/^\(.*\)exit$/\1/p;}')

  if $SHOW_CMD_NUMS; then
    printf "[$((++C_NUM))] %s" "$x"
  else
    printf "%s" "$x"
  fi

  if [[ "$NO_WAIT" = false ]] && [[ "$NO_WAIT_DISPLAY_CMD" = false ]]; then
    wait
  fi

  local typed_ok=0
  _demo_print_typed "$cmd" || typed_ok=$?

  # Enter during typing already means « go » — skip second wait
  if [[ $NO_WAIT = false && typed_ok -eq 0 ]]; then
    wait
  fi
  echo ""
}

pe() {
  p "$@"
  run_cmd "$@"
}

pei() {
  local _demo_pei_no_wait=$NO_WAIT
  NO_WAIT=true
  p "$@"
  NO_WAIT=$_demo_pei_no_wait
}

cmd() {
  x=$(PS1="$DEMO_PROMPT" "$BASH" --norc -i </dev/null 2>&1 | sed -n '${s/^\(.*\)exit$/\1/p;}')
  printf '%b%b' "$x" "$COLOR_RESET"
  read -r command
  run_cmd "${command}"
}

repl() {
  local looping=true command
  while $looping; do
    x=$(PS1="$DEMO_PROMPT" "$BASH" --norc -i </dev/null 2>&1 | sed -n '${s/^\(.*\)exit$/\1/p;}')
    printf '%b%b' "$x" "$COLOR_RESET"
    read -r command
    if [[ "$command" == "exit" ]]; then
      looping=false
    else
      run_cmd "$command"
    fi
  done
}

run_cmd() {
  handle_cancel() { printf ""; }
  trap handle_cancel SIGINT
  if [[ -t 0 ]]; then
    stty -echoctl
  fi
  eval "$@"
  local status=$?
  if [[ -t 0 ]]; then
    stty echoctl
  fi
  trap - SIGINT
  if (( status != 0 )) && [[ "${DEMO_CONTINUE_ON_ERROR:-}" != 1 ]]; then
    echo "[demo] Command failed (exit $status) — stopping." >&2
    exit "$status"
  fi
  return "$status"
}

if [[ "${BASH_SOURCE[0]}" = "${0}" ]]; then
  while getopts ":dhncw:" opt; do
    case $opt in
      h) usage; exit 0 ;;
      d) unset TYPE_SPEED ;;
      n) NO_WAIT=true ;;
      c) SHOW_CMD_NUMS=true ;;
      w) PROMPT_TIMEOUT=$OPTARG ;;
      *) usage; exit 1 ;;
    esac
  done
fi