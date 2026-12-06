# Rehearsing the demo

*Part seventeen of [diderot's making-of](../../MAKING-OF.md): Sun's scripted live demo
([#84](https://github.com/sunix/diderot/pull/84)) run for the first time on a real machine. Three
bugs before the first `status`, a release in the middle, the native receipt from part 16 finally
proven, and an asciinema recording read without a terminal.*

## The goal

Sun had written a live demo with [demo-magic](https://github.com/paxtonhare/demo-magic): a script
that types each command as if by hand and waits for Enter before running it. The story fits in a
few minutes: install diderot, create an empty git repository, `diderot install making-of`, open
Claude Code, ask for a Java hello world *using the skill*, and end on the `MAKING-OF.md` Claude
wrote. The request was short: *I'd like to test my demo script on this machine, can you check it
out and we test?*

Success is the script reaching its last line, then a recording that starts on the demo itself,
with no `./demo/demo.sh` typed in front of the audience.

## Not the original demo-magic

The script doesn't use Paxton Hare's demo-magic as published. It uses a fork, vendored in
`demo/_common/demo-magic.sh`, and the first lines say why:

```bash
# demo-magic.sh — fork for diderot (no pv dependency)
```

The original gets its typewriter effect from `pv`, *Pipe Viewer*, which it uses to throttle the
characters of each command. Sun didn't want a demo to depend on `pv`: it is a tool for watching
data go through a pipe (a progress bar for a `tar` or a `dd`), and typing out a command is not
what it was designed for. It's one more package to install on every presenter's machine, for an
effect that is a side use.

The fork does it in bash. `_demo_print_typed` prints the command one character at a time and
sleeps between characters, at `TYPE_SPEED` characters per second:

```bash
printf '%s' "$c"
((i++))
delay=$(_demo_type_delay_sec)
if _demo_type_wait_char "$delay" "$tty"; then
	printf '%b' "${text:i}"
```

Owning the loop gives two details. Color sequences are printed
at once rather than one character at a time, so they never appear half-typed. And the wait between
characters is a read on the terminal, so pressing Enter while a command is being typed prints the
rest of it immediately, for when a live demo runs late. The fork also reads keys from stdin rather
than `/dev/tty` on WSL and IDE terminals, which is where this demo is meant to run.

## Reading it before running it

The script installs diderot over `~/.local/bin/diderot` and runs `rm -rf` on `$HOME/hello-diderot`
before recreating it, so Claude read it before running anything. There was no interactive
terminal for this first run, so it ran in rehearsal mode: no simulated typing, no pauses, no
Claude, and the demo directory in a scratch folder instead of `$HOME`:

```console
$ NO_WAIT=true DEMO_MAGIC_NO_TYPE=1 DEMO_SKIP_CLAUDE=1 DEMO_PARENT=… ./demo/demo.sh
```

## Three bugs before the first `status`

It stopped at the line the whole demo is built around:

```console
➜ hello-diderot diderot install making-of -y
Unmatched arguments from index 1: 'making-of', '-y'
Usage: diderot install [-hV] [-C=<directory>] [--target=<targets>]...
[demo] Command failed (exit 2) — stopping.
```

The installed diderot was 0.8.0, and the script believed 0.8.0 had `install <source>`. Open
`demo/getting-started/_demo-lib.sh`:

```bash
# install <skill-name> landed in 0.8.0 (see doc/making-of/15-install-what-i-name.md).
demo_diderot_supports_install_by_name() {
	local ver=$1
	[[ -n "$ver" ]] || return 1
	[[ "$(printf '%s\n' '0.8.0' "$ver" | sort -V | tail -n1)" == "$ver" ]]
}
```

It didn't. [#82](https://github.com/sunix/diderot/pull/82) was merged after the 0.8.0 release, so
the feature was on main and in no release yet. Fixing the number would only move the problem: a
dev build reports the last released version, so a build from main also says 0.8.0. The fix asks
the binary itself:

```bash
demo_diderot_supports_install_by_name() {
	$1 install --help 2>/dev/null | grep -q '<source>'
}
```

Running again with the dev jar to get past that line showed the second bug. The fallback message
came out as a broken line, `# (diderot 0.8.0`. `demo_diderot_version` ran `awk '{print $2}'` on
the whole output of `--version`, and the jar came from part 16's branch, where `--version` prints
three lines. Reading only the first line (`head -n1`) fixes it. Since the 0.9.0 release, every
user hits this.

The third bug depended on the machine. Displaying `diderot.yaml` failed with `: command not found`.
This machine has no `bat`, and the fallback was defined like this:

```bash
local fallback=${DEMO_BAT_FALLBACK:-cat}
…
bat() { command "$fallback" "$@"; }
```

`bat()` runs long after the function that defined it has returned, and by then `$fallback`, a
`local`, no longer exists. It now reads a global, `DEMO_BAT_FALLBACK_CMD`.

With the three fixes, the rehearsal reached its last line on both paths: the dev jar running
`install making-of -y`, and the released 0.8.0, forced with `DIDEROT_BIN=diderot`, going through
the `add` + `install` fallback. Both ended on the same line:

```console
STATE  SKILL      DECLARED  LOCKED                                         INSTALLED  PATH
ok     making-of  latest    ghcr.io/sunix/skills/making-of:latest (1.6.0)  1.6.0      .claude/skills/making-of
```

## A release in the middle

At that point Sun decided to cut a release, so that the demo would run on a real one. The order
was release-please's `maven` mode, the same as for 0.8.0: merge
[#83](https://github.com/sunix/diderot/pull/83), merge the SNAPSHOT bump, then merge the
*release 0.9.0* PR it opened. Sun merged each one; Claude checked each step. The release run
built five native binaries and the jar, and attached them with their checksums: twelve assets,
none missing. Parts 4 and 10 had each shipped a release with no binaries, which is why the assets
were counted.

## Part 16's open question, answered

Part 16 ended with one claim unproven: that a real native binary believes its receipt. The native
build had run out of resources on this machine twice. Now there was a real release to install with
the real one-liner:

```console
$ curl -fsSL https://raw.githubusercontent.com/sunix/diderot/main/install.sh | sh
Installing diderot v0.9.0 (linux-x86_64) into /root/.local/bin
Installed /root/.local/bin/diderot
diderot 0.9.0
installed with install.sh in /root/.local/bin
upgrade: curl -fsSL https://raw.githubusercontent.com/sunix/diderot/main/install.sh | sh
$ cat ~/.config/diderot/install.properties
# Written by install.sh. diderot reads it to say how to upgrade this binary.
method=install-script
binary=/root/.local/bin/diderot
install_dir=/root/.local/bin
version=v0.9.0
```

The last three lines come from the installer's own final `--version`. `ProcessHandle` inside a
native image returned the binary's path, and the receipt matched it. Then the other half of the
rule, a copy of the same binary somewhere else:

```console
$ cp ~/.local/bin/diderot …/copy/diderot && …/copy/diderot --version
diderot 0.9.0
native binary, with no record of how it was installed
upgrade: download it from https://github.com/sunix/diderot/releases/latest, or reinstall with the one-liner in the README
```

Same bytes, different path, no borrowed command. Both halves of part 16's rule now hold in a real
native binary, not only in unit tests.

## Recording straight into the demo

Sun wanted to run it in a real terminal and record it, so that Claude could watch it afterwards,
and the recording must not show `./demo/demo.sh`. asciinema's `-c` makes the demo the recorded
command, so the first frame is the demo's first comment:

```bash
asciinema rec --overwrite -i 2 -t "hello-diderot" \
  -c "env DEMO_ASCIINEMA=1 ./demo/demo.sh" demo.cast
```

`DEMO_ASCIINEMA=1` is the mode the script already had, with typing and pauses. `-i 2` shortens any
silence longer than two seconds, so the time spent thinking during the Claude session doesn't
weigh on the replay. The result: 6 min 36 s, 156×29, 4,037 output events.

A `.cast` file is JSON lines of timestamped terminal output. Claude tried to install a terminal
emulator library to replay it, and the permission was refused. A forty-line script did the work
instead: strip the ANSI sequences, keep the last state of each `\r`-rewritten line, and keep the
timestamps. That reads the demo part perfectly. Claude Code's interface redraws the screen instead
of printing lines, so for that part the script searched the raw text for what mattered: the prompt,
the skill, the tools run.

## What the recording showed

The diderot part ran as written, with the 0.9.0 receipt lines appearing during installation
without the demo having asked for them. Then Claude: it loaded the skill, wrote
`src/main/java/fr/sciam/diderot/HelloDiderot.java`, a `test.sh`, and a 6.8 KB `MAKING-OF.md`. The
journal follows the skill's proof rule further than the prompt asked. A first red run, a missing
file, which the journal itself calls weak evidence. Then a mutation, to show the test has teeth:

```text
FAIL: expected: <Hello Diderot> but was: <Hello World>
```

and back to green.

The recording also showed four things to fix: the prompt to paste said `//making-of`, which Sun
corrected by hand during the take; three `bat` outputs of 70 to 150 lines scrolled past a 29-row
terminal too fast to read; the file tour listed `out/…/HelloDiderot.class`; and Claude Code's
*trust this folder?* dialog will appear on every run, because the demo recreates the folder.

## Two corrections from Sun

Sun kept two of them for now, and added a third request.

**`/making-of`, one slash.** Fixed in the prompt, the closing comment and the runbook, so that a
copy-paste invokes the skill.

**No `-y`.** The script passed `-y`, and Sun wanted the question asked. That is what part 11 built:
showing who signed a skill and asking before trusting them, which is worth showing to an audience
rather than skipping. With a terminal, simulated with `script`, the audience now sees:

```console
found sunix/making-of      oci://ghcr.io/sunix/skills/making-of
  signed by   https://github.com/sunix/ai-skills/.github/workflows/push-skill-to-oci.yml@refs/heads/main
  issuer      https://token.actions.githubusercontent.com
  Trust this signer for making-of? [y/N]
```

Without a terminal, diderot refuses rather than skipping, as part 11 decided: *"there is no terminal
to confirm the signer on… pass --yes"*. So the rehearsal mode keeps a way through,
`DEMO_INSTALL_YES=-y`, and nothing else changes:

```bash
DIDEROT_INSTALL_YES="${DEMO_INSTALL_YES-}"
…
pe "$DIDEROT install $SKILL_NAME${DIDEROT_INSTALL_YES:+ $DIDEROT_INSTALL_YES}"
```

`${VAR:+ …}` adds the flag and its space only when the variable is set. Without it, the line the
audience reads is exactly `diderot install making-of`.

**The presenter's identity, off screen.** The commits Claude makes during the demo should carry
Sun's name and email, without the audience watching a `git config`. Those two calls are plain
`git`, not demo-magic's `pe` or `pei`, so they never appear:

```bash
git -C "$DEMO_WORK" config user.name "${DEMO_GIT_NAME:-Sun Tan}"
git -C "$DEMO_WORK" config user.email "${DEMO_GIT_EMAIL:-sunix@sunix.org}"
```

The rehearsal confirms both halves: `git config --local` in `hello-diderot` shows the identity, and
the demo's output contains neither the name, nor the email, nor `git config`.

## What this leaves open

**The long `bat` outputs, `out/` in the tour, the trust dialog.** Each is a small change: a line
range for `bat`, a `! -path './out/*'` for `find`, a line in the runbook. They wait for the next
take, since Sun didn't need to record again.

**The package name.** Claude picked `fr.sciam.diderot`, most likely from the git identity it found.
Now that the demo sets its own identity, the next take will tell whether that choice follows it.
