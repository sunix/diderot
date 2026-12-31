package org.sunix.diderot.oci;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import org.apache.commons.compress.archivers.tar.TarArchiveEntry;
import org.apache.commons.compress.archivers.tar.TarArchiveOutputStream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.sunix.diderot.core.GitTreeHasher;

/** What a hostile tar can try against {@link SkillArchive}, and one honest skill it must keep intact. */
class SkillArchiveTest {

    @TempDir
    Path tmp;

    Path dest;

    /** What {@link #file} entries hold, by name. */
    final java.util.Map<String, byte[]> contents = new java.util.HashMap<>();

    @BeforeEach
    void setUp() throws IOException {
        dest = Files.createDirectories(tmp.resolve("slot/pulling"));
    }

    @Test
    void extractsAnHonestSkillWithTheSameTreeDigest() throws Exception {
        Path source = tmp.resolve("source/my-skill");
        Files.createDirectories(source.resolve("scripts"));
        Files.writeString(source.resolve("SKILL.md"), "---\nname: my-skill\n---\n");
        Files.writeString(source.resolve("scripts/run.sh"), "echo hi\n");
        source.resolve("scripts/run.sh").toFile().setExecutable(true);
        Files.createSymbolicLink(source.resolve("README.md"), Path.of("SKILL.md"));

        SkillArchive.extract(tar(
                dir("my-skill/"), dir("my-skill/scripts/"),
                file("my-skill/SKILL.md", "---\nname: my-skill\n---\n", 0644),
                file("my-skill/scripts/run.sh", "echo hi\n", 0755),
                link("my-skill/README.md", "SKILL.md")), dest);

        assertEquals(GitTreeHasher.treeSha(source), GitTreeHasher.treeSha(dest.resolve("my-skill")),
                "same files, same executable bit, same link: git's own identity for the tree agrees");
    }

    @Test
    void refusesAnEntryNamedOutside() {
        var e = assertThrows(IOException.class, () -> SkillArchive.extract(tar(
                file("skill/../../escaped.txt", "x", 0644)), dest));

        assertTrue(e.getMessage().contains("outside"), e.getMessage());
        assertNothingOutside();
    }

    @Test
    void refusesToWriteThroughChainedSymlinks() {
        var e = assertThrows(IOException.class, () -> SkillArchive.extract(tar(
                link("chain/a", ".."),
                link("chain/b", "a/.."),
                file("chain/b/payload", "x", 0644)), dest));

        assertTrue(e.getMessage().contains("goes through the symlink chain/b"), e.getMessage());
        assertNothingOutside();
    }

    @Test
    void refusesALinkThatResolvesOutsideThroughAnother() {
        // Nothing is written through it, but an installed copy would still point an agent outside.
        var e = assertThrows(IOException.class, () -> SkillArchive.extract(tar(
                link("chain/a", ".."),
                link("chain/b", "a/..")), dest));

        assertTrue(e.getMessage().contains("chain/b resolves outside"), e.getMessage());
    }

    @Test
    void refusesAnAbsoluteSymlink() {
        var e = assertThrows(IOException.class, () -> SkillArchive.extract(tar(
                link("skill/passwd", "/etc/passwd")), dest));

        assertTrue(e.getMessage().contains("points outside"), e.getMessage());
    }

    @Test
    void refusesAFileOverALink() {
        var e = assertThrows(IOException.class, () -> SkillArchive.extract(tar(
                link("skill/SKILL.md", "other.md"),
                file("skill/SKILL.md", "x", 0644)), dest));

        assertTrue(e instanceof java.nio.file.FileAlreadyExistsException, e.toString());
        assertNothingOutside();
    }

    @Test
    void refusesAHardLink() {
        TarArchiveEntry hard = new TarArchiveEntry("skill/hard", TarArchiveEntry.LF_LINK);
        hard.setLinkName("/etc/passwd");

        var e = assertThrows(IOException.class, () -> SkillArchive.extract(tar(hard), dest));

        assertTrue(e.getMessage().contains("neither a file, a directory nor a symlink"), e.getMessage());
    }

    /** Only {@code dest} may have been written to: its parent holds nothing else. */
    /**
     * A skill is text, scripts and a few assets: the largest seen, with a PowerPoint template, is
     * 62 MB. An entry that would take the content past {@link SkillArchive#MAX_BYTES} is refused from
     * its header, before a byte of it is read, so a small layer can't fill the disk. The archive here
     * is that header alone: the bytes it announces never follow, and are never asked for.
     */
    @Test
    void refusesAnEntryThatWouldPassTheDefaultSizeLimitFromItsHeader() throws Exception {
        var entry = new TarArchiveEntry("bomb/zeros");
        entry.setSize(SkillArchive.MAX_BYTES + 1);
        byte[] header = new byte[512];
        entry.writeEntryHeader(header);

        var e = assertThrows(IOException.class,
                () -> SkillArchive.extract(new ByteArrayInputStream(header), dest));

        assertTrue(e.getMessage().contains("bomb/zeros") && e.getMessage().contains("256 MiB"), e.getMessage());
        assertTrue(Files.notExists(dest.resolve("bomb/zeros")), "nothing of it was written");
    }

    @Test
    void refusesTheEntryThatGoesPastTheSizeLimit() {
        var e = assertThrows(IOException.class, () -> SkillArchive.extract(tar(
                file("skill/a", "123456", 0644),
                file("skill/b", "123456", 0644)), dest, 10, 100));

        assertTrue(e.getMessage().contains("skill/b") && e.getMessage().contains("10 bytes"), e.getMessage());
        assertTrue(Files.isRegularFile(dest.resolve("skill/a")), "what fits was written");
        assertTrue(Files.notExists(dest.resolve("skill/b")), "the entry past the limit was not");
    }

    @Test
    void refusesTheEntryPastTheEntryLimit() {
        var e = assertThrows(IOException.class, () -> SkillArchive.extract(tar(
                dir("skill/"),
                file("skill/SKILL.md", "---\nname: skill\n---\n", 0644),
                file("skill/extra", "x", 0644)), dest, 1000, 2));

        assertTrue(e.getMessage().contains("skill/extra") && e.getMessage().contains("2 entries"), e.getMessage());
        assertTrue(Files.notExists(dest.resolve("skill/extra")));
    }

    private void assertNothingOutside() {
        try (var found = Files.list(dest.getParent())) {
            assertEquals(List.of(dest), found.toList());
        } catch (IOException e) {
            throw new AssertionError(e);
        }
    }

    private static TarArchiveEntry dir(String name) {
        return new TarArchiveEntry(name);
    }

    private TarArchiveEntry file(String name, String content, int mode) {
        byte[] data = content.getBytes(StandardCharsets.UTF_8);
        contents.put(name, data);
        TarArchiveEntry entry = new TarArchiveEntry(name);
        entry.setSize(data.length);
        entry.setMode(mode);
        return entry;
    }

    private static TarArchiveEntry link(String name, String target) {
        TarArchiveEntry entry = new TarArchiveEntry(name, TarArchiveEntry.LF_SYMLINK);
        entry.setLinkName(target);
        return entry;
    }

    /** An uncompressed tar of the entries, in the order given. */
    private ByteArrayInputStream tar(TarArchiveEntry... entries) throws IOException {
        var bytes = new ByteArrayOutputStream();
        try (var tar = new TarArchiveOutputStream(bytes)) {
            for (TarArchiveEntry entry : entries) {
                tar.putArchiveEntry(entry);
                if (entry.isFile() && entry.getSize() > 0) {
                    tar.write(contents.get(entry.getName()));
                }
                tar.closeArchiveEntry();
            }
        }
        return new ByteArrayInputStream(bytes.toByteArray());
    }

}
