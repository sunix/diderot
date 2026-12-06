package org.sunix.diderot.commands;

import picocli.CommandLine.Mixin;
import picocli.CommandLine.Option;

/**
 * What can be said about a skill being declared. Shared by `add` and by `install <source>`, which
 * declares the skill the same way before putting it on disk.
 */
public class AddOptions {

    @Mixin
    CatalogCommand.ConfigFile catalogs;

    /**
     * Declared by hand: picocli's standard help mixin also brings {@code --version}, which clashes
     * with the skill's {@code --version} below, and the command then ends up with no help at all.
     */
    @Option(names = { "-h", "--help" }, usageHelp = true, description = "Show this help message and exit.")
    boolean help;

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

    /** The options given on the command line, so a command can refuse them when they mean nothing. */
    String given() {
        StringBuilder given = new StringBuilder();
        if (catalogs.file != null) given.append(" --catalogs-file");
        if (gitOption) given.append(" --git");
        if (name != null) given.append(" --name");
        if (version != null) given.append(" --version");
        if (pinSigner) given.append(" --pin-signer");
        if (yesOption) given.append(" --yes");
        if (noPinSigner) given.append(" --no-pin-signer");
        return given.toString().trim();
    }
}
