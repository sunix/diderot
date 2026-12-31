# Building diderot: a package manager for AI agent skills, one prompt at a time

*A first-person account of how this project comes together — the tooling, the false starts,
and the implementation work — kept here for new contributors, or anyone curious how it came
together. Written in a blog-ish style rather than as formal docs, split into one post per
chapter so each stays a readable size. Updated on request as the work progresses.*

*Last updated: 2026-12-31.*

## Posts

1. [From a name to a git-backed lockfile](doc/making-of/01-from-a-name-to-a-git-lockfile.md) —
   the gap survey (what `gh skill`, `npx skills`, and plugin marketplaces already do), the
   name, the Go-vs-Java reversal, stealing Helm's homework, and M1: `update` / `install` /
   `status` over git sources with content-digest locking. Also a
   [blog post](https://blog.sunix.org/posts/building-diderot-a-package-manager-for-ai-agent-skills-one-prompt-at-a-time-part-1/).
2. [OCI at last: skills in real registries](doc/making-of/02-oci-push-and-pull.md) — the
   JKube detour, `diderot push` as an OCI artifact via the ORAS Java SDK, digest-pinned
   `oci://` sources, the tree digest that came back identical after a trip through a
   registry, and closing the loop for real: a GitHub Action publishing to ghcr.io and a
   genuinely unrelated project (Erasmus) installing from it with zero credentials.
3. [One line to install it](doc/making-of/03-packaging-and-install.md) — the milestone
   where diderot stops being a thing you compile: GraalVM native binaries built by a CI
   matrix, a POSIX `curl | sh` installer that refuses tampered bytes, a JBang catalog
   entry, why signing waits for the enterprise milestone, and the version-reporting bug
   only a packaging milestone would have found.
4. [All I wanted was versioned skills](doc/making-of/04-releasing-the-skills.md) — using
   diderot for real to publish an actual library: per-skill versions with release-please
   monorepo mode, why `latest` beat a floating `v1` (and repaired a latent bug doing so),
   and the five things in the way — a rename that made a workflow untestable, the same
   permission wall on a second repository, a release that cannot trigger its own publish,
   and pushes that aren't idempotent.
5. [Newest 1.x, and the trap inside `latest`](doc/making-of/05-semver-ranges.md) — the feature
   part four built the prerequisite for: semver ranges resolved against a registry's tags, the
   throwaway experiment that changed the design (a range parser reads `latest` as "any version",
   and would have resolved it to the newest release instead of the tag), why `install` and
   `status` needed no changes again, the lockfile learning to say which release it landed on, an
   error message that finally names what a repository does publish, and a release that shipped with
   no binaries at all because a green CI was taken at face value twice.
6. [Adding the `add` and `remove` commands](doc/making-of/06-add-and-remove.md) — declaring a skill
   stops being hand-editing YAML: why the seven-line implementation is destructive, splicing lines
   instead of serialising a model, pinning only the skill just added so nothing else in the lock
   moves, what all this is really preparing for on the signing side, and two rules a failing test
   knew better than I did.
7. [Signing: the library, and seven builds to compile it](doc/making-of/07-signing-foundations.md) —
   resuming what part three parked, one step at a time: the four questions hiding inside the word
   "verified", what
   `^1.0.0` is worth without a pinned signer, who actually signs in a keyless flow (not GitHub) and
   why Fulcio believes GitHub at all, what a real Rekor entry and a ten-minute certificate look like,
   where a verifier gets its trust anchors from and why that is TUF's job and not a policy,
   the nine lines it comes down to with the empty `VerificationOptions` that is the real gap, seven
   native builds to get sigstore-java into a GraalVM image — including three fixes of the wrong kind
   — and the way out I turned down when Claude proposed shelling out to cosign.
8. [Where a signature lives in a registry](doc/making-of/08-storing-a-signature.md) — publishing a
   signature is easy and finding it again is not: why the link between a skill and its signature can
   only run one way, what the OCI referrers API solves, discovering that ghcr.io very probably does
   not implement it (measured against zot, since a bare 404 proves nothing) — and then the review
   question that dissolved the problem, because all of it was the price of signing the container
   instead of the content. What Helm, PyPI and Maven do instead, why the signature can then ride
   inside the artifact, why signing needed a digest that is not git's SHA-1, and one signature that
   covers the same skill under every tag.
9. [Checking who signed it, and refusing when it was someone else](doc/making-of/09-verifying-the-signer.md) —
   a stored signature is not a checked one: pinning a signer as an identity *and* an issuer and why
   both, deleting the two-argument call rather than keeping it — with the test that shows what an
   empty policy used to accept — verifying the content recomputed from disk rather than anything a
   registry said, failing safely with nothing written, checking again at install because a lockfile
   arrives from teammates, the walk from either command down to the one call that reaches sigstore,
   what a consumer actually needs at run time (neither Fulcio nor Rekor — measured in a network
   namespace), and five scenarios, two of them refusals.
10. [The first real signature](doc/making-of/10-the-first-real-signature.md) — everything was proven
    in tests, and publishing one real skill took ten rounds: the refusal that came back before
    anything was signed, the caveat part seven recorded coming true on the first attempt, an error
    message that said nothing and the twelve lines that fixed it, the one cause behind ten failures
    (what native-image cannot see: resources, reflection, service files), a harness that brought a
    hypothesis down from a release to four minutes, a test that listed what it tolerated instead of
    what it refuses, a release that shipped with no binaries again — and a skill on ghcr anyone can
    verify with six lines of `diderot.yaml`.
11. [Asking before trusting a signer](doc/making-of/11-confirming-the-signer.md) — the question parts
    six and seven designed, shipped in #59 and removed in #61, comes back with an answer to why it
    was removed: with no terminal, a confirmation nobody can give is a refusal that names `--yes`,
    never a skip. `add` asks, `update` asks when somebody else signs a pinned skill and re-pins on
    yes, and offers a pin to skills that have none. Three answers instead of two, verifying a signer
    against its own identity before anyone is asked to trust it, writing the pin only after every
    skill resolved, and a claim about `System.console()` that turned out true only on JDK 22 to 24.
12. [Finding a skill without knowing its URL](doc/making-of/12-catalogs.md) — catalogs: a per-user
    list with sunix/ai-skills as the default, `diderot search`, and `diderot add making-of`
    declaring the source the catalog gives, never the catalog itself. A first version read the
    `SKILL.md` files a repository already has; skills from elsewhere and a registry behind a
    company firewall turned it into a list, where each skill gives a signed registry source, a git
    source, or both, and `--git` is never taken without asking. Helm 4 checked: still no search on
    OCI.
13. [Which version is installed, and what it is](doc/making-of/13-what-is-installed.md) — `status`
    names the version of each skill in `update`'s words, with `--json` for agents, and
    `diderot show` tells what a skill is, offline: declared and resolved, signer, description and
    its own release notes; `--remote` shows what is newer. `latest` turned out to name no release,
    so the `version.txt` inside the artifact does; and `show --remote` found an ai-skills release
    nobody had published.
14. [Three places a version lives](doc/making-of/14-three-places.md) — after 0.7.0, `status`
    said `DRIFTED` for a skill that `update` had moved and `install` had not followed yet. It now
    shows what diderot.yaml declares, what the lock pins and what is installed in separate columns.
    The state names the next command, and `update` says when `install` is due. The lock records the
    declared version and the release it pins.
15. [Install what I name](doc/making-of/15-install-what-i-name.md) — `diderot install making-of`
    used to be a picocli error. It now adds the skill as `add` does, with the same options shared
    through a mixin, and installs only that one, so a local edit to another skill survives. The
    README leads with the one-liner, an upgrade notice gets the piece #35 left open (each install
    records how it was installed), and the real CLI showed that `add --help` had never worked.
16. [How was I installed?](doc/making-of/16-how-was-i-installed.md) — install.sh leaves a receipt
    that only the binary it names believes, and the JBang alias says so itself. `diderot --version`
    prints the command that upgrades this copy, or points to the releases page instead of guessing
    one. After `update` and `push`, a check at most once a day (failures cached too) says when a
    newer diderot exists. Where `DIDEROT_INSTALL_DIR` has to sit in a pipe, a version Quarkus
    won't let you fake, and the native path left for CI to prove.
17. [Rehearsing the demo](doc/making-of/17-rehearsing-the-demo.md) — Sun's demo-magic script run
    for the first time on a real machine: a version gate that believed 0.8.0 had `install
    <source>`, a `--version` read across three lines, a `bat` fallback that lost its variable. A
    0.9.0 release in the middle, part 16's native receipt proven with the real one-liner, an
    asciinema recording that starts on the demo and is read without a terminal, the signer question
    asked live instead of `-y`, and the presenter's git identity set off screen.
18. [A link through a link](doc/making-of/18-a-link-through-a-link.md) — Copilot's review of #90
    describes three symlinks that each resolve inside on paper and, followed on disk, make a pull
    write outside the cache, before any signer is checked. diderot's own format had the hole too,
    in 0.9.0, through the SDK's extraction. diderot now extracts its own layers: no entry written
    through a link, every link resolving inside, the same tree digests as before. Its own pull
    request, so a release doesn't wait on a feature. Then the SDK's own critical advisory for the
    same hole, fixed ten weeks before 0.9.0, an upgrade that turns out to be the only fix for
    skills behind an index, and Dependabot.
19. [Reading the other format](doc/making-of/19-the-other-format.md) — the first contribution from
    outside: Valentin Delaye's #90 lets diderot install skills published in the Agent Skills OCI
    format, which turned out to be an open specification with two implementations. A cache that
    kept serving a refusal, a tarball left in `/tmp` on every pull, a hostile archive refused
    without saying why. And the bigger question: the spec signs the manifest and keeps the
    signature beside it, part 8's road not taken, so diderot reads its format, will verify its
    signatures (#92), and will propose its own way of signing to the spec. Rebased onto part 18's fix, the
    spec's layer goes through diderot's own extractor too.
20. [Release day, in red](doc/making-of/20-release-day-reds.md) — 0.10.0 ships without its
    Windows binary: the runner image lost `unzip`, so the Maven wrapper fetched the `.tar.gz` and
    checked it against the `.zip`'s checksum. The Windows build moves to `mvnw.cmd`. The same hour,
    every signing test fails: Sigstore staging rotated its TUF root to P-384 keys, valid when
    checked with an independent library, and sigstore-java 2.4.0 reads only P-256 ones. Fixed
    upstream, not released yet, and a warning for the day the public root does the same.
21. [A Sigstore of our own](doc/making-of/21-a-sigstore-of-our-own.md) — after part 20, a change
    to Sigstore staging could turn every pull request red. The signing tests now start Fulcio, a CT
    log, Rekor v2, a timestamp authority and an OIDC issuer in containers, and sign against them
    for real. Why the smallest Sigstore sigstore-java's signer accepts is five servers, not two, a
    log whose first entry can't be serialized, keys Go won't parse without their curve, and staging
    kept as a daily canary.
22. [A ceiling for the box](doc/making-of/22-a-ceiling-for-the-box.md) — a skill's layer is
    unpacked before any signature is checked, and a 299 KB layer wrote 300 MiB. diderot now adds up
    the sizes the tar headers declare and refuses a layer past 256 MiB or 10,000 entries, before
    writing the entry that goes over; a refused pull leaves nothing in the cache. The numbers come
    from measuring real skills, one of which weighs 62 MB.
