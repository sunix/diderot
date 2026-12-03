# Which version is installed, and what it is

*Part thirteen of [diderot's making-of](../../MAKING-OF.md): `status` with versions, and a `show`
command, from [#39](https://github.com/sunix/diderot/issues/39) and
[#40](https://github.com/sunix/diderot/issues/40).*

## The goal

Once a skill is installed, diderot could tell you one thing about it: whether it had drifted. The
next questions sent you to a browser, or to `diderot.lock` with a text editor. Which `making-of` is
this? What does it do? Who published it? Is there a newer one? What changed since?

The two issues split that in two:

- **#39: `status` says which version of each skill is installed.** The lock already knows, so this
  costs no network, and it matters since ranges: `version: "^1.0.0"` doesn't say which release you
  are on, and only the lock does.
- **#40: `diderot show <name>`** is the detail behind one line of `status`: what was declared and
  what it resolved to, who signed it, the description from its `SKILL.md`, and its release notes
  from the `CHANGELOG.md` that release-please writes into every skill directory.

```console
$ diderot status
ok       making-of            ghcr.io/sunix/skills/making-of:latest (1.4.0)  .claude/skills/making-of

$ diderot show making-of --remote
…
newest     https://github.com/sunix/ai-skills#skills/documentation/making-of@6d9e0c7e684f

1.5.0  one commit per point, and open each section with the files to look at (#41)
```

## What 0.6.0 said

From the 0.6.0 jar, built from `main`, in a scratch project with making-of installed from
ghcr.io:

```console
$ diderot status
ok       making-of            .claude/skills/making-of
exit=0

$ diderot status --json
Unknown option: '--json'

$ diderot show making-of
Unmatched arguments from index 0: 'show', 'making-of'
Did you mean: diderot push?
```

## Four decisions before the code

Both issues ended on questions, and Claude asked four of them back before writing anything, each
with a recommendation.

**How wide is a `status` line?** Claude recommended a short version column (`1.4.0`, or
`main@58abd575e5a3` for git), with the full reference behind a `--verbose`. I picked the full
reference instead, `ghcr.io/sunix/skills/making-of:1.4.0`. It is what `update` prints in its
`locked` line, so `status` speaks the same language, and it never leaves you guessing which
registry a version came from. The column is as wide as its longest entry and is never cut.

**`--json` now or later?** Now, for `status` only. Most of diderot's users are agents, and once the
columns carry real data, something will start parsing them. Better to give it a format whose field
names are a contract before anyone greps the text.

**Where does `show` read from?** From the lock, the manifest and the installed copy, with no
network, the same as `status`. `--remote` is the one part that asks the source: which versions
exist, and the release notes of anything newer. `show` on a reference that isn't declared
(`show oci://…` before adding it) is left for a second step.

**What does `show` print from the changelog?** Offline, only the installed release's own notes,
since that is the one you have. `--all` prints every release the copy carries, and `--remote` prints
the releases newer than yours, which is what the issue guessed people want.

## `status` says which version, and `latest` turns out to say nothing

*Commit `4119839`: feat(status): say which version of each skill is installed, and --json. Files:
[`Workspace.java`](../../src/main/java/org/sunix/diderot/core/Workspace.java) (`SkillStatus`,
`inspect`, `releaseOf`, `status`),
[`StatusCommand.java`](../../src/main/java/org/sunix/diderot/commands/StatusCommand.java) (`toJson`),
[`StatusCommandTest.java`](../../src/test/java/org/sunix/diderot/commands/StatusCommandTest.java).*

`Workspace.status` used to compare and print in the same loop. It is now two steps. `inspect`
returns one `SkillStatus` per skill and target, and `status` prints those, which lets `--json`
reuse `inspect` without parsing the text. Open `Workspace.java` at `SkillStatus.reference`. That
method is the whole of #39's first question:

```java
SourceRef ref = SourceRef.parse(locked.source);
return ref.kind() == SourceRef.Kind.OCI
        ? ref.url() + ":" + (locked.tag == null ? "?" : locked.tag)
        : ref.url() + (ref.path().isEmpty() ? "" : "#" + ref.path()) + "@" + shortSha(locked.resolved);
```

A tag for a registry, a commit for git. The two look different on purpose, because a tag names a
release and a commit only names a point on a branch.

The test writes its lock by hand, with no registry and no network, as `status` itself needs
neither. It has three skills: a registry one, a git one, and one edited after install. Against
0.6.0's code all three tests fail, and the `--json` one doesn't even get past picocli:

```console
$ ./mvnw test -Dtest=StatusCommandTest          # Workspace and StatusCommand from main
[ERROR]   StatusCommandTest.eachLineSaysWhichVersionIsInstalled:84 … expected: <DRIFTED  github-star-button   ghcr.io/sunix/skills/github-star-button:1.1.0   .claude/skills/github-star-button
[ERROR]   StatusCommandTest.jsonCarriesWhatTheLinesLeaveOut:94 the same exit code as the text output: Unknown option: '--json'
[ERROR] Tests run: 3, Failures: 3, Errors: 0, Skipped: 0
```

They passed with the new code at once. Then I ran it on a real project, and the column answered a
different question from the one it was there for:

```console
$ diderot status
ok       making-of            ghcr.io/sunix/skills/making-of:latest  .claude/skills/making-of
```

`latest` is the tag `add` writes by default, so it is the case most projects will have, and it
says nothing about which release is installed. Matching it to a semver tag doesn't work either:
the same push gives every tag its own manifest digest ([#21](https://github.com/sunix/diderot/issues/21)),
and it would need the network. But the installed copy already answers it. Release-please keeps a
`version.txt` in each skill directory, and `diderot push` packs the whole directory, so the file
travels inside the artifact:

```console
$ cat .claude/skills/making-of/version.txt
1.4.0
```

`releaseOf` reads it, accepts it only if it looks like a version, and `described()` puts it in
parentheses when the tag doesn't already say the same thing:

```java
public String described() {
    return version == null || version.equals(locked.tag) ? reference() : reference() + " (" + version + ")";
}
```

The test's fixture changed for it: the drifted skill is now at `latest`, and its `version.txt` says
`1.1.0`.

```console
$ ./mvnw test -Dtest=StatusCommandTest
[INFO] Tests run: 3, Failures: 0, Errors: 0, Skipped: 0
```

```java
assertEquals("""
        DRIFTED  github-star-button   ghcr.io/sunix/skills/github-star-button:latest (1.1.0)  .claude/skills/github-star-button
        ok       lint                 https://github.com/foo/tools#lint@58abd575e5a3          .claude/skills/lint
        ok       making-of            ghcr.io/sunix/skills/making-of:1.4.0                    .claude/skills/making-of
        """, out.toString());
```

The `--json` output carries the same facts plus the source, the resolved manifest or commit, the
content digest, the release from `version.txt`, and the pinned signer. A missing value is written
as `null` rather than left out, so a script never has to wonder whether a field exists. The map is
built by hand in `StatusCommand.toJson` and not serialized from `SkillStatus`. Spelling out the
field names there makes the contract visible, and maps need no reflection configuration in the
native binary.

## `show`, and a release nobody published

*Commit `587dd4b`: feat(show): what a declared skill is, offline, and what is newer with --remote.
Files: [`ShowCommand.java`](../../src/main/java/org/sunix/diderot/commands/ShowCommand.java),
[`Changelog.java`](../../src/main/java/org/sunix/diderot/core/Changelog.java),
[`Workspace.java`](../../src/main/java/org/sunix/diderot/core/Workspace.java) (`declared`, `latest`),
[`ShowCommandTest.java`](../../src/test/java/org/sunix/diderot/commands/ShowCommandTest.java),
[`ChangelogTest.java`](../../src/test/java/org/sunix/diderot/core/ChangelogTest.java).*

The release notes are the part that could break, so they have their own class. The `CHANGELOG.md`
convention isn't guaranteed, so `Changelog.parse` returns no releases rather than an error when the
file doesn't look like release-please's. A bullet as release-please writes it is too noisy to show
as is. Open `Changelog.java` at `plain`:

```java
// * **making-of:** repeat goal/built/proof ([#39](…)) ([5c9701f](…))
String text = LINK.matcher(bullet).replaceAll("$1");    // links become their text
text = SCOPE.matcher(text).replaceFirst("");             // the scope is the skill being shown
text = COMMIT.matcher(text).replaceAll("");              // a hash means nothing outside its repository
// repeat goal/built/proof (#39)
```

`ChangelogTest` runs it on a copy of ai-skills' own changelog.

`ShowCommand` reuses `inspect` from the previous point, so the first line of `show` is the
`status` line, `described()` included. `--remote` calls `Workspace.latest`, which for a registry
lists the semver tags and pulls the newest one into the cache to read its `CHANGELOG.md`, and for
git fetches the declared branch. `Changelog.newerThan` then keeps the releases listed above the
installed one.

`show` didn't exist before, so a red run of the whole command would prove nothing. The one that
counts is on `--remote`. The test uses a local git repository where making-of is released twice
and the project locked the first release. With the `newerThan` filter removed, the already-installed
1.3.0 shows up as "newer":

```console
$ ./mvnw test -Dtest='ShowCommandTest#remote*'      # newerThan removed
[ERROR] Tests run: 1, Failures: 1, Errors: 0, Skipped: 0
$ ./mvnw test -Dtest='ShowCommandTest,ChangelogTest'  # restored
[INFO] Tests run: 8, Failures: 0, Errors: 0, Skipped: 0
```

Then the real run, on two scratch projects with making-of installed, one from ghcr.io and one from
git:

```console
$ diderot show making-of --remote            # from ghcr.io
making-of  ghcr.io/sunix/skills/making-of:latest (1.4.0)
           declared   latest → latest
           installed  .claude/skills/making-of (tree:b22ca3276855… ok)
           signed by  https://github.com/sunix/ai-skills/.github/workflows/push-skill-to-oci.yml@refs/heads/main
           issuer     https://token.actions.githubusercontent.com

Create or update a first-person, blog-style "making-of" journal (MAKING-OF.md) recording how a
…
1.4.0  repeat goal/built/proof per point, paired on the same test (#39)

available  1.4.0, 1.3.0, 1.2.0, 1.1.0
newest     ghcr.io/sunix/skills/making-of:1.4.0, nothing newer in its release notes

$ diderot show making-of --remote            # from git
…
newest     https://github.com/sunix/ai-skills#skills/documentation/making-of@6d9e0c7e684f

1.5.0  one commit per point, and open each section with the files to look at (#41)
       review remarks written into the draft, and a guard so none ship (#44)
```

The two answers disagree. Git has a 1.5.0 that the registry doesn't. ai-skills' release PR for it
had been merged that afternoon, so I looked at the release workflow:

```console
$ gh run list --workflow "Release Please" --limit 5
2026-12-03T21:12 startup_failure
2026-12-03T20:50 startup_failure
2026-10-24T16:48 startup_failure
2026-09-18T13:18 success
```

It has failed at startup since October 24, the day signing landed in ai-skills. The called
publishing workflow asks for `id-token: write`, and the job that calls it doesn't grant it. So the
1.5.0 release was never tagged, never created, never published. The question #40 opens with, *is
there a newer one?*, was the one that found it. The fix is ai-skills' business, and it got its own
PR.

## Following one `diderot show making-of --remote` through the code

`ShowCommand.call` builds a `Workspace` and asks `inspect` for every copy of the skill, one per
target. If there are none, the skill isn't in the lock and the command stops with a pointer to
`status`. The first line is `SkillStatus.described()`, the same text `status` prints. `declared`
reads the manifest entry, and `resolvedVersion` reads the lock's tag, or its commit for git. Each
copy gets an `installed` line with its state, and the lock's `signer` gives the two signer lines.

Everything after the blank line comes from the first installed copy: the description from the
`SKILL.md` frontmatter, wrapped at 100 columns, then the installed release's notes, which
`Changelog.parse` reads and `ownRelease` picks by `version.txt`. With `--remote`,
`Workspace.latest` is the only call that leaves the machine. Its `Latest` record carries the newest
reference, the semver tags and that version's changelog, and `Changelog.newerThan` cuts that
changelog at the installed release.

The tests follow the same split. `ChangelogTest` covers the parsing alone. `StatusCommandTest` and
`ShowCommandTest` go through picocli on projects whose lock is written by hand, and `--remote` is
tested against a local git repository, so none of them needs a registry. The whole suite: 112
tests, the 101 of 0.6.0 and 11 new ones, none skipped and none failing.

## What this leaves open

**`show` before adding.** `show oci://ghcr.io/sunix/skills/making-of` on a skill not declared yet
is how you'd decide whether to add it. That's the second step #40 anticipated. `--remote` already
pulls the artifact, so most of the pieces exist.

**`--remote` reads notes it hasn't verified.** The newest version is pulled into the cache without
checking its signature. Only its changelog is shown, and nothing is installed, but `show` could say
whether that version is signed by the pinned signer before quoting it.

**`version.txt` is a release-please habit, not a standard.** A skill published another way has no
such file, and then `status` shows the tag alone. The Agent Skills frontmatter allows a `metadata`
map, which would be a more neutral place for a version if the format ever settles on one.

**No `show --json`.** `status --json` exists because agents parse it. `show` will need the same
once it is used the same way.
