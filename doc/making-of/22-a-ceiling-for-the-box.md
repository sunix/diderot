# A ceiling for the box

*Part twenty-two of [diderot's making-of](../../MAKING-OF.md): a skill's layer is unpacked before
any signature is checked, and nothing limited how much it could unpack. A 299 KB layer wrote
300 MiB. diderot now refuses a layer past 256 MiB or 10,000 entries, from the headers, before
writing the entry that goes over, and a refused pull leaves nothing in the cache. Issue
[#109](https://github.com/sunix/diderot/issues/109).*

*Last updated: 2026-12-31.*

## In short

[Part 19](19-the-other-format.md) told it with a parcel: a skill travels in a registry as a packing
list and one box, a `.tar.gz` of its folder. Since [part 18](18-a-link-through-a-link.md), diderot
opens the box itself, in `SkillArchive`, and refuses anything that would land outside the skill's
folder. It didn't refuse a box that is simply too big once opened. Compression makes that cheap.
A run of zeros compresses about a thousand to one, so a layer that downloads in a blink can fill a
disk. And it is unpacked before any signer is checked, so anyone able to push to the registry can
send one.

The box now has a ceiling. While unpacking, diderot adds up the size each file declares in its
header, and refuses the file that would take the total past 256 MiB, before writing a byte of it.
It also refuses the 10,001st entry. When a pull is refused, for that reason or any other, the half
unpacked folder is deleted rather than left in the cache.

## The goal

*No commit: a throwaway test, run once against `main` (65178de) and once against this branch, then
deleted. Open `SkillArchive.java` to follow along.*

The issue came from the review of #90 by Sun's other Claude session: "A small archive can expand
until the disk is full, before the signer is checked." Before writing any fix, I wanted to see it
happen. So I built a real bomb: a single file of 300 MiB of zeros, packed and compressed the way a
skill's layer is, then unpacked with `SkillArchive.extract`:

```java
long size = 300L * 1024 * 1024;
try (var tar = new TarArchiveOutputStream(new GZIPOutputStream(Files.newOutputStream(bomb)))) {
    var e = new TarArchiveEntry("bomb/zeros");
    e.setSize(size);
    tar.putArchiveEntry(e);
    byte[] chunk = new byte[1 << 20];
    for (int i = 0; i < 300; i++) tar.write(chunk);
    tar.closeArchiveEntry();
}
...
try (var in = new GZIPInputStream(Files.newInputStream(bomb))) {
    SkillArchive.extract(in, dest);
    outcome = "extracted";
} catch (IOException ex) {
    outcome = "refused: " + ex.getMessage();
}
System.out.println("BOMB layer=" + Files.size(bomb) + " bytes; " + outcome
        + "; written=" + (Files.exists(z) ? Files.size(z) : 0) + " bytes");
```

Watch the two numbers on `main`, the layer's size and what landed on disk:

```console
BOMB layer=305851 bytes; extracted; written=314572800 bytes
```

The layer is 299 KB, and 300 MiB were written. Scale the layer up to 30 MB and it's 30 GB. Success is
the same test printing `refused`, with nothing written. The proof at the end shows that run.

## A ceiling in SkillArchive

*Commit [52feef7](https://github.com/sunix/diderot/commit/52feef746f284562117d8d3cc02e8fdd68c35513). Open
`SkillArchive.java` (`extract`) and `SkillArchiveTest.java` (the three `refuses…Limit…` tests).*

**The goal.** A layer can't make diderot write more than a skill could need: no more than 256 MiB,
no more than 10,000 entries.

**What changed.** The trick is in where the size comes from. A tar file announces each entry's size
in a 512-byte header before the entry's bytes, and the tar reader hands out exactly that many bytes
for the entry, never more. So adding up the headers bounds what reaches the disk, and the check can
run before the entry is written:

```java
if (++entries > maxEntries) {
    throw new IOException("entry " + name + " goes past the " + maxEntries + " entries a skill may hold");
}
// the tar stream yields exactly the size its header declares, so the sum bounds the disk
bytes += entry.getSize();
if (bytes > maxBytes) {
    throw new IOException("entry " + name + " takes the skill past " + size(maxBytes));
}
```

Those lines sit at the top of the loop, before the existing checks on names and links. The limits are
two constants, and `extract` takes them as parameters so the tests can use small ones:

```java
/** Four times the largest skill measured (62 MB, most of it a PowerPoint template). */
static final long MAX_BYTES = 256L * 1024 * 1024;

/** Fifty times the most files measured in one skill (187). */
static final int MAX_ENTRIES = 10_000;
```

**The proof.** Three tests in `SkillArchiveTest`. The first one uses the real limit, and its archive
is a header alone. It announces 256 MiB and one byte, which never follow:

```java
@Test
void refusesAnEntryThatWouldPassTheDefaultSizeLimitFromItsHeader() throws Exception {
    var entry = new TarArchiveEntry("bomb/zeros");
    entry.setSize(SkillArchive.MAX_BYTES + 1);
    byte[] header = new byte[512];
    entry.writeEntryHeader(header);

    var e = assertThrows(IOException.class,
            () -> SkillArchive.extract(new ByteArrayInputStream(header), dest));

    assertTrue(e.getMessage().contains("bomb/zeros") && e.getMessage().contains("256 MiB"), e.getMessage());   // line 132
    assertTrue(Files.notExists(dest.resolve("bomb/zeros")), "nothing of it was written");
}
```

The two others give `extract` small limits, 10 bytes and 2 entries, and check that what fits is
written and the entry that goes over isn't:

```java
@Test
void refusesTheEntryThatGoesPastTheSizeLimit() {
    var e = assertThrows(IOException.class, () -> SkillArchive.extract(tar(                          // line 138
            file("skill/a", "123456", 0644),
            file("skill/b", "123456", 0644)), dest, 10, 100));

    assertTrue(e.getMessage().contains("skill/b") && e.getMessage().contains("10 bytes"), e.getMessage());
    assertTrue(Files.isRegularFile(dest.resolve("skill/a")), "what fits was written");
    assertTrue(Files.notExists(dest.resolve("skill/b")), "the entry past the limit was not");
}

@Test
void refusesTheEntryPastTheEntryLimit() {
    var e = assertThrows(IOException.class, () -> SkillArchive.extract(tar(                          // line 149
            dir("skill/"),
            file("skill/SKILL.md", "---\nname: skill\n---\n", 0644),
            file("skill/extra", "x", 0644)), dest, 1000, 2));

    assertTrue(e.getMessage().contains("skill/extra") && e.getMessage().contains("2 entries"), e.getMessage());
    assertTrue(Files.notExists(dest.resolve("skill/extra")));
}
```

For the red run, I added the constants and the parameters first, without the checks, so the tests
compiled against code that didn't enforce anything yet:

```console
[ERROR]   SkillArchiveTest.refusesAnEntryThatWouldPassTheDefaultSizeLimitFromItsHeader:132 Truncated TAR archive ==> expected: <true> but was: <false>
[ERROR]   SkillArchiveTest.refusesTheEntryPastTheEntryLimit:149 Expected java.io.IOException to be thrown, but nothing was thrown.
[ERROR]   SkillArchiveTest.refusesTheEntryThatGoesPastTheSizeLimit:138 Expected java.io.IOException to be thrown, but nothing was thrown.
```

The first line needs a word. Without the ceiling, the header-only archive is refused anyway, because
its bytes are missing (`Truncated TAR archive`). The refusal comes from the fixture, not from
diderot: with the bytes there, everything would be written, as the goal's bomb showed. What the test
checks is the message, and the message says why. With the checks in:

```console
$ ./mvnw test -Dtest='SkillArchiveTest#refusesAnEntryThatWouldPassTheDefaultSizeLimitFromItsHeader+refusesTheEntryThatGoesPastTheSizeLimit+refusesTheEntryPastTheEntryLimit'
[INFO] Tests run: 3, Failures: 0, Errors: 0, Skipped: 0
[INFO] BUILD SUCCESS
```

All three refusals name the entry and the limit, and nothing past the limit is on disk.

## A refused pull leaves nothing behind

*Commit [1a80216](https://github.com/sunix/diderot/commit/1a802164a67abb93df0352a996db21ff90fa2391). Open
`OrasClient.java` (`cachedPull`) and `OciRoundTripTest.java`
(`refusesALayerThatWouldExpandPastTheSizeLimitAndLeavesTheSlotEmpty`).*

**The goal.** When a pull is refused, the cache keeps nothing of it.

**What changed.** `cachedPull` unpacks into a temporary `pulling` folder and moves it into the cache
only once it holds a `SKILL.md`. On a refusal, `pulling` used to stay where it was, until the next
pull of the same artifact cleared it. That wasn't much of a problem before. With the ceiling, a
refused layer may have written up to 256 MiB first. Every failure now deletes it:

```java
} catch (IOException | RuntimeException e) {
    // a refused pull may have written up to the size limit: don't keep it until the next pull
    try {
        deleteRecursively(pulling);
    } catch (IOException cleanup) {
        e.addSuppressed(cleanup);
    }
    throw e;
}
```

`RuntimeException` is there because the ORAS library throws an unchecked `OrasException`. A cleanup
that fails is attached to the original error rather than hiding it.

**The proof.** The test goes through the whole pull, from the registry. It publishes an Agent Skills
artifact whose layer is the header-only archive from above, gzipped, so the layer is tiny and
announces more than the limit:

```java
@Test
void refusesALayerThatWouldExpandPastTheSizeLimitAndLeavesTheSlotEmpty() throws Exception {
    var entry = new TarArchiveEntry("bomb/SKILL.md");
    entry.setSize(SkillArchive.MAX_BYTES + 1);
    // ... its 512-byte header, gzipped, pushed as an Agent Skills artifact
    var e = assertThrows(IOException.class, () -> oras.cachedPull(repository, digest));

    assertTrue(e.getMessage().contains(repository) && e.getMessage().contains("256 MiB"), e.getMessage());
    try (var slot = Files.list(cache.resolve(digest.replace(':', '-')))) {
        assertEquals(List.of(), slot.map(p -> p.getFileName().toString()).toList(),                // line 339
                "a refused pull leaves nothing in the cache slot");
    }
}
```

For the red run, I kept the ceiling and took the cleanup out of `cachedPull`. The refusal happens
and the message is right, so the first assertion passes. Line 339 finds the folder left behind:

```console
[ERROR]   OciRoundTripTest.refusesALayerThatWouldExpandPastTheSizeLimitAndLeavesTheSlotEmpty:339 a refused pull leaves nothing in the cache slot ==> expected: <[]> but was: <[pulling]>
```

With the cleanup back, the slot is empty:

```console
$ ./mvnw test -Dtest='OciRoundTripTest#refusesALayerThatWouldExpandPastTheSizeLimitAndLeavesTheSlotEmpty'
[INFO] Tests run: 1, Failures: 0, Errors: 0, Skipped: 0
[INFO] BUILD SUCCESS
```

The message the user reads is the one `extractLayer` builds around the refusal:
`Refusing the content of <repository>@<digest>: entry bomb/SKILL.md takes the skill past 256 MiB`.

## Choosing the numbers

When I filed #109, I wrote that limits "far below the SDK's would do", since a skill is a few files
of text and scripts. The SDK's are 10 GiB and 1,000,000 entries (`ExtractionLimits.DEFAULT` in
oras-java-sdk 0.10.0). Measuring before picking turned that around. The skills in this machine's
`ai-skills` repository are all under 100 KB. But one installed skill, `pptx-reskin`, weighs 62 MB,
because it bundles a 61 MB PowerPoint template. A limit of a few megabytes would have refused a
real skill on its first pull. The largest file count was 187.

So the ceiling is 256 MiB, four times the largest skill measured, and 10,000 entries. Both are far
below what fills a disk, and far above anything seen. They are constants, with no setting to raise
them. If someone needs more, a setting can come with a real case to size it on.

## Proof

The goal's bomb, against this branch:

```console
BOMB layer=305852 bytes; refused: entry bomb/zeros takes the skill past 256 MiB; written=0 bytes
```

Same 299 KB layer, refused from its header, and nothing written. On `main`, it wrote 300 MiB. Then the
whole build:

```console
$ ./mvnw verify
[INFO] Tests run: 156, Failures: 0, Errors: 0, Skipped: 0
[INFO] BUILD SUCCESS
```

## What this leaves open

**The download itself.** The ceiling bounds what is unpacked, not what is downloaded. `extractLayer`
fetches the whole layer to a file before opening it, and a layer that is simply huge, not a bomb,
is downloaded in full and only refused while unpacking. The manifest declares each layer's size, so
refusing an oversized layer before downloading it is one check away. It's a separate change, with
its own test.

**Signatures before unpacking.** The deeper fix is to check the signer before opening the box at
all. For diderot's own format, the signature covers the unpacked content, so the content has to
exist first. That follows from signing the content rather than the container
([part eight](08-storing-a-signature.md)), and this ceiling is what makes unpacking first safe. For the Agent Skills format, [#92](https://github.com/sunix/diderot/issues/92) will
verify a signature on the manifest, which can happen before unpacking.
