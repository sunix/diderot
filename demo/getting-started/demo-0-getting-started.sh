#!/usr/bin/env bash
# Demo 0 — hello-diderot: install diderot, empty git repo, install making-of, Claude Code, MAKING-OF.
# Runbook: RUNBOOK.md

DEMO_LAUNCH_HINT="./demo/getting-started/demo.sh"

# shellcheck source=demo/getting-started/_demo-lib.sh
. "$(CDPATH= cd -- "$(dirname "$0")" && pwd)/_demo-lib.sh"

demo_runtime_init_paths
demo_session_prerequisite_checks
demo_session_magic_setup
demo_prepare_hello_diderot_repo

# No -y by default: diderot shows who signed the skill and asks to trust them, live.
# DEMO_INSTALL_YES=-y skips the question (a rehearsal without a terminal).
DIDEROT_INSTALL_YES="${DEMO_INSTALL_YES-}"
CLAUDE_CMD=${DEMO_CLAUDE_CMD:-claude}
SKILL_NAME=${DEMO_SKILL_NAME:-making-of}

pei "# hello-diderot — live demo: install diderot, declare a skill, use it in Claude Code"
pei "# Runbook: demo/getting-started/RUNBOOK.md"

if [[ "${DEMO_SKIP_INSTALL:-}" != 1 ]]; then
	pei "# Install or upgrade diderot (safe to re-run; overwrites ~/.local/bin/diderot)"
	if [[ -f "$REPO_ROOT/install.sh" && "${DEMO_USE_RELEASE_INSTALL:-}" != 1 ]]; then
		pe "bash $REPO_ROOT/install.sh"
	else
		pe 'curl -fsSL https://raw.githubusercontent.com/sunix/diderot/main/install.sh | sh'
	fi
fi

if ! demo_resolve_diderot_bin; then
	echo "[demo] diderot not on PATH after install — add ~/.local/bin to PATH, build ./mvnw package, or set DIDEROT_BIN=" >&2
	exit 1
fi

pei "# Fresh git repository for the demo (default: \$HOME/hello-diderot, recreate when DEMO_FRESH=1)"
pe "cd $DEMO_PARENT"
pe "ls -la $DEMO_REPO_NAME"
pe "cd $DEMO_REPO_NAME"
pei "# Empty project — only git metadata so far"
pe "git status"

pei "# Default catalog: sunix/ai-skills"
pe "$DIDEROT catalog list"

pei "# Search by keyword"
pe "$DIDEROT search making-of"

pei "# One command: declare in diderot.yaml, pin diderot.lock, install under .claude/skills/"
demo_run_install_skill_lines

pei "# Manifest and lockfile appeared in the repo root"
pe "ls -la"
pei "# diderot.yaml — what you declared (comments and layout preserved on add)"
pe "bat diderot.yaml"
pei "# diderot.lock — digest-pinned content (tags can move; this cannot)"
pe "bat diderot.lock"

pe "$DIDEROT status"
pei "# The skill on disk — same bytes diderot verified at install time"
pe "ls -la .claude/skills/$SKILL_NAME/"
pei "# SKILL.md — agents read this"
pe "bat .claude/skills/$SKILL_NAME/SKILL.md"
pei "# Template the making-of skill maintains for new repositories"
pe "bat .claude/skills/$SKILL_NAME/templates/MAKING-OF.md"

demo_print_claude_prompt

if [[ "${DEMO_SKIP_CLAUDE:-}" = 1 ]]; then
	pei "# DEMO_SKIP_CLAUDE=1 — skipping interactive Claude Code (rehearsal mode)"
else
	pei "# Start Claude Code in this directory (terminal UI); paste the prompt above"
	pe "$CLAUDE_CMD"
fi

pei "# After Claude finishes — tour what it created"
pe "find . -type f ! -path './.git/*' ! -path './.claude/*' | sort"
pe "ls -la"

pei "# Java sources the agent added (paths vary — show whatever exists)"
pe 'for f in $(find . -name "*.java" ! -path "./.git/*" 2>/dev/null | sort); do bat "$f"; done'

pei "# The making-of journal — the skill /making-of is supposed to produce this"
if [[ -f "$DEMO_WORK/MAKING-OF.md" ]]; then
	pe "bat MAKING-OF.md"
else
	pei "# MAKING-OF.md not found yet — run Claude with the prompt above, then re-run:"
	pei "#   DEMO_SKIP_INSTALL=1 DEMO_FRESH=0 DEMO_SKIP_CLAUDE=1 ./demo/demo.sh"
fi

pei "# Project still at: $DEMO_WORK"
pei "# README: https://github.com/sunix/diderot"

cd "$DEMO_DIR"
exit 0