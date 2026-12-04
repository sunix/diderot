package org.sunix.diderot.commands;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.io.PrintWriter;
import java.io.StringWriter;
import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.sunix.diderot.core.GitTreeHasher;
import org.sunix.diderot.testutil.Git;

import picocli.CommandLine;

/**
 * `diderot show`: what the lock, the manifest and the installed copy say about one skill, offline;
 * and with --remote, what the source has that is newer, here a local git repository.
 */
class ShowCommandTest {

    @TempDir
    Path tmp;

    StringWriter out;
    StringWriter err;

    static final String DESCRIPTION = "Create or update a first-person, blog-style \\\"making-of\\\" journal"
            + " (MAKING-OF.md) recording how a project is built with AI assistance.";

    static final String CHANGELOG = """
            # Changelog

            ## [1.4.0](https://example.com/compare/making-of-v1.3.0...making-of-v1.4.0) (2026-09-02)

            ### Features

            * **making-of:** repeat goal/built/proof per point, paired on the same test ([#39](https://example.com/39)) ([5c9701f](https://example.com/c/5c9701f))

            ## [1.3.0](https://example.com/compare/making-of-v1.2.0...making-of-v1.3.0) (2026-08-31)

            ### Features

            * **making-of:** annotated screenshots when a session drives a UI ([#37](https://example.com/37)) ([0a1b2c3](https://example.com/c/0a1b2c3))
            * **making-of:** a second change in the same release ([#38](https://example.com/38))
            """;

    /** Writes a skill directory as release-please leaves it, and returns its content digest. */
    private static String skill(Path dir, String version, String changelog) throws Exception {
        Files.createDirectories(dir);
        Files.writeString(dir.resolve("SKILL.md"), "---\nname: making-of\ndescription: \"" + DESCRIPTION
                + "\"\n---\nInstructions.\n");
        Files.writeString(dir.resolve("version.txt"), version + "\n");
        Files.writeString(dir.resolve("CHANGELOG.md"), changelog);
        return "tree:" + GitTreeHasher.treeSha(dir);
    }

    private int run(Path project, String... args) {
        out = new StringWriter();
        err = new StringWriter();
        String[] all = new String[args.length + 2];
        System.arraycopy(args, 0, all, 0, args.length);
        all[args.length] = "-C";
        all[args.length + 1] = project.toString();
        return new CommandLine(new ShowCommand())
                .setOut(new PrintWriter(out, true))
                .setErr(new PrintWriter(err, true))
                .execute(all);
    }

    /** A project with making-of from a registry at `latest`, installed and signed. */
    private Path registryProject() throws Exception {
        Path project = tmp.resolve("project");
        String digest = skill(project.resolve(".claude/skills/making-of"), "1.4.0", CHANGELOG);
        Files.writeString(project.resolve("diderot.yaml"), """
                skills:
                  - name: making-of
                    source: oci://ghcr.io/sunix/skills/making-of
                    version: latest
                targets: [claude]
                """);
        Files.writeString(project.resolve("diderot.lock"), """
                lockfileVersion: 1
                skills:
                - name: making-of
                  source: oci://ghcr.io/sunix/skills/making-of
                  resolved: sha256:0f590367124b3e06436d1185f7f617ded27e76ffb5f0061a801bb8e1f0bb9dc6
                  tag: latest
                  digest: %s
                  signer:
                    identity: https://github.com/sunix/ai-skills/.github/workflows/push-skill-to-oci.yml@refs/heads/main
                    issuer: https://token.actions.githubusercontent.com
                """.formatted(digest));
        return project;
    }

    @Test
    void offlineItTellsWhatIsInstalledWhoSignedItAndWhatItsReleaseBrought() throws Exception {
        Path project = registryProject();
        String digest = Files.readString(project.resolve("diderot.lock")).replaceAll("(?s).*digest: (tree:\\w{12}).*", "$1");

        assertEquals(0, run(project, "making-of"), err.toString());

        assertEquals("""
                making-of  ghcr.io/sunix/skills/making-of:latest (1.4.0)
                           declared   latest → latest
                           installed  .claude/skills/making-of (%s… ok)
                           signed by  https://github.com/sunix/ai-skills/.github/workflows/push-skill-to-oci.yml@refs/heads/main
                           issuer     https://token.actions.githubusercontent.com

                Create or update a first-person, blog-style "making-of" journal (MAKING-OF.md) recording how a
                project is built with AI assistance.

                1.4.0  repeat goal/built/proof per point, paired on the same test (#39)
                """.formatted(digest), out.toString());
    }

    @Test
    void allShowsEveryReleaseTheInstalledCopyCarries() throws Exception {
        assertEquals(0, run(registryProject(), "making-of", "--all"), err.toString());

        assertEquals(true, out.toString().endsWith("""

                1.4.0  repeat goal/built/proof per point, paired on the same test (#39)
                1.3.0  annotated screenshots when a session drives a UI (#37)
                       a second change in the same release (#38)
                """), out.toString());
    }

    @Test
    void aSkillThatIsNotLockedIsRefusedWithWhereToLook() throws Exception {
        assertEquals(1, run(registryProject(), "kubernetes"));

        assertEquals("error: No skill named 'kubernetes' in diderot.lock. `diderot status` lists the skills it pins.\n",
                err.toString());
    }

    @Test
    void notInstalledItSaysSoInsteadOfInventingADescription() throws Exception {
        Path project = registryProject();
        Path installed = project.resolve(".claude/skills/making-of");
        for (String file : new String[] { "SKILL.md", "version.txt", "CHANGELOG.md" }) {
            Files.delete(installed.resolve(file));
        }
        Files.delete(installed);

        assertEquals(0, run(project, "making-of"), err.toString());

        assertEquals(true, out.toString().contains("installed  .claude/skills/making-of (MISSING)\n"), out.toString());
        assertEquals(true, out.toString().endsWith("""

                making-of: diderot.lock pins latest, nothing is installed in .claude/skills/making-of: run `diderot install`.

                Not installed, so there is nothing to read offline.
                """), out.toString());
    }

    @Test
    void remoteShowsTheReleasesNewerThanTheInstalledOne() throws Exception {
        // The source: a git repository where making-of is released twice; the project locked the first.
        Path repo = tmp.resolve("skills");
        Path dir = repo.resolve("skills/making-of");
        String older = CHANGELOG.substring(CHANGELOG.indexOf("## [1.3.0]"));
        String digest = skill(dir, "1.3.0", "# Changelog\n\n" + older);
        Git.run(repo, "git", "init", "-q", "-b", "main");
        Git.run(repo, "git", "add", "-A");
        Git.run(repo, "git", "commit", "-q", "-m", "1.3.0");
        String locked = Git.run(repo, "git", "rev-parse", "HEAD").trim();
        skill(dir, "1.4.0", CHANGELOG);
        Git.run(repo, "git", "commit", "-q", "-am", "1.4.0");
        String newest = Git.run(repo, "git", "rev-parse", "HEAD").trim();

        Path project = tmp.resolve("project");
        skill(project.resolve(".claude/skills/making-of"), "1.3.0", "# Changelog\n\n" + older);
        String source = "git+file://" + repo + "#skills/making-of";
        Files.writeString(project.resolve("diderot.yaml"), """
                skills:
                  - name: making-of
                    source: %s
                    version: main
                targets: [claude]
                """.formatted(source));
        Files.writeString(project.resolve("diderot.lock"), """
                lockfileVersion: 1
                skills:
                - name: making-of
                  source: %s
                  resolved: %s
                  digest: %s
                """.formatted(source, locked, digest));

        assertEquals(0, run(project, "making-of", "--remote"), err.toString());

        String reference = "file://" + repo + "#skills/making-of";
        assertEquals(true, out.toString().startsWith("""
                making-of  %s@%s (1.3.0)
                           declared   main → %s
                """.formatted(reference, locked.substring(0, 12), locked.substring(0, 12))), out.toString());
        assertEquals(true, out.toString().endsWith("""
                1.3.0  annotated screenshots when a session drives a UI (#37)
                       a second change in the same release (#38)

                newest     %s@%s

                1.4.0  repeat goal/built/proof per point, paired on the same test (#39)
                """.formatted(reference, newest.substring(0, 12))), out.toString());
    }
}
