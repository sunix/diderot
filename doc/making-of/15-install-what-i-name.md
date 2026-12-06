# Install what I name

*Part fifteen of [diderot's making-of](../../MAKING-OF.md): the README leads with the one-liner,
`diderot install <source>` adds a skill and installs just that one, and `add --help` works for the
first time.*

## The goal

Sun had just watched somebody new try diderot. That person did the obvious thing: they ran
`install` with the name of the skill they wanted, the way `npm install <pkg>` works. What came back
was a picocli error:

```console
$ diderot --version
diderot 0.8.0
$ diderot install making-of
Unmatched argument at index 1: 'making-of'
Usage: diderot install [-hV] [-C=<directory>] [--target=<targets>]...
```

Sun asked for three issues in one message (my wording):

- **[#78](https://github.com/sunix/diderot/issues/78)**: the README's Install section should come
  first.
- **[#79](https://github.com/sunix/diderot/issues/79)**: from time to time, diderot should check
  for a new version of itself and say how to upgrade, so each installation has to know how it was
  installed.
- **[#80](https://github.com/sunix/diderot/issues/80)**: `diderot install sunix/making-of` should
  add the skill and install it.

What success looks like for #80, on an empty project:

```console
$ diderot install making-of -y
found sunix/making-of      oci://ghcr.io/sunix/skills/making-of
  signed by   https://github.com/sunix/ai-skills/.github/workflows/push-skill-to-oci.yml@refs/heads/main
  issuer      https://token.actions.githubusercontent.com
locked making-of            ghcr.io/sunix/skills/making-of:latest@sha256:be3b20408b37 (tree:37b05646b6c202cf7f795c094da05f5ea758c0a1, signer ok)
added making-of            oci://ghcr.io/sunix/skills/making-of (latest, signer pinned)
installed making-of            -> .claude/skills/making-of (tree:37b05646b6c202cf7f795c094da05f5ea758c0a1 verified)
```

## The second issue already existed, mostly

Before filing anything, Claude listed the open issues and found
[#35](https://github.com/sunix/diderot/issues/35), *"Notice when a newer diderot exists, and say how
to upgrade"*. It already covered the version check and its rules: cached, opt-out, never breaks a
run. It also named the hard part and left it open: the right upgrade command depends on how this
copy was installed, and #35 only proposed to *guess* that from the executable's path.

Sun's sentence had the answer: *each installation should know how it's been installed*. So #79 is
not a duplicate of #35. It covers the piece #35 leaves open: each install channel records its
method instead of diderot guessing it. `install.sh` writes a small file, the JBang alias sets a
property, and a future Homebrew formula or Nix flake ([#77](https://github.com/sunix/diderot/issues/77))
sets it at build time. With no record, diderot names the release and links the instructions. A
comment on #35 points to #79.

## Install, first

[#81](https://github.com/sunix/diderot/pull/81) moves one section. Install sat at line 278, after
*Why*, the whole *How it works* tour and the command table. It now comes right after the intro.
The text is unchanged; the intro's *(see below)* became a link to `#install`. Sun merged it the same
day.

## `install <source>`: only the new skill

The first version of the issue left one question open: should `install <source>` install only the
new skill, or everything in the lock, the way `npm install <pkg>` does? Installing everything keeps
the disk and the lock consistent. Sun chose **only the new skill**. The answer is in part 6: `add`
pins only the skill it adds, so that nothing else in the lock moves. The same logic now applies on
disk: installing one skill must not overwrite a local edit to another.

### The options belong to the declaration, not to the command

`install <source>` has to accept exactly what `add` accepts: `--git`, `--name`, `--version`,
`--yes`, `--pin-signer`, `--no-pin-signer`, `--catalogs-file`. Copying seven option declarations
would make the two commands drift apart at the first new flag. They moved into a picocli mixin,
`commands/AddOptions.java`, and the body of `AddCommand.call()` became a static method both
commands call:

```java
static String add(CommandSpec spec, Path root, String source, AddOptions options) throws Exception {
```

It returns the name the skill was declared under. It also puts `diderot.yaml` back if anything
fails, as before. One detail changed in the move. The hint for a registry behind a firewall used
to say `` `diderot add … --git` `` literally. It now uses `spec.name()`, so a failed
`diderot install making-of` suggests `diderot install sunix/making-of --git`, the command the user
was actually typing.

`AddCommand.call()` is now three lines plus the one sentence only `add` should print:

```java
add(spec, directory.toAbsolutePath().normalize(), source, options);
spec.commandLine().getOut().println("run `diderot install` to put it on disk.");
```

### Following one command through

Open `commands/InstallCommand.java`. The `<source>` parameter is optional (`arity = "0..1"`), and
the whole new behavior fits in one branch:

```java
String only = null;
if (source != null) {
    only = AddCommand.add(spec, root, source, addOptions);
} else if (!addOptions.given().isEmpty()) {
    throw new IllegalArgumentException(addOptions.given()
            + " only applies with a <source> to add: `diderot install <source> "
            + addOptions.given() + "`.");
}
new Workspace(root, …).install(targets, only);
```

The `else if` handles `diderot install --git` with no source. picocli would accept it, and the flag
would silently do nothing. A flag that is accepted and ignored is how part 6's `--pin-signer`
nearly shipped meaning its opposite, so it gets refused here.

Then `core/Workspace.java`. `install(targets)` became `install(targets, null)`, and the overload
skips every lock entry except `only`:

```java
if (only != null && lock.skills.stream().noneMatch(s -> s.name.equals(only))) {
    throw new IOException("'" + only + "' is not pinned in diderot.lock.");
}
for (LockedSkill skill : lock.skills) {
    if (only != null && !skill.name.equals(only)) {
        continue;
    }
```

The digest check and the signer check run unchanged for the one skill that is installed.

## The bug the real CLI found

All the tests were green. Then Claude built the jar and ran the help, to see the new usage text:

```console
$ java -jar target/quarkus-app/quarkus-run.jar install --help
Unknown option: '--help'
```

The obvious suspect was the refactor, but `add --help` on 0.8.0 failed the same way:

```console
$ diderot add --help
Missing required parameter: '<source>'
```

So `add` never had a working `--help`. `mixinStandardHelpOptions = true` brings `-h/--help` and
`-V/--version`. `add` declares its own `--version`, the skill's version, and the command was left
with neither standard option. The tests never noticed because none asked for help. Once `install`
took the same options through the mixin, it broke the same way.

The fix declares help by hand in `AddOptions`, and drops `mixinStandardHelpOptions` on both
commands:

```java
@Option(names = { "-h", "--help" }, usageHelp = true, description = "Show this help message and exit.")
boolean help;
```

`diderot --version` at the top level still prints diderot's version; only these two subcommands
use `--version` for the skill.

## Proof

Four new tests in `AddRemoveTest`, run through the real command line against a local git
repository. The one that carries the decision installs a first skill, edits it on disk, then
installs a second skill by its source:

```java
Path edited = project.resolve(".claude/skills/star-button/NOTES.md");
Files.writeString(edited, "mine\n");

assertEquals(0, run(new InstallCommand(), source("skills/documentation/making-of"),
        "--version", "main", "-C", project.toString()), err.toString());

assertTrue(Files.isRegularFile(project.resolve(".claude/skills/making-of/SKILL.md")));
assertTrue(Files.isRegularFile(edited), "the other skill was left as it was on disk");
assertFalse(out.toString().contains("run `diderot install`"),
        "no advice to run the command that was just run: " + out);
```

Before the change, this test cannot pass: `install` rejects the argument, as the 0.8.0 run at the
top shows. If `install <source>` installed everything, `NOTES.md` would be deleted with the old
copy of star-button, and the second assertion would fail. The other three tests: a source with no
`SKILL.md` leaves no `diderot.yaml` and nothing on disk; `install --git --name x` without a source
is refused; and `add --help` and `install -h` both print a usage.

One existing test broke on the way, and it was a compile error, not a failure:
`eachFlagMeansWhatItSays` reads `bare.noPinSigner` directly, and the field now lives at
`bare.options.noPinSigner`. The assertions stayed the same.

```console
$ ./mvnw test -Dtest=AddRemoveTest
[INFO] Tests run: 14, Failures: 0, Errors: 0, Skipped: 0
[INFO] BUILD SUCCESS
```

The whole suite: 120 tests, none failing.

Then the same check against ghcr.io and the real catalog, with the jar from the branch. After the
`install making-of` run from the goal, I edited a file in `.claude/skills/making-of`, then
installed a second skill:

```console
$ echo mine > .claude/skills/making-of/NOTES.md
$ diderot install sunix/release-please -y
found sunix/release-please oci://ghcr.io/sunix/skills/release-please
locked release-please       ghcr.io/sunix/skills/release-please:latest@sha256:b04a1c8514bc (tree:d87753e53a07325bdeb60f35fb45b929ae4c6b33)
added release-please       oci://ghcr.io/sunix/skills/release-please (latest)
installed release-please       -> .claude/skills/release-please (tree:d87753e53a07325bdeb60f35fb45b929ae4c6b33 verified)
$ cat .claude/skills/making-of/NOTES.md
mine
$ diderot status
STATE    SKILL           DECLARED  LOCKED                                              INSTALLED  PATH
DRIFTED  making-of       latest    ghcr.io/sunix/skills/making-of:latest (1.6.0)       1.6.0      .claude/skills/making-of
ok       release-please  latest    ghcr.io/sunix/skills/release-please:latest (1.2.0)  1.2.0      .claude/skills/release-please
```

`DRIFTED` is the state part 14 built for this case: the edit is still there, and `status` says
that a plain `diderot install` would discard it. And the flag without a source:

```console
$ diderot install --git
error: --git only applies with a <source> to add: `diderot install <source> --git`.
```

The work is in [#82](https://github.com/sunix/diderot/pull/82).

## What this leaves open

**Running it twice.** `diderot install sunix/making-of` on a skill that is already declared fails
the way `add` does: *already declared*. With `npm install <pkg>`, a second run is harmless. Here,
if the declared source is the same, the friendlier answer is to install the skill and say it was
already there.

**#79 itself.** The upgrade notice still has no implementation. #79 says what each channel should
record; the format and location of that record are still to decide.
