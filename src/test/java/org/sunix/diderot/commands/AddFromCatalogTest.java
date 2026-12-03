package org.sunix.diderot.commands;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.sunix.diderot.testutil.SkillRepo.catalog;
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

/**
 * `add <name>`: a skill named from the configured catalogs, declared by the source the catalog gives
 * for it. Two local catalogs, both offering `making-of`, so a bare name can be ambiguous; each lists
 * skills from its own repository, by their git source.
 */
class AddFromCatalogTest {

    @TempDir
    Path tmp;

    Path acme;
    Path other;
    Path project;
    Path catalogsFile;
    StringWriter out;
    StringWriter err;

    @BeforeEach
    void setUp() throws Exception {
        acme = tmp.resolve("acme");
        skill(acme, "skills/documentation/making-of", "making-of", "Keep a making-of journal.");
        skill(acme, "skills/github-actions/release-please", "release-please", "Automate releases.");
        skill(acme, "skills/lint", "lint", "Lint shell scripts.");
        // Port 1 refuses connections: the registry a firewall keeps out of reach.
        catalog(acme, """
                skills:
                  - name: lint
                    description: Lint shell scripts.
                    oci: oci://localhost:1/acme/skills/lint
                    git: git+file://%1$s#skills/lint
                  - name: registry-only
                    description: Published nowhere else.
                    oci: oci://localhost:1/acme/skills/registry-only
                  - name: making-of
                    description: Keep a making-of journal.
                    git: git+file://%1$s#skills/documentation/making-of
                  - name: release-please
                    description: Automate releases.
                    git: git+file://%1$s#skills/github-actions/release-please
                """.formatted(acme));
        commit(acme);
        other = tmp.resolve("other");
        skill(other, "making-of", "making-of", "Another journal.");
        catalog(other, """
                skills:
                  - name: making-of
                    description: Another journal.
                    git: git+file://%s#making-of
                """.formatted(other));
        commit(other);

        catalogsFile = tmp.resolve("catalogs.yaml");
        Files.writeString(catalogsFile, """
                catalogs:
                - name: acme
                  source: git+file://%s
                - name: other
                  source: git+file://%s
                """.formatted(acme, other));
        project = tmp.resolve("project");
        Files.createDirectories(project);
    }

    private int add(String... args) {
        out = new StringWriter();
        err = new StringWriter();
        String[] all = new String[args.length + 4];
        System.arraycopy(args, 0, all, 0, args.length);
        all[args.length] = "--catalogs-file";
        all[args.length + 1] = catalogsFile.toString();
        all[args.length + 2] = "-C";
        all[args.length + 3] = project.toString();
        return new CommandLine(new AddCommand())
                .setOut(new PrintWriter(out, true))
                .setErr(new PrintWriter(err, true))
                .execute(all);
    }

    @Test
    void aQualifiedNameIsDeclaredByTheSourceItsCatalogGives() throws Exception {
        assertEquals(0, add("acme/making-of"), err.toString());

        String source = "git+file://" + acme + "#skills/documentation/making-of";
        assertEquals("""
                skills:
                  - name: making-of
                    source: %s
                    version: HEAD

                targets: [claude]
                """.formatted(source), Files.readString(project.resolve("diderot.yaml")),
                "the manifest names the source, not the catalog: it works without catalogs configured");
        assertEquals(true, out.toString().startsWith("found acme/making-of       " + source + "\n"), out.toString());
        assertEquals(true, Files.readString(project.resolve("diderot.lock")).contains("name: making-of"));
    }

    @Test
    void aBareNameWorksWhenOnlyOneCatalogHasIt() throws Exception {
        assertEquals(0, add("release-please"), err.toString());

        assertEquals(true, Files.readString(project.resolve("diderot.yaml"))
                .contains("source: git+file://" + acme + "#skills/github-actions/release-please"));
    }

    @Test
    void anAmbiguousBareNameIsRefusedWithTheFullNamesToChooseFrom() {
        assertEquals(1, add("making-of"));

        assertEquals("error: 'making-of' is offered by several catalogs: acme/making-of, other/making-of."
                + " Add one of them by its full name.\n", err.toString());
        assertFalse(Files.exists(project.resolve("diderot.yaml")), "nothing was written");
    }

    @Test
    void anUnknownNamePointsAtSearch() {
        assertEquals(1, add("kubernetes"));
        assertEquals("error: No skill named 'kubernetes' in the configured catalogs."
                + " `diderot search kubernetes` shows what they offer.\n", err.toString());

        assertEquals(1, add("nope/making-of"));
        assertEquals("error: No catalog named 'nope'. Configured: acme, other."
                + " A source needs a scheme: oci://… or git+….\n", err.toString());
        assertFalse(Files.exists(project.resolve("diderot.yaml")), "nothing was written");
    }

    @Test
    void theOtherCatalogsSkillIsReachableByItsFullName() throws Exception {
        assertEquals(0, add("other/making-of"), err.toString());

        assertEquals(true, Files.readString(project.resolve("diderot.yaml"))
                .contains("source: git+file://" + other + "#making-of\n"));
    }

    @Test
    void anUnreachableRegistryIsReportedWithTheGitSourceToFallBackOn() throws Exception {
        assertEquals(1, add("acme/lint"));

        assertEquals(true, out.toString().startsWith("found acme/lint            oci://localhost:1/acme/skills/lint\n"),
                "with both sources, the registry one is tried: " + out);
        assertEquals(true, err.toString().startsWith("error: Skill 'lint': cannot resolve localhost:1/acme/skills/lint:latest ("),
                err.toString());
        assertEquals(true, err.toString().endsWith("""

                If the registry is out of reach (a firewall, for instance), the catalog also gives a git \
                source, which carries no signature: `diderot add acme/lint --git`.
                """), err.toString());
        assertFalse(Files.exists(project.resolve("diderot.yaml")), "nothing was written, and nothing switched by itself");
    }

    @Test
    void withGitTheCatalogsGitSourceIsDeclared() throws Exception {
        assertEquals(0, add("acme/lint", "--git"), err.toString());

        assertEquals(true, Files.readString(project.resolve("diderot.yaml"))
                .contains("source: git+file://" + acme + "#skills/lint\n"));
    }

    @Test
    void gitIsRefusedWhereThereIsNothingToChoose() {
        assertEquals(1, add("acme/registry-only", "--git"));
        assertEquals("error: Catalog acme gives no git source for registry-only,"
                + " only oci://localhost:1/acme/skills/registry-only.\n", err.toString());

        assertEquals(1, add("oci://ghcr.io/acme/skills/lint", "--git"));
        assertEquals("error: --git chooses between the sources a catalog gives for a skill;"
                + " oci://ghcr.io/acme/skills/lint is already a source.\n", err.toString());
        assertFalse(Files.exists(project.resolve("diderot.yaml")), "nothing was written");
    }
}
