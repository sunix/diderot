package org.sunix.diderot.commands;

import java.io.PrintWriter;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.Callable;

import org.sunix.diderot.core.CatalogConfig;
import org.sunix.diderot.core.Catalogs;
import org.sunix.diderot.core.Confirm;
import org.sunix.diderot.core.LockFile.LockedSkill;
import org.sunix.diderot.core.Manifest;
import org.sunix.diderot.core.Manifest.ManifestSkill;
import org.sunix.diderot.core.ManifestEditor;
import org.sunix.diderot.core.SourceRef;
import org.sunix.diderot.core.Workspace;
import org.sunix.diderot.core.Workspace.UnpinnedSigner;
import org.sunix.diderot.git.GitCli;
import org.sunix.diderot.oci.OrasClient;

import picocli.CommandLine.Command;
import picocli.CommandLine.Mixin;
import picocli.CommandLine.Model.CommandSpec;
import picocli.CommandLine.Option;
import picocli.CommandLine.Parameters;
import picocli.CommandLine.Spec;

@Command(name = "add",
        description = "Declare a skill in diderot.yaml and pin it in diderot.lock, without touching "
                + "the constraints already there. Run `diderot install` to put it on disk.")
public class AddCommand implements Callable<Integer> {

    @Parameters(index = "0", paramLabel = "<source>",
            description = "oci://<registry>/<repository>, git+<url>[#path-inside-repo], or a skill from "
                    + "the configured catalogs: <catalog>/<name>, or just <name> when only one catalog "
                    + "has it (see `diderot search`).")
    String source;

    @Mixin
    AddOptions options;

    @Option(names = { "-C", "--directory" }, defaultValue = ".",
            description = "Project root containing diderot.yaml (default: current directory).")
    Path directory;

    @Spec
    CommandSpec spec;

    @Override
    public Integer call() {
        try {
            add(spec, directory.toAbsolutePath().normalize(), source, options);
            spec.commandLine().getOut().println("run `diderot install` to put it on disk.");
            return 0;
        } catch (Exception e) {
            spec.commandLine().getErr().println("error: " + e.getMessage());
            return 1;
        }
    }

    /**
     * Declares {@code source} in diderot.yaml and pins it in diderot.lock, and returns the name it
     * was declared under. On failure diderot.yaml is put back as it was, and the exception says
     * what to try next when there is something to try.
     */
    static String add(CommandSpec spec, Path root, String source, AddOptions options) throws Exception {
        PrintWriter out = spec.commandLine().getOut();
        Path manifestPath = root.resolve("diderot.yaml");
        String original = null;
        Catalogs.Skill listed = null;
        try {
            if (options.gitOption && isSource(source)) {
                throw new IllegalArgumentException("--git chooses between the sources a catalog gives for"
                        + " a skill; " + source + " is already a source.");
            }
            if (options.pinSigner && options.noPinSigner) {
                throw new IllegalArgumentException(
                        "--pin-signer and --no-pin-signer contradict each other.");
            }
            // Anything that is not a source is a name to look up in the catalogs. What gets declared
            // is the source the catalog gives for it, so diderot.yaml never depends on a catalog.
            listed = isSource(source) ? null : lookUp(spec, options, source);
            String declared = listed == null ? source : chooseSource(options, listed);
            if (listed != null) {
                out.printf("found %-20s %s%n", listed.qualifiedName(), declared);
            }
            SourceRef ref = SourceRef.parse(declared);
            String skillName = options.name != null && !options.name.isBlank() ? options.name
                    : listed != null ? listed.name() : inferName(ref);

            original = Files.isRegularFile(manifestPath) ? Files.readString(manifestPath) : "";
            ManifestEditor editor = ManifestEditor.of(original);
            String existing = editor.sourceOf(skillName).orElse(null);
            if (existing != null) {
                throw new IllegalStateException("Skill '" + skillName + "' is already declared, from "
                        + existing + ". Change its version in diderot.yaml, or remove it first.");
            }

            ManifestSkill skill = new ManifestSkill();
            skill.name = skillName;
            skill.source = declared;
            // With no --version, write the default this kind of source actually uses. `HEAD` in an
            // oci:// entry resolves correctly - the resolver maps it to `latest` - and reads as git
            // vocabulary in a registry reference, so the manifest would mean one thing and say
            // another.
            skill.version = options.version != null && !options.version.isBlank()
                    ? options.version
                    : ref.kind() == SourceRef.Kind.OCI ? "latest" : "HEAD";

            Workspace workspace = new Workspace(root, new GitCli(GitCli.defaultCacheRoot()),
                    new OrasClient(OrasClient.defaultCacheRoot()), out)
                    .confirmingWith(options.yesOption ? Confirm.alwaysYes() : Confirm.console());

            // Resolve before writing anything: whether this skill carries a signature is part of
            // what the entry should say, and it can only be known once the artifact is in hand.
            // A signed skill's signer is shown and has to be confirmed here (#63); once accepted it
            // is set on `skill`, already verified against the bytes that were just pulled.
            LockedSkill locked = workspace.resolve(skill,
                    options.noPinSigner ? UnpinnedSigner.IGNORE : UnpinnedSigner.REQUIRE);

            // Then write the manifest, and put the file back exactly as it was if anything after
            // this fails rather than leaving a declaration nothing can resolve.
            editor.add(skillName, declared, skill.version, skill.signer);
            String text = editor.text();
            if (original.isEmpty()) {
                // A manifest this command authored from nothing should say where skills go, rather
                // than working by a default that is only visible in the code. Taken from the model
                // so the written line and the assumed one cannot drift apart.
                text += "\ntargets: [" + String.join(", ", new Manifest().targets) + "]\n";
            }
            Files.writeString(manifestPath, text);
            out.printf("added %-20s %s (%s%s)%n", skillName, declared, skill.version,
                    skill.signer == null ? "" : ", signer pinned");
            workspace.putLockEntry(locked);

            List<String> unlocked = workspace.unlockedSkills();
            if (!unlocked.isEmpty()) {
                out.println("note: not pinned in diderot.lock yet: " + String.join(", ", unlocked)
                        + " — run `diderot update`.");
            }
            return skillName;
        } catch (Exception e) {
            restore(spec, manifestPath, original);
            if (e instanceof Workspace.RegistryFailure && listed != null && !options.gitOption
                    && listed.git() != null) {
                throw new IllegalStateException(e.getMessage()
                        + "\nIf the registry is out of reach (a firewall, for instance), the catalog also gives"
                        + " a git source, which carries no signature: `diderot " + spec.name() + " "
                        + listed.qualifiedName() + " --git`.", e);
            }
            throw e;
        }
    }

    private static String chooseSource(AddOptions options, Catalogs.Skill listed) {
        if (!options.gitOption) {
            return listed.source();
        }
        if (listed.git() == null) {
            throw new IllegalArgumentException("Catalog " + listed.catalog() + " gives no git source for "
                    + listed.name() + ", only " + listed.oci() + ".");
        }
        return listed.git();
    }

    private static boolean isSource(String argument) {
        return argument.startsWith("oci://") || argument.startsWith("git+");
    }

    private static Catalogs.Skill lookUp(CommandSpec spec, AddOptions options, String query)
            throws java.io.IOException {
        CatalogConfig config = CatalogConfig.load(options.catalogs.path());
        if (config.catalogs.isEmpty()) {
            throw new IllegalArgumentException("'" + query + "' is not a source (oci://… or git+…), and"
                    + " no catalogs are configured to look it up in.");
        }
        Catalogs.Listing listing = new Catalogs(new GitCli(GitCli.defaultCacheRoot())).list(config);
        listing.problems().forEach(p -> spec.commandLine().getErr().printf(
                "warning: catalog %s could not be read: %s%n", p.catalog(), p.message()));
        return Catalogs.lookUp(listing, config, query);
    }

    /** `oci://ghcr.io/sunix/skills/making-of` and `git+https://…#skills/doc/making-of` both give `making-of`. */
    private static String inferName(SourceRef ref) {
        String path = ref.path().isEmpty() ? ref.url() : ref.path();
        String last = path.substring(path.lastIndexOf('/') + 1);
        int colon = last.indexOf(':');
        if (colon > 0) {
            last = last.substring(0, colon);
        }
        if (last.isBlank()) {
            throw new IllegalArgumentException("Cannot work out a skill name from " + ref.url()
                    + " — pass --name.");
        }
        return last;
    }

    private static void restore(CommandSpec spec, Path manifestPath, String original) {
        if (original == null) {
            return;
        }
        try {
            if (original.isEmpty()) {
                Files.deleteIfExists(manifestPath);
            } else {
                Files.writeString(manifestPath, original);
            }
        } catch (Exception ignored) {
            spec.commandLine().getErr().println(
                    "warning: could not restore " + manifestPath + " — check it by hand.");
        }
    }
}
