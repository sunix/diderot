package org.sunix.diderot.commands;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.io.PrintWriter;
import java.io.StringWriter;
import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.sunix.diderot.core.GitTreeHasher;

import picocli.CommandLine;

/**
 * `diderot status` on a project whose lock is written by hand: a registry skill, a git skill and a
 * registry skill edited after install. Nothing here needs a network, which is the point: status
 * reads only the lock and the disk.
 */
class StatusCommandTest {

    @TempDir
    Path project;

    StringWriter out;
    StringWriter err;

    @BeforeEach
    void setUp() throws Exception {
        String makingOf = install("making-of", "1.4.0");
        String lint = install("lint", null);
        install("github-star-button", "1.1.0");
        Files.writeString(project.resolve("diderot.yaml"), "skills: []\n\ntargets: [claude]\n");
        Files.writeString(project.resolve("diderot.lock"), """
                lockfileVersion: 1
                skills:
                - name: github-star-button
                  source: oci://ghcr.io/sunix/skills/github-star-button
                  resolved: sha256:5e1f0c3a9b7d2e4f6a8c0b1d3e5f7a9c2b4d6e8f0a1c3e5b7d9f1a3c5e7b9d0f
                  tag: latest
                  digest: tree:0000000000000000000000000000000000000000
                - name: lint
                  source: git+https://github.com/foo/tools#lint
                  resolved: 58abd575e5a3c1f0b9e8d7c6b5a4f3e2d1c0b9a8
                  digest: %s
                - name: making-of
                  source: oci://ghcr.io/sunix/skills/making-of
                  resolved: sha256:0f590367124b8e2d4c6a8f0b2d4e6a8c0e2f4a6b8d0c2e4f6a8b0d2f4a6c8e0b
                  tag: 1.4.0
                  digest: %s
                  signer:
                    identity: https://github.com/sunix/ai-skills/.github/workflows/push-skill-to-oci.yml@refs/heads/main
                    issuer: https://token.actions.githubusercontent.com
                """.formatted(lint, makingOf));
    }

    /**
     * Puts a skill under .claude/skills, with release-please's version.txt when {@code release} is
     * given, and returns the digest the lock records for it.
     */
    private String install(String name, String release) throws Exception {
        Path dir = project.resolve(".claude/skills").resolve(name);
        Files.createDirectories(dir);
        Files.writeString(dir.resolve("SKILL.md"), "---\nname: " + name + "\ndescription: x\n---\n");
        if (release != null) {
            Files.writeString(dir.resolve("version.txt"), release + "\n");
        }
        return "tree:" + GitTreeHasher.treeSha(dir);
    }

    private int run(String... args) {
        out = new StringWriter();
        err = new StringWriter();
        String[] all = new String[args.length + 2];
        System.arraycopy(args, 0, all, 0, args.length);
        all[args.length] = "-C";
        all[args.length + 1] = project.toString();
        return new CommandLine(new StatusCommand())
                .setOut(new PrintWriter(out, true))
                .setErr(new PrintWriter(err, true))
                .execute(all);
    }

    @Test
    void eachLineSaysWhichVersionIsInstalled() {
        assertEquals(1, run(), "one skill drifted: " + err);

        assertEquals("""
                DRIFTED  github-star-button   ghcr.io/sunix/skills/github-star-button:latest (1.1.0)  .claude/skills/github-star-button
                ok       lint                 https://github.com/foo/tools#lint@58abd575e5a3          .claude/skills/lint
                ok       making-of            ghcr.io/sunix/skills/making-of:1.4.0                    .claude/skills/making-of
                """, out.toString(), "a registry skill shows its tag, a git skill its commit, and the release"
                + " from version.txt when the tag doesn't say it; the column is as wide as its longest"
                + " entry, never cut");
    }

    @Test
    void jsonCarriesWhatTheLinesLeaveOut() throws Exception {
        assertEquals(1, run("--json"), "the same exit code as the text output: " + err);

        String json = out.toString();
        assertEquals(true, json.startsWith("""
                {
                  "skills" : [ {
                    "name" : "github-star-button",
                    "state" : "DRIFTED",
                    "target" : "claude",
                    "path" : ".claude/skills/github-star-button",
                    "reference" : "ghcr.io/sunix/skills/github-star-button:latest",
                    "source" : "oci://ghcr.io/sunix/skills/github-star-button",
                    "tag" : "latest",
                    "version" : "1.1.0",
                    "resolved" : "sha256:5e1f0c3a9b7d2e4f6a8c0b1d3e5f7a9c2b4d6e8f0a1c3e5b7d9f1a3c5e7b9d0f",
                    "digest" : "tree:0000000000000000000000000000000000000000",
                    "signer" : null
                  }, {
                    "name" : "lint",
                """), json);
        assertEquals(true, json.contains("""
                    "tag" : null,
                    "version" : null,
                """), "a git skill has no tag, and this one no version.txt: both say so rather than"
                + " leaving the key out: " + json);
        assertEquals(true, json.contains("""
                    "signer" : {
                      "identity" : "https://github.com/sunix/ai-skills/.github/workflows/push-skill-to-oci.yml@refs/heads/main",
                      "issuer" : "https://token.actions.githubusercontent.com"
                    }
                """), json);
    }

    @Test
    void aMissingSkillIsReportedWithTheVersionItShouldHave() throws Exception {
        Path installed = project.resolve(".claude/skills/making-of");
        Files.delete(installed.resolve("SKILL.md"));
        Files.delete(installed.resolve("version.txt"));
        Files.delete(installed);

        assertEquals(1, run());

        assertEquals(true, out.toString().contains(
                "MISSING  making-of            ghcr.io/sunix/skills/making-of:1.4.0                    .claude/skills/making-of\n"),
                out.toString());
    }
}
