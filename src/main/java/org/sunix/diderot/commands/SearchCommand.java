package org.sunix.diderot.commands;

import java.io.PrintWriter;
import java.util.List;
import java.util.concurrent.Callable;

import org.sunix.diderot.core.CatalogConfig;
import org.sunix.diderot.core.Catalogs;
import org.sunix.diderot.core.Catalogs.Skill;
import org.sunix.diderot.git.GitCli;

import picocli.CommandLine.Command;
import picocli.CommandLine.Mixin;
import picocli.CommandLine.Model.CommandSpec;
import picocli.CommandLine.Parameters;
import picocli.CommandLine.Spec;

@Command(name = "search", mixinStandardHelpOptions = true,
        description = "Find skills in the configured catalogs by name or description. With no term, "
                + "list every skill they offer. `diderot add <catalog>/<name>` adds one.")
public class SearchCommand implements Callable<Integer> {

    /** One result per line: room for the name, the rest of an 100-column line for the description. */
    private static final int LINE = 100;

    @Parameters(index = "0", arity = "0..1", paramLabel = "<term>",
            description = "Matched, ignoring case, against each skill's name and description.")
    String term;

    @Mixin
    CatalogCommand.ConfigFile config;

    @Spec
    CommandSpec spec;

    @Override
    public Integer call() {
        PrintWriter out = spec.commandLine().getOut();
        PrintWriter err = spec.commandLine().getErr();
        try {
            CatalogConfig catalogs = CatalogConfig.load(config.path());
            if (catalogs.catalogs.isEmpty()) {
                err.println("error: no catalogs configured — `diderot catalog add <name> git+<url>` adds one.");
                return 1;
            }
            Catalogs.Listing listing = new Catalogs(new GitCli(GitCli.defaultCacheRoot())).list(catalogs);
            listing.problems().forEach(p -> err.printf("warning: catalog %s could not be read: %s%n",
                    p.catalog(), p.message()));
            if (listing.problems().size() == catalogs.catalogs.size()) {
                return 1;
            }
            List<Skill> found = Catalogs.search(listing.skills(), term);
            if (found.isEmpty()) {
                out.printf("no skill matches '%s'.%n", term);
                return 0;
            }
            int width = found.stream().mapToInt(s -> s.qualifiedName().length()).max().orElse(0);
            for (Skill skill : found) {
                out.printf("%-" + width + "s  %s%n", skill.qualifiedName(),
                        shorten(skill.description(), LINE - width - 2));
            }
            return 0;
        } catch (Exception e) {
            err.println("error: " + e.getMessage());
            return 1;
        }
    }

    /** One line of at most {@code max} characters, ending in an ellipsis when something was cut. */
    static String shorten(String text, int max) {
        String line = text.replaceAll("\\s+", " ").strip();
        if (line.length() <= max || max < 2) {
            return line;
        }
        return line.substring(0, max - 1).stripTrailing() + "…";
    }
}
