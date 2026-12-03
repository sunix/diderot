package org.sunix.diderot.commands;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.sunix.diderot.testutil.SkillRepo.commit;
import static org.sunix.diderot.testutil.SkillRepo.skill;

import java.io.PrintWriter;
import java.io.StringWriter;
import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import picocli.CommandLine;

/** `diderot search` against a catalog that is a local git repository, through the real command line. */
class SearchCommandTest {

    @TempDir
    Path tmp;

    Path catalogsFile;
    StringWriter out;
    StringWriter err;

    @BeforeEach
    void setUp() throws Exception {
        Path acme = tmp.resolve("acme");
        skill(acme, "skills/documentation/making-of", "making-of",
                "Keep a first-person making-of journal of how a project is built.");
        skill(acme, "skills/github-actions/release-please", "release-please",
                "Add a GitHub Actions workflow that automates semantic versioning, changelogs, and"
                        + " GitHub Releases using release-please and Conventional Commits.");
        Files.createDirectories(acme.resolve("not-a-skill"));
        Files.writeString(acme.resolve("not-a-skill/README.md"), "no SKILL.md here\n");
        commit(acme);

        catalogsFile = tmp.resolve("catalogs.yaml");
        Files.writeString(catalogsFile, """
                catalogs:
                - name: acme
                  source: git+file://%s
                """.formatted(acme));
    }

    private int run(String... args) {
        out = new StringWriter();
        err = new StringWriter();
        return new CommandLine(new SearchCommand())
                .setOut(new PrintWriter(out, true))
                .setErr(new PrintWriter(err, true))
                .execute(args);
    }

    @Test
    void aTermMatchesTheDescriptionAndTheResultNamesItsCatalog() {
        assertEquals(0, run("journal", "--catalogs-file", catalogsFile.toString()), err.toString());

        assertEquals("acme/making-of  Keep a first-person making-of journal of how a project is built.\n",
                out.toString());
    }

    @Test
    void noTermListsEverySkillOneLineEach() {
        assertEquals(0, run("--catalogs-file", catalogsFile.toString()), err.toString());

        assertEquals("""
                acme/making-of       Keep a first-person making-of journal of how a project is built.
                acme/release-please  Add a GitHub Actions workflow that automates semantic versioning, changelogs,…
                """, out.toString(), "sorted by name, the directory without SKILL.md left out, and the long"
                + " description cut to a 100-column line");
    }

    @Test
    void nothingFoundIsSaidPlainly() {
        assertEquals(0, run("kubernetes", "--catalogs-file", catalogsFile.toString()), err.toString());

        assertEquals("no skill matches 'kubernetes'.\n", out.toString());
    }

    @Test
    void aCatalogThatCannotBeReadIsReportedAndTheOthersAreStillSearched() throws Exception {
        Files.writeString(catalogsFile, Files.readString(catalogsFile) + """
                - name: gone
                  source: git+file://%s
                """.formatted(tmp.resolve("does-not-exist")));

        assertEquals(0, run("journal", "--catalogs-file", catalogsFile.toString()), err.toString());

        assertEquals("acme/making-of  Keep a first-person making-of journal of how a project is built.\n",
                out.toString());
        assertEquals(true, err.toString().startsWith("warning: catalog gone could not be read: "), err.toString());
    }
}
