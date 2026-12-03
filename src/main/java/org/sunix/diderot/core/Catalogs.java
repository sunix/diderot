package org.sunix.diderot.core;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import org.sunix.diderot.git.GitCli;

/**
 * Reads what the configured catalogs offer. A catalog is a git repository of skills, and nothing in
 * it has to be maintained for diderot: every directory holding a {@code SKILL.md} is a skill, named
 * and described by that file's own frontmatter, which agents already require.
 *
 * <p>The one optional file is {@code diderot-catalog.yaml} at the catalog's root. When it says
 * {@code oci: ghcr.io/sunix/skills}, the catalog's skills are also published there, as
 * {@code <prefix>/<directory name>}, and that is the source {@code add} writes: a registry source
 * carries signatures, a git source does not.
 */
public final class Catalogs {

    /** The file a catalog can describe itself with. */
    public static final String DESCRIPTOR = "diderot-catalog.yaml";

    /** One skill a catalog offers, with the source {@code add} would write for it. */
    public record Skill(String catalog, String name, String description, String source) {
        public String qualifiedName() {
            return catalog + "/" + name;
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

    /** The skills of one catalog, sorted by name, from its default branch as just fetched. */
    public List<Skill> read(CatalogConfig.Catalog catalog) throws IOException {
        SourceRef ref = SourceRef.parse(catalog.source);
        Path repo = git.ensureFresh(ref.url());
        String commit = git.resolveCommit(repo, "HEAD");
        String prefix = ref.path().isEmpty() ? "" : ref.path() + "/";
        String oci = ociPrefix(repo, commit, prefix);

        List<Skill> skills = new ArrayList<>();
        for (String file : git.listFiles(repo, commit)) {
            if (!file.startsWith(prefix) || !(file.equals(prefix + "SKILL.md") || file.endsWith("/SKILL.md"))) {
                continue;
            }
            String dir = file.equals("SKILL.md") ? "" : file.substring(0, file.length() - "/SKILL.md".length());
            String dirName = lastSegment(dir.isEmpty() ? ref.url() : dir);
            Map<String, Object> front = frontmatter(git.readFile(repo, commit, file));
            String name = text(front.get("name"), dirName);
            String description = text(front.get("description"), "");
            String source = oci != null
                    ? "oci://" + oci + "/" + dirName
                    : "git+" + ref.url() + (dir.isEmpty() ? "" : "#" + dir);
            skills.add(new Skill(catalog.name, name, description, source));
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

    /** The registry prefix {@code diderot-catalog.yaml} declares, without scheme or trailing slash. */
    private String ociPrefix(Path repo, String commit, String prefix) throws IOException {
        if (!git.blobExists(repo, commit, prefix + DESCRIPTOR)) {
            return null;
        }
        Object oci = Yaml.readMap(git.readFile(repo, commit, prefix + DESCRIPTOR)).get("oci");
        if (!(oci instanceof String value) || value.isBlank()) {
            return null;
        }
        String trimmed = value.trim();
        if (trimmed.startsWith("oci://")) {
            trimmed = trimmed.substring("oci://".length());
        }
        while (trimmed.endsWith("/")) {
            trimmed = trimmed.substring(0, trimmed.length() - 1);
        }
        return trimmed;
    }

    /** The YAML between the opening {@code ---} and the next one; empty when there is none. */
    static Map<String, Object> frontmatter(String skillMd) throws IOException {
        String text = skillMd.replace("\r\n", "\n");
        if (!text.startsWith("---\n")) {
            return Map.of();
        }
        int end = text.indexOf("\n---", 3);
        if (end < 0) {
            return Map.of();
        }
        return Yaml.readMap(text.substring(4, end + 1));
    }

    private static String text(Object value, String fallback) {
        return value instanceof String s && !s.isBlank() ? s.strip() : fallback;
    }

    private static String lastSegment(String path) {
        String trimmed = path.endsWith("/") ? path.substring(0, path.length() - 1) : path;
        String last = trimmed.substring(trimmed.lastIndexOf('/') + 1);
        return last.endsWith(".git") ? last.substring(0, last.length() - ".git".length()) : last;
    }
}
