# Release day, in red

*Part twenty of [diderot's making-of](../../MAKING-OF.md): 0.10.0, the release that carries part
18's fix, goes out on 2026-12-18 with one binary missing, and `main` turns red the same hour. Two
failures with nothing to do with each other or with diderot's code: a Windows runner image that
lost `unzip`, and a Sigstore trust root signed with keys diderot's Sigstore library can't read
yet. One is fixed here; the other is fixed upstream and waits for a release.*

## In short

Two problems the same day, unrelated to each other and to the code of 0.10.0.

**The Windows binary: fixed.** GitHub's Windows runner image no longer had `unzip` in Git Bash.
Without it, the Maven wrapper `mvnw` downloads Maven as a `.tar.gz` instead of a `.zip`, then checks
it against the `.zip`'s checksum, which can't match. The Windows build now uses `mvnw.cmd`, the
wrapper made for Windows ([#104](https://github.com/sunix/diderot/pull/104)), and the binary is
attached to v0.10.0.

**The red CI: still there, and not ours.** diderot signs and verifies skills with Sigstore,
through the sigstore-java library. To know which Sigstore servers and certificates to trust, that
library starts from a "trust root", a file signed by Sigstore's keys, published through TUF. On
2026-12-18 Sigstore renewed the root of its *staging* instance, the one diderot's tests use, and
signed it with ECDSA **P-384** keys. sigstore-java 2.4.0, the version diderot uses and the latest
released, only reads ECDSA **P-256** keys. So it finds no valid signature on the new root, and
refuses it:

```console
The role has not been signed by enough keys. [Theshold: 2, Actual: 0]
```

Two valid signatures were needed; the library recognised none. That's why 20 signing tests fail
with errors, not assertion failures: they can't even build a Sigstore signer. It happens on `main`
and therefore on every pull request.

**What is safe.** Sigstore's *public* instance, the one real installs verify against, still has a
P-256 root. Released diderot binaries keep verifying signatures normally.

**What to do.** Don't switch the tests off: they check real security behaviour. sigstore-java has
already merged P-384 support (#1357, #1365, #1366) but hasn't released it. When it does, upgrade,
and run the whole suite again. That release is also what protects released binaries for the day
the public root moves to P-384 too.

**And what to change.** The tests shouldn't depend on an external staging service that can change
under them. [#106](https://github.com/sunix/diderot/issues/106) proposes running a private Sigstore
inside the tests, with real staging kept as a scheduled, non-blocking check.

## The goal

Sun merged [#94](https://github.com/sunix/diderot/pull/94) and the release pull request, and came
back with "i merged and made the release but build failed :(". Two things were red.

The release had four binaries and the jar, and no `diderot-v0.10.0-windows-x86_64.exe`. The
Windows job of the release workflow had stopped before compiling anything:

```console
Error: Failed to validate Maven distribution SHA-256, your Maven distribution might be compromised.
If you updated your Maven version, you need to update the specified distributionSha256Sum property.
##[error]Process completed with exit code 1.
```

And `main`'s own CI, on the release commit, failed 20 tests, every one of them a test that signs
something:

```console
[ERROR]   SignatureVerificationTest.addShowsTheSignerAndPinsItOnceConfirmed:194->publishSigned:423 » IO Could not build a sigstore signer: The role has not been signed by enough keys. [Theshold: 2, Actual: 0]
```

So the goal was two things: a complete 0.10.0, with its Windows binary attached to the release that
already exists, and an explanation of the second message good enough to decide what diderot should
do about it.

## The Windows binary

### A checksum that was right

"Your Maven distribution might be compromised" comes from the Maven wrapper, the `mvnw` script
that downloads the Maven version a project pins and checks it against a checksum the project
records. diderot's is in `.mvn/wrapper/maven-wrapper.properties`:

```properties
distributionUrl=https://repo.maven.apache.org/maven2/org/apache/maven/apache-maven/3.9.16/apache-maven-3.9.16-bin.zip
distributionSha256Sum=5af3b743dd8b876b5c45da33b676251e5f1687712644abb4ee519ca56e1d89ce
```

The first thing to rule out was the obvious one. That checksum is the real one: downloading the
zip and hashing it gives `5af3b743…89ce`. The file hadn't changed since the first commit, and the
same Windows job had built 0.9.0 twelve days earlier. My first reading was a download broken in
transit, so I re-ran the failed job. It failed the same way, which ruled that out.

### What the wrapper actually downloaded

The release workflow can run as a dry run: it builds and checks every binary without attaching
anything to the release. I pushed a branch with a diagnostic step for Windows only and ran it
against `v0.10.0`. The first round showed the tools were fine: Git Bash's `curl` fetched the zip,
and `sha256sum -c` accepted it against the recorded checksum. One number didn't fit. The wrapper's
own progress line said `8.84M`, and the zip is 9,395,475 bytes, 8.96M. The wrapper had downloaded a
different file from what looked like the same URL.

The second round ran the wrapper itself under `bash -x`, with curl's response headers saved and
the downloaded file kept. Watch the URL in the curl line:

```console
+ curl -D 'D:\a\_temp/headers.txt' -f -L -o /tmp/tmp.6wMWhYKtxy/apache-maven-3.9.16-bin.tar.gz https://repo.maven.apache.org/maven2/org/apache/maven/apache-maven/3.9.16/apache-maven-3.9.16-bin.tar.gz
+ sha256sum 'D:\a\_temp/wrapper.zip'
\80ffca22aed9e8b9713a232f3394fd81d7f20322df75efdb2b047dbd3e3a23bb *D:\\a\\_temp/wrapper.zip
+ echo 'expected [5af3b743dd8b876b5c45da33b676251e5f1687712644abb4ee519ca56e1d89ce]'
Error: Failed to validate Maven distribution SHA-256, your Maven distribution might be compromised.
…
D:\a\_temp\473a4de8-5be2-4e08-b1f8-6554632bc1a5.sh: line 22: unzip: command not found
```

`.tar.gz`, not `.zip`. And at the bottom, from my own diagnostic, `unzip: command not found`. The
two are connected by six lines of `mvnw`:

```sh
# select .zip or .tar.gz
if ! command -v unzip >/dev/null; then
  distributionUrl="${distributionUrl%.zip}.tar.gz"
  distributionUrlName="${distributionUrl##*/}"
fi
```

When there's no `unzip`, the wrapper quietly swaps the zip for the tarball of the same Maven, which
it can unpack with `tar`. Then it checks the tarball against `distributionSha256Sum`, which is the
zip's checksum, and calls the result compromised. The wrapper contradicts itself, and it only shows
on a machine without `unzip`.

That machine was new. The 0.9.0 build ran on the `windows-2025-vs2026` image version 20261129, the
0.10.0 build on 20261213, and in between Git for Windows on the image went from 2.56.1.windows.1 to
2.56.1.windows.2. Git Bash no longer had `unzip` on its path. Nothing in diderot had moved.

### The fix

There is a wrapper written for Windows next to the shell one, `mvnw.cmd`. It downloads the zip,
checks it with PowerShell's `Get-FileHash` and expands it with `Expand-Archive`, so it never asks
Git Bash for anything. The build step in `release-binaries.yml` already branched for the Linux
container builds; Windows gets its own branch
([#104](https://github.com/sunix/diderot/pull/104)):

```sh
elif [ "$RUNNER_OS" = Windows ]; then
  # mvnw, the shell wrapper, falls back to Maven's .tar.gz when Git Bash has no unzip,
  # then checks it against distributionSha256Sum, which is the .zip's checksum, and
  # refuses it as "compromised". mvnw.cmd downloads the .zip and checks it with
  # PowerShell, so it doesn't depend on what the runner image ships in Git Bash.
  cmd //c mvnw.cmd -B package -DskipTests -Dnative
```

The diagnostic commits never reached `main`: the branch was reset to `main` and carries only this.

### Proof

The proof is the same job that failed, run again from the branch as a dry run for `v0.10.0`, and
what to watch for is the last line, the Windows binary answering its smoke test:

```console
[INFO] Building diderot 0.10.0
Finished generating 'diderot-0.10.0-runner' in 3m 5s.
[INFO] BUILD SUCCESS
Run ./diderot-v0.10.0-windows-x86_64.exe --version
diderot 0.10.0
```

The four other native jobs and the jar passed in the same run. Once #104 was merged, the release
workflow ran again from `main` with `tag=v0.10.0`, this time attaching what it built. Six jobs
green, and the release now lists the binary that was missing. Downloading it back from the release
and checking it against the checksum published next to it is the last step a user would take:

```console
$ gh release download v0.10.0 -R sunix/diderot -p 'diderot-v0.10.0-windows-x86_64.exe*'
$ sha256sum -c diderot-v0.10.0-windows-x86_64.exe.sha256
diderot-v0.10.0-windows-x86_64.exe: OK
```

## The signing tests

### What the tests talk to

The 20 failing tests don't fake Sigstore. They sign for real against Sigstore's staging instance,
which exists for exactly this, with a token from Sigstore's conformance-testing service. Open
`SigningTest` at its setup:

```java
signing = Signing.staging(
        OidcClients.of(TokenStringOidcClient.from(SigstoreConformanceToken.provider())));
```

and `Signing.staging` ends in sigstore-java's builder:

```java
KeylessSigner.Builder builder = KeylessSigner.builder();
if (staging) {
    builder.sigstoreStagingDefaults();
} else {
    builder.sigstorePublicDefaults();
}
```

`sigstoreStagingDefaults()` doesn't hard-code where Fulcio and Rekor are or which certificates to
trust. It fetches that from staging's TUF repository. TUF, The Update Framework, is a scheme for
shipping trusted metadata that can itself change: everything starts from a `root.json` that names
the keys allowed to sign the next one. sigstore-java carries an old staging root inside its jar
(version 10 in 2.4.0) and on every start walks `11.root.json`, `12.root.json` and so on up to the
latest, checking each one before trusting it. "The role has not been signed by enough keys" is that
walk refusing a step.

### Which step

The step was today's. Sigstore merged
[root-signing-staging#514](https://github.com/sigstore/root-signing-staging/pull/514),
"rotate-p384", at 11:53 UTC, which published `16.root.json`. The last green runs were Dependabot's
pull requests at 11:26; `main` went red at 12:46. A few lines of Python over the two files show
what changed between 15 and 16:

```console
root 15: expires 2027-03-13T01:31:42Z, threshold 2, 4 root keys: ecdsa-sha2-nistp256
root 16: expires 2027-06-18T10:06:20Z, threshold 2, 3 root keys: ecdsa-sha2-nistp384
   signed by 2 of root 15's keys and 2 of its own
```

A key rotation, done by the book: the new root is signed both by the keys the old root trusts and
by its own new keys, so a client that trusts 15 can move to 16. What's new is the curve. The new
keys are ECDSA on P-384, where every key before them was P-256.

### Checking the root without sigstore-java

Before blaming the library, the root itself had to be checked by something else. If Sigstore had
published a badly signed root, sigstore-java would be right to refuse it. The oracle here is
Python's `cryptography` package, which has no Sigstore code in it, verifying each signature over
the bytes TUF signs.

My first attempt said every signature was invalid, including the ones on root 15, which
sigstore-java had accepted until that morning. So the check was wrong, not the root. TUF signs a
canonical form of the JSON, and I had produced it with Python's `json.dumps`. TUF's canonical JSON
(the OLPC dialect) escapes only `"` and `\`, and writes everything else raw. The public keys in a
root are PEM blocks, full of newlines, and `json.dumps` writes those as `\n`. Different bytes,
invalid signatures. The encoder that matches TUF is short:

```python
def canon(o):
    # OLPC canonical JSON, as securesystemslib encodes it: only " and \ are escaped
    if isinstance(o, dict):
        return "{" + ",".join(canon(k) + ":" + canon(o[k]) for k in sorted(o)) + "}"
    if isinstance(o, list):
        return "[" + ",".join(canon(x) for x in o) + "]"
    if isinstance(o, str):
        return '"' + o.replace("\\", "\\\\").replace('"', '\\"') + '"'
    …
```

With it, run root 15 first as the control, then root 16. Each line is one signature, the scheme of
its key, and whether that key belongs to the old root or the new one:

```console
staging root 15, checked with root 14's keys:
  aa61e09f6af7 ecdsa-sha2-nistp256  oldnew valid
  61f9609d2655 ecdsa-sha2-nistp256  oldnew valid
staging root 16, checked with root 15's keys:
  aa61e09f6af7 ecdsa-sha2-nistp256  old  valid
  61f9609d2655 ecdsa-sha2-nistp256  old  valid
  0734be68b14b ecdsa-sha2-nistp384  new  valid
  8ece7c6b442e ecdsa-sha2-nistp384  new  valid
```

The control passes, so the check is right. Root 16 is valid: two old signatures meet root 15's
threshold of 2, and two new ones meet its own threshold of 2. Sigstore published a correct root.

### Where sigstore-java counts zero

The rest is in sigstore-java's TUF client, 2.4.0, the latest release. Start in `Updater`, at the
step that accepts a new root. It runs the check the spec asks for twice, once with the old root's
keys and once with the new root's:

```java
// 5.3.4) we have a valid next version of the root.json. Check that the file has been signed
// by:
//   a) a threshold (from step 2) of keys specified in the trusted metadata
//   b) and a threshold of keys in the new root.json.
verifyDelegate(trustedRoot, newRoot);
verifyDelegate(newRoot, newRoot);
```

The first call passes: root 15's keys are P-256. The second call asks `Verifiers` for a verifier
for each of root 16's keys, and `Verifiers.newVerifier` knows exactly one ECDSA scheme:

```java
if (isEcdsaKey(key) && key.getScheme().equals("ecdsa-sha2-nistp256")) {
  return new EcdsaVerifier(publicKey);
}
…
throw new InvalidKeyException(
    "Unsupported tuf key type and scheme combination: " + …);
```

The `EcdsaVerifier` it would have returned is hard-wired to `Signature.getInstance("SHA256withECDSA")`
anyway. Back in `verifyDelegate`, that exception is caught, logged, and the signature skipped, on
purpose: a client should get past one unreadable signature if enough others are good.

```java
} catch (DecoderException | NoSuchAlgorithmException | InvalidKeyException e) {
  log.log(Level.WARNING, e, () -> … "TUF: ignored invalid signature: '%s' for keyid: '%s', because '%s'" …);
}
…
if (goodSigs.size() < role.getThreshold()) {
  throw new SignatureVerificationException(role.getThreshold(), goodSigs.size());
}
```

Here none are: all three of root 16's keys are P-384, so every one is skipped, and the count that
reaches the threshold check is zero. "Threshold: 2, Actual: 0", word for word.

### Upstream already has it

I had started to suggest filing an issue with sigstore-java. Its pull requests said it wasn't
needed. Three are merged, all by the same author:

- [#1357](https://github.com/sigstore/sigstore-java/pull/1357), 2026-12-10, "Add ECDSA P-384
  (ecdsa-sha2-nistp384) support to sigstore-tuf";
- [#1365](https://github.com/sigstore/sigstore-java/pull/1365), 2026-12-14, P-384 and P-521
  trust-root key parsing;
- [#1366](https://github.com/sigstore/sigstore-java/pull/1366), 2026-12-14, hash-algorithm
  matching in the keyless verifier, with P-384 tests.

Sigstore rotated staging four days after the last of these. The client side is ready; it just
isn't released. The latest sigstore-java on Maven Central is still 2.4.0, from October. Upgrading
to it changed nothing, which I checked in a throwaway worktree before reading the code: the same 5
`SigningTest` errors, the same message.

### What it means for people using diderot

Nothing yet, and something later. The public Sigstore instance, the one real `diderot install`
and `update` verify against, still has a P-256 root. The same check against both TUF repositories, staging first:

```console
== tuf-repo-cdn.sigstage.dev
 latest root: 16.root.json
 root expires 2027-06-18T10:06:20Z keytypes ['ecdsa/ecdsa-sha2-nistp384']
== tuf-repo-cdn.sigstore.dev
 latest root: 16.root.json
 root expires 2027-04-22T19:27:31Z keytypes ['ecdsa/ecdsa-sha2-nistp256']
```

Staging is where Sigstore tries a change before making it. If the public root rotates to P-384 the
same way, every diderot built on sigstore-java 2.4.0 or older stops verifying signatures, and a
pinned signer becomes a skill that can't be installed. Released binaries can't be patched after
the fact, so the window matters: diderot has to ship a sigstore-java that reads P-384 before the
public root moves.

## What Sun and I went back and forth on

Most of this day was reading failures wrong first. The Windows job looked like a flaky download,
and a re-run disproved it. The trace found the cause. My first signature check called a good root
bad. The control case, the root that was known to be good, caught that before it turned into a
claim about Sigstore. And the plan to report the problem to sigstore-java turned into reading its
merged pull requests instead.

The local reproduction that didn't happen is worth a line too. Running the release's Linux build
locally had frozen Sun's session the day before (part 18), so the Windows investigation ran
entirely on GitHub's runners, as dry runs that attach nothing.

## What this leaves open

**`main` stays red until sigstore-java releases.** The fix is the next release, 2.5.0 or
whatever it's called, and Dependabot will propose it. Until then every pull request shows the same
20 failures. Turning the staging tests off behind a flag would make CI green and leave signing
untested; that's Sun's call, and it hasn't been made.

**The public root.** Upgrading as soon as sigstore-java releases is the defence for released
binaries. Nothing in diderot's code has to change for it.

**Tests that don't depend on staging.** Both external services the signing tests talk to, Sigstore
staging and the conformance-token service, can break every pull request without anything changing
in diderot. sigstore-java itself has a `-PskipStaging` switch in its CI for that reason, and a
comment wishing for "something that can bring up a sigstore test env". Every piece of that exists
as a published image: Fulcio, a TesseraCT CT log, Rekor v2 on tiles, the timestamp authority. And
sigstore-java 2.4.0 can be pointed at them with two local files instead of TUF,
`TrustedRootProvider.from(Path)` and `SigningConfigProvider.from(Path)`. The plan is in
[#106](https://github.com/sunix/diderot/issues/106): a private Sigstore started by the tests, the
way `registry:2` already is, with the real staging run kept as a nightly canary, since it's also how
the P-384 rotation was noticed before the public instance moves.

**Rebuilding a release rebuilds all of it.** The release workflow has no way to build one
platform, so attaching the Windows binary also re-uploaded the other four and the jar, rebuilt from
the same tag. Native builds aren't byte-for-byte reproducible, so their `.sha256` files changed for
anyone who downloaded 0.10.0 before the re-run.
