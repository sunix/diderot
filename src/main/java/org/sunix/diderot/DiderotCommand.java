package org.sunix.diderot;

import org.sunix.diderot.commands.AddCommand;
import org.sunix.diderot.commands.CatalogCommand;
import org.sunix.diderot.commands.InstallCommand;
import org.sunix.diderot.commands.RemoveCommand;
import org.sunix.diderot.commands.SearchCommand;
import org.sunix.diderot.commands.ShowCommand;
import org.sunix.diderot.commands.PushCommand;
import org.sunix.diderot.commands.StatusCommand;
import org.sunix.diderot.commands.UpdateCommand;
import io.quarkus.picocli.runtime.annotations.TopCommand;
import picocli.CommandLine.Command;
import picocli.CommandLine.Model.CommandSpec;
import picocli.CommandLine.Spec;

@TopCommand
@Command(name = "diderot", mixinStandardHelpOptions = true, versionProvider = BuildVersionProvider.class,
        description = "Package manager for AI agent skills — Helm-style manifests and lockfiles over git and OCI registry sources.",
        subcommands = { AddCommand.class, RemoveCommand.class, UpdateCommand.class, InstallCommand.class,
                StatusCommand.class, ShowCommand.class, PushCommand.class, CatalogCommand.class,
                SearchCommand.class })
public class DiderotCommand implements Runnable {

    @Spec
    CommandSpec spec;

    @Override
    public void run() {
        // No subcommand given: print usage rather than failing silently.
        spec.commandLine().usage(spec.commandLine().getOut());
    }
}
