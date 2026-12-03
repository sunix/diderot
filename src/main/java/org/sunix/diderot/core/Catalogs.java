package org.sunix.diderot.core;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import org.sunix.diderot.git.GitCli;

/**
 * Reads what the configured catalogs offer. A catalog is a git repository holding one file,
 * {@code diderot-catalog.yaml}, that lists skills:
 *
 * <pre>
 * skills:
 *   - name: making-of
 *     description: Keep a making-of journal.
 *     oci: oci://ghcr.io/sunix/skills/making-of
 *     git: git+https://github.com/sunix/ai-skills#skills/documentation/making-of
 * </pre>
 *
 * <p>An entry gives a registry source, a git source, or both. The skills need not live in the
 * catalog's repository: an entry is only a name, a description and where to get it, so a catalog can
 * list skills published by anybody. With both sources, {@code add} declares the registry one, which
 * carries a signature; the git one is there for whoever cannot reach the registry.
 */
public final class Catalogs {

    /** The file a catalog is, at the root of its repository (or of the path its source names). */
    public static final String DESCRIPTOR = "diderot-catalog.yaml";

    /** One skill a catalog offers, with the sources it gives for it; either may be null, not both. */
    public record Skill(String catalog, String name, String description, String oci, String git) {
        public String qualifiedName() {
            return catalog + "/" + name;
        }

        /** The source {@code add} declares by default: the registry one when there is one, for its signature. */
        public String source() {
            return oci != null ? oci : git;
        }
    }

    /** A catalog that could not be read, and why. The others are still listed. */
    public record Problem(String catalog, String message) {
    }

    public record Listing(List<Skill> skills, List<Problem> problems) {
    }

    private final GitCli git;

    public Catalogs(GitCli git) {
        this.git = git;
    }

    /** Every skill of every configured catalog, fetching each one once. */
    public Listing list(CatalogConfig config) {
        List<Skill> skills = new ArrayList<>();
        List<Problem> problems = new ArrayList<>();
        for (CatalogConfig.Catalog catalog : config.catalogs) {
            try {
                skills.addAll(read(catalog));
            } catch (IOException | RuntimeException e) {
                problems.add(new Problem(catalog.name, e.getMessage()));
            }
        }
        return new Listing(skills, problems);
    }

    /**
     * The skills of one catalog, sorted by name, from its default branch as just fetched. A file with
     * one bad entry is refused whole, naming the entry: a catalog is written for others, and a
     * mistake its author never sees would only show up as a skill nobody can find.
     */
    public List<Skill> read(CatalogConfig.Catalog catalog) throws IOException {
        SourceRef ref = SourceRef.parse(catalog.source);
        Path repo = git.ensureFresh(ref.url());
        String commit = git.resolveCommit(repo, "HEAD");
        String file = ref.path().isEmpty() ? DESCRIPTOR : ref.path() + "/" + DESCRIPTOR;
        if (!git.blobExists(repo, commit, file)) {
            throw new IOException("no " + file + " in " + ref.url() + ", so nothing to list.");
        }
        return parse(catalog.name, file, git.readFile(repo, commit, file));
    }

    /** The entries of a {@code diderot-catalog.yaml}, checked one by one. */
    static List<Skill> parse(String catalog, String file, String text) throws IOException {
        Object entries = Yaml.readMap(text).get("skills");
        if (!(entries instanceof List<?> list)) {
            throw new IOException(file + " has no `skills:` list.");
        }
        List<Skill> skills = new ArrayList<>();
        Set<String> names = new HashSet<>();
        for (int i = 0; i < list.size(); i++) {
            String where = file + ", skill " + (i + 1);
            if (!(list.get(i) instanceof Map<?, ?> entry)) {
                throw new IOException(where + ": expected name, description, oci and/or git.");
            }
            String name = text(entry.get("name"));
            if (name == null) {
                throw new IOException(where + ": no name.");
            }
            where = file + ", skill '" + name + "'";
            if (!names.add(name)) {
                throw new IOException(where + " is listed twice.");
            }
            String oci = source(entry.get("oci"), SourceRef.Kind.OCI, "a registry source (oci://…)", where);
            String git = source(entry.get("git"), SourceRef.Kind.GIT, "a git source (git+…)", where);
            if (oci == null && git == null) {
                throw new IOException(where + ": needs an oci: or a git: source, or both.");
            }
            String description = text(entry.get("description"));
            skills.add(new Skill(catalog, name, description == null ? "" : description, oci, git));
        }
        skills.sort(Comparator.comparing(Skill::name));
        return skills;
    }

    /** Skills whose name or description contains {@code term}, ignoring case; all of them for no term. */
    public static List<Skill> search(List<Skill> skills, String term) {
        if (term == null || term.isBlank()) {
            return skills;
        }
        String needle = term.toLowerCase(Locale.ROOT);
        return skills.stream()
                .filter(s -> s.name().toLowerCase(Locale.ROOT).contains(needle)
                        || s.description().toLowerCase(Locale.ROOT).contains(needle))
                .toList();
    }

    /**
     * The skill {@code query} names: {@code <catalog>/<name>}, or a bare {@code <name>} that exactly
     * one catalog offers. Anything else is refused with what would have matched, never guessed.
     */
    public static Skill lookUp(Listing listing, CatalogConfig config, String query) {
        int slash = query.indexOf('/');
        String catalog = slash < 0 ? null : query.substring(0, slash);
        String name = slash < 0 ? query : query.substring(slash + 1);
        if (catalog != null && config.find(catalog).isEmpty()) {
            throw new IllegalArgumentException("No catalog named '" + catalog + "'. Configured: "
                    + String.join(", ", config.catalogs.stream().map(c -> c.name).toList())
                    + ". A source needs a scheme: oci://… or git+….");
        }
        List<Skill> matches = listing.skills().stream()
                .filter(s -> s.name().equals(name) && (catalog == null || s.catalog().equals(catalog)))
                .toList();
        if (matches.size() == 1) {
            return matches.get(0);
        }
        if (matches.isEmpty()) {
            String unread = listing.problems().isEmpty() ? ""
                    : " (" + String.join(", ", listing.problems().stream().map(Problem::catalog).toList())
                            + " could not be read)";
            throw new IllegalArgumentException("No skill named '" + name + "' in "
                    + (catalog != null ? "catalog " + catalog : "the configured catalogs") + unread
                    + ". `diderot search " + name + "` shows what they offer.");
        }
        throw new IllegalArgumentException("'" + name + "' is offered by several catalogs: "
                + String.join(", ", matches.stream().map(Skill::qualifiedName).toList())
                + ". Add one of them by its full name.");
    }

    /** One of an entry's sources, or null when absent; present, it must be a source of that kind. */
    private static String source(Object value, SourceRef.Kind kind, String expected, String where)
            throws IOException {
        String source = text(value);
        if (source == null) {
            return null;
        }
        try {
            if (SourceRef.parse(source).kind() == kind) {
                return source;
            }
        } catch (RuntimeException e) {
            // reported below, with what it should have been
        }
        throw new IOException(where + ": " + source + " is not " + expected + ".");
    }

    private static String text(Object value) {
        return value instanceof String s && !s.isBlank() ? s.strip() : null;
    }
}
