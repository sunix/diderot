package org.sunix.diderot.testutil;

import java.nio.file.Files;
import java.nio.file.Path;

/** Builds git repositories of skills, and catalogs listing them. */
public final class SkillRepo {

    private SkillRepo() {
    }

    /** Writes {@code dir/SKILL.md} with the {@code name} and {@code description} frontmatter agents require. */
    public static void skill(Path repo, String dir, String name, String description) throws Exception {
        Files.createDirectories(repo.resolve(dir));
        Files.writeString(repo.resolve(dir).resolve("SKILL.md"),
                "---\nname: " + name + "\ndescription: " + description + "\n---\nInstructions.\n");
    }

    /** Writes the catalog file at the root of {@code repo}: a {@code skills:} list, given as YAML. */
    public static void catalog(Path repo, String yaml) throws Exception {
        Files.createDirectories(repo);
        Files.writeString(repo.resolve("diderot-catalog.yaml"), yaml);
    }

    /** Turns the directory into a repository on `main` with everything committed. */
    public static void commit(Path repo) throws Exception {
        Git.run(repo, "git", "init", "-q", "-b", "main");
        Git.run(repo, "git", "add", "-A");
        Git.run(repo, "git", "commit", "-q", "-m", "skills");
    }
}
