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
 * `diderot status` on a project whose diderot.yaml and lock are written by hand: a registry skill, a
 * git skill and a registry skill edited after install. Nothing here needs a network, which is the
 * point: status reads only those two files and the disk.
 */
class StatusCommandTest {

    @TempDir
    Path project;

    StringWriter out;
    StringWriter err;

    static final String MANIFEST = """
            skills:
              - name: github-star-button
                source: oci://ghcr.io/sunix/skills/github-star-button
                version: latest
              - name: lint
                source: git+https://github.com/foo/tools#lint
                version: main
              - name: making-of
                source: oci://ghcr.io/sunix/skills/making-of
                version: 1.4.0
            targets: [claude]
            """;

    @BeforeEach
    void setUp() throws Exception {
        String makingOf = install("making-of", "1.4.0");
        String lint = install("lint", null);
        install("github-star-button", "1.1.0");
        Files.writeString(project.resolve("diderot.yaml"), MANIFEST);
        Files.writeString(project.resolve("diderot.lock"), """
                lockfileVersion: 1
                skills:
                - name: github-star-button
                  source: oci://ghcr.io/sunix/skills/github-star-button
                  declared: latest
                  resolved: sha256:5e1f0c3a9b7d2e4f6a8c0b1d3e5f7a9c2b4d6e8f0a1c3e5b7d9f1a3c5e7b9d0f
                  tag: latest
                  release: 1.1.0
                  digest: tree:0000000000000000000000000000000000000000
                - name: lint
                  source: git+https://github.com/foo/tools#lint
                  declared: main
                  resolved: 58abd575e5a3c1f0b9e8d7c6b5a4f3e2d1c0b9a8
                  digest: %s
                - name: making-of
                  source: oci://ghcr.io/sunix/skills/making-of
                  declared: 1.4.0
                  resolved: sha256:0f590367124b8e2d4c6a8f0b2d4e6a8c0e2f4a6b8d0c2e4f6a8b0d2f4a6c8e0b
                  tag: 1.4.0
                  release: 1.4.0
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
    void eachLineShowsWhatIsDeclaredWhatIsLockedAndWhatIsInstalled() {
        assertEquals(1, run(), "one skill drifted: " + err);

        assertEquals("""
                STATE    SKILL               DECLARED  LOCKED                                                  INSTALLED  PATH
                DRIFTED  github-star-button  latest    ghcr.io/sunix/skills/github-star-button:latest (1.1.0)  1.1.0      .claude/skills/github-star-button
                ok       lint                main      https://github.com/foo/tools#lint@58abd575e5a3          as locked  .claude/skills/lint
                ok       making-of           1.4.0     ghcr.io/sunix/skills/making-of:1.4.0                    1.4.0      .claude/skills/making-of

                github-star-button: .claude/skills/github-star-button was changed after it was installed: `diderot install` puts the locked copy back, discarding those changes.
                """, out.toString(), "a registry skill shows its tag, a git skill its commit, and the release"
                + " from version.txt when the tag doesn't say it; every column is as wide as its longest"
                + " entry, never cut; under the table, the command that fixes each problem");
    }

    /** The case that made status grow its columns: `update` moved the lock, `install` has not run yet. */
    @Test
    void afterAnUpdateTheLockedReleaseAndTheInstalledOneAreTwoColumns() throws Exception {
        Files.writeString(project.resolve("diderot.yaml"), MANIFEST.replace("version: 1.4.0", "version: latest"));
        String lock = Files.readString(project.resolve("diderot.lock"));
        Files.writeString(project.resolve("diderot.lock"), lock.substring(0, lock.indexOf("- name: making-of")) + """
                - name: making-of
                  source: oci://ghcr.io/sunix/skills/making-of
                  declared: latest
                  resolved: sha256:7a1d9c0e2f4b6d8a0c2e4f6b8d0a2c4e6f8b0d2a4c6e8f0b2d4a6c8e0f2b4d6a
                  tag: latest
                  release: 1.5.0
                  digest: tree:1111111111111111111111111111111111111111
                """);

        assertEquals(1, run(), err.toString());

        assertEquals(true, out.toString().contains("""
                OUTDATED  making-of           latest    ghcr.io/sunix/skills/making-of:latest (1.5.0)           1.4.0      .claude/skills/making-of
                """), out.toString());
        assertEquals(true, out.toString().contains(
                "making-of: diderot.lock pins 1.5.0, .claude/skills/making-of still holds 1.4.0: run `diderot install`.\n"),
                out.toString());
    }

    @Test
    void aManifestEditedSinceTheLockAsksForAnUpdateFirst() throws Exception {
        Files.writeString(project.resolve("diderot.yaml"), MANIFEST
                .replace("version: 1.4.0", "version: ^1.0.0")
                .replace("""
                          - name: lint
                            source: git+https://github.com/foo/tools#lint
                            version: main
                        """, """
                          - name: review
                            source: oci://ghcr.io/sunix/skills/review
                        """));

        assertEquals(1, run(), err.toString());

        String text = out.toString();
        assertEquals(true, text.contains("UNDECLARED  lint                -         https://github.com/foo/tools#lint@58abd575e5a3"), text);
        assertEquals(true, text.contains("UNLOCKED    making-of           ^1.0.0    ghcr.io/sunix/skills/making-of:1.4.0"), text);
        assertEquals(true, text.contains("UNLOCKED    review              latest    -   "), text);
        assertEquals(true, text.endsWith("""
                lint is in diderot.lock but no longer in diderot.yaml: `diderot update` drops it from the lock.
                making-of: diderot.yaml asks for version ^1.0.0 instead of 1.4.0 since diderot.lock was written: run `diderot update`, then `diderot install`.
                review is in diderot.yaml but not in diderot.lock: run `diderot update`, then `diderot install`.
                """), text);
    }

    /** A lock from 0.7.0 records no release: status cannot tell an edit from a lock that moved, and says both. */
    @Test
    void withoutALockedReleaseADriftIsNotCalledAnEdit() throws Exception {
        String lock = Files.readString(project.resolve("diderot.lock"));
        Files.writeString(project.resolve("diderot.lock"), lock.replace("  release: 1.1.0\n", ""));

        assertEquals(1, run(), err.toString());

        assertEquals(true, out.toString().endsWith("github-star-button: .claude/skills/github-star-button is not what"
                + " diderot.lock pins (edited, or locked again since `diderot install`): `diderot install` puts the"
                + " locked copy back.\n"), out.toString());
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
                    "declared" : "latest",
                    "reference" : "ghcr.io/sunix/skills/github-star-button:latest",
                    "release" : "1.1.0",
                    "installed" : "1.1.0",
                    "source" : "oci://ghcr.io/sunix/skills/github-star-button",
                    "tag" : "latest",
                    "resolved" : "sha256:5e1f0c3a9b7d2e4f6a8c0b1d3e5f7a9c2b4d6e8f0a1c3e5b7d9f1a3c5e7b9d0f",
                    "digest" : "tree:0000000000000000000000000000000000000000",
                    "signer" : null,
                    "advice" : "github-star-button: .claude/skills/github-star-button was changed after it was installed: `diderot install` puts the locked copy back, discarding those changes."
                  }, {
                    "name" : "lint",
                """), json);
        assertEquals(true, json.contains("""
                    "release" : null,
                    "installed" : null,
                """), "a git skill with no version.txt says so rather than leaving the keys out: " + json);
        assertEquals(true, json.contains("""
                    "signer" : {
                      "identity" : "https://github.com/sunix/ai-skills/.github/workflows/push-skill-to-oci.yml@refs/heads/main",
                      "issuer" : "https://token.actions.githubusercontent.com"
                    },
                    "advice" : null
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
                "MISSING  making-of           1.4.0     ghcr.io/sunix/skills/making-of:1.4.0                    none       .claude/skills/making-of\n"),
                out.toString());
        assertEquals(true, out.toString().endsWith(
                "making-of: diderot.lock pins 1.4.0, nothing is installed in .claude/skills/making-of: run `diderot install`.\n"),
                out.toString());
    }
}
