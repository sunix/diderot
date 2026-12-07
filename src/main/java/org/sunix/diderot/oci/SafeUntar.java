package org.sunix.diderot.oci;

import java.io.BufferedInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;

import org.apache.commons.compress.archivers.tar.TarArchiveEntry;
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream;
import org.apache.commons.compress.archivers.tar.TarConstants;
import org.apache.commons.compress.compressors.gzip.GzipCompressorInputStream;

/**
 * Extracts a tarball that came from a registry, which nobody vetted. Only directories and regular
 * files are accepted, and only inside the destination: an absolute path, a {@code ..} escape, a
 * link or a device entry fails the whole extraction. Links are refused outright rather than checked,
 * because a link that stays inside the destination on paper can still be chained through another
 * link to point outside it.
 */
final class SafeUntar {

    private SafeUntar() {
    }

    static void extractGzip(Path tarGz, Path dest) throws IOException {
        try (InputStream in = new GzipCompressorInputStream(new BufferedInputStream(Files.newInputStream(tarGz)));
                TarArchiveInputStream tar = new TarArchiveInputStream(in)) {
            extract(tar, dest);
        }
    }

    static void extract(TarArchiveInputStream tar, Path dest) throws IOException {
        Path root = dest.toAbsolutePath().normalize();
        TarArchiveEntry entry;
        while ((entry = tar.getNextEntry()) != null) {
            String name = entry.getName();
            if (name.startsWith("/") || name.startsWith("\\")) {
                throw new IOException("Refusing absolute archive entry: " + name);
            }
            Path out = root.resolve(name).normalize();
            if (!out.startsWith(root)) {
                throw new IOException("Archive entry escapes destination: " + name);
            }
            if (entry.isDirectory()) {
                Files.createDirectories(out);
            } else if (isRegularFile(entry)) {
                Files.createDirectories(out.getParent());
                Files.copy(tar, out, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
                if ((entry.getMode() & 0100) != 0) {
                    out.toFile().setExecutable(true);
                }
            } else {
                throw new IOException("Refusing archive entry that is not a file or directory: " + name);
            }
        }
    }

    /** {@code isFile()} also answers true for links and devices, so the type flag is checked itself. */
    private static boolean isRegularFile(TarArchiveEntry entry) {
        byte flag = entry.getLinkFlag();
        return flag == TarConstants.LF_NORMAL || flag == TarConstants.LF_OLDNORM
                || flag == TarConstants.LF_CONTIG;
    }
}
