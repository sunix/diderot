# Shared preamble for diderot demos — source from demo-*.sh (not executable).

demo_runtime_init_paths() {
	DEMO_DIR=$(CDPATH= cd -- "$(dirname "${BASH_SOURCE[1]}")" && pwd)
	REPO_ROOT=$(CDPATH= cd -- "$DEMO_DIR/../.." && pwd)
	DEMO_COMMON="$REPO_ROOT/demo/_common"
}

demo_diderot_version() {
	$1 --version 2>/dev/null | head -n1 | awk '{print $2}'
}

# install <source> came after the 0.8.0 release (doc/making-of/15-install-what-i-name.md), and a dev
# build still reports the last released number, so ask the binary rather than compare versions.
demo_diderot_supports_install_by_name() {
	$1 install --help 2>/dev/null | grep -q '<source>'
}

demo_resolve_diderot_bin() {
	if [[ -n "${DIDEROT_BIN:-}" ]]; then
		DIDEROT=$DIDEROT_BIN
		return 0
	fi
	local jar="$REPO_ROOT/target/quarkus-app/quarkus-run.jar"
	if [[ -f "$jar" && "${DEMO_PREFER_DEV_BUILD:-}" = 1 ]]; then
		DIDEROT="java -jar $jar"
		return 0
	fi
	if command -v diderot >/dev/null 2>&1; then
		DIDEROT=diderot
		if ! demo_diderot_supports_install_by_name "$DIDEROT" && [[ -f "$jar" ]]; then
			DIDEROT="java -jar $jar"
		fi
		return 0
	fi
	if [[ -f "$jar" ]]; then
		DIDEROT="java -jar $jar"
		return 0
	fi
	return 1
}

demo_run_install_skill_lines() {
	demo_resolve_diderot_bin || return 1
	local ver
	ver=$(demo_diderot_version "$DIDEROT")
	if demo_diderot_supports_install_by_name "$DIDEROT"; then
		pe "$DIDEROT install $SKILL_NAME${DIDEROT_INSTALL_YES:+ $DIDEROT_INSTALL_YES}"
	else
		pei "# (diderot $ver on PATH — a release after 0.8.0, or a dev build, is needed for: diderot install $SKILL_NAME)"
		pei "# Falling back to: diderot add + diderot install"
		pe "$DIDEROT add sunix/$SKILL_NAME${DIDEROT_INSTALL_YES:+ $DIDEROT_INSTALL_YES}"
		pe "$DIDEROT install"
	fi
}

demo_session_prerequisite_checks() {
	if [[ "${DEMO_SKIP_GIT_CHECK:-}" != 1 ]] && ! command -v git >/dev/null 2>&1; then
		echo "[demo] git is required." >&2
		exit 1
	fi
	if [[ "${DEMO_SKIP_INSTALL:-}" != 1 ]] && ! command -v curl >/dev/null 2>&1 && ! command -v wget >/dev/null 2>&1; then
		echo "[demo] curl or wget is required to install diderot (or set DEMO_SKIP_INSTALL=1)." >&2
		exit 1
	fi
}

demo_session_magic_setup() {
	if [[ "${DEMO_ASCIINEMA:-}" = 1 ]]; then
		if [[ "${DEMO_ASCIINEMA_NO_WAIT:-}" = 1 ]]; then
			export NO_WAIT=true
		else
			export NO_WAIT=false
		fi
		export TYPE_SPEED=${TYPE_SPEED:-40}
		if [[ "${DEMO_ASCIINEMA_NO_TYPE:-}" = 1 ]]; then
			export DEMO_MAGIC_NO_TYPE=1
		else
			unset DEMO_MAGIC_NO_TYPE
		fi
	fi

	# shellcheck source=demo/_common/demo-magic.sh
	. "$DEMO_COMMON/demo-magic.sh"
	set -o pipefail
	set +e

	DEMO_PROMPT="${GREEN}➜ ${CYAN}\W ${COLOR_RESET}"

	demo_setup_bat() {
		if command -v bat >/dev/null 2>&1; then
			return 0
		fi
		if command -v batcat >/dev/null 2>&1; then
			bat() { command batcat "$@"; }
			return 0
		fi
		local fallback=${DEMO_BAT_FALLBACK:-cat}
		[[ "${DEMO_SKIP_BAT_CHECK:-}" = 1 ]] && fallback=cat
		# Global, not local: bat() runs long after this function has returned.
		DEMO_BAT_FALLBACK_CMD=$fallback
		bat() { command "$DEMO_BAT_FALLBACK_CMD" "$@"; }
	}
	demo_setup_bat
}

demo_prepare_hello_diderot_repo() {
	DEMO_REPO_NAME=${DEMO_REPO_NAME:-hello-diderot}
	DEMO_PARENT=${DEMO_PARENT:-$HOME}
	DEMO_WORK=$(CDPATH= cd -- "$DEMO_PARENT" && pwd)/$DEMO_REPO_NAME

	if [[ -d "$DEMO_WORK" && "${DEMO_FRESH:-1}" = 1 ]]; then
		rm -rf "$DEMO_WORK"
	fi
	mkdir -p "$DEMO_WORK"
	git -C "$DEMO_WORK" init -q
	# Off screen: commits Claude makes during the demo carry the presenter's identity, set in this
	# repository only, whatever the machine's global git config says.
	git -C "$DEMO_WORK" config user.name "${DEMO_GIT_NAME:-Sun Tan}"
	git -C "$DEMO_WORK" config user.email "${DEMO_GIT_EMAIL:-sunix@sunix.org}"
	export DEMO_WORK DEMO_REPO_NAME DEMO_PARENT
}

demo_print_claude_prompt() {
	pei "# ── Copy into Claude Code (terminal) ──"
	pei "create me a java hello world app that display Hello Diderot and use the skill /making-of"
	pei "# ── end copy ──"
}