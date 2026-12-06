# Runbook — hello-diderot (demo 0)

**Audience:** developers discovering diderot + Agent Skills in Claude Code.  
**Duration:** ~15–25 minutes (includes Claude coding live).

## Before you present

| Need | Notes |
|------|--------|
| Network | `install.sh`, catalog clone, ghcr.io for `making-of` |
| `git` | Demo repo is a real `git init` |
| `bat` / `batcat` | Script defines `bat()`; falls back to `cat` |
| `claude` | Claude Code CLI on PATH (`DEMO_CLAUDE_CMD` to override) |
| `java` / JDK | For the Hello Diderot app Claude will create (21+ typical) |

**diderot:** demo runs `install.sh` first (upgrade if already installed). Rehearse without reinstall: `DEMO_SKIP_INSTALL=1`.

**Workspace:** `$HOME/hello-diderot` by default (`DEMO_PARENT`, `DEMO_REPO_NAME`). `DEMO_FRESH=1` (default) deletes and recreates it.

## Story arc

1. Install / upgrade **diderot** (`install.sh`).
2. Create **hello-diderot** — empty git repo.
3. `catalog list` → `search making-of` → `install making-of`: diderot shows who signed it and asks to trust them; answer `y`.
4. `bat diderot.yaml`, lockfile, `status`, browse `.claude/skills/making-of/`.
5. **Copy-paste prompt** (shown on screen) → **Claude Code** terminal.
6. Walk through created files; **`bat MAKING-OF.md`** highlight.

## Claude Code prompt (on screen for copy-paste)

```text
create me a java hello world app that display Hello Diderot and use the skill /making-of
```

Presenter runs `claude` from `hello-diderot`, pastes the prompt, lets the agent work.

## Rehearsal without Claude

```bash
DEMO_MAGIC_NO_TYPE=1 NO_WAIT=true DEMO_SKIP_CLAUDE=1 ./demo/demo.sh
```

Re-run only the post-Claude segment (repo already exists):

```bash
cd ~/hello-diderot
DEMO_SKIP_INSTALL=1 DEMO_FRESH=0 DEMO_SKIP_CLAUDE=1 DEMO_SKIP_PAUSES=1 \
  DEMO_MAGIC_NO_TYPE=1 NO_WAIT=true ./demo/getting-started/demo-0-getting-started.sh
```

(Or manually `bat MAKING-OF.md` after Claude.)

## If something fails

| Symptom | Check |
|---------|--------|
| `install making-of` unknown arg | diderot **≥ 0.8** (`install` with skill name); re-run `install.sh` |
| Signer prompt | answered live by default; `DEMO_INSTALL_YES=-y` skips it (rehearsal without a terminal) |
| OCI / ghcr | network; `docker login ghcr.io` rarely needed for public pulls |
| `claude` not found | install Claude Code CLI or `DEMO_SKIP_CLAUDE=1` |