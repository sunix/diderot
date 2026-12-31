# diderot

**Package manager for AI agent skills** — Helm-style manifests and lockfiles over git and OCI registry sources.

Named after Diderot's *Encyclopédie* — the "Dictionnaire raisonné des sciences, des arts et **des métiers**": a registry of skills, meant to be distributed.

> ⚠️ **Early development, but usable.** Git and OCI registry sources work end to end (`push` / `update` / `install` / `status`), with catalogs to search, signer pinning, and a one-line install — no compiling required (see [Install](#install)). Watch [MAKING-OF.md](MAKING-OF.md) for the story as it unfolds.

## Install

One line, and it picks the binary for your platform, verifies its SHA-256 checksum, and
refuses to install anything that doesn't match:

```bash
curl -fsSL https://raw.githubusercontent.com/sunix/diderot/main/install.sh | sh
```

Installs to `~/.local/bin` by default; override with `DIDEROT_INSTALL_DIR`, and pin a
version with `DIDEROT_VERSION=v0.1.0`. Native binaries are published for Linux and macOS
(x86_64 and aarch64) and Windows (x86_64).

Already have [JBang](https://www.jbang.dev/)? It can install `diderot` as a real command,
resolving the catalog and the release jar for you — no download step, and it picks a
suitable JDK if yours is older than 21:

```bash
jbang app install diderot@sunix
diderot --help
```

Or run it without installing anything at all:

```bash
jbang diderot@sunix --help
```

(Both resolve [`sunix/jbang-catalog`](https://github.com/sunix/jbang-catalog);
`diderot@sunix/diderot` works too, reading this repository's own `jbang-catalog.json`.)

Or grab a binary by hand from the [releases
page](https://github.com/sunix/diderot/releases) — every asset ships a `.sha256`
alongside it. On any platform without a native binary, the portable `diderot.jar` from
the same release runs anywhere with Java 21+ (`java -jar diderot.jar --help`).

### Upgrading

`diderot --version` says how this copy was installed and the command that upgrades it. The
installer leaves a receipt in `~/.config/diderot/install.properties` and the JBang alias says so
itself; a binary downloaded by hand has no record, so diderot points to the releases page
instead of guessing a command:

```console
$ diderot --version
diderot 0.8.0
installed with install.sh in /home/me/.local/bin
upgrade: curl -fsSL https://raw.githubusercontent.com/sunix/diderot/main/install.sh | sh
```

After `update` and `push`, the two commands that use the network anyway, diderot checks GitHub
at most once a day for a newer release and, if there is one, prints that same command on stderr.
A failed check is silent. `DIDEROT_NO_UPDATE_CHECK=1` turns it off.

## Quick start

In any git repository, find two skills in the default catalog and install them. That catalog
is [sunix/ai-skills](https://github.com/sunix/ai-skills), a plain git repository; you can add
your own ([catalogs](#finding-a-skill-in-a-catalog)). This is the
path the [live demo](demo/README.md) follows.

```console
$ diderot catalog list
NAME   SOURCE
sunix  git+https://github.com/sunix/ai-skills

$ diderot search making-of
sunix/making-of  Create or update a first-person, blog-style "making-of" journal (MAKING-OF.md) rec…

$ diderot search release
sunix/release-please     Add a GitHub Actions workflow that automates semantic versioning, changelo…
sunix/skills-repository  Turn a git repository into a skills repository whose agent skills are vers…
```

`install <name>` declares the skill in `diderot.yaml`, pins it in `diderot.lock` and puts it on
disk, in one command. `making-of` is signed: diderot prints who signed it and asks before
trusting them (`-y` answers yes without asking).

```console
$ diderot install making-of
found sunix/making-of      oci://ghcr.io/sunix/skills/making-of
  signed by   https://github.com/sunix/ai-skills/.github/workflows/push-skill-to-oci.yml@refs/heads/main
  issuer      https://token.actions.githubusercontent.com
  Trust this signer for making-of? [y/N] y
locked making-of            ghcr.io/sunix/skills/making-of:latest@sha256:be3b20408b37 (tree:37b05646b6c202cf7f795c094da05f5ea758c0a1, signer ok)
added making-of            oci://ghcr.io/sunix/skills/making-of (latest, signer pinned)
installed making-of            -> .claude/skills/making-of (tree:37b05646b6c202cf7f795c094da05f5ea758c0a1 verified)
```

The signer is not a person and there is no key to manage: `making-of` is pushed to ghcr.io by a
GitHub Actions workflow in sunix/ai-skills, which signs it with [sigstore](https://www.sigstore.dev/)
under the workflow's own identity, issued by GitHub. Answering `y` pins that identity in
`diderot.yaml`. From then on every `update` and `install` checks the signature against it, and
refuses content signed by anyone else. A stolen registry token is then not enough to slip a changed
skill into your project. The making-of tells how this was built: the library and the threat
([part 7](doc/making-of/07-signing-foundations.md)), where a signature lives in a registry
([part 8](doc/making-of/08-storing-a-signature.md)), pinning the signer
([part 9](doc/making-of/09-verifying-the-signer.md)), the first real signature
([part 10](doc/making-of/10-the-first-real-signature.md)), and this question
([part 11](doc/making-of/11-confirming-the-signer.md)).

`release-please` carries no signature, so there is nothing to confirm:

```console
$ diderot install release-please
found sunix/release-please oci://ghcr.io/sunix/skills/release-please
locked release-please       ghcr.io/sunix/skills/release-please:latest@sha256:b04a1c8514bc (tree:d87753e53a07325bdeb60f35fb45b929ae4c6b33)
added release-please       oci://ghcr.io/sunix/skills/release-please (latest)
installed release-please       -> .claude/skills/release-please (tree:d87753e53a07325bdeb60f35fb45b929ae4c6b33 verified)
```

Two files appeared at the root of the repository. `diderot.yaml` is what you declared, signer
included; commit it:

```yaml
skills:
  - name: making-of
    source: oci://ghcr.io/sunix/skills/making-of
    version: latest
    signer:
      identity: https://github.com/sunix/ai-skills/.github/workflows/push-skill-to-oci.yml@refs/heads/main
      issuer: https://token.actions.githubusercontent.com
  - name: release-please
    source: oci://ghcr.io/sunix/skills/release-please
    version: latest

targets: [claude]
```

`diderot.lock` is what `latest` meant today, pinned by digest: commit it too, and anyone who
clones the repository gets the same bytes with `diderot install`, even after `latest` moves.

```yaml
lockfileVersion: 1
skills:
- name: making-of
  source: oci://ghcr.io/sunix/skills/making-of
  declared: latest
  resolved: sha256:be3b20408b37d99f6a745021c2caa8355693432c96747365c55fffa79cee401c
  tag: latest
  release: 1.6.0
  digest: tree:37b05646b6c202cf7f795c094da05f5ea758c0a1
  signer:
    identity: https://github.com/sunix/ai-skills/.github/workflows/push-skill-to-oci.yml@refs/heads/main
    issuer: https://token.actions.githubusercontent.com
- name: release-please
  source: oci://ghcr.io/sunix/skills/release-please
  declared: latest
  resolved: sha256:b04a1c8514bcc572bfb1d3292c37603695d058ea036847f7e22e9f142b031362
  tag: latest
  release: 1.2.0
  digest: tree:d87753e53a07325bdeb60f35fb45b929ae4c6b33
```

Then check where things stand, and read what a skill is:

```console
$ diderot status
STATE  SKILL           DECLARED  LOCKED                                              INSTALLED  PATH
ok     making-of       latest    ghcr.io/sunix/skills/making-of:latest (1.6.0)       1.6.0      .claude/skills/making-of
ok     release-please  latest    ghcr.io/sunix/skills/release-please:latest (1.2.0)  1.2.0      .claude/skills/release-please

$ diderot show release-please
release-please  ghcr.io/sunix/skills/release-please:latest (1.2.0)
           declared   latest → latest
           installed  .claude/skills/release-please (tree:d87753e53a07… ok)
           signer     none pinned

Add a GitHub Actions workflow that automates semantic versioning, changelogs, and GitHub Releases
using release-please and Conventional Commits. Use when the user wants automated releases, version
bumps, release PRs, or changelog generation on a GitHub repository.

1.2.0  warn about the repository setting and tell the user (#27)
```

Later, `diderot update` moves the lock to whatever `latest` points to then, `diderot install`
puts it on disk, and `diderot remove <name>` takes a skill out of all three. The skills are now
in `.claude/skills/`: start Claude Code in the repository and ask it to use `/making-of`.

## Why

[Agent Skills](https://agentskills.my/specification/) (`SKILL.md` folders) are portable across 30+ AI coding tools, and git-based installers already exist (`gh skill`, `npx skills`, Claude Code plugin marketplaces). What none of them offer:

- **OCI registry distribution** — push skills to the registries enterprises already run (ghcr.io, Harbor, Artifactory, ECR), with their auth, replication, and air-gap story.
- **Content-digest lockfiles** — tags move; digests don't. Two repos sharing a `diderot.lock` get the same bytes — including the throwaway workspace a remote coding agent spins up from a fresh clone.
- **Signing** — cosign signatures verified at lock and install time.

## How it works

`diderot.yaml` can also be written by hand, mixing git and registry sources and version ranges:

```yaml
skills:
  - name: making-of
    source: git+https://github.com/sunix/ai-skills#skills/documentation/making-of
    version: main            # branch, tag, or commit
  - name: release-please
    source: oci://ghcr.io/sunix/skills/release-please   # an OCI registry
    version: "^1.0.0"                                   # newest 1.x, or an exact tag to pin
targets: [claude]            # agent layouts: claude (.claude/skills), agents (.agents/skills)
```

`diderot update` resolves each constraint to a commit and records a **content digest** — the git
tree SHA of the skill directory — in `diderot.lock`:

```yaml
lockfileVersion: 1
skills:
- name: making-of
  source: git+https://github.com/sunix/ai-skills#skills/documentation/making-of
  declared: main                # what diderot.yaml asked for when this was written
  resolved: 64358bc5644155d4513bf17e421119fc6eec9127
  release: 1.4.0                # the version.txt in the locked content, when the skill has one
  digest: tree:0f755a27d65b67d80d6d1ee2ed0d8a7963fa8f23
- name: release-please
  source: oci://ghcr.io/sunix/skills/release-please
  declared: ^1.0.0
  resolved: sha256:f1ecb79525a464d5afe7aa5b2ea9a548221a8d73247756127dc5b3ffe23f6771
  tag: 1.2.0                    # what "^1.0.0" resolved to, for humans; the digest is the authority
  digest: tree:d87753e53a07325bdeb60f35fb45b929ae4c6b33
```

`diderot install` extracts exactly those bytes into the agent directories and verifies the digest
of what landed on disk (diderot re-computes git tree SHAs in pure Java, no `.git` needed).
There is **no transformation step**: skills are already in the format agents read (`SKILL.md`
folders), so install materializes the locked tree byte for byte — which is precisely what makes
digest verification possible.
A version lives in three places, and they move one command at a time: you edit `diderot.yaml`,
`diderot update` writes `diderot.lock` (and only that file), `diderot install` puts what the lock
pins on disk. `diderot status` shows the three side by side, using the same hashing to compare the
disk with the lock, and says which command brings them back in line. Git sources require the `git`
binary on the PATH.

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

`LOCKED` shows a registry skill's tag, a git skill's commit, and the release from the `version.txt`
the skill carries when the tag doesn't name one; `INSTALLED` reads the same file on disk. The state
names the first step that does not hold:

| State | Meaning | Fix |
|---|---|---|
| `ok` | the disk holds exactly what the lock pins | — |
| `UNLOCKED` | `diderot.yaml` declares the skill, or another version of it, and the lock was not rewritten since | `update`, then `install` |
| `UNDECLARED` | the lock pins a skill `diderot.yaml` no longer has | `update` |
| `MISSING` | locked, not on disk | `install` |
| `OUTDATED` | the lock pins another release than the one on disk, usually after an `update` | `install` |
| `DRIFTED` | same release, other bytes: the installed copy was edited | `install` (discards the edits) |

`status --json` gives the same facts with the digest, the pinned signer and the advice, for scripts
and agents.

`diderot show <name>` is the detail behind one line: what was declared and what it resolved to,
who signed it, the description from its `SKILL.md` and its own release notes from `CHANGELOG.md`,
all offline. `--remote` asks the source what is newer:

```console
$ diderot show making-of --remote
making-of  https://github.com/sunix/ai-skills#skills/documentation/making-of@cff3dfc31824 (1.4.0)
           declared   HEAD → cff3dfc31824
…
newest     https://github.com/sunix/ai-skills#skills/documentation/making-of@6d9e0c7e684f

1.5.0  one commit per point, and open each section with the files to look at (#41)
       review remarks written into the draft, and a guard so none ship (#44)
```

For OCI sources, `update` resolves the tag to a **manifest digest** and pins that in
`resolved`; the `digest` line stays a git tree SHA of the content, so verification is
identical whatever the source. Publishing is one command (auth comes from your existing
`docker login` credentials):

```bash
diderot push skills/documentation/making-of oci://ghcr.io/sunix/skills/making-of:v1
```

Skills travel as OCI artifacts (`artifactType: application/vnd.diderot.skill.v1`, one
tar+gzip layer), so they land in any OCI-conformant registry: ghcr.io, Harbor,
Artifactory, ECR, or a plain [`registry:2`](https://hub.docker.com/_/registry).

`diderot` also pulls skills published in the Agent Skills format
(`application/vnd.agentskills.skill.v1`, as `skills-oci push` writes them), so a registry
that already holds those works without republishing. It only reads that format: `push`
always writes diderot's own. One limit for now: an Agent Skills artifact reached through an image
index is refused with `no SKILL.md`; point diderot at the manifest itself.

### Declaring a skill without editing YAML

```console
$ diderot add oci://ghcr.io/sunix/skills/making-of --version "^1.0.0"
added making-of        oci://ghcr.io/sunix/skills/making-of (^1.0.0)
locked making-of       ghcr.io/sunix/skills/making-of:1.1.0@sha256:8b81085393c4 (tree:89f4bb27c343…)
run `diderot install` to put it on disk.

$ diderot remove making-of
removed making-of      diderot.yaml, diderot.lock, 1 installed directory
  deleted .claude/skills/making-of
```

The name comes from the last segment of the source unless you pass `--name`. `add` pins **only the
skill it just added** — re-resolving the whole manifest would quietly move every floating constraint
already in the lock — and it puts the manifest back untouched if the new source turns out not to
resolve. `remove --keep-installed` leaves the directories alone.

To declare a skill and put it on disk in one go, give `install` the source, the way you would with
`add`; it takes the same options:

```console
$ diderot install oci://ghcr.io/sunix/skills/making-of --version "^1.0.0"
added making-of        oci://ghcr.io/sunix/skills/making-of (^1.0.0)
locked making-of       ghcr.io/sunix/skills/making-of:1.1.0@sha256:8b81085393c4 (tree:89f4bb27c343…)
installed making-of            -> .claude/skills/making-of (tree:89f4bb27c343… verified)
```

That installs **only the skill it just added**; the other skills stay on disk as they are. Without a
source, `install` stays what it always was: it installs exactly what the lock pins and resolves nothing.

Both commands edit `diderot.yaml` by splicing lines rather than by rewriting it from a parsed model,
so comments, key order, indentation and flow sequences like `targets: [claude]` all survive. They
understand one shape — a block list under `skills:` — and refuse anything else rather than guessing.

### Finding a skill in a catalog

You don't need to know a skill's URL. diderot searches **catalogs**: lists of skills kept in git
repositories, configured once per user. [sunix/ai-skills](https://github.com/sunix/ai-skills) is the built-in
default, and there is nothing special about it: it is an ordinary git repository with a
`diderot-catalog.yaml` at its root. Your team can keep its own catalog the same way, in any git
repository you can clone, and add it next to the default one or in its place.

```console
$ diderot search surge
sunix/pr-preview-surge  Add a GitHub Actions workflow that deploys a pull request preview of a stat…
sunix/push-to-surge     Add a GitHub Actions workflow that deploys a static site (Jekyll, Hugo, Vit…

$ diderot add sunix/push-to-surge      # or `diderot add push-to-surge` if one catalog has it
found sunix/push-to-surge  oci://ghcr.io/sunix/skills/push-to-surge
…
```

`add` writes the source the catalog gives, not the catalog name, so `diderot.yaml` works for
anybody, whatever catalogs they have configured. A bare name that several catalogs offer is
refused, with the full names to choose from.

A catalog is one file, `diderot-catalog.yaml`, at the root of a git repository. Each entry names a
skill and says where to get it: a registry source, a git source, or both. The skills don't have to
live in the catalog's repository, so a team can keep a catalog of the skills it has vetted, wherever
they are published.

```yaml
skills:
  - name: push-to-surge
    description: Add a GitHub Actions workflow that deploys a static site to Surge.
    oci: oci://ghcr.io/sunix/skills/push-to-surge
    git: git+https://github.com/sunix/ai-skills#skills/github-actions/push-to-surge
```

With both sources, `add` declares the registry one, which carries a signature. If the registry
can't be reached (a firewall, for instance), `add` says so and names the alternative:
`diderot add sunix/push-to-surge --git` declares the git source instead, without a signature. It
never switches by itself.

```console
$ diderot catalog list
NAME   SOURCE
sunix  git+https://github.com/sunix/ai-skills
$ diderot catalog add acme git+https://github.com/acme/skills
$ diderot catalog remove sunix           # remembered: the default does not come back
```

The list lives in `$XDG_CONFIG_HOME/diderot/catalogs.yaml` (`~/.config/diderot/catalogs.yaml`).
Each catalog is fetched into diderot's git cache on every `search` and `add <name>`.

### Confirming who signed a skill

When a registry skill is signed, `add` shows who signed it and asks before trusting them:

```console
$ diderot add oci://ghcr.io/sunix/skills/making-of
  signed by   https://github.com/sunix/ai-skills/.github/workflows/push-skill-to-oci.yml@refs/heads/main
  issuer      https://token.actions.githubusercontent.com
  Trust this signer for making-of? [y/N] y
locked making-of       ghcr.io/sunix/skills/making-of:latest@sha256:0f590367124b (tree:b22ca3276855…, signer ok)
added making-of        oci://ghcr.io/sunix/skills/making-of (latest, signer pinned)
```

The accepted signer is pinned in `diderot.yaml`, and every later `update` and `install` must find
that same signer. The rule is: **diderot asks whenever it would trust a signer the project has not
trusted yet.**

- `add` of a signed skill asks. Answering no adds nothing.
- `update` asks when a pinned skill is now signed by somebody else. Yes re-pins it; no refuses as
  before.
- `update` offers to pin a signed skill with no pinned signer yet (one declared with `--no-pin-signer`,
  or before 0.5.0).
- A signer that is already pinned is verified without a question. An unsigned skill is never asked
  about.

Adding a skill is a person's decision. Without a terminal, typically because a coding agent runs
the command for that person, a question that must be answered becomes a refusal, never a silent
skip. The person reads the identity it prints, then the command is rerun with `--yes` to accept it,
or `add --no-pin-signer` declares the skill without a signer. The one exception is `update`'s offer to pin an unpinned skill:
it only prints a note, so existing pipelines keep working.

### Versions and ranges

For a registry source, `version:` is either a tag or a **semver range** resolved against the tags
the repository publishes:

```yaml
version: 1.2.0        # that tag, pinned
version: latest       # that tag, which moves
version: "^1.0.0"     # newest 1.x
version: "~1.2.0"     # newest 1.2.x
version: ">=1.0.0 <2" # explicit bounds
version: 1.2.x        # same idea, x-range spelling
                      # omit the line entirely and you get `latest`
```

Anything written like a range (`^ ~ > < = | *`, a space, or an `x`-range) is resolved against the
tag list; anything else is used as a literal tag, so a pin stays a pin. Tags that aren't semver —
`latest`, `main`, a date stamp — are skipped rather than treated as errors, and pre-releases are
excluded unless the range asks for them, following npm's rule. Whatever the range picks, the lock
still pins the **manifest digest**, so `install` is unaffected by how resolution happened:

```console
$ diderot update
locked release-please  ghcr.io/sunix/skills/release-please:1.2.0@sha256:f1ecb79525a4 (tree:d87753e53a07…)
```

When nothing satisfies the range, the error says what the repository does publish rather than
leaving you to go and look:

```console
$ diderot update
error: Skill 'release-please': no tag in ghcr.io/sunix/skills/release-please satisfies ^9.0.0.
       Published versions, newest first: 1.2.0, 1.1.0.
```

Ranges over **git** tags are not implemented; for a git source, `version:` remains a branch, tag or
commit.

Then, Helm-style:

| Command | Helm equivalent | Effect |
|---------|-----------------|--------|
| `diderot add <source\|name>` | `helm dependency add` | declare a skill in `diderot.yaml` and pin that one in the lock |
| `diderot remove <name>` | — | undeclare it, unpin it, and delete the installed copies |
| `diderot update` | `helm dependency update` | resolve constraints, fetch, (re)write `diderot.lock` |
| `diderot install [<source\|name>]` | `helm dependency build` | install exactly what the lock pins (by digest); given a source, `add` it and install just that one |
| `diderot status [--json]` | — | per skill, the version declared, locked and installed, and the command that reconciles them |
| `diderot show <name> [--remote]` | `helm show chart` | what a skill is: version, signer, description, release notes |
| `diderot push <dir> <oci-ref>` | `helm push` | package a skill and push it to an OCI registry |
| `diderot search [term]` | `helm search repo` | find skills in the configured catalogs |
| `diderot catalog list\|add\|remove` | `helm repo list\|add\|remove` | manage the catalogs, per user |

## The making-of: a skill, and the journal it wrote

`making-of`, the first skill in the quick start, keeps a **making-of journal** of a project built
with an AI agent: a first-person, blog-style `MAKING-OF.md`, written in the author's voice as if
another developer were sitting beside them. Each entry says what was built and why, shows the code
that matters, and puts real output under every claim: commands run, tests passing. The dead ends
stay in, and so do the conversations with the model that changed the plan. Ask your agent to
`/making-of` after a session, and it writes or updates the journal from the repository's history and
the conversation. There is also a hands-on mode for labs and tutorials, where you type and the
agent guides.

diderot is built that way, and its own [MAKING-OF.md](MAKING-OF.md) was written with this skill, in
seventeen parts so far, from a name and a git lockfile to the demo above. A few to start with:

- [From a name to a git-backed lockfile](doc/making-of/01-from-a-name-to-a-git-lockfile.md): why
  diderot exists, and the first `update` / `install` (also on
  [the blog](https://blog.sunix.org/posts/building-diderot-a-package-manager-for-ai-agent-skills-one-prompt-at-a-time-part-1/)).
- [Newest 1.x, and the trap inside `latest`](doc/making-of/05-semver-ranges.md): semver ranges over
  registry tags.
- [Checking who signed it, and refusing when it was someone else](doc/making-of/09-verifying-the-signer.md)
  and [The first real signature](doc/making-of/10-the-first-real-signature.md): signing, from tests
  to a skill people install.
- [Finding a skill without knowing its URL](doc/making-of/12-catalogs.md): catalogs.

The skill itself lives in [sunix/ai-skills](https://github.com/sunix/ai-skills/tree/main/skills/documentation/making-of),
and diderot installs it like any other.

## Roadmap

Done:

- **M1** ✅ — `update` / `install` / `status` over git sources (pin by tree SHA), standard Agent Skills layout (`.claude/skills/`).
- **M2** ✅ — OCI backend via [oras-java](https://github.com/oras-project/oras-java): `push`, `oci://` sources, pin by manifest digest.
- **M3** ✅ — distribution: GraalVM native binaries per platform built in CI, the one-line installer above, and a JBang catalog entry.
- **M4** ✅ — semver ranges over registry tags (`^1.0.0`, `~1.2.0`, `>=1.0.0 <2`), resolved from the tag list and pinned by digest.
- **Developer experience** ✅ — `add` / `remove` ([#24](https://github.com/sunix/diderot/issues/24)), `install <source|name>` ([#80](https://github.com/sunix/diderot/issues/80)), `status` with the installed version ([#39](https://github.com/sunix/diderot/issues/39)), `show` ([#40](https://github.com/sunix/diderot/issues/40)), and an upgrade notice that knows how diderot was installed ([#35](https://github.com/sunix/diderot/issues/35), [#79](https://github.com/sunix/diderot/issues/79)).
- **Signing** ✅ — keyless sigstore signatures with **identity pinning**: diderot shows who signed a skill, asks you to trust them, and from then on refuses content signed by anyone else ([#25](https://github.com/sunix/diderot/issues/25), [#58](https://github.com/sunix/diderot/issues/58), [#63](https://github.com/sunix/diderot/issues/63)).
- **Catalogs** ✅ — `search` and `add <name>` across catalogs, with [sunix/ai-skills](https://github.com/sunix/ai-skills) as the default ([#64](https://github.com/sunix/diderot/issues/64)). A catalog is nothing more than a git repository with a `diderot-catalog.yaml` at its root: sunix/ai-skills is one, and any team can publish its own and add it with `diderot catalog add` (see [Finding a skill in a catalog](#finding-a-skill-in-a-catalog)).
- **Interoperability** ✅ — install skills pushed in the Agent Skills OCI format (`application/vnd.agentskills.skill.v1`, as `skills-oci` and arconia write them), not only diderot's own ([#88](https://github.com/sunix/diderot/issues/88)).

Next:

- **Interoperability** — verify the cosign signatures the Agent Skills OCI specification puts on its skills, read only, against the same pinned signer ([#92](https://github.com/sunix/diderot/issues/92)).
- **Onboarding** — a built-in skill that teaches an agent how to use diderot ([#30](https://github.com/sunix/diderot/issues/30)); a reminder after `install` to restart Claude Code so it picks up new skills ([#37](https://github.com/sunix/diderot/issues/37)); a recorded demo ([#76](https://github.com/sunix/diderot/issues/76), script in [demo/](demo/README.md)).
- **Packaging** — Homebrew and a Nix flake ([#77](https://github.com/sunix/diderot/issues/77)).
- **Integrity** — a sha256 content digest instead of git's SHA-1 ([#43](https://github.com/sunix/diderot/issues/43)); reproducible pushes, so identical content gets the same manifest digest ([#21](https://github.com/sunix/diderot/issues/21)).
- **Enterprise signing** — a private sigstore deployment (own Fulcio, Rekor and trust root) ([#41](https://github.com/sunix/diderot/issues/41)); verification offline while the cached trust root is still valid ([#44](https://github.com/sunix/diderot/issues/44)).

Later:

- **Dependencies between skills** ([#23](https://github.com/sunix/diderot/issues/23)).
- Additional `--target` layouts for tools that diverge from the standard directory convention.

## Building from source

Requires Java 21+.

```bash
./mvnw package
java -jar target/quarkus-app/quarkus-run.jar --help

# Native binary (requires GraalVM, or add -Dquarkus.native.container-build=true)
./mvnw package -Dnative
./target/diderot-*-runner --help
```

Dev mode: `./mvnw quarkus:dev` (Quarkus + picocli; see the [Quarkus picocli guide](https://quarkus.io/guides/picocli)).

## Contributing

Commits and PR titles follow [Conventional Commits](https://www.conventionalcommits.org/) — releases are automated with release-please. See [AGENT.md](AGENT.md).

## License

[Apache-2.0](LICENSE).
