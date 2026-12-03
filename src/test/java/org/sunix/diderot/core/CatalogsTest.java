package org.sunix.diderot.core;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.io.IOException;
import java.nio.file.Path;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.sunix.diderot.git.GitCli;
import org.sunix.diderot.testutil.SkillRepo;

/** What a catalog file says, and which source `add <name>` will write in diderot.yaml for it. */
class CatalogsTest {

    @TempDir
    Path tmp;

    private List<Catalogs.Skill> read(String source) throws Exception {
        return new Catalogs(new GitCli(tmp.resolve("git-cache")))
                .read(new CatalogConfig.Catalog("acme", source));
    }

    private static String refusal(String yaml) {
        return assertThrows(IOException.class, () -> Catalogs.parse("acme", "diderot-catalog.yaml", yaml))
                .getMessage();
    }

    @Test
    void withBothSourcesTheRegistryOneIsDeclaredForItsSignature() throws Exception {
        List<Catalogs.Skill> skills = Catalogs.parse("acme", "diderot-catalog.yaml", """
                skills:
                  - name: making-of
                    description: Journal.
                    oci: oci://ghcr.io/acme/skills/making-of
                    git: git+https://github.com/acme/skills#skills/making-of
                  - name: lint
                    git: git+https://github.com/someone-else/tools#lint
                """);

        assertEquals(List.of(
                new Catalogs.Skill("acme", "lint", "", null, "git+https://github.com/someone-else/tools#lint"),
                new Catalogs.Skill("acme", "making-of", "Journal.", "oci://ghcr.io/acme/skills/making-of",
                        "git+https://github.com/acme/skills#skills/making-of")),
                skills, "sorted by name; a skill from another repository is listed like any other");
        assertEquals("git+https://github.com/someone-else/tools#lint", skills.get(0).source(),
                "with only a git source, that is the one");
        assertEquals("oci://ghcr.io/acme/skills/making-of", skills.get(1).source());
    }

    @Test
    void oneBadEntryRefusesTheFileAndNamesTheEntry() {
        assertEquals("diderot-catalog.yaml, skill 2: no name.", refusal("""
                skills:
                  - name: a
                    git: git+https://example.com/a
                  - description: nameless
                """));
        assertEquals("diderot-catalog.yaml, skill 'a': needs an oci: or a git: source, or both.", refusal("""
                skills:
                  - name: a
                    description: nowhere to get it
                """));
        assertEquals("diderot-catalog.yaml, skill 'a': git+https://example.com/a is not a registry source (oci://…).",
                refusal("""
                        skills:
                          - name: a
                            oci: git+https://example.com/a
                        """));
        assertEquals("diderot-catalog.yaml, skill 'a' is listed twice.", refusal("""
                skills:
                  - name: a
                    git: git+https://example.com/a
                  - name: a
                    git: git+https://example.com/b
                """));
        assertEquals("diderot-catalog.yaml has no `skills:` list.", refusal("oci: ghcr.io/acme/skills\n"),
                "the one-line descriptor of the first version of this part is not a catalog any more");
    }

    @Test
    void aRepositoryWithoutTheFileIsNotACatalog() throws Exception {
        Path repo = tmp.resolve("plain");
        SkillRepo.skill(repo, "skills/making-of", "making-of", "Journal.");
        SkillRepo.commit(repo);

        IOException refused = assertThrows(IOException.class, () -> read("git+file://" + repo));

        assertEquals("no diderot-catalog.yaml in file://" + repo + ", so nothing to list.", refused.getMessage());
    }

    @Test
    void aCatalogSourceWithAPathReadsTheFileThere() throws Exception {
        Path repo = tmp.resolve("narrowed");
        SkillRepo.catalog(repo.resolve("catalogs/team"), """
                skills:
                  - name: a
                    git: git+https://example.com/a
                """);
        SkillRepo.commit(repo);

        assertEquals(List.of("a"), read("git+file://" + repo + "#catalogs/team").stream()
                .map(Catalogs.Skill::name).toList());
    }
}
