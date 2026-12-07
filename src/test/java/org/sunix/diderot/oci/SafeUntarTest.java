package org.sunix.diderot.oci;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import org.apache.commons.compress.archivers.tar.TarArchiveEntry;
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream;
import org.apache.commons.compress.archivers.tar.TarArchiveOutputStream;
import org.apache.commons.compress.archivers.tar.TarConstants;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** A registry tarball is untrusted: only files and directories, only inside the destination. */
class SafeUntarTest {

    @TempDir
    Path tmp;

    @Test
    void extractsFilesAndDirectories() throws Exception {
        byte[] tar = tar(dir("my-skill/"), file("my-skill/SKILL.md", "hello\n"));
        Path dest = tmp.resolve("out");
        SafeUntar.extract(new TarArchiveInputStream(new ByteArrayInputStream(tar)), dest);
        assertEquals("hello\n", Files.readString(dest.resolve("my-skill/SKILL.md")));
    }

    @Test
    void refusesAnEntryEscapingTheDestination() throws Exception {
        assertRefused(tar(file("../escaped.txt", "x")));
        assertFalse(Files.exists(tmp.resolve("escaped.txt")));
    }

    @Test
    void refusesAnAbsoluteEntry() throws Exception {
        assertRefused(tar(file("/tmp/absolute.txt", "x")));
    }

    @Test
    void refusesSymbolicAndHardLinks() throws Exception {
        TarArchiveEntry symlink = new TarArchiveEntry("my-skill/link", TarConstants.LF_SYMLINK);
        symlink.setLinkName("../../etc/passwd");
        assertRefused(tar(new Entry(symlink, new byte[0])));

        TarArchiveEntry hardlink = new TarArchiveEntry("my-skill/hard", TarConstants.LF_LINK);
        hardlink.setLinkName("my-skill/SKILL.md");
        assertRefused(tar(file("my-skill/SKILL.md", "x"), new Entry(hardlink, new byte[0])));
    }

    private void assertRefused(byte[] tar) {
        IOException e = assertThrows(IOException.class, () -> SafeUntar.extract(
                new TarArchiveInputStream(new ByteArrayInputStream(tar)), tmp.resolve("out")));
        assertTrue(e.getMessage().startsWith("Refusing") || e.getMessage().contains("escapes"),
                e.getMessage());
    }

    private record Entry(TarArchiveEntry header, byte[] content) {
    }

    private static Entry dir(String name) {
        return new Entry(new TarArchiveEntry(name), new byte[0]);
    }

    private static Entry file(String name, String content) {
        byte[] bytes = content.getBytes(StandardCharsets.UTF_8);
        TarArchiveEntry header = new TarArchiveEntry(name, true);
        header.setSize(bytes.length);
        return new Entry(header, bytes);
    }

    private static byte[] tar(Entry... entries) throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (TarArchiveOutputStream out = new TarArchiveOutputStream(bytes)) {
            for (Entry entry : entries) {
                out.putArchiveEntry(entry.header());
                out.write(entry.content());
                out.closeArchiveEntry();
            }
        }
        return bytes.toByteArray();
    }
}
