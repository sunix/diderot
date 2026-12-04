# Three places a version lives

*Part fourteen of [diderot's making-of](../../MAKING-OF.md): `status` shows what diderot.yaml
declares, what diderot.lock pins and what is installed, side by side, and `update` says when
`install` is next.*

## The goal

The day after 0.7.0, Sun tried it on a real project and wrote back (in French, translated):

> I did a `diderot update`, pinned the signer, fine, but with `diderot status` I see making-of's
> latest, maybe as 1.4.0. It says drifted. Maybe it's what I have in the lock? Or not? As soon as I
> do `diderot install` it's fine, I have ok 1.5.0. I find it confusing, you can get lost between
> what's in diderot.yaml, the .lock, and what is really installed. Can we make that clear in
> status? And maybe tell the user to run install after an update?

Two requests: `status` should keep the three places apart, and `update` should say that the disk
has not followed yet.

## What 0.7.0 said, and why it was confusing

`update` had done its job: it resolved `latest` to 1.5.0 and wrote the lock. It writes only the
lock, as `helm dependency update` does, and `install` puts the lock on disk. Between the two
commands, 0.7.0's `status` printed one line:

```console
DRIFTED  making-of            ghcr.io/sunix/skills/making-of:latest (1.4.0)  .claude/skills/making-of
```

That line was right, and it still misled. The column mixed two places: `:latest` came from the
lock, `(1.4.0)` from the `version.txt` on disk. Read as a whole, it says "the lock pins 1.4.0",
which is false. The word `DRIFTED` adds to it: part 13 used it for a copy edited by hand, and
nothing had been edited. The lock had moved, and the disk was simply one command behind.

So the fix is not a better word for one column. Each place gets its own column, and the state says
which step to run next.

## The lock learns two things

Offline, `status` can compare the lock with the disk (the digest) but knows little else. Two
fields in each lock entry fill the gap:

- **`release`**, the `version.txt` inside the locked content, read at `update` time: from the
  pulled artifact for a registry, with `git show` for git. With it, "the lock pins 1.5.0, the disk
  holds 1.4.0" becomes a comparison, not a guess. That is the `OUTDATED` state.
- **`declared`**, the version diderot.yaml asked for when the entry was written. Editing
  `version: 1.4.0` into `version: latest` and forgetting `update` used to leave `status` saying `ok`,
  because the disk did match the lock. The lock just no longer matched what anyone asked for. Helm
  solves this with a digest of `Chart.yaml`'s dependencies in `Chart.lock`. One field per entry
  does the same and can say which entry changed.

Both are additive: a lock from 0.7.0 still reads, and the next `update` fills them in.

## The states, in the order a change travels

The state names the first step that does not hold, because that step is the command to run:

| State | Between | Fix |
|---|---|---|
| `UNLOCKED` | diderot.yaml → lock: declared and not locked, or locked for another version | `update`, then `install` |
| `UNDECLARED` | diderot.yaml → lock: locked, no longer declared | `update` |
| `MISSING` | lock → disk: nothing installed | `install` |
| `OUTDATED` | lock → disk: another release on disk | `install` |
| `DRIFTED` | lock → disk: same release, other bytes | `install`, which discards the edits |

Under the table, one sentence per problem names the command. That sentence is also the `advice`
key of `status --json`, so an agent reading it doesn't have to translate states into commands.

`DRIFTED` claims an edit only when it can prove one: the same release on both sides. A 0.7.0 lock
has no release, and neither has a git skill without `version.txt`. In those cases the sentence says
"edited, or locked again since `diderot install`" rather than accuse anyone of editing.

## The real run

On a scratch project, against ghcr.io, with the jar built from this branch. `version: 1.4.0`, then
`update` and `install`:

```console
$ diderot update
  signed by   https://github.com/sunix/ai-skills/.github/workflows/push-skill-to-oci.yml@refs/heads/main
  issuer      https://token.actions.githubusercontent.com
locked making-of            ghcr.io/sunix/skills/making-of:1.4.0@sha256:8eab06b25d3f (tree:b22ca3276855157ff2b9974c95ea38cfb585fd49, signer ok)
pinned making-of            signer in diderot.yaml
wrote diderot.lock
not installed yet: making-of not installed → 1.4.0: run `diderot install`.
$ diderot install
installed making-of            -> .claude/skills/making-of (tree:b22ca3276855157ff2b9974c95ea38cfb585fd49 verified)
$ diderot status
STATE  SKILL      DECLARED  LOCKED                                INSTALLED  PATH
ok     making-of  1.4.0     ghcr.io/sunix/skills/making-of:1.4.0  1.4.0      .claude/skills/making-of
```

Then `version: latest` in diderot.yaml, which 0.7.0 would have called `ok`:

```console
$ diderot status
STATE     SKILL      DECLARED  LOCKED                                INSTALLED  PATH
UNLOCKED  making-of  latest    ghcr.io/sunix/skills/making-of:1.4.0  1.4.0      .claude/skills/making-of

making-of: diderot.yaml asks for version latest instead of 1.4.0 since diderot.lock was written: run `diderot update`, then `diderot install`.
```

And Sun's exact situation, `update` without `install`:

```console
$ diderot update
locked making-of            ghcr.io/sunix/skills/making-of:latest@sha256:1fdad9bdcb45 (tree:f42ce63985a4d6652034c3b5f836b0ca206d9864, signer ok)
wrote diderot.lock
not installed yet: making-of 1.4.0 → 1.5.0: run `diderot install`.
$ diderot status
STATE     SKILL      DECLARED  LOCKED                                         INSTALLED  PATH
OUTDATED  making-of  latest    ghcr.io/sunix/skills/making-of:latest (1.5.0)  1.4.0      .claude/skills/making-of

making-of: diderot.lock pins 1.5.0, .claude/skills/making-of still holds 1.4.0: run `diderot install`.
$ diderot install
installed making-of            -> .claude/skills/making-of (tree:f42ce63985a4d6652034c3b5f836b0ca206d9864 verified)
$ diderot status
STATE  SKILL      DECLARED  LOCKED                                         INSTALLED  PATH
ok     making-of  latest    ghcr.io/sunix/skills/making-of:latest (1.5.0)  1.5.0      .claude/skills/making-of
```

## A tour of the change

Files to look at: `core/LockFile.java`, `core/Workspace.java` (`SkillStatus`, `inspect`, `status`,
`remindToInstall`), `commands/StatusCommand.java`, `commands/ShowCommand.java`.

`inspect` used to walk the lock only. It now walks the union of diderot.yaml and the lock, so a
skill present in only one of them gets a line. `SkillStatus` carries both entries: `declared` is
null for a skill that is only locked, `locked` for one that is only declared. `described()` now
reads the lock alone. Its fallback, for a lock without a release, borrows the installed one only
when the digest matches, which is the one case where the two are the same bytes.

`update` ends with `remindToInstall()`, which runs the same `inspect` and lists what the disk does
not hold yet. When nothing is pending, it prints nothing.

`show` uses the same states for its `installed` lines, and prints the same advice.

`status --json` changed one key: 0.7.0's `version`, which was the installed release, became
`installed`, next to `declared` and `release`. A day after the release, renaming it costs less than
keeping a name that means the wrong place.

The tests: `StatusCommandTest` grew from three cases to six (Sun's case, an edited manifest, an old
lock), and `WorkspaceEndToEndTest` checks the reminder through update → install → update against a
local git repository whose skill carries `version.txt`. Those tests commit with git, and this
machine's git signs every commit with GPG; with no one to type the passphrase, `git commit` waited
until the test's timeout. They ran with `commit.gpgsign=false` passed through `GIT_CONFIG_*`
environment variables, and the user's configuration stayed as it was. The whole suite: 116 tests,
none failing.

## What this leaves open

**`install` doesn't remove.** An `UNDECLARED` skill leaves the lock at the next `update`, but its
directory stays on disk, and `status` no longer mentions it. Helm deletes charts that left
`Chart.yaml`; diderot would need to know which directories it owns before it deletes one.

**`OUTDATED` doesn't say which way.** A lock moved back to 1.3.0 reads the same as one moved
forward. Comparing the two releases as semver would let the advice say "newer" or "older".
