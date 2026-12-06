# diderot demos

Scripted live demos using the vendored **demo-magic** fork in [`_common/`](_common/) (no `pv`, WSL-friendly TTY).

| Story | Script | Duration |
|-------|--------|----------|
| **hello-diderot** — install, catalog, `install making-of`, Claude Code, MAKING-OF | `./demo/demo.sh` | ~15–25 min |

## Quick start

```bash
./demo/demo.sh
```

Presenter runbook: [`getting-started/RUNBOOK.md`](getting-started/RUNBOOK.md).

## Variables

| Variable | Effect |
|----------|--------|
| `TYPE_SPEED=80` | Faster typing (default **40**) |
| `DEMO_MAGIC_NO_TYPE=1` | No simulated typing |
| `NO_WAIT=true` | No pause for Enter between lines |
| `DEMO_PARENT` | Where to create `hello-diderot` (default `$HOME`) |
| `DEMO_FRESH=0` | Keep existing `hello-diderot` |
| `DEMO_SKIP_INSTALL=1` | Skip `install.sh` |
| `DEMO_SKIP_CLAUDE=1` | Skip launching `claude` |
| `DEMO_USE_RELEASE_INSTALL=1` | `curl \| sh` even when developing in this repo |
| `DEMO_INSTALL_YES=-y` | Trust the skill's signer without asking (default: diderot asks) |
| `DIDEROT_BIN` | Override `diderot` executable |

## Helpers

| File | Role |
|------|------|
| [`_common/demo-magic.sh`](_common/demo-magic.sh) | `p` / `pe` / `pei` / `cmd` / `repl` |
| [`_common/test-demo-tty-read.sh`](_common/test-demo-tty-read.sh) | TTY read diagnostic |