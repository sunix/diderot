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

@Command(name = "add", mixinStandardHelpOptions = true,
        description = "Declare a skill in diderot.yaml and pin it in diderot.lock, without touching "
                + "the constraints already there. Run `diderot install` to put it on disk.")
public class AddCommand implements Callable<Integer> {

    @Parameters(index = "0", paramLabel = "<source>",
            description = "oci://<registry>/<repository>, git+<url>[#path-inside-repo], or a skill from "
                    + "the configured catalogs: <catalog>/<name>, or just <name> when only one catalog "
                    + "has it (see `diderot search`).")
    String source;

    @Mixin
    CatalogCommand.ConfigFile catalogs;

    /**
     * Never automatic: a registry that fails to answer could be a firewall, or somebody keeping the
     * signed source out of reach so that the unsigned one gets used. Only the person running the
     * command can tell which.
     */
    @Option(names = "--git",
            description = "For a skill named from a catalog that gives both: declare its git source "
                    + "instead of its registry one, when the registry cannot be reached (a firewall, "
                    + "for instance). A git source carries no signature.")
    boolean gitOption;

    @Option(names = "--name",
            description = "Skill name. Defaults to the catalog's name for it, or else the last segment "
                    + "of the source.")
    String name;

    @Option(names = "--version",
            description = "Tag, semver range (oci), or branch/tag/commit (git). Defaults to the "
                    + "source's own default: `latest` for a registry, `HEAD` for git.")
    String version;

    @Option(names = { "-C", "--directory" }, defaultValue = ".",
            description = "Project root containing diderot.yaml (default: current directory).")
    Path directory;

    /**
     * Says out loud what already happens, so a script can state its intent. Not declared as
     * picocli's {@code negatable = true}: with a default of true, picocli swaps the two spellings,
     * and {@code --pin-signer} would have turned pinning <em>off</em>. A flag that does the
     * opposite of what it reads is bad anywhere and indefensible on a signature check.
     */
    @Option(names = "--pin-signer",
            description = "Record the signer of a signed skill in diderot.yaml. This is already "
                    + "what happens once you confirm it; the flag is here for scripts that would "
                    + "rather say so.")
    boolean pinSigner;

    @Option(names = { "-y", "--yes" },
            description = "Trust the signer that is printed without being asked. Without a terminal "
                    + "(a coding agent's shell, for instance), adding a signed skill needs this or "
                    + "--no-pin-signer; pass it once a person has read the identity.")
    boolean yesOption;

    @Option(names = "--no-pin-signer",
            description = "Declare the skill without recording its signer, so later resolutions "
                    + "accept whoever signed it. By default you are shown who signed a signed "
                    + "skill and asked to trust them; once trusted, every later resolution has to "
                    + "find that same signer.")
    boolean noPinSigner;

    @Spec
    CommandSpec spec;

    @Override
    public Integer call() {
        PrintWriter out = spec.commandLine().getOut();
        Path root = directory.toAbsolutePath().normalize();
        Path manifestPath = root.resolve("diderot.yaml");
        String original = null;
        Catalogs.Skill listed = null;
        try {
            if (gitOption && isSource(source)) {
                throw new IllegalArgumentException("--git chooses between the sources a catalog gives for"
                        + " a skill; " + source + " is already a source.");
            }
            if (pinSigner && noPinSigner) {
                throw new IllegalArgumentException(
                        "--pin-signer and --no-pin-signer contradict each other.");
            }
            // Anything that is not a source is a name to look up in the catalogs. What gets declared
            // is the source the catalog gives for it, so diderot.yaml never depends on a catalog.
            listed = isSource(source) ? null : lookUp(source);
            String declared = listed == null ? source : chooseSource(listed);
            if (listed != null) {
                out.printf("found %-20s %s%n", listed.qualifiedName(), declared);
            }
            SourceRef ref = SourceRef.parse(declared);
            String skillName = name != null && !name.isBlank() ? name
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
            skill.version = version != null && !version.isBlank()
                    ? version
                    : ref.kind() == SourceRef.Kind.OCI ? "latest" : "HEAD";

            Workspace workspace = new Workspace(root, new GitCli(GitCli.defaultCacheRoot()),
                    new OrasClient(OrasClient.defaultCacheRoot()), out)
                    .confirmingWith(yesOption ? Confirm.alwaysYes() : Confirm.console());

            // Resolve before writing anything: whether this skill carries a signature is part of
            // what the entry should say, and it can only be known once the artifact is in hand.
            // A signed skill's signer is shown and has to be confirmed here (#63); once accepted it
            // is set on `skill`, already verified against the bytes that were just pulled.
            LockedSkill locked = workspace.resolve(skill,
                    noPinSigner ? UnpinnedSigner.IGNORE : UnpinnedSigner.REQUIRE);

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
            out.println("run `diderot install` to put it on disk.");
            return 0;
        } catch (Exception e) {
            restore(manifestPath, original);
            String hint = e instanceof Workspace.RegistryFailure && listed != null && !gitOption
                    && listed.git() != null
                    ? "\nIf the registry is out of reach (a firewall, for instance), the catalog also gives"
                            + " a git source, which carries no signature: `diderot add " + listed.qualifiedName()
                            + " --git`."
                    : "";
            spec.commandLine().getErr().println("error: " + e.getMessage() + hint);
            return 1;
        }
    }

    private String chooseSource(Catalogs.Skill listed) {
        if (!gitOption) {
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

    private Catalogs.Skill lookUp(String query) throws java.io.IOException {
        CatalogConfig config = CatalogConfig.load(catalogs.path());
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

    private void restore(Path manifestPath, String original) {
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
