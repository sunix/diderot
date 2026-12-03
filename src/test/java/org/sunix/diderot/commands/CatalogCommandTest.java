package org.sunix.diderot.commands;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

import java.io.PrintWriter;
import java.io.StringWriter;
import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import picocli.CommandLine;

/** `diderot catalog`, driven through the real command line against a catalogs file in a temp dir. */
class CatalogCommandTest {

    @TempDir
    Path tmp;

    StringWriter out;
    StringWriter err;

    private int run(String... args) {
        out = new StringWriter();
        err = new StringWriter();
        return new CommandLine(new CatalogCommand())
                .setOut(new PrintWriter(out, true))
                .setErr(new PrintWriter(err, true))
                .execute(args);
    }

    private String file() {
        return tmp.resolve("config/diderot/catalogs.yaml").toString();
    }

    @Test
    void withNothingConfiguredTheDefaultCatalogIsListedAndNoFileIsWritten() {
        assertEquals(0, run("list", "--catalogs-file", file()), err.toString());

        assertEquals("""
                NAME   SOURCE
                sunix  git+https://github.com/sunix/ai-skills
                """, out.toString());
        assertFalse(Files.exists(Path.of(file())), "listing is not configuring");
    }

    @Test
    void anAddedCatalogIsListedAfterTheDefault() throws Exception {
        assertEquals(0, run("add", "acme", "git+https://example.test/acme/skills", "--catalogs-file", file()),
                err.toString());
        assertEquals("added catalog acme  git+https://example.test/acme/skills\n", out.toString());

        run("list", "--catalogs-file", file());
        assertEquals("""
                NAME   SOURCE
                sunix  git+https://github.com/sunix/ai-skills
                acme   git+https://example.test/acme/skills
                """, out.toString());
        assertEquals("""
                catalogs:
                - name: sunix
                  source: git+https://github.com/sunix/ai-skills
                - name: acme
                  source: git+https://example.test/acme/skills
                """, Files.readString(Path.of(file())));
    }

    @Test
    void removingTheDefaultIsRemembered() throws Exception {
        assertEquals(0, run("remove", "sunix", "--catalogs-file", file()), err.toString());
        assertEquals("removed catalog sunix\n", out.toString());

        run("list", "--catalogs-file", file());
        assertEquals("no catalogs configured — `diderot catalog add <name> git+<url>` adds one.\n",
                out.toString(), "the default does not come back once removed");
        assertEquals("catalogs: []\n", Files.readString(Path.of(file())));
    }

    @Test
    void refusesWhatItCannotUse() {
        assertEquals(1, run("add", "sunix", "git+https://example.test/other", "--catalogs-file", file()));
        assertEquals("error: Catalog 'sunix' is already configured, from git+https://github.com/sunix/ai-skills."
                + " Remove it first to point it somewhere else.\n", err.toString());

        assertEquals(1, run("add", "acme", "oci://ghcr.io/acme/skills", "--catalogs-file", file()));
        assertEquals("error: A catalog is a git repository (git+<url>[#path]); a registry cannot be listed"
                + " the same way. Got oci://ghcr.io/acme/skills.\n", err.toString());

        assertEquals(1, run("add", "Acme/x", "git+https://example.test/acme", "--catalogs-file", file()));
        assertEquals(1, run("remove", "nope", "--catalogs-file", file()));
        assertEquals("error: no catalog named 'nope'. `diderot catalog list` shows the configured ones.\n",
                err.toString());
        assertFalse(Files.exists(Path.of(file())), "nothing refused was written");
    }
}
