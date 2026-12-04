package org.sunix.diderot.commands;

import java.io.IOException;
import java.io.PrintWriter;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;

import org.sunix.diderot.core.Changelog;
import org.sunix.diderot.core.Changelog.Release;
import org.sunix.diderot.core.LockFile.LockedSkill;
import org.sunix.diderot.core.Manifest.ManifestSkill;
import org.sunix.diderot.core.Workspace;
import org.sunix.diderot.core.Workspace.Latest;
import org.sunix.diderot.core.Workspace.SkillStatus;
import org.sunix.diderot.core.Yaml;
import org.sunix.diderot.git.GitCli;
import org.sunix.diderot.oci.OrasClient;

import picocli.CommandLine.Command;
import picocli.CommandLine.Model.CommandSpec;
import picocli.CommandLine.Option;
import picocli.CommandLine.Parameters;
import picocli.CommandLine.Spec;

@Command(name = "show", mixinStandardHelpOptions = true,
        description = "Tell what a declared skill is: the version installed, who signed it, its description "
                + "and its release notes. Reads the lock and the installed copy, no network; --remote also "
                + "asks the source what is newer.")
public class ShowCommand implements Callable<Integer> {

    private static final String INDENT = "           ";
    private static final int LINE = 100;

    @Parameters(index = "0", paramLabel = "<name>", description = "The skill's name in diderot.yaml.")
    String name;

    @Option(names = "--remote",
            description = "Also ask the source which versions exist, and show the release notes of every "
                    + "version newer than the installed one.")
    boolean remote;

    @Option(names = "--all", description = "Every release note the installed copy carries, not only its own release's.")
    boolean all;

    @Option(names = { "-C", "--directory" }, defaultValue = ".",
            description = "Project root containing diderot.yaml (default: current directory).")
    Path directory;

    @Option(names = "--target",
            description = "Agent layout(s) to look in (claude, agents). Repeatable. Defaults to the manifest's targets.")
    List<String> targets;

    @Spec
    CommandSpec spec;

    @Override
    public Integer call() {
        PrintWriter out = spec.commandLine().getOut();
        try {
            Workspace workspace = new Workspace(directory.toAbsolutePath().normalize(),
                    new GitCli(GitCli.defaultCacheRoot()),
                    new OrasClient(OrasClient.defaultCacheRoot()), out);
            List<SkillStatus> copies = workspace.inspect(targets).stream()
                    .filter(s -> s.name().equals(name) && s.locked() != null)
                    .toList();
            if (copies.isEmpty()) {
                throw new IllegalArgumentException("No skill named '" + name + "' in diderot.lock."
                        + " `diderot status` lists the skills it pins.");
            }
            SkillStatus first = copies.get(0);
            LockedSkill locked = first.locked();
            ManifestSkill declared = workspace.declared(name);

            out.printf("%s  %s%n", name, first.described());
            out.printf("%sdeclared   %s → %s%n", INDENT,
                    declared == null ? "(no longer in diderot.yaml)" : declared.version, resolvedVersion(locked));
            for (SkillStatus copy : copies) {
                out.printf("%sinstalled  %s (%s)%n", INDENT, copy.path(), copy.ok()
                        ? shortDigest(locked.digest) + " ok"
                        : copy.state() + (copy.installed() == null ? "" : ", " + copy.installed() + " on disk"));
            }
            if (locked.signer != null) {
                out.printf("%ssigned by  %s%n", INDENT, locked.signer.identity);
                out.printf("%sissuer     %s%n", INDENT, locked.signer.issuer);
            } else {
                out.printf("%ssigner     none pinned%n", INDENT);
            }

            List<String> advice = copies.stream().map(SkillStatus::advice).filter(a -> a != null).distinct().toList();
            if (!advice.isEmpty()) {
                out.println();
                advice.forEach(out::println);
            }

            Path installed = copies.stream().filter(c -> !"MISSING".equals(c.state()))
                    .map(c -> directory.toAbsolutePath().normalize().resolve(c.path()))
                    .findFirst().orElse(null);
            out.println();
            if (installed == null) {
                out.println("Not installed, so there is nothing to read offline.");
            } else {
                String description = description(installed);
                out.println(description.isEmpty() ? "(SKILL.md has no description)" : wrap(description));
                List<Release> releases = releases(installed);
                if (releases.isEmpty()) {
                    out.println();
                    out.println("No release notes: the skill carries no CHANGELOG.md in release-please's format.");
                } else {
                    List<Release> shown = all ? releases : ownRelease(releases, first.installed());
                    out.println();
                    print(out, shown);
                }
            }

            if (remote) {
                Latest latest = workspace.latest(locked, declared == null ? null : declared.version);
                out.println();
                if (!latest.releases().isEmpty()) {
                    out.printf("available  %s%n", String.join(", ", latest.releases()));
                }
                List<Release> newer = latest.changelog() == null ? List.of()
                        : Changelog.newerThan(Changelog.parse(latest.changelog()), first.installed());
                out.printf("newest     %s%s%n", latest.reference(),
                        newer.isEmpty() ? ", nothing newer in its release notes" : "");
                if (!newer.isEmpty()) {
                    out.println();
                    print(out, newer);
                }
            }
            return 0;
        } catch (Exception e) {
            spec.commandLine().getErr().println("error: " + e.getMessage());
            return 1;
        }
    }

    /** The tag a registry constraint resolved to, or the commit a git one did. */
    private static String resolvedVersion(LockedSkill locked) {
        if (locked.tag != null) {
            return locked.tag;
        }
        return locked.resolved.length() > 12 ? locked.resolved.substring(0, 12) : locked.resolved;
    }

    private static String shortDigest(String digest) {
        return digest.length() > "tree:".length() + 12 ? digest.substring(0, "tree:".length() + 12) + "…" : digest;
    }

    /** The installed release's own notes: the entry for its version.txt, or the newest one. */
    private static List<Release> ownRelease(List<Release> releases, String version) {
        return releases.stream().filter(r -> r.version().equals(version)).findFirst()
                .map(List::of).orElse(List.of(releases.get(0)));
    }

    /** {@code 1.4.0  first change}, with each further change under the first. */
    private static void print(PrintWriter out, List<Release> releases) {
        int width = releases.stream().mapToInt(r -> r.version().length()).max().orElse(0);
        for (Release release : releases) {
            List<String> changes = release.changes().isEmpty() ? List.of("(no notes)") : release.changes();
            for (int i = 0; i < changes.size(); i++) {
                out.printf("%-" + width + "s  %s%n", i == 0 ? release.version() : "", changes.get(i));
            }
        }
    }

    static String description(Path skillDir) throws IOException {
        Path skillMd = skillDir.resolve("SKILL.md");
        if (!Files.isRegularFile(skillMd)) {
            return "";
        }
        String text = Files.readString(skillMd).replace("\r\n", "\n");
        int end = text.startsWith("---\n") ? text.indexOf("\n---", 3) : -1;
        if (end < 0) {
            return "";
        }
        Map<String, Object> front = Yaml.readMap(text.substring(4, end + 1));
        return front.get("description") instanceof String s ? s.strip() : "";
    }

    private static List<Release> releases(Path skillDir) throws IOException {
        Path file = skillDir.resolve("CHANGELOG.md");
        return Files.isRegularFile(file) ? Changelog.parse(Files.readString(file)) : List.of();
    }

    /** Words packed into lines of at most {@value #LINE} characters. */
    static String wrap(String text) {
        StringBuilder result = new StringBuilder();
        StringBuilder line = new StringBuilder();
        for (String word : text.split("\\s+")) {
            if (line.length() > 0 && line.length() + 1 + word.length() > LINE) {
                result.append(line).append('\n');
                line.setLength(0);
            }
            if (line.length() > 0) {
                line.append(' ');
            }
            line.append(word);
        }
        return result.append(line).toString();
    }
}
