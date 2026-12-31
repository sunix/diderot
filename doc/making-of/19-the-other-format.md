# Reading the other format

*Part nineteen of [diderot's making-of](../../MAKING-OF.md): the first contribution from outside,
[#90](https://github.com/sunix/diderot/pull/90) by Valentin Delaye (it supersedes #89, a first try), lets diderot install skills
published in the Agent Skills OCI format. Its review turned into a question bigger than the code:
there is now an [open specification](https://github.com/ThomasVitale/agents-skills-oci-artifacts-spec/blob/98376c2a7e8d668dee9bf943d04d7a0214fd7097/README.md) for skills in OCI registries, it signs differently from diderot,
and diderot has to decide what to do about that.*

## The goal

Valentin opened [#88](https://github.com/sunix/diderot/issues/88) with a reproduction in three
lines: a local registry, a skill pushed by another tool, `skills-oci`, and diderot refusing it.

```sh
docker run -d --rm -p 5000:5000 registry:2
skills-oci push --plain --plain-http localhost:5000/skills/my-skill:1.0.0 ./my-skill
diderot add oci://localhost:5000/skills/my-skill --version 1.0.0 --no-pin-signer
```

```
error: Skill 'my-skill': no SKILL.md in registry.example.com/skills/my-skill:latest
```

That error is the one #88 quotes, with a placeholder registry and `latest`. Against the three
lines above, 0.9.0 builds the same message from the reference and the version:
`localhost:5000/skills/my-skill:1.0.0`.

The artifact holds a valid skill. The tarball inside it is laid out the way diderot's is, one
top-level directory with a `SKILL.md`. Only the wrapping differs, and diderot didn't recognise the
wrapping. Success is the same three lines ending on `added my-skill`, and then `install` and
`status` treating that skill like any other.

#90 carries a test that writes such an artifact by hand, over the registry's HTTP API, so nothing
diderot pushes can make it pass by accident. The manifest is the one `skills-oci` writes:

```java
"artifactType": "application/vnd.agentskills.skill.v1",
"config": { "mediaType": "application/vnd.agentskills.skill.config.v1+json", … },
"layers": [ {
    "mediaType": "application/vnd.agentskills.skill.content.v1.tar+gzip",
    …
    "annotations": { "org.opencontainers.image.title": "my-skill.tar.gz" }
} ]
```

Then it declares that skill in a `diderot.yaml` and expects `update` to lock the published
directory, byte for byte:

```java
LockFile lock = workspace.update();
assertEquals(pushedDigest, lock.skills.get(0).resolved);
assertEquals(sourceTreeDigest, lock.skills.get(0).digest,
        "the locked content is the published directory, not the tarball an older diderot cached");
```

Run against the code on `main` before #90, it stops at the first line, on the error from the issue:

```console
$ ./mvnw test -Dtest='OciRoundTripTest#pullsASkillPublishedInTheAgentSkillsFormat'
[ERROR]   OciRoundTripTest.pullsASkillPublishedInTheAgentSkillsFormat:195 » IO Skill 'my-skill': no SKILL.md in 127.0.0.1:32774/skills/my-skill:1.0.0
[ERROR] Tests run: 1, Failures: 0, Errors: 1, Skipped: 0
```

## Whose format is this?

Before reviewing a line, Sun asked the question the issue didn't answer: *what does skills-oci do
more or less than diderot, or is it just a format?*

It's both, and the format came first. Thomas Vitale wrote the
[Agent Skills OCI Artifacts Specification](https://github.com/ThomasVitale/agents-skills-oci-artifacts-spec).
Its header reads `Version: 0.1.0`, `Status: Draft`, `Date: 2026-04-01`, and its
[abstract](https://github.com/ThomasVitale/agents-skills-oci-artifacts-spec/blob/98376c2a7e8d668dee9bf943d04d7a0214fd7097/README.md#abstract) says what it is for:

> This document specifies a standard method for packaging, distributing, signing, and tracking
> Agent Skills using OCI Artifacts. It defines the OCI media types, manifest structure, config
> schemas, annotation conventions, collection index format, lock file format, and supply-chain
> security mechanisms required for interoperable skill distribution across any OCI-compliant
> registry.

It builds on [agentskills.io](https://agentskills.io/specification), which defines what a skill
looks like on disk and leaves distribution out.
[§1.3](https://github.com/ThomasVitale/agents-skills-oci-artifacts-spec/blob/98376c2a7e8d668dee9bf943d04d7a0214fd7097/README.md#13-relationship-to-the-agent-skills-specification) says so in two sentences:

> This specification is an extension to the Agent Skills Specification. [...] This specification
> does not modify any of those definitions.

What it adds: the media types ([§3](https://github.com/ThomasVitale/agents-skills-oci-artifacts-spec/blob/98376c2a7e8d668dee9bf943d04d7a0214fd7097/README.md#3-media-types)), a config blob that
"mirrors the `SKILL.md` frontmatter fields" ([§4.2](https://github.com/ThomasVitale/agents-skills-oci-artifacts-spec/blob/98376c2a7e8d668dee9bf943d04d7a0214fd7097/README.md#42-config-object-schema)), collections as
OCI image indexes ([§5](https://github.com/ThomasVitale/agents-skills-oci-artifacts-spec/blob/98376c2a7e8d668dee9bf943d04d7a0214fd7097/README.md#5-skills-collection-artifact)), a project manifest `skills.json`
([§6](https://github.com/ThomasVitale/agents-skills-oci-artifacts-spec/blob/98376c2a7e8d668dee9bf943d04d7a0214fd7097/README.md#6-skills-manifest-file)), a lock file `skills.lock.json` ([§7](https://github.com/ThomasVitale/agents-skills-oci-artifacts-spec/blob/98376c2a7e8d668dee9bf943d04d7a0214fd7097/README.md#7-lock-file)), and
signing with cosign ([§8](https://github.com/ThomasVitale/agents-skills-oci-artifacts-spec/blob/98376c2a7e8d668dee9bf943d04d7a0214fd7097/README.md#8-supply-chain-security)). Its reference implementation, in
[§11.1](https://github.com/ThomasVitale/agents-skills-oci-artifacts-spec/blob/98376c2a7e8d668dee9bf943d04d7a0214fd7097/README.md#111-arconia-cli)'s words, is arconia-cli, "a reference implementation of this
specification in Java". `skills-oci`, by Mauricio Salatino,
is a second implementation, in Go. A code search for the artifact type turned up more: a Python
SDK, epos, harbor-mcp. Which makes it the closest thing to a standard that skills in registries
have.

I checked `skills-oci` against the spec rather than trusting its README. The media types are
the spec's. The archive is built the way [§4.3](https://github.com/ThomasVitale/agents-skills-oci-artifacts-spec/blob/98376c2a7e8d668dee9bf943d04d7a0214fd7097/README.md#43-layers) asks:

> Implementations SHOULD use deterministic archive creation (fixed mtime, sorted entries) to
> produce reproducible digests.

`skills-oci` sorts the entries, fixes the mtime, and normalises modes to 0644/0755. The lock file
has the spec's fields. Compared with diderot, it has what diderot doesn't — symlinks
into `.claude`, `.codex`, `.cursor` and `.gemini`, a Claude Code `SessionStart` hook — and lacks
git sources, semver ranges, catalogs and identity pinning.

One more thing came out of the search. The last commit on `skills-oci`, in June, is Valentin's: the
`org.opencontainers.image.title` annotation on the layer, for ORAS compatibility. Valentin knows both
sides, and it's why the test above carries that annotation.

## Where the signature lives, again

The difference that matters to Sun is signing, and the request was to look at how the spec stores a
signature. The spec's [§8.1](https://github.com/ThomasVitale/agents-skills-oci-artifacts-spec/blob/98376c2a7e8d668dee9bf943d04d7a0214fd7097/README.md#81-signing-with-cosign-sigstore) is short:

> After pushing a Skill Artifact, the publisher SHOULD sign it using Cosign. Cosign stores the
> signature as a referrer to the skill manifest.
>
> Conforming implementations SHOULD support verifying Cosign signatures before extracting a skill
> artifact. Implementations MAY allow users to configure trusted identities and OIDC issuers.

The referrer is what the introduction of [§8](https://github.com/ThomasVitale/agents-skills-oci-artifacts-spec/blob/98376c2a7e8d668dee9bf943d04d7a0214fd7097/README.md#8-supply-chain-security) describes, the Referrers
API of OCI Distribution Spec v1.1:

> This is the standard mechanism for attaching signatures, SBOMs, and attestations to any OCI
> Artifact without modifying the artifact itself.

So the spec signs the **manifest** digest and keeps the signature beside the artifact, found
through the referrers API. diderot signs the **content** digest and carries the bundle inside the
artifact, in a manifest annotation. To diderot a skill signed the spec's way is unsigned, which is
why Valentin's reproduction needs `--no-pin-signer`.

I laid out the two models side by side and was about to propose the referrers lookup, with a
fallback to cosign's `.sig` tags, when Sun stopped me: *we've already had a discussion about
referrers, I think; look in the earlier making-of.* We had, in [part eight](08-storing-a-signature.md).
diderot started with exactly the spec's model, ran into ghcr.io answering `404` on the referrers
endpoint, and then dropped the whole machinery when a review question showed it was the price of
signing the container instead of the content. That chapter had already warned that borrowing
cosign's tag name is not interoperability, since `cosign verify` wants cosign's payload too.

Sun's second correction was about the `.sig` tags themselves: *doesn't the spec assume the
registry supports the referrers API? No need for the `.sig` trick, since we only read.* Half
right, and the half that wasn't is worth keeping. The `.sig` tag is nowhere in the spec, it's
cosign's older convention, so it can go: an artifact signed that way reads as unsigned. But the
spec does mention a fallback, in [§10](https://github.com/ThomasVitale/agents-skills-oci-artifacts-spec/blob/98376c2a7e8d668dee9bf943d04d7a0214fd7097/README.md#10-registry-compatibility):

> For registries that do not yet implement the Referrers API, OCI Distribution Spec v1.1 defines a
> fallback tag mechanism: the client maintains a tag of the form `sha256-<digest>` that mirrors the
> Referrers API response. ORAS and Cosign both implement this fallback transparently.

Reading that tag is one GET. The race the distribution spec warns about is a writer's problem, and
a reader has none of it. One more thing turned up in the same section, in its table of registries
"known to support the required features":

| Registry | Custom Artifact Types | Referrers API |
|---|---|---|
| GitHub Container Registry (ghcr.io) | Yes | Yes |

Part eight measured the opposite on digests that had no referrers and left the
question unproven. It is still open, and it now has a reason to be settled.

## The plan

Sun's position came out of that discussion: diderot should play interoperability. An open spec is
a good thing to have, and the way to have it go diderot's way is to propose changes to it, not to
ignore it. Three steps:

1. **Review #90 and improve it on its own branch**, which is the rest of this chapter.
2. **Propose to the spec** a content signature as an alternative to cosign's, with its pros and
   cons and why diderot took that road. Both should be allowed.
3. **Verify the spec's signatures, read only**, against the same `signer:` pin:
   [#92](https://github.com/sunix/diderot/issues/92). Referrers API, then the `sha256-<hex>`
   fallback tag, no `.sig`. diderot keeps signing its own way.

## What #90 changes

A skill in a registry travels like a parcel: a packing list, the *manifest*, and one box, the
*layer*, a `.tar.gz` of the skill's directory. diderot used to hand the whole parcel to the ORAS
library and let it unpack. The library only opens a box that carries a sticker, the annotation
`io.deis.oras.content.unpack: "true"`. diderot puts that sticker on its own boxes. `skills-oci`
doesn't, and nothing in the spec asks it to. So the library stored the box closed, as a file named
`my-skill.tar.gz`. diderot then looked for a `SKILL.md`, found a parcel instead of a skill, and
gave up with #88's error.

One more piece of machinery explains the rest. diderot keeps every artifact it pulls in a cache
folder named after the artifact's *digest*, a fingerprint of its content. Same fingerprint, same
content, so diderot never downloads it twice. That rule is what makes the second and third changes
necessary.

#90 does three things, and each is told below the same way: what it is for, what changed, and the
test that proves it. The code shown is the code that ships, after the rebase onto #94. For each
proof, I removed that one change, ran its test to watch it fail, and put the change back.

Those three changes are Valentin's. The review that followed, mine and then Copilot's, fixed four
more things on the branch. They are told the same way in
[My review of #90](#my-review-of-90-one-claim-checked-two-fixes) and
[What Copilot saw](#what-copilot-saw-and-the-review-didnt). That
first version opened the box through a `pullAgentSkill` method of its own, with the SDK's
`ArchiveUtils`. That code is gone now, and [the last section](#one-extractor-for-both-formats) tells
why.

### 1. Opening the other kind of box

**The goal.** Valentin's three commands from #88 end on `added my-skill` instead of
`no SKILL.md`.

**What changed.** Before deciding who unpacks, diderot reads the packing list. `skillLayers` in
`OrasClient.java` decides which boxes diderot opens itself, and it now knows the spec's artifact
type:

```java
if (AGENT_SKILLS_ARTIFACT_TYPE.equals(manifest.getArtifactTypeAsString())) {
    List<Layer> content = all.stream()
            .filter(layer -> AGENT_SKILLS_CONTENT_MEDIA_TYPE.equals(layer.getMediaType()))
            .toList();
    if (content.size() != 1) {
        throw new IOException("Expected one " + AGENT_SKILLS_CONTENT_MEDIA_TYPE + " layer in " + ref
                + ", found " + content.size());
    }
    return content;
}
```

In plain words: if the packing list says "Agent Skills", take the one box the spec allows
([§4.3](https://github.com/ThomasVitale/agents-skills-oci-artifacts-spec/blob/98376c2a7e8d668dee9bf943d04d7a0214fd7097/README.md#43-layers):
"A Skill Artifact MUST contain exactly one content layer"), and refuse the parcel if there are zero
or two. diderot opens that box itself, with no sticker needed, the same way it opens its own boxes.

**The proof.** The test is `pullsASkillPublishedInTheAgentSkillsFormat`, in
`OciRoundTripTest.java`. It writes a skill to disk, publishes it the way `skills-oci` does (the
manifest is written by hand, as shown in [the goal](#the-goal)), declares it in a `diderot.yaml`,
then does what a user would: `update`, `install`, `status`. The logs below point at line numbers,
so they are marked in the code:

```java
@Test
void pullsASkillPublishedInTheAgentSkillsFormat() throws Exception {
    Path skillDir = tmp.resolve("agent-skill-src/my-skill");
    Files.createDirectories(skillDir.resolve("scripts"));
    Files.writeString(skillDir.resolve("SKILL.md"), "---\nname: my-skill\n---\nFrom skills-oci.\n");
    Files.writeString(skillDir.resolve("scripts/run.sh"), "echo hi\n");
    String sourceTreeDigest = "tree:" + GitTreeHasher.treeSha(skillDir);

    String repository = registryHostPort + "/skills/my-skill";
    String pushedDigest = pushAgentSkillsArtifact(repository, "1.0.0", tarGz(skillDir));
    // ... a diderot.yaml declaring oci://<repository> at version 1.0.0,
    // ... and the cache folder 0.9.0 left behind (change 3)

    LockFile lock = workspace.update();                                  // line 175
    assertEquals(pushedDigest, lock.skills.get(0).resolved);
    assertEquals(sourceTreeDigest, lock.skills.get(0).digest, "...");    // line 177

    workspace.install(null);
    Path installed = project.resolve(".claude/skills/my-skill");
    assertEquals("---\nname: my-skill\n---\nFrom skills-oci.\n",
            Files.readString(installed.resolve("SKILL.md")));
    assertTrue(Files.isRegularFile(installed.resolve("scripts/run.sh")));
    assertEquals(0, workspace.status(null));
}
```

To see it fail, I switched change 1 off in `skillLayers`. This is the exact edit, so an Agent
Skills artifact goes back to the ORAS library as before:

```diff
-        if (AGENT_SKILLS_ARTIFACT_TYPE.equals(manifest.getArtifactTypeAsString())) {
+        if (false && AGENT_SKILLS_ARTIFACT_TYPE.equals(manifest.getArtifactTypeAsString())) {
```

The test stops at line 175: `update` throws #88's own error.

```console
[ERROR]   OciRoundTripTest.pullsASkillPublishedInTheAgentSkillsFormat:175 » IO Skill 'my-skill': no SKILL.md in localhost:32795/skills/my-skill:1.0.0
```

With the line restored, `update` goes through and every assertion after it holds. The lock points
at the pushed digest, and the locked fingerprint is the source directory's. The installed
`SKILL.md` and `scripts/run.sh` are the published ones, and `status` returns 0, meaning nothing
drifted:

```console
$ ./mvnw test -Dtest='OciRoundTripTest#pullsASkillPublishedInTheAgentSkillsFormat'
[INFO] Tests run: 1, Failures: 0, Errors: 0, Skipped: 0
[INFO] BUILD SUCCESS
```

### 2. A refusal that doesn't stick

**The goal.** When an artifact holds no `SKILL.md`, diderot refuses it, and remembers nothing
about it. #88 mentioned this only in passing, but it matters. diderot 0.9.0 put whatever it pulled
into the cache first and checked for `SKILL.md` afterwards. A refused artifact therefore stayed in
the cache under its fingerprint. That fingerprint never changes, so diderot never downloaded it
again, and every later run was served the same refusal, even by a newer diderot that could read
it. The only way out was to find `~/.cache/diderot/oci` and delete it.

**What changed.** A pull is unpacked into a temporary `pulling` folder first, and only moved into
the cache once it is known to be a skill:

```java
if (!holdsSkill(pulling)) {
    deleteRecursively(pulling);
    throw new NotASkillException("no SKILL.md in " + ref);
}
Files.move(pulling, content, StandardCopyOption.ATOMIC_MOVE);
```

**The proof.** The test is `updateRefusesAnArtifactWithoutSkillMd`. It already existed, and
checked the refusal. It now also checks the cache:

```java
@Test
void updateRefusesAnArtifactWithoutSkillMd() throws Exception {
    Path notASkill = tmp.resolve("not-a-skill");
    Files.createDirectories(notASkill);
    Files.writeString(notASkill.resolve("README.md"), "no SKILL.md here\n");
    OrasClient oras = new OrasClient(tmp.resolve("oci-cache-2"));
    String repository = registryHostPort + "/skills/not-a-skill";
    oras.push(notASkill, repository + ":v1");
    // ... a diderot.yaml declaring oci://<repository> at version v1

    var e = assertThrows(Exception.class, workspace::update);
    assertTrue(e.getMessage().contains("SKILL.md"));
    try (var slots = Files.list(tmp.resolve("oci-cache-2"))) {
        assertTrue(slots.noneMatch(slot -> Files.exists(slot.resolve("content"))),   // line 135
                "an artifact refused for having no SKILL.md is not cached, "
                        + "or every later run would be served the same refusal");
    }
}
```

To see it fail, I put back 0.9.0's order in `cachedPull`, moving into the cache first and checking
afterwards:

```diff
-            if (!holdsSkill(pulling)) {
-                deleteRecursively(pulling);
-                throw new NotASkillException("no SKILL.md in " + ref);
-            }
             Files.move(pulling, content, StandardCopyOption.ATOMIC_MOVE);
+            if (!holdsSkill(content)) {
+                throw new NotASkillException("no SKILL.md in " + ref);
+            }
```

The refusal still happens, so the first two assertions pass. Line 135 fails, because a cached copy
was left behind:

```console
[ERROR]   OciRoundTripTest.updateRefusesAnArtifactWithoutSkillMd:135 an artifact refused for having no SKILL.md is not cached, or every later run would be served the same refusal ==> expected: <true> but was: <false>
```

With the check back before the move, all three assertions hold: `update` throws, its message names
`SKILL.md`, and no cache folder holds a `content` directory:

```console
$ ./mvnw test -Dtest='OciRoundTripTest#updateRefusesAnArtifactWithoutSkillMd'
[INFO] Tests run: 1, Failures: 0, Errors: 0, Skipped: 0
[INFO] BUILD SUCCESS
```

### 3. Cleaning up after 0.9.0

**The goal.** Anyone who tried a skill in this format with 0.9.0 already has the closed box in
their cache, under the artifact's fingerprint. After upgrading, that same command should just work.

**What changed.** Change 2 keeps new bad entries out of the cache. This one deals with the bad
entry that is already there. At the top of `cachedPull`, a cached folder without a `SKILL.md` is
deleted, so the artifact is pulled again:

```java
if (Files.isDirectory(content) && !holdsSkill(content)) {
    // diderot 0.9.0 and earlier cached Agent Skills artifacts as their unextracted tarball
    deleteRecursively(content);
}
```

**The proof.** It's the test from change 1, `pullsASkillPublishedInTheAgentSkillsFormat`,
looked at from another angle. It doesn't start from an empty cache: before `update`, it plants
exactly what 0.9.0 left behind, the closed box in the folder named after the artifact's
fingerprint. Then line 177 checks which fingerprint got locked:

```java
String sourceTreeDigest = "tree:" + GitTreeHasher.treeSha(skillDir);
String pushedDigest = pushAgentSkillsArtifact(repository, "1.0.0", tarGz(skillDir));
...
// The slot diderot 0.9.0 cached for this artifact, holding the unextracted tarball
Path staleSlot = tmp.resolve("oci-cache-as").resolve(pushedDigest.replace(':', '-'))
        .resolve("content");
Files.createDirectories(staleSlot);
Files.write(staleSlot.resolve("my-skill.tar.gz"), tarGz(skillDir));
...
LockFile lock = workspace.update();
assertEquals(pushedDigest, lock.skills.get(0).resolved);
assertEquals(sourceTreeDigest, lock.skills.get(0).digest,                                     // line 177
        "the locked content is the published directory, not the tarball an older diderot cached");
```

To see it fail, I switched the clean-up off:

```diff
-        if (Files.isDirectory(content) && !holdsSkill(content)) {
+        if (false && Files.isDirectory(content) && !holdsSkill(content)) {
```

Nothing fails loudly, and that is the danger. `update` succeeds by serving the planted folder, and
line 177 catches it: the locked fingerprint is the closed box's, not the skill's.

```console
[ERROR]   OciRoundTripTest.pullsASkillPublishedInTheAgentSkillsFormat:177 the locked content is the published directory, not the tarball an older diderot cached ==> expected: <tree:376a69ab5a894caf6dfbb3c7459057fb3ebee74f> but was: <tree:282ef1e60cf1b8a287729110fa62be8b630f89ee>
```

With the clean-up back, the planted folder is deleted and the artifact is pulled again. Line 177
then sees the source directory's fingerprint, `tree:376a…`, the value the red run expected, and the
rest of the test passes as in change 1:

```console
$ ./mvnw test -Dtest='OciRoundTripTest#pullsASkillPublishedInTheAgentSkillsFormat'
[INFO] Tests run: 1, Failures: 0, Errors: 0, Skipped: 0
[INFO] BUILD SUCCESS
```

### What doesn't change

`push` writes diderot's own format, as before. diderot reads the spec's format but doesn't write
it. It doesn't verify the spec's cosign signatures yet either, which is why Valentin's commands
need `--no-pin-signer`. That is [#92](https://github.com/sunix/diderot/issues/92).

## My review of #90: one claim checked, two fixes

The three changes above are Valentin's pull request. Sun asked me to review it before merging. This
section and [What Copilot saw](#what-copilot-saw-and-the-review-didnt) tell what came out of that review: what I checked, and what I fixed on
Valentin's branch. The fixes are told the same way as the three changes above. The code shown
here is the branch's code at that time, on top of 0.9.0. It was replaced later by #94's
equivalent, and each fix ends with a line saying where that happened.

#90 unpacks a box that anyone able to push to the registry could have packed, and it does so
before any signature is checked. So one claim in Valentin's description matters more than the
others: that the unpacking keeps the ORAS library's protections against an archive writing outside
its folder. I read the library's code rather than take the claim on trust. `ArchiveUtils.untar`
checks every entry before it writes it:

```java
static void ensureSafeEntry(ArchiveEntry entry, Path target) throws IOException {
    // Prevent path traversal attacks
    Path outputPath = target.resolve(entry.getName()).normalize();
    Path normalizedTarget = target.toAbsolutePath().normalize();
    if (!outputPath.startsWith(normalizedTarget)) {
        throw new IOException("Entry is outside of the target dir: " + target);
    }
}
```

It does the same for a symlink's target before creating it (`ensureSafeSymlinkTarget`). I
concluded the claim held. It didn't, as Copilot showed a quarter of an hour later (next section).
But reading that code turned up two other problems.

### Fix 1: a tarball left behind on every pull

**The goal.** Pulling a skill leaves nothing behind on the machine.

**What I found.** To unpack, the PR called
`ArchiveUtils.uncompressuntar(blob, dest, Const.DEFAULT_BLOB_DIR_MEDIA_TYPE)`. That method
doesn't stream: it decompresses the `.tar.gz` into a temporary `.tar` file, then unpacks that file.

```java
LocalPath tar = uncompress(Files.newInputStream(path), mediaType);
untar(tar.getPath(), target);
```

`uncompress` creates the file with `Files.createTempFile("oras", ".tar")`, and nothing ever deletes
it. One file is left in `/tmp` per pull, for as long as the machine runs. The first run of the OCI
tests on the branch, seven tests, left this behind:

```console
$ ls /tmp/oras*.tar | wc -l
22
```

Counting test by test settled where they came from. The Agent Skills test added one file, the
round trip of diderot's own format added two. Those two come from the library's own push and pull,
not from this PR, and were left for later. The one from the new code is a bug a test can catch.

**What changed.** The library also has an `untar` that reads from a stream, with the same checks.
Feeding it a `GZIPInputStream` over the downloaded blob decompresses on the fly, so there's no
temporary file. There's also no need to pass the standard OCI media type in place of the layer's,
since nothing picks the decompressor by name any more:

```java
try (InputStream tar = new GZIPInputStream(Files.newInputStream(blob))) {
    ArchiveUtils.untar(tar, dest);
}
```

**The proof.** The test `pullingAnAgentSkillLeavesNothingInTheTempDirectory`, as it was written
then, lists the `oras*.tar` files in the temp directory before and after one pull. It keeps only
the ones the pull added, so a failure names the file:

```java
@Test
void pullingAnAgentSkillLeavesNothingInTheTempDirectory() throws Exception {
    // ... a skill with a SKILL.md, pushed in the Agent Skills format
    List<String> before = orasTempTars();
    oras.cachedPull(repository, oras.resolveDigest(repository + ":1.0.0"));

    List<String> leftBehind = orasTempTars().stream().filter(n -> !before.contains(n)).toList();
    assertEquals(List.of(), leftBehind, "a pull leaves no decompressed tar in java.io.tmpdir");
}
```

On the PR's code, the pull leaves one file:

```console
[ERROR]   OciRoundTripTest.pullingAnAgentSkillLeavesNothingInTheTempDirectory:225 a pull leaves no decompressed tar in java.io.tmpdir ==> expected: <[]> but was: <[oras14482691261973899098.tar]>
```

With the stream, the list is empty. The test passed in the run of the whole class shown under
fix 2, nine tests.

**Today.** #94's `extractLayer` streams too, and downloads the blob into the cache folder rather
than `/tmp`. So the test now checks that folder as well (see the last section).

### Fix 2: a refusal that didn't say why

**The goal.** When diderot refuses a hostile archive, the user reads why, and which artifact it
was.

**What I found.** Every diderot command ends the same way when something throws. It prints the
exception's message and nothing else:

```java
} catch (Exception e) {
    spec.commandLine().getErr().println("error: " + e.getMessage());
```

`untar` wraps every problem, a path-traversal refusal included, in
`OrasException("Failed to extract tar.gz file", e)`. So a hostile archive was refused, which is the
part that matters, but the user read `error: Failed to extract tar.gz file`. The reason, and the
artifact's name, sat in an exception nobody prints.

**What changed.** `OrasClient` unwraps the library's exception at the point where the artifact's
name is still known:

```java
} catch (OrasException e) {
    // The SDK's message is "Failed to extract tar.gz file"; why is in the cause.
    String why = e.getCause() != null ? e.getCause().getMessage() : e.getMessage();
    throw new IOException("Refusing the content of " + ref + ": " + why, e);
}
```

**The proof.** The test `refusesAnAgentSkillsTarballThatEscapesItsDirectory` publishes an archive
with a valid `SKILL.md` and one entry that climbs two levels out of the skill's folder:

```java
@Test
void refusesAnAgentSkillsTarballThatEscapesItsDirectory() throws Exception {
    pushAgentSkillsArtifact(repository, "1.0.0", tarGz(Map.of(
            "escape/SKILL.md", "---\nname: escape\n---\n",
            "escape/../../escaped.txt", "written outside the cache slot\n")));
    ...
    var e = assertThrows(Exception.class, () -> oras.cachedPull(repository, digest));

    assertTrue(e.getMessage().contains("outside"), "the refusal says why: " + e.getMessage());   // red before the fix
    assertTrue(e.getMessage().contains(repository), "and names the artifact: " + e.getMessage());
    // ... escaped.txt exists nowhere, and nothing was cached
}
```

The last two checks, that `escaped.txt` exists nowhere and that nothing was cached, passed before
the fix too, because the library already refused the entry. They keep the description's claim
true. What failed before the fix is the message:

```console
[ERROR]   OciRoundTripTest.refusesAnAgentSkillsTarballThatEscapesItsDirectory:245 the refusal says why: Failed to extract tar.gz file ==> expected: <true> but was: <false>
```

With the fix, the user reads `Refusing the content of <repository>@<digest>: Entry is outside of
the target dir: …`, and both assertions on the message hold. With both fixes in, the whole class
passed: Valentin's test, these two, and the OCI round trips that were already there.

```console
$ ./mvnw test -Dtest=OciRoundTripTest
[INFO] Tests run: 9, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 4.088 s -- in org.sunix.diderot.oci.OciRoundTripTest
[INFO] BUILD SUCCESS
```

**Today.** #94's `extractLayer` builds the same message, `Refusing the content of <ref>: <why>`,
around its own extractor.

The two fixes went onto Valentin's branch as their own commit, followed by a merge of `main`, not a
rebase. #91 had rewritten the README's roadmap, and the merge let #88 move to "Done" and #92 take
its place in "Next" without force-pushing someone else's branch.

## What this leaves open

**The spec proposal**, step two of the plan. It needs a canonical content digest that isn't
diderot's own `diderot-content-v1`, and it should argue from the spec itself. Its
[design goals](https://github.com/ThomasVitale/agents-skills-oci-artifacts-spec/blob/98376c2a7e8d668dee9bf943d04d7a0214fd7097/README.md#12-design-goals) give the argument. Goal 3:

> **Transparent packaging.** Once extracted, the resulting directory structure MUST be
> indistinguishable from a skill directory created manually according to the Agent Skills
> Specification. The OCI packaging layer is invisible to the consuming agent.

Goal 4:

> **Signable and attestable.** It MUST be possible to sign a skill artifact and attach provenance
> or evaluation attestations using standard OCI mechanisms (Referrers API, Cosign) without
> modifying the artifact itself.

The spec's signing section, [§8.1 "Signing with Cosign (Sigstore)"](https://github.com/ThomasVitale/agents-skills-oci-artifacts-spec/blob/98376c2a7e8d668dee9bf943d04d7a0214fd7097/README.md#81-signing-with-cosign-sigstore), quoted
[above](#where-the-signature-lives-again), signs the manifest. That is exactly the packaging goal 3 makes disappear: once a skill is
extracted, there is nothing left for that signature to check. The proposal is not to replace cosign
but to allow a content signature next to it.

**Reading the spec's signatures**, step three, is [#92](https://github.com/sunix/diderot/issues/92).
It starts with a measurement rather than code: sign a `skills-oci` artifact with current cosign and
see what lands where on zot and on ghcr.io. That measurement also settles the referrers question
part eight left open.

**The SDK's own temp files.** diderot's format still goes through `pullArtifact` and `pushArtifact`,
which leave their `oras*.tar` files the same way. That belongs upstream, in oras-java.

**The port mapping.** Valentin ran the registry tests with podman 4.9.3, which rejects
`-p 127.0.0.1:0:5000`. Valentin used `127.0.0.1::5000` locally and kept it out of the PR. It works with
Docker here. Supporting both is a small change for another PR.

## What Copilot saw, and the review didn't

A quarter of an hour later Copilot reviewed #90 too, with three comments.

The first one reverses my conclusion above. I had read the library's `ensureSafeEntry` and
`ensureSafeSymlinkTarget` and decided the claim held. It doesn't. Take three entries: `a -> ..`,
`b -> a/..`, then `b/payload`. Each name, read on its own, stays inside the folder. But on disk `b`
goes through `a`, and `payload` lands above the extraction folder. The library checks names, while
the filesystem follows links. Checked against `main`, diderot's own format had the same hole, in
0.9.0 as released. So that fix went into its own pull request,
[#94](https://github.com/sunix/diderot/pull/94), and its story is
[part 18](18-a-link-through-a-link.md). Once #94 is merged, the Agent Skills format will go through
the same extractor.

The two other comments concern this pull request's own code, and both were right. They became
fixes 3 and 4.

### Fix 3: an image index stopped pulling

**The goal.** A skill published behind an *image index*, a list that points at one or more
manifests, still pulls as it did with 0.9.0.

**What I found.** #90 read the manifest first, to know whether it was an Agent Skills artifact. But
the library's `getManifest` refuses an index, whereas `pullArtifact`, which #90's change bypassed,
walks one. So an index that pulled fine before stopped pulling.

**What changed.** `skillLayers` looks at the type of the reference before reading any manifest, and
hands an index to `pullArtifact` as before:

```java
String mediaType = registry.getDescriptor(ref).getMediaType();
if (Const.DEFAULT_INDEX_MEDIA_TYPE.equals(mediaType) || Const.DOCKER_INDEX_MEDIA_TYPE.equals(mediaType)) {
    return null;
}
```

**The proof.** The test `pullsASkillPublishedBehindAnImageIndex` publishes a skill in diderot's
format, wraps it in an index written by hand, and pulls the index:

```java
@Test
void pullsASkillPublishedBehindAnImageIndex() throws Exception {
    // ... a skill with a SKILL.md
    String manifestDigest = oras.push(skillDir, repository + ":manifest");
    String indexDigest = pushIndexByHand(repository, "1.0.0", manifestDigest);

    Path content = oras.cachedPull(repository, indexDigest);                                  // red before the fix

    assertEquals("---\nname: indexed\n---\n", Files.readString(content.resolve("SKILL.md")));
}
```

On the branch's code before the fix, the pull itself throws:

```console
[ERROR]   OciRoundTripTest.pullsASkillPublishedBehindAnImageIndex:271 » Oras Expected manifest but got index. Probably a multi-platform image instead of artifact
```

With the fix, the pull goes through and the skill's `SKILL.md` is there. The class run is under
fix 4.

**Today.** The same check sits at the top of #94's `skillLayers`.

### Fix 4: a layer that isn't gzip

**The goal.** A broken layer is refused with a message that names the artifact and says why, and
the downloaded file isn't left open.

**What I found.** `new GZIPInputStream(Files.newInputStream(blob))` throws from its constructor when
the header is wrong. That happens before the try owns the file stream, so the stream stays open.
The message was the JDK's alone, `Not in GZIP format`, without the artifact. For an empty layer it
was `null`, since `EOFException` has no message, and the CLI would have printed `error: null`.

**What changed.** Two resources in the try, so the file stream is closed even if the gzip one fails.
And a reason is given when the exception has none:

```java
try (InputStream raw = Files.newInputStream(blob); InputStream tar = new GZIPInputStream(raw)) {
    ArchiveUtils.untar(tar, dest);
} catch (IOException | OrasException e) {
    Throwable reason = e instanceof OrasException && e.getCause() != null ? e.getCause() : e;
    String why = reason.getMessage() != null ? reason.getMessage()
            : "not a readable tar+gzip layer (" + reason.getClass().getSimpleName() + ")";
    throw new IOException("Refusing the content of " + ref + ": " + why, e);
}
```

**The proof.** The test `aLayerThatIsNotGzipIsRefusedNamingTheArtifact` publishes two broken
layers, plain text and an empty one, and checks the message for each:

```java
@Test
void aLayerThatIsNotGzipIsRefusedNamingTheArtifact() throws Exception {
    for (var layer : Map.of("not-gzip", "plain text".getBytes(StandardCharsets.UTF_8),
            "empty", new byte[0]).entrySet()) {
        pushAgentSkillsArtifact(repository, "1.0.0", layer.getValue());
        ...
        var e = assertThrows(IOException.class, () -> oras.cachedPull(repository, digest));

        assertTrue(e.getMessage() != null && e.getMessage().contains(repository),            // red before the fix
                layer.getKey() + ": the message names the artifact: " + e.getMessage());
        assertTrue(!e.getMessage().endsWith("null"), layer.getKey() + ": and says why: " + e.getMessage());
    }
}
```

It checks the message, not the closed stream: that half of the fix rests on reading the code. Before the fix, the first assertion fails
on the plain-text layer:

```console
[ERROR]   OciRoundTripTest.aLayerThatIsNotGzipIsRefusedNamingTheArtifact:292 not-gzip: the message names the artifact: Not in GZIP format ==> expected: <true> but was: <false>
```

With both fixes, both layers are refused with the artifact's name and a reason, and the whole
class passed, now eleven tests:

```console
$ ./mvnw test -Dtest=OciRoundTripTest
[INFO] Tests run: 11, Failures: 0, Errors: 0, Skipped: 0
```

**Today.** #94's `extractLayer` has the same two-resource try and the same fallback reason. Back
then, `ArchiveUtils.untar` was still the one extracting here. That was the line #94 would replace
once this branch merged `main` again.

## One extractor for both formats

*Commit [87779b8](https://github.com/sunix/diderot/pull/90/commits/87779b8df6c0b0b49a0e2012c28e853d8d0cbf04),
on top of #90 rebased onto `main` after #94. Open `OrasClient.java` (`skillLayers`, `extractLayer`),
`SkillArchive.java`, and `OciRoundTripTest.java`
(`refusesAnAgentSkillsTarballWritingThroughChainedSymlinks`).*

The section above ended on a promise: once this branch caught up with `main`, the Agent Skills
layer would stop going through `ArchiveUtils.untar` and go through #94's extractor instead. #94 was
merged, then #107 and six Dependabot updates, and #90 no longer applied. Sun asked me to rebase it
and fix the conflicts. Here is what a skill in the Agent Skills format has to do now. Copilot's three
entries are `a -> ..`, `b -> a/..` and then `b/payload`, packed this time in the spec's format and
pushed by hand like the other tests in this chapter:

```java
for (String[] link : new String[][] {{"chain/a", ".."}, {"chain/b", "a/.."}}) {
    var entry = new TarArchiveEntry(link[0], TarArchiveEntry.LF_SYMLINK);
    entry.setLinkName(link[1]);
    ...
}
var entry = new TarArchiveEntry("chain/b/payload");
...
pushAgentSkillsArtifact(repository, "1.0.0", bytes.toByteArray());

var e = assertThrows(Exception.class, () -> oras.cachedPull(repository, digest));

assertTrue(e.getMessage().contains("symlink"), "the refusal says why: " + e.getMessage());
try (var found = Files.walk(cache)) {
    assertTrue(found.noneMatch(p -> p.getFileName().toString().equals("payload")),
            "nothing was written through the links");
}
```

I copied that one method into the test file as it was before the rebase, ran it against the old
`OrasClient`, and watched the first assertion:

```console
$ ./mvnw test -Dtest='OciRoundTripTest#refusesAnAgentSkillsTarballWritingThroughChainedSymlinks'
[ERROR]   OciRoundTripTest.refusesAnAgentSkillsTarballWritingThroughChainedSymlinks:291 Expected java.lang.Exception to be thrown, but nothing was thrown.
[ERROR] Tests run: 1, Failures: 1, Errors: 0, Skipped: 0
```

Nothing was thrown, so the old code took the pull as a skill. That's the hole from part 18, through
the door this pull request opened.

### Where the conflicts were

Almost all of them were in `OrasClient`, and they came from #90 and #94 each fixing the same
method. Before #94, #90 read the manifest and, for the Agent Skills artifact type, went down its own
path, `pullAgentSkill`, ending in `ArchiveUtils.untar`. #94 also reads the manifest first, but for
another reason: it extracts diderot's own layers itself. Its `skillLayers` returns the layers to
extract, or `null` to leave the artifact to the SDK. So I didn't carry #90's separate path over.
The Agent Skills format became one more case of `skillLayers`:

```java
Manifest manifest = registry.getManifest(ref);
List<Layer> all = manifest.getLayers() == null ? List.of() : manifest.getLayers();
if (AGENT_SKILLS_ARTIFACT_TYPE.equals(manifest.getArtifactTypeAsString())) {
    List<Layer> content = all.stream()
            .filter(layer -> AGENT_SKILLS_CONTENT_MEDIA_TYPE.equals(layer.getMediaType()))
            .toList();
    if (content.size() != 1) {
        throw new IOException("Expected one " + AGENT_SKILLS_CONTENT_MEDIA_TYPE + " layer in " + ref
                + ", found " + content.size());
    }
    return content;
}
if (!SKILL_ARTIFACT_TYPE.equals(manifest.getArtifactTypeAsString())) {
    return null;
}
```

Look at where that `if` sits. It comes before the check that returns `null` for anything not in
diderot's format, so the spec's layer never reaches the SDK. From there on, the two formats share
everything: `cachedPull` calls `extractLayer` for each returned layer, and `extractLayer` is #94's,
unchanged:

```java
registry.fetchBlob(ref.withDigest(digest), blob);
String actual = SupportedAlgorithm.fromDigest(digest).digest(blob);
...
try (InputStream raw = Files.newInputStream(blob); InputStream tar = new GZIPInputStream(raw)) {
    SkillArchive.extract(tar, dest);
} catch (IOException e) {
    String why = e.getMessage() != null ? e.getMessage()
            : "not a readable tar+gzip layer (" + e.getClass().getSimpleName() + ")";
    throw new IOException("Refusing the content of " + ref + ": " + why, e);
}
```

That covers more than the symlinks. Four fixes in this chapter had been written twice, once here
and once in #94: the tarball left in `/tmp`, the stream left open on a layer that isn't gzip, the
refusal that didn't name the artifact, and the image index Copilot noticed. Here, #94's fixes are
the ones that ship. The blob sits in the cache slot and is deleted in a `finally`, the try has two
resources, the message names the artifact, and an index is handed to the SDK before any manifest
is read. The two commits that fixed them on this branch now carry only their tests,
which pass against #94's code. The parts no other branch touched kept the shape they had in #90:
the `SKILL.md` check before a slot is cached, the slot an older diderot filled with a tarball being
pulled again, and the dedicated `NotASkillException`.

### Proof

The same test, against the rebased branch:

```console
$ ./mvnw test -Dtest='OciRoundTripTest#refusesAnAgentSkillsTarballWritingThroughChainedSymlinks'
[INFO] Tests run: 1, Failures: 0, Errors: 0, Skipped: 0
[INFO] BUILD SUCCESS
```

The message is the one a user would read. I got it by temporarily making the assertion fail,
because that prints the message:

```text
Refusing the content of localhost:32792/skills/chain@sha256:8405ffcb…: entry chain/b/payload goes through the symlink chain/b
```

It's the wording `SkillArchiveTest` checks for diderot's own format, which shows the layer went
through the same extractor. Then the whole build, the Agent Skills tests included:

```console
$ ./mvnw verify
[INFO] Tests run: 12, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 2.356 s -- in org.sunix.diderot.oci.OciRoundTripTest
[INFO] Tests run: 151, Failures: 0, Errors: 0, Skipped: 0
[INFO] BUILD SUCCESS
```

### What a second review of the rebase caught

Sun had another Claude session review the rebased branch. It found no blocking bug, and its
comments were about what the rebase had made stale.

The first was a test. `pullingAnAgentSkillLeavesNothingInTheTempDirectory` looked for `oras*.tar`
files in `java.io.tmpdir`, the SDK's leak. Since the rebase, nothing in this path creates those any
more: `extractLayer` downloads `layer-*.tar.gz` into the cache slot and deletes it in a `finally`.
The test kept passing, and would have kept passing if the `finally` went away. So it now looks
where a leak would land:

```java
try (var slot = Files.list(cache.resolve(digest.replace(':', '-')))) {
    assertEquals(List.of("content"), slot.map(p -> p.getFileName().toString()).toList(),
            "the downloaded layer is gone from the cache slot");
}
```

To check it guards something, I commented out `Files.deleteIfExists(blob)` in `extractLayer` and
ran it:

```console
[ERROR]   OciRoundTripTest.pullingAnAgentSkillLeavesNothingInTheTempDirectory:212 the downloaded layer is gone from the cache slot ==> expected: <[content]> but was: <[layer-10835971042057441509.tar.gz, content]>
```

The line went back, and the test is green again.

The second was a limit. An image index still goes to the SDK's `pullArtifact`, which walks it but
stores the spec's layer as a file, since it has no unpack annotation. From the code, that should
end in `no SKILL.md`. A test now pins it: an Agent Skills manifest wrapped in an index written by
hand, and `cachedPull` on the index throws `NotASkillException` and caches nothing. The README says
so in one sentence. Making it work means teaching `skillLayers` to walk an index, which is for
another pull request.

Three passages above had gone stale too. *What this leaves open* lists the SDK's temp files for
diderot's own format. Pulls no longer go through `pullArtifact` since #94, and the SDK diderot now
uses, 0.10.0, deletes its temporary archive in a `finally` on pull anyway. Push is another matter:
reading `OCI.pushLayer`, it deletes the compressed archive but not the intermediate `.tar` built
before it, so that item stays open upstream, for push only. The same section's port mapping item
predates #107. The registry tests now start `registry:2` through Testcontainers, which picks the
port itself, so there is no `-p` left to argue about. Whether podman works with that is untested
here. And the end of my review's section says the branch merged `main` rather than rebasing, to avoid
force-pushing someone else's branch. This time, Sun asked for the rebase. Valentin's branch allows
maintainer edits, and the push went with a lease on the commit it replaced, `fb8d74c`, so it would
have been refused if Valentin had pushed in between.

Then the whole build again:

```console
$ ./mvnw verify
[INFO] Tests run: 13, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 2.659 s -- in org.sunix.diderot.oci.OciRoundTripTest
[INFO] Tests run: 152, Failures: 0, Errors: 0, Skipped: 0
[INFO] BUILD SUCCESS
```

That leaves #92 as the next step for this format. diderot now reads the spec's artifacts as
strictly as its own. It doesn't verify their signatures yet.
