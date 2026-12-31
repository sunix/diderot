package org.sunix.diderot.oci;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.FileSystems;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.ArrayList;
import java.util.List;

import org.apache.commons.compress.archivers.tar.TarArchiveEntry;
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream;

/**
 * Extracts a skill's tar layer, which comes from a registry and so from anyone who could push to it.
 *
 * <p>Checking each entry's name is not enough. With {@code a -> ..} and {@code b -> a/..}, both
 * links resolve inside the directory on paper, yet on disk {@code b} goes through {@code a} and
 * points above it, so an entry {@code b/payload} lands outside. The SDK's {@code ArchiveUtils.untar}
 * checks names only, and writes there. So two rules here, both about the disk rather than names:
 *
 * <ul>
 *   <li>no entry is ever written through a symlink: every directory on its way must be a real one;
 *   <li>once everything is extracted, every symlink that resolves must resolve inside.
 * </ul>
 *
 * <p>Regular files, directories and symlinks only. The executable bit is the one mode kept, which is
 * all the tree digest and the content digest look at.
 *
 * <p>And a ceiling, since the layer is extracted before any signer is checked: a few hundred bytes
 * of gzip can announce gigabytes. Each entry's size is read from its header and added up before the
 * entry is written, so the content never goes past {@link #MAX_BYTES}, and no more than
 * {@link #MAX_ENTRIES} entries are created.
 */
final class SkillArchive {

    private static final boolean POSIX = FileSystems.getDefault().supportedFileAttributeViews().contains("posix");

    private SkillArchive() {
    }

    /** Four times the largest skill measured (62 MB, most of it a PowerPoint template). */
    static final long MAX_BYTES = 256L * 1024 * 1024;

    /** Fifty times the most files measured in one skill (187). */
    static final int MAX_ENTRIES = 10_000;

    /** Extracts the uncompressed tar {@code in} into {@code dest}, an existing empty directory. */
    static void extract(InputStream in, Path dest) throws IOException {
        extract(in, dest, MAX_BYTES, MAX_ENTRIES);
    }

    static void extract(InputStream in, Path dest, long maxBytes, int maxEntries) throws IOException {
        Path root = dest.toRealPath();
        List<Path> links = new ArrayList<>();
        int entries = 0;
        long bytes = 0;
        try (TarArchiveInputStream tar = new TarArchiveInputStream(in)) {
            TarArchiveEntry entry;
            while ((entry = tar.getNextEntry()) != null) {
                String name = entry.getName();
                if (++entries > maxEntries) {
                    throw new IOException("entry " + name + " goes past the " + maxEntries + " entries a skill may hold");
                }
                // the tar stream yields exactly the size its header declares, so the sum bounds the disk
                bytes += entry.getSize();
                if (bytes > maxBytes) {
                    throw new IOException("entry " + name + " takes the skill past " + size(maxBytes));
                }
                Path out = root.resolve(name).normalize();
                if (!out.startsWith(root)) {
                    throw new IOException("entry " + name + " is outside the skill directory");
                }
                if (entry.isDirectory()) {
                    realDirectories(root, out, name);
                    continue;
                }
                if (out.equals(root)) {
                    throw new IOException("entry " + name + " would replace the skill directory");
                }
                realDirectories(root, out.getParent(), name);
                if (entry.isSymbolicLink()) {
                    Path target = Path.of(entry.getLinkName());
                    if (target.isAbsolute() || !out.getParent().resolve(target).normalize().startsWith(root)) {
                        throw new IOException("symlink " + name + " -> " + target + " points outside the skill directory");
                    }
                    Files.createSymbolicLink(out, target);
                    links.add(out);
                } else if (entry.isFile() && !entry.isLink()) { // isFile() is true for a hard link too
                    // CREATE_NEW: an entry given twice, or a file over a link, is refused rather than followed
                    try (OutputStream file = Files.newOutputStream(out, StandardOpenOption.CREATE_NEW,
                            StandardOpenOption.WRITE, LinkOption.NOFOLLOW_LINKS)) {
                        tar.transferTo(file);
                    }
                    if (POSIX && (entry.getMode() & 0111) != 0) {
                        Files.setPosixFilePermissions(out, PosixFilePermissions.fromString("rwxr-xr-x"));
                    }
                } else {
                    throw new IOException("entry " + name + " is neither a file, a directory nor a symlink");
                }
            }
        }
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
    }

    private static String size(long bytes) {
        long mib = 1024 * 1024;
        return bytes >= mib && bytes % mib == 0 ? bytes / mib + " MiB" : bytes + " bytes";
    }

    /** Creates {@code dir} and its parents below {@code root}, refusing to go through a symlink or a file. */
    private static void realDirectories(Path root, Path dir, String entry) throws IOException {
        Path current = root;
        for (Path part : root.relativize(dir)) {
            if (part.toString().isEmpty()) {
                continue;
            }
            current = current.resolve(part);
            if (Files.isSymbolicLink(current)) {
                throw new IOException("entry " + entry + " goes through the symlink " + root.relativize(current));
            }
            if (!Files.exists(current, LinkOption.NOFOLLOW_LINKS)) {
                Files.createDirectory(current);
            } else if (!Files.isDirectory(current, LinkOption.NOFOLLOW_LINKS)) {
                throw new IOException("entry " + entry + " goes through the file " + root.relativize(current));
            }
        }
    }
}
