package org.sunix.diderot.commands;

import java.io.PrintWriter;
import java.nio.file.Path;
import java.util.concurrent.Callable;

import org.sunix.diderot.core.CatalogConfig;

import picocli.CommandLine.Command;
import picocli.CommandLine.Mixin;
import picocli.CommandLine.Model.CommandSpec;
import picocli.CommandLine.Option;
import picocli.CommandLine.Parameters;
import picocli.CommandLine.Spec;

@Command(name = "catalog", mixinStandardHelpOptions = true,
        description = "Manage the catalogs `search` and `add <name>` look in. Catalogs are configured "
                + "per user, not per project; sunix/ai-skills is there until you remove it.",
        subcommands = { CatalogCommand.ListCatalogs.class, CatalogCommand.AddCatalog.class,
                CatalogCommand.RemoveCatalog.class })
public class CatalogCommand implements Runnable {

    @Spec
    CommandSpec spec;

    @Override
    public void run() {
        spec.commandLine().usage(spec.commandLine().getOut());
    }

    /** Where the list lives. An option so tests, and anyone keeping several setups, can point elsewhere. */
    public static class ConfigFile {
        @Option(names = "--catalogs-file", paramLabel = "<file>",
                description = "Catalog list to use (default: $XDG_CONFIG_HOME/diderot/catalogs.yaml, "
                        + "or ~/.config/diderot/catalogs.yaml).")
        Path file;

        public Path path() {
            return file != null ? file : CatalogConfig.defaultPath();
        }
    }

    @Command(name = "list", mixinStandardHelpOptions = true, description = "Show the configured catalogs.")
    static class ListCatalogs implements Callable<Integer> {
        @Mixin
        ConfigFile config;
        @Spec
        CommandSpec spec;

        @Override
        public Integer call() {
            PrintWriter out = spec.commandLine().getOut();
            try {
                CatalogConfig catalogs = CatalogConfig.load(config.path());
                if (catalogs.catalogs.isEmpty()) {
                    out.println("no catalogs configured — `diderot catalog add <name> git+<url>` adds one.");
                    return 0;
                }
                int width = Math.max("NAME".length(),
                        catalogs.catalogs.stream().mapToInt(c -> c.name.length()).max().orElse(0));
                out.printf("%-" + width + "s  %s%n", "NAME", "SOURCE");
                catalogs.catalogs.forEach(c -> out.printf("%-" + width + "s  %s%n", c.name, c.source));
                return 0;
            } catch (Exception e) {
                spec.commandLine().getErr().println("error: " + e.getMessage());
                return 1;
            }
        }
    }

    @Command(name = "add", mixinStandardHelpOptions = true, description = "Add a catalog: a git repository holding a diderot-catalog.yaml, the list of skills it offers.")
    static class AddCatalog implements Callable<Integer> {
        @Parameters(index = "0", paramLabel = "<name>", description = "Short name, used as <name>/<skill>.")
        String name;
        @Parameters(index = "1", paramLabel = "<source>", description = "git+<url>[#path-inside-repo].")
        String source;
        @Mixin
        ConfigFile config;
        @Spec
        CommandSpec spec;

        @Override
        public Integer call() {
            try {
                CatalogConfig catalogs = CatalogConfig.load(config.path());
                catalogs.add(name, source);
                catalogs.save(config.path());
                spec.commandLine().getOut().printf("added catalog %s  %s%n", name, source);
                return 0;
            } catch (Exception e) {
                spec.commandLine().getErr().println("error: " + e.getMessage());
                return 1;
            }
        }
    }

    @Command(name = "remove", mixinStandardHelpOptions = true,
            description = "Remove a catalog. Removing the default one is remembered.")
    static class RemoveCatalog implements Callable<Integer> {
        @Parameters(index = "0", paramLabel = "<name>")
        String name;
        @Mixin
        ConfigFile config;
        @Spec
        CommandSpec spec;

        @Override
        public Integer call() {
            try {
                CatalogConfig catalogs = CatalogConfig.load(config.path());
                if (!catalogs.remove(name)) {
                    spec.commandLine().getErr().println("error: no catalog named '" + name
                            + "'. `diderot catalog list` shows the configured ones.");
                    return 1;
                }
                catalogs.save(config.path());
                spec.commandLine().getOut().printf("removed catalog %s%n", name);
                return 0;
            } catch (Exception e) {
                spec.commandLine().getErr().println("error: " + e.getMessage());
                return 1;
            }
        }
    }
}
