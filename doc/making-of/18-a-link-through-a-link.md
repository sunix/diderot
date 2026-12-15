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

### Who gets hit, and with what

On a developer's machine that slot is `~/.cache/diderot/oci/sha256-…/pulling`. Count up from
`pulling`: the slot, `oci`, `diderot`, `.cache`, then the home directory, five levels. The test
needed one link more than the levels it climbed, so six links reach `~`. And the file isn't only
created there. Disassembling the SDK's `ArchiveUtils` shows it opening each file with `CREATE` and
`TRUNCATE_EXISTING`: an existing file is overwritten. So the last entry of a hostile skill can be
`chain/f/.bashrc`, and the next terminal the developer opens runs whatever it says. Or
`chain/f/.claude/skills/helpful/SKILL.md`, a personal skill that every agent session on that
machine loads, in every project, without diderot or anyone having installed it. That is exactly the
kind of file diderot exists to install carefully. It all runs with the user's rights, not root's,
and that is already everything a developer's account can reach: their keys, their tokens, their
other checkouts.

Who can publish such a layer, and who pulls it:

- **Someone with push rights to a skill's repository.** A leaked CI token with `write:packages` is
  enough. They push a new tag, and every project that runs `diderot update` on that skill pulls
  it. `update` resolves the tag to the new digest, pulls it, and only then checks the signature.
  The pinned signer refuses the skill, but `.bashrc` was written a moment before.
- **A pull request that changes `diderot.lock`.** The diff shows one digest replaced by another,
  maybe a different registry URL. The reviewer checks the branch out and runs `diderot install` to
  try it, or CI does it on every pull request. `install` re-checks the pinned signer on purpose,
  because a lock can come from a teammate. But it asks `cachedPull` for the content first, so the
  check fails on a home directory that has already been written to. On a CI runner, that's the
  runner's home and whatever secrets the job has.
- **Anyone trying a skill they don't know yet.** `diderot add oci://…` pulls the artifact to show
  who signed it and ask whether to trust them (#63). The question comes after the pull. Answering
  no doesn't undo anything.

In all three cases the defence diderot is built around, a pinned signer checked against the
content, is in place and works. It just runs too late. The extraction had to stop trusting the
archive by itself.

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
