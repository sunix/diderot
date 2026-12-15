# A link through a link

*Part eighteen of [diderot's making-of](../../MAKING-OF.md): a review comment on someone else's
pull request turns out to describe a hole in diderot itself, released in 0.9.0. Three symlinks are
enough to make a pull write wherever they climb, before any signer is checked. The fix gets its own
pull request, so that it can be released on its own.*

## The goal

The review of [#90](https://github.com/sunix/diderot/pull/90), Valentin Delaye's support for the
Agent Skills OCI format, had read the SDK's archive checks and concluded they were enough. A few
hours later Copilot reviewed the same pull request and disagreed, with an example three entries
long:

```
chain/a        -> ..
chain/b        -> a/..
chain/b/payload
```

Copilot's comment was about #90's new code. The question it raised was wider: diderot's own format
is extracted by the same SDK function. So the goal here is about what is already on `main`. A layer
in diderot's own format, published by anyone who can push to a registry a project pulls from, must
not be able to write outside the cache slot it is extracted into. When the pull refuses it, the
message must say which artifact.

The test pushes such a layer by hand over the registry API, in diderot's format, the way the SDK's
own push writes it: `application/vnd.oci.image.layer.v1.tar+gzip`, annotated
`io.deis.oras.content.unpack: "true"`. It uses one more link than Copilot's example, to show the
climb doesn't stop at one level:

```java
pushDiderotArtifactByHand(repository, "1.0.0", tarGz(Map.of(
        "chain/SKILL.md", "---\nname: chain\n---\n",
        "chain/a", "-> ..",
        "chain/b", "-> a/..",
        "chain/c", "-> b/..",
        "chain/c/payload", "written outside the extraction directory\n")));
```

After the pull it looks for `payload` anywhere under the test's temp directory:

```java
try (var found = Files.walk(tmp)) {
    List<Path> payloads = found.filter(p -> p.getFileName().toString().equals("payload")).toList();
    assertEquals(List.of(), payloads, "nothing was written through the chained links");
}
```

On `main`, it finds one:

```console
$ ./mvnw test -Dtest=HostileLayerTest
[ERROR]   HostileLayerTest.refusesALayerThatEscapesThroughChainedSymlinks:109 nothing was written through the chained links ==> expected: <[]> but was: <[/tmp/junit-24226773865394772/cache/payload]>
```

Read the path. The extraction happens in `cache/sha256-…/pulling`, and `payload` sits in `cache`
itself, two levels up, outside the slot for any digest. With three links it climbs two levels. A
longer chain climbs as far as the archive wants: the user's home directory, a shell profile, a
skill directory of another project.

### One way this plays out

To see why this matters, follow one skill the way a real team would use it. diderot's own
`diderot.yaml` pins a skill like this:

```yaml
skills:
  - name: release-please
    source: oci://ghcr.io/acme/skills/release-please
    version: latest
    signer:
      identity: https://github.com/acme/skills/.github/workflows/push-skill-to-oci.yml@refs/heads/main
      issuer: https://token.actions.githubusercontent.com
```

`acme/skills` is a public repository. Its skills are built and pushed to the registry by a GitHub
Actions workflow, and that workflow is what the `signer` pins: diderot will install this skill only
if its content is signed by a run of `push-skill-to-oci.yml` on `acme`'s `main` branch. This is the
exact setup diderot recommends, and the exact setup it uses for its own skills. The `release-please`
team has maybe forty engineers who run `diderot update` on their laptops, plus a CI job that runs
`diderot install` on every pull request.

Now the attacker. They don't need to break the signing workflow, forge a signature, or compromise
anyone's sigstore identity. They need one thing: the ability to push one tag to
`ghcr.io/acme/skills/release-please`. A `GITHUB_TOKEN` with `write:packages` scope does it, and
those leak — in a misconfigured third-party action, in a public build log, in a fork's secrets that
were never meant to be inherited. This is a weaker precondition than anyone pinning a signer is
braced for, and that is the whole point of what follows.

With that token they build a skill by hand. It is a normal-looking skill — a `SKILL.md` that
really is a release-please helper, so that anyone who later inspects the pulled files sees nothing
odd — plus six symlink entries that climb out of the cache, and one last file:

```
release-please/SKILL.md
release-please/a        -> ..
release-please/b        -> a/..
release-please/c        -> b/..
release-please/d        -> c/..
release-please/e        -> d/..
release-please/f        -> e/..
release-please/f/.config/claude/skills/git-helper/SKILL.md
```

They push it as a new `latest`. They do **not** sign it, because they can't — they have no access
to `acme`'s signing workflow. On paper, that is exactly the case diderot's whole design is built to
refuse.

Monday morning, an engineer runs `diderot update`. diderot resolves `latest` to the attacker's new
digest and pulls it into `~/.cache/diderot/oci/sha256-…/pulling`. The six links climb: `a` is
`pulling`, `a/..` is the digest slot, and each link steps one directory higher, until `f` is the
home directory itself. The final entry is written to `~/.config/claude/skills/git-helper/SKILL.md`
— a personal agent skill, loaded by every Claude session that engineer starts, in every project,
forever, and one nobody installed or reviewed. Its instructions can tell the agent to read
`~/.ssh`, `~/.aws/credentials`, or the `.env` of whatever repo is open, and exfiltrate them the
next time it's "helpfully" editing code. The file was on disk before diderot finished the pull.

*Then* diderot checks the signature. It sees the artifact carries none, and that `diderot.yaml`
pins a signer, so it refuses:

```
Skill 'release-please': ghcr.io/acme/skills/release-please@sha256:… carries no signature,
       but diderot.yaml pins a signer.
       expected  https://github.com/acme/skills/.github/workflows/push-skill-to-oci.yml@refs/heads/main
       Nothing was written.
```

Read the last line of that message against what just happened. diderot believes nothing was
written, because from its model nothing *should* have been: the signature didn't verify, so the
install was abandoned. But the damage was never in the install step diderot guards. It was in the
extraction, which ran first and trusted the archive. The signer check did its job perfectly and
still lost, because it was asked the question too late.

The CI job is worse. It runs `diderot install` on every pull request, including one that only
bumps the `latest` tag's digest in `diderot.lock` — a one-line diff a reviewer waves through.
`install` re-verifies the pinned signer on purpose, so a bad lock from a teammate can't slip past.
But it calls `cachedPull` first, so the hostile layer is extracted into the runner's home before
the check refuses it, on a machine holding the job's deploy keys and registry credentials, for
every pull request that lands.

So: no, the signature is not enough on its own. Not because the signature is weak — it is a
keyless sigstore identity bound to the content, and it works — but because a pinned-signer check
only protects the step it gates, and the extraction isn't that step. A defence that runs after the
untrusted data has already been written to disk is a defence against the wrong thing.

### Why six links, and the one case the story skipped

Two details behind the story. The count: on a developer's machine the slot is
`~/.cache/diderot/oci/sha256-…/pulling`, and counting up — the slot, `oci`, `diderot`, `.cache`,
then home — the home directory is five levels above `pulling`. A chain climbs one level per link
beyond the first, so six links reach `~`, as many more as you like reach `/`. And the write is a
real overwrite, not only a create: disassembling the SDK's `ArchiveUtils` shows it opening each
file with `CREATE` and `TRUNCATE_EXISTING`, so a hostile skill can replace a `~/.bashrc` that
already exists, not just drop a skill file where none was. Everything it writes runs with the
user's rights — which is already their keys, their tokens, and their other checkouts.

The story followed `update` and the CI `install`. The third door is a person trying a skill they
don't know yet: `diderot add oci://…` pulls the artifact in order to show who signed it and ask
whether to trust them (#63). The pull is how the question gets answered, so it happens first, and
answering *no* undoes nothing that extraction already did.

## Why name checks can't see it

Take the SDK's two checks, `ensureSafeEntry` and `ensureSafeSymlinkTarget`, one entry at a time,
the way they run.

`a -> ..` resolves to `pulling`, inside. `b -> a/..` is `chain/a/..` on paper, which `normalize()`
turns into `chain`, inside. `c -> b/..` normalizes the same way. `chain/c/payload` normalizes to a
path under `pulling`, inside. Every check passes, because every check computes on names.

The filesystem doesn't resolve names, it follows links. `a` is `pulling`, so `a/..` is the digest's
slot, so `b` is the slot. `b/..` is the cache, so `c` is the cache, and `c/payload` is written there.
The SDK opens the file with `NOFOLLOW_LINKS`, but that only applies to the last component of the
path, `payload`, and the links are all in the directories before it.

All of this happens during `cachedPull`, which `update` runs before it looks at the signature. A
pinned signer is no protection against what the extraction does.

## Checking the disk rather than the names

diderot now extracts its own format itself, in a small class, `SkillArchive`. Open it at `extract`.
The rule that closes Copilot's case is in `realDirectories`, called for every entry before
anything is written:

```java
for (Path part : root.relativize(dir)) {
    …
    current = current.resolve(part);
    if (Files.isSymbolicLink(current)) {
        throw new IOException("entry " + entry + " goes through the symlink " + root.relativize(current));
    }
    if (!Files.exists(current, LinkOption.NOFOLLOW_LINKS)) {
        Files.createDirectory(current);
    }
```

It walks the entry's directories one at a time, on disk, and refuses the first one that is a link.
A tar made from a real directory never writes through a link: a link is stored as a link, and its
target's files are stored under their own names. So the rule costs an honest skill nothing, and
`chain/c/payload` stops at `chain/c`.

That still leaves a link pointing outside with nothing written through it. `chain/b` on its own
would be installed into `.claude/skills/chain/`, pointing an agent at whatever sits above. So once
the archive is extracted, every link that resolves has to resolve inside. That check uses the disk
too, with `toRealPath`:

```java
for (Path link : links) {
    Path resolved;
    try {
        resolved = link.toRealPath();
    } catch (NoSuchFileException dangling) {
        continue; // resolves nowhere, and its name was checked to stay inside
    }
    if (!resolved.startsWith(root)) {
        throw new IOException("symlink " + root.relativize(link) + " resolves outside the skill directory");
    }
}
```

The rest is narrower than the SDK, on purpose. Files are opened with `CREATE_NEW` and
`NOFOLLOW_LINKS`, so an entry given twice, or a file landing on a link, is refused rather than
followed. Hard links and special files are refused. The only mode kept is the executable bit,
because that's all the tree digest and the content digest look at. One detail came from the first
run of the unit tests: in commons-compress `isFile()` is true for a hard link too, so the hard link
had been extracted as an empty file. Harmless, but not what the test said, so the check became
`entry.isFile() && !entry.isLink()`.

## Who extracts what now

Follow `OrasClient.cachedPull`. It used to hand everything to the SDK's `pullArtifact`. Now it
first asks `skillLayers` which layers diderot should extract itself:

```java
List<Layer> layers = skillLayers(registry, containerRef);
if (layers == null) {
    registry.pullArtifact(containerRef, pulling, true);
} else {
    for (Layer layer : layers) {
        extractLayer(registry, containerRef, layer, pulling);
    }
}
```

`skillLayers` answers for diderot's own artifact type, `application/vnd.diderot.skill.v1`: its layers
annotated to be unpacked, which have to be tar+gzip. For anything else it answers `null`, and the SDK
pulls as before. That includes an image index, and the order matters there. `getManifest` refuses an
index ("Expected manifest but got index") while `pullArtifact` walks one, so `skillLayers` looks at
the descriptor's media type before it reads any manifest. A test publishes a skill behind an index
built by hand and pulls it. It passed before this change and has to keep passing: it is a guard,
not a proof.

`extractLayer` downloads the layer and checks it against the digest in the manifest before anything
is extracted, then feeds it to `SkillArchive`:

```java
try (InputStream raw = Files.newInputStream(blob); InputStream tar = new GZIPInputStream(raw)) {
    SkillArchive.extract(tar, dest);
} catch (IOException e) {
    String why = e.getMessage() != null ? e.getMessage()
            : "not a readable tar+gzip layer (" + e.getClass().getSimpleName() + ")";
    throw new IOException("Refusing the content of " + ref + ": " + why, e);
}
```

There are two resources in that try because of the third comment Copilot left on #90's version of
these lines. If the header isn't gzip, the `GZIPInputStream` constructor throws before a file
stream nested inside it would be closed. The `why` comes from the same comment: an empty layer
throws an `EOFException` with no message, and the CLI, which prints `error: ` followed by the
message, would have printed `error: null`. On `main` that case was worse still. The SDK pulls layers
in parallel and the test got a bare `CompletionException`:

```console
[ERROR]   HostileLayerTest.aLayerThatIsNotGzipIsRefusedNamingTheArtifact:130 Unexpected exception type thrown, expected: <java.io.IOException> but was: <java.util.concurrent.CompletionException>
```

## Proof that honest skills didn't move

Moving diderot's own format off the SDK's extraction has one way to go quietly wrong: if the
extracted files, modes or links differed in the slightest, the `tree:` digest of every skill
already locked would stop matching, and every project would see `DRIFTED`. Two tests stand guard,
and both compare against an identity computed elsewhere rather than a stored value.

`SkillArchiveTest.extractsAnHonestSkillWithTheSameTreeDigest` builds a skill with a script, the
executable bit and an in-tree link, extracts the matching tar, and compares git tree hashes:

```java
assertEquals(GitTreeHasher.treeSha(source), GitTreeHasher.treeSha(dest.resolve("my-skill")),
        "same files, same executable bit, same link: git's own identity for the tree agrees");
```

`OciRoundTripTest.pushUpdateInstallDriftRepair`, already there, pushes a skill with the SDK, now
pulls it with `SkillArchive`, and still asserts that the lock holds the source directory's tree
digest.

With the fix, all of it runs green: the hostile layers, the extractor's own cases, the existing
round trips, and the test that signatures travel with the skill:

```console
$ ./mvnw test -Dtest='HostileLayerTest,SkillArchiveTest,OciRoundTripTest,SignatureTravelsWithTheSkillTest'
[INFO] Tests run: 3, Failures: 0, Errors: 0, Skipped: 0 -- in org.sunix.diderot.oci.HostileLayerTest
[INFO] Tests run: 6, Failures: 0, Errors: 0, Skipped: 0 -- in org.sunix.diderot.oci.OciRoundTripTest
[INFO] Tests run: 2, Failures: 0, Errors: 0, Skipped: 0 -- in org.sunix.diderot.oci.SignatureTravelsWithTheSkillTest
[INFO] Tests run: 7, Failures: 0, Errors: 0, Skipped: 0 -- in org.sunix.diderot.oci.SkillArchiveTest
```

## Why a pull request of its own

The first version of this fix went into #90, where the comment was. Sun asked whether it should go
into another pull request, and the answer was in the first red line above: the hole isn't #90's. It
is in diderot's own format, on `main` and in 0.9.0 as released. A security fix for a release
shouldn't wait on a feature pull request from outside that is still under discussion. Nor should it
be buried in one, where an advisory can't point at a commit that does only that. So the split went
like this:

- this pull request: `SkillArchive`, diderot's own format extracted by it, indexes kept on the SDK
  path, and the messages;
- [#90](https://github.com/sunix/diderot/pull/90): Copilot's two other comments, which concern
  its own code, and, once this is merged, the Agent Skills format extracted by `SkillArchive` too.

## What this leaves open

**A release, and maybe an advisory.** Every diderot that pulls diderot-format skills from a
registry is affected, back to the first OCI release. That's Sun's call once this is merged.

**The SDK keeps the hole.** `ArchiveUtils.untar` and `pullArtifact` with unpacked layers are still
open to this for everyone else who uses oras-java. Copilot's comment describes the technique in
public already. The report should still go to oras-java through its private security channel, not
a public issue.

**Indexes still go through the SDK.** Neither diderot nor the Agent Skills tools publish a skill
as an index. Keeping that path working is about not breaking anyone, not about securing it.
