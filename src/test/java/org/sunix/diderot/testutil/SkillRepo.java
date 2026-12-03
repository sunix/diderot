package org.sunix.diderot.testutil;

import java.nio.file.Files;
import java.nio.file.Path;

/** Builds a git repository of skills, the shape a catalog has. */
public final class SkillRepo {

    private SkillRepo() {
    }

    /** Writes {@code dir/SKILL.md} with the {@code name} and {@code description} frontmatter agents require. */
    public static void skill(Path repo, String dir, String name, String description) throws Exception {
        Files.createDirectories(repo.resolve(dir));
        Files.writeString(repo.resolve(dir).resolve("SKILL.md"),
                "---\nname: " + name + "\ndescription: " + description + "\n---\nInstructions.\n");
    }

    /** Turns the directory into a repository on `main` with everything committed. */
    public static void commit(Path repo) throws Exception {
        Git.run(repo, "git", "init", "-q", "-b", "main");
        Git.run(repo, "git", "add", "-A");
        Git.run(repo, "git", "commit", "-q", "-m", "skills");
    }
}
