# Proposal: allow a content signature carried inside the artifact, as an alternative to Cosign referrers

> **Status:** draft, not yet submitted.
>
> **For:** the [Agent Skills OCI Artifacts Specification](https://github.com/ThomasVitale/agents-skills-oci-artifacts-spec), as an issue, then a PR on its text if welcome.
>
> **Context:** [#88](https://github.com/sunix/diderot/issues/88) and [#90](https://github.com/sunix/diderot/pull/90) (diderot reads the spec's format), [#92](https://github.com/sunix/diderot/issues/92) (diderot verifies the spec's signatures), [making-of part 8](../making-of/08-storing-a-signature.md) (why diderot signs content) and [part 19](../making-of/19-the-other-format.md) (how this proposal came about).
>
> Everything below the line is the text meant for the spec's repository.

---

Hi, and thank you for this specification. An open format for skills in OCI registries is exactly what this space needs.

I maintain [diderot](https://github.com/sunix/diderot), a package manager for Agent Skills (git and OCI sources, a lock file pinned by digest, identity-pinned keyless signatures). Since [sunix/diderot#90](https://github.com/sunix/diderot/pull/90), contributed by @jonesbusy, diderot installs skills published in this spec's format, so `skills-oci` and arconia artifacts can be declared next to git and diderot-format skills. Verifying their Cosign signatures is next ([sunix/diderot#92](https://github.com/sunix/diderot/issues/92)).

While doing that, we noticed that diderot signs skills in a different way, and we think the spec should allow both. This issue explains that way, its pros and cons, and why we chose it. Happy to turn it into a PR on the spec text if it's welcome.

## What §8 does today

§8.1: the publisher signs with Cosign, which signs the **manifest digest** and stores the signature as a **referrer** of the manifest (or under the `sha256-<digest>` fallback tag, §10).

That fits the container world well. For skills, it has a few consequences that are worth looking at:

1. **Trust is tied to the packaging, not to the skill.** Design goal 3 says that once extracted, the skill is "indistinguishable from a skill directory created manually" and that "the OCI packaging layer is invisible". But the signature covers exactly that packaging. Once a skill is on disk, or if the same skill is fetched from git or as a tarball, the signature can't be checked any more.
2. **The same content can carry several signatures that don't match.** Archive determinism is a SHOULD (§4.3, point 5), and tools add a `created` annotation. Two pushes of the same directory, for example `1.0.0` and `latest`, can give two manifests, each needing its own signature.
3. **The signature lives in a different place from the artifact.** A copy or mirror without referrers (`oras cp` without `-r`, some pull-through caches) keeps the skill and loses its signature. Verification needs the Referrers API or the fallback tag. When diderot first implemented this, we measured `404` from ghcr.io's referrers endpoint ([write-up](https://github.com/sunix/diderot/blob/main/doc/making-of/08-storing-a-signature.md)). We have not proven yet that ghcr lacks it: the §10 table says it supports it, and we plan to settle that.
4. **Identity is optional.** "Implementations MAY allow users to configure trusted identities". Without an identity check, a valid signature only proves that *someone* signed, and anyone who can push to the repository can also add a signature.

## The proposal

Keep everything in §8 as it is, and add a second, optional mechanism: a **content signature**.

### 1. A canonical content digest for a skill

An identity for the skill directory itself, independent of how it's packaged. For example (this is what diderot uses today, renamed):

```
agentskills-content-v1
100644 <sha256 of the file> SKILL.md
100755 <sha256 of the file> scripts/run.sh
120000 <sha256 of the link target> latest
```

- One line per file: mode, sha256 of the contents, path relative to the skill directory.
- Lines sorted by path as raw UTF-8 bytes, so the order can't depend on a locale.
- The mode only says whether the file is executable (`100644` or `100755`). Symlinks are `120000` and hashed by their target, never followed.
- Empty directories are not listed.
- The digest is `sha256:` + the sha256 of the whole listing.

It is cheap to compute after extraction, and it is the same whether the skill came from a registry, a git repository or a tarball. A shell one-liner can compute it too, which we use as a test oracle.

Published as a manifest annotation:

```json
"io.agentskills.skill.content.digest": "sha256:9f2c…"
```

### 2. A signature over that digest, carried in the artifact

A Sigstore bundle (keyless, Fulcio certificate + Rekor entry) over the content digest, carried **inside** the artifact:

```json
"io.agentskills.skill.content.signature": "<base64 of the Sigstore bundle JSON>"
```

This is possible precisely because what is signed is the content, not the manifest. A signature over a manifest digest can't be stored in that manifest, since storing it would change the digest. That is the whole reason referrers exist. A content signature has no such loop. (A dedicated layer with its own media type that clients don't extract would also work. Our bundles are about 7.6 KB in base64, well within manifest limits. We're open on that point.)

### 3. §8 allows either, or both

- The publisher SHOULD sign the artifact with a Cosign referrer (§8.1), a content signature (new), or both.
- A client SHOULD verify whichever signatures it supports before installing a skill. For a content signature, it extracts the skill, computes the content digest, checks that it matches the annotation, then checks the bundle against it.
- When a client verifies a signature, it SHOULD check the signer's identity (certificate SAN and OIDC issuer) against an identity the user trusts, not only that a signature exists. (That's a separate change, and we'd be glad to split it into its own issue.)

## Pros and cons

| | Cosign referrer (§8.1 today) | Content signature (proposed) |
|---|---|---|
| What is signed | the manifest | the skill's files |
| Where it lives | a separate manifest, found through `subject` | inside the artifact |
| Verify a skill already on disk, or from git | no | yes |
| Same content pushed under several tags | a signature per manifest | one signature |
| Survives a copy without referrers | no | yes |
| Needs the Referrers API or the fallback tag | yes | no |
| Lookup cost | referrers call (+ fallback), then the bundle | the manifest the client already fetches |
| Add a signature after publication | yes | no: re-publishing is needed |
| Several signers, third-party attestations (SLSA, SBOM, scans) | yes, that's what referrers are for | no, one signature at publication |
| Works with `cosign verify` and policy controllers as they are | yes | no, needs client support |
| Needs a canonical digest defined by the spec | no | yes |

The two don't compete: they answer different questions. The content signature answers "is this the skill its publisher released, wherever I got it from?". Referrers answer "what has anyone attested about this artifact since?". A publisher who wants both signs both ways, and attestations stay referrers in every case.

## Why diderot went this way

diderot started with exactly §8.1's model: sign the manifest, push the bundle as a separate artifact with `subject`, look it up through referrers, fall back to the tag schema. It worked, then a review question undid it: *why are there two artifacts at all? We sign a skill, not a container.* All the lookup machinery turned out to come from one choice, signing the manifest.

So we looked at what package managers do, and they sign content and keep the signature with it:

- **Helm** signs the chart's SHA-256 in a provenance file, pushed to a registry as another layer of the same manifest.
- **PyPI** attestations (PEP 740) sign the distribution's filename and SHA-256.
- **Maven Central** publishes a detached `.asc` for each file.
- **RPM** puts the signature in the package header, and **JARs** in `META-INF`.

Signing the manifest is the container world's approach, and it has good reasons there. The signed object *is* the registry object, images are indexes over per-architecture manifests, and third parties attest after publication. A skill is closer to a package than to an image: what an agent runs is the directory, and design goal 3 already says so.

The full reasoning, measurements included, is in [diderot's making-of, part 8](https://github.com/sunix/diderot/blob/main/doc/making-of/08-storing-a-signature.md).

## Open questions

- Annotation or dedicated layer for the bundle?
- The exact canonical listing: symlinks, the executable bit, files a skill should never contain.
- Should the lock file (§7) also record the content digest? It would let a client tell that a skill installed from git and one installed from a registry are the same.
- Naming: `io.agentskills.skill.content.digest` and `io.agentskills.skill.content.signature`, or something else.

diderot already implements this (in its own format today: `org.sunix.diderot.*` annotations, `diderot-content-v1`), and would switch to the spec's names if this is accepted. That would also let diderot *publish* in this spec's format, not only read it.

Thanks for reading. Happy to discuss here or in a PR.
