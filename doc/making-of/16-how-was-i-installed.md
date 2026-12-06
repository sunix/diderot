# How was I installed?

*Part sixteen of [diderot's making-of](../../MAKING-OF.md): each install channel leaves a record,
`diderot --version` reads it, and `update` and `push` say when a newer diderot exists and give
the exact command that upgrades this copy.*

## The goal

0.8.0 only knew its own number:

```console
$ diderot --version
diderot 0.8.0
```

[#35](https://github.com/sunix/diderot/issues/35) had asked since August for a line after `update`
saying a newer diderot exists and how to get it. It also named why nobody had written that line:
the upgrade command depends on how this copy was installed. Part 15 split that question out as
[#79](https://github.com/sunix/diderot/issues/79), from Sun's sentence: *each installation should
know how it's been installed*.

What success looks like, through JBang:

```console
$ diderot --version
diderot 0.8.0
installed with JBang
upgrade: jbang app install --force diderot@sunix
```

and on stderr after an `update`, once a newer release exists:

```
diderot 0.9.0 is available (you have 0.8.0):
  curl -fsSL https://raw.githubusercontent.com/sunix/diderot/main/install.sh | sh
(DIDEROT_NO_UPDATE_CHECK=1 turns this check off.)
```

## Two questions before any code

#79 ended with open questions, and Claude asked two of them before writing anything.

**Where does the installer write its record?** Next to the binary, a dotfile in `~/.local/bin`,
leaves clutter in a shared directory and stays behind after a plain `rm diderot`. In the config
directory, it survives the binary it describes. The option Sun picked keeps the config directory
and fixes that second problem: the record names the binary by absolute path, and only that binary
believes it.

**How far does the PR go?** Claude recommended recording the method and showing it in
`--version`, and leaving the network check to #35 for later. Sun chose to do both. Recording the
method without a notice that uses it would have been half a feature.

## The record, and who believes it

Start at the end of `install.sh`, right after the binary lands:

```sh
install_dir_abs="$(cd "$INSTALL_DIR" && pwd -P)"
receipt_dir="${XDG_CONFIG_HOME:-$HOME/.config}/diderot"
…
    echo "method=install-script"
    echo "binary=$install_dir_abs/diderot"
    echo "install_dir=$install_dir_abs"
    echo "version=$version"
} > "$receipt_dir/install.properties"
```

`pwd -P` matters because `DIDEROT_INSTALL_DIR` can be relative or go through a symlink, and the
receipt is compared with a real path later. If the write fails, the installer prints a note and
carries on. A missing receipt only costs a less specific upgrade hint, so it is no reason to fail
an install.

The reading side is `selfupdate/Installation.java`. `detect` checks the channels in a fixed order:

```java
if ("jbang".equals(properties.apply("diderot.install"))) {
    return new Installation(Method.JBANG, null);
}
if (nativeImage) {
    Optional<Installation> recorded = readReceipt(receipt, executable);
    if (recorded.isPresent()) {
        return recorded.get();
    }
    return new Installation(Method.NATIVE_UNKNOWN, null);
}
return new Installation(Method.JAR, null);
```

JBang can't write a file at install time, but an alias can pass JVM options, so the alias says it
itself: `"java-options": ["-Ddiderot.install=jbang"]`. That line had to go in two places:
this repository's `jbang-catalog.json`, and [sunix/jbang-catalog](https://github.com/sunix/jbang-catalog/pull/1),
which `diderot@sunix` actually resolves. Without the second one, the main JBang path would have
reported itself as a bare jar.

The receipt is read only in a native image, because install.sh only ever installs native binaries.
And it is believed only by the binary it names:

```java
if (!"install-script".equals(props.getProperty("method")) || binary == null
        || !sameFile(Path.of(binary), executable.get())) {
    return Optional.empty();
}
```

`executable` is `ProcessHandle.current().info().command()`, the running process's own path.
`Files.isSameFile` resolves symlinks on both sides. A copy downloaded into `~/Downloads` next to
an install.sh copy does not borrow its upgrade command, and neither does a binary installed after
the receipt's binary was deleted.

When nothing is recorded, nothing is guessed:

```java
case NATIVE_UNKNOWN, JAR -> Optional.empty();
```

and the advice becomes "download it from the releases page". #35 had already said that a wrong
upgrade command is worse than none.

One detail of the installer command came up while writing its test. A custom install directory has
to reach the installer, and the obvious spelling doesn't do that:

```java
case INSTALL_SCRIPT -> Optional.of("curl -fsSL " + INSTALLER + " | "
        + (installDir == null || installDir.equals(home.resolve(".local/bin")) ? ""
                : "DIDEROT_INSTALL_DIR=" + installDir + " ")
        + "sh");
```

`DIDEROT_INSTALL_DIR=/opt/bin curl … | sh` sets the variable for `curl`, and the `sh` that runs the
installer never sees it. It has to sit on the right of the pipe.

## The check, and its five rules

`selfupdate/UpdateCheck.java` implements the rules #35 had written down in August, and each rule
shows in the code.

**The opt-out comes before any I/O**, so the first lines of `newerThan` are:

```java
String off = env.apply("DIDEROT_NO_UPDATE_CHECK");
if (off != null && !off.isBlank()) {
    return Optional.empty();
}
```

**At most one network call a day.** `latest()` reads `$XDG_CACHE_HOME/diderot/latest-release`
and returns the cached answer if it is less than a day old. Otherwise it asks
`api.github.com/repos/sunix/diderot/releases/latest`, with a two-second timeout. The interesting
part is what happens when that fails:

```java
} catch (Exception e) {
    // Offline, rate-limited, firewalled: remember that it was tried, so the next command
    // does not pay the timeout again, and keep the last answer that was known.
    tag = cached.getProperty("latest", "");
}
writeCache(now, tag);
```

Caching only successes would make someone on a plane pay two seconds on every `update`. The failure
is cached as well, and keeps the last release it knew.

**It never breaks a run.** `noticeIfNewer` catches everything, and the commands call it only after
their real work succeeded:

```java
UpdateCheck.noticeIfNewer(spec.commandLine().getErr());
return 0;
```

**Only `update` and `push` check**, the two commands that need the network anyway. `install` and
`status` stay offline, as part 14 needs them to be.

**No release candidates.** GitHub's `/releases/latest` is the newest release that is not a
pre-release. And versions are compared as semver, so a build from main, `1.0.0-SNAPSHOT`, is never
told about 0.8.0.

`--version` uses the same `Installation`, in `BuildVersionProvider`. A person wondering why the
notice suggests a given command can run `diderot --version` and see where it came from.

## Proof

All of this runs without the network in the tests. `UpdateCheck` takes the environment, the cache
path, a `Clock` and the call to GitHub as arguments, so the tests pass a fixed clock and a fake
GitHub that counts how often it was asked. The test for the caching rule:

```java
assertEquals(Optional.of("0.9.0"), check(Map.of(), NOW, github("v0.9.0")).newerThan("0.8.0"));
assertEquals(Optional.of("0.9.0"), check(Map.of(), NOW.plus(Duration.ofHours(23)), github("v0.9.1"))
        .newerThan("0.8.0"), "within the day, the cached answer");
assertEquals(1, calls.get());
```

Twenty-three hours later GitHub would say `v0.9.1`, and the check still answers `0.9.0` with one
call counted. A second test checks the same thing offline: two failures five minutes apart cost one
call. And `theOptOutComesBeforeAnyFileOrNetwork` asserts that not even the cache directory was
created.

On the receipt side, the test for the rule that matters most writes a receipt for
`~/.local/bin/diderot` and runs `detect` as a different binary:

```java
Installation found = detect(Map.of(), Optional.of(downloadedByHand), true);

assertEquals(Method.NATIVE_UNKNOWN, found.method());
assertTrue(found.upgradeCommand(home).isEmpty(), "no command it cannot stand behind");
```

These are new classes, so there was no red run before the change: on 0.8.0 the tests don't
compile. What they pin is the behavior: a wrong command is never printed, and the network is
never called twice in a day.

```console
$ ./mvnw test -Dtest='InstallationTest,UpdateCheckTest'
[INFO] Tests run: 7, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 0.162 s -- in org.sunix.diderot.selfupdate.InstallationTest
[INFO] Tests run: 7, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 0.059 s -- in org.sunix.diderot.selfupdate.UpdateCheckTest
[INFO] Tests run: 14, Failures: 0, Errors: 0, Skipped: 0
[INFO] BUILD SUCCESS
```

The whole suite: 134 tests, none failing. Surefire sets `DIDEROT_NO_UPDATE_CHECK=1`, so no test,
present or future, ever asks GitHub.

Then the real thing, with the JVM jar. First the two channels a jar can be:

```console
$ java -jar target/quarkus-app/quarkus-run.jar --version
diderot 0.8.0
running from a jar
upgrade: download diderot.jar from https://github.com/sunix/diderot/releases/latest
$ jbang diderot@/…/jb/jbang-catalog.json --version
diderot 0.8.0
installed with JBang
upgrade: jbang app install --force diderot@sunix
```

The second run goes through a local JBang catalog with the same `java-options`, pointed at the jar
just built. That is the check that JBang really passes an alias's options to the JVM, which the
whole JBang branch depends on.

Then a real `update` against GitHub, with an empty cache. Watch the cache file, not the output:

```console
$ diderot update
locked making-of            ghcr.io/sunix/skills/making-of:latest@sha256:be3b20408b37 (…)
locked release-please       ghcr.io/sunix/skills/release-please:latest@sha256:b04a1c8514bc (…)
wrote diderot.lock
$ cat ~/.cache/diderot/latest-release
checked=1796585802
latest=v0.8.0
```

GitHub answered `v0.8.0`, the same as the running version, so there was no notice, which is
correct. A second `update` read the cache, and with `DIDEROT_NO_UPDATE_CHECK=1` nothing was read
or written.

I tried to show the notice for real by running the jar with `-Dquarkus.application.version=0.7.0`.
Quarkus refused: *"quarkus.application.version is set to '0.7.0' but it is build time fixed to
'0.8.0'"*. The version is baked in at build time, which is what `BuildVersionProvider` was written
for in part 3. The notice's exact text is therefore proven by `UpdateCheckTest`, not by a real run.
The first real notice will appear when 0.9.0 is released.

## What isn't proven yet

**The native receipt path, half of it.** Only a native binary reads the receipt, through
`ProcessHandle.current().info().command()` and the `org.graalvm.nativeimage.imagecode` property.
The native build ran out of resources on this machine twice, so I opened
[#83](https://github.com/sunix/diderot/pull/83) and left it to CI. CI's `native-smoke` job builds
the image and runs `--version` on it, and its log answers the first half of the question:

```console
$ target/diderot-*-runner --version
diderot 0.8.0
native binary, with no record of how it was installed
upgrade: download it from https://github.com/sunix/diderot/releases/latest, or reinstall with the one-liner in the README
```

The binary knows it is native: in the jar the same line said *running from a jar*. The runner has
no receipt, so `NATIVE_UNKNOWN` is the right answer there. The other half is a receipt actually
believed, through `ProcessHandle` inside a native image. That takes a real `curl … | sh` of the
first release with this code, followed by `diderot --version`.

**Homebrew and Nix** ([#77](https://github.com/sunix/diderot/issues/77)) don't exist yet. When they
do, their formula or flake will set the same kind of marker at build time, and `Installation`
gains one case.
