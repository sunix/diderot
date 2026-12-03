package org.sunix.diderot.core;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.sunix.diderot.git.GitCli;
import org.sunix.diderot.testutil.SkillRepo;

/** Which source a catalog's skill turns into: what `add <name>` will write in diderot.yaml. */
class CatalogsTest {

    @TempDir
    Path tmp;

    private List<Catalogs.Skill> read(Path repo, String source) throws Exception {
        return new Catalogs(new GitCli(tmp.resolve("git-cache")))
                .read(new CatalogConfig.Catalog("acme", source));
    }

    @Test
    void withoutADescriptorASkillIsItsGitDirectory() throws Exception {
        Path repo = tmp.resolve("plain");
        SkillRepo.skill(repo, "skills/documentation/making-of", "making-of", "Journal.");
        SkillRepo.commit(repo);

        List<Catalogs.Skill> skills = read(repo, "git+file://" + repo);

        assertEquals(List.of(new Catalogs.Skill("acme", "making-of", "Journal.",
                "git+file://" + repo + "#skills/documentation/making-of")), skills);
    }

    @Test
    void aDescriptorWithAnOciPrefixMakesEverySkillARegistrySourceNamedAfterItsDirectory() throws Exception {
        Path repo = tmp.resolve("published");
        // The frontmatter name and the directory differ on purpose: the registry repository is named
        // after the directory, which is what ai-skills' publishing workflow pushes.
        SkillRepo.skill(repo, "skills/webapp/github-star-button", "star-button", "Stars.");
        Files.writeString(repo.resolve(Catalogs.DESCRIPTOR), "oci: oci://ghcr.io/acme/skills/\n");
        SkillRepo.commit(repo);

        List<Catalogs.Skill> skills = read(repo, "git+file://" + repo);

        assertEquals(List.of(new Catalogs.Skill("acme", "star-button", "Stars.",
                "oci://ghcr.io/acme/skills/github-star-button")), skills);
    }

    @Test
    void aCatalogNarrowedToADirectoryOnlyOffersWhatIsUnderIt() throws Exception {
        Path repo = tmp.resolve("narrowed");
        SkillRepo.skill(repo, "skills/a", "a", "Inside.");
        SkillRepo.skill(repo, "examples/b", "b", "Outside.");
        SkillRepo.commit(repo);

        List<Catalogs.Skill> skills = read(repo, "git+file://" + repo + "#skills");

        assertEquals(List.of("a"), skills.stream().map(Catalogs.Skill::name).toList());
    }

    @Test
    void aSkillWithoutFrontmatterIsNamedAfterItsDirectory() throws Exception {
        Path repo = tmp.resolve("bare");
        Files.createDirectories(repo.resolve("tools/lint"));
        Files.writeString(repo.resolve("tools/lint/SKILL.md"), "# Lint\n");
        SkillRepo.commit(repo);

        assertEquals(List.of(new Catalogs.Skill("acme", "lint", "", "git+file://" + repo + "#tools/lint")),
                read(repo, "git+file://" + repo));
    }
}
