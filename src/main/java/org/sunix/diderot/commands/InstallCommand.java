package org.sunix.diderot.commands;

import java.io.PrintWriter;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.Callable;

import org.sunix.diderot.core.Workspace;
import org.sunix.diderot.git.GitCli;
import org.sunix.diderot.oci.OrasClient;

import picocli.CommandLine.Command;
import picocli.CommandLine.Mixin;
import picocli.CommandLine.Model.CommandSpec;
import picocli.CommandLine.Option;
import picocli.CommandLine.Parameters;
import picocli.CommandLine.Spec;

@Command(name = "install",
        description = { "Install skills exactly as pinned (by content digest) in diderot.lock. Reproducible: no "
                + "resolution happens here. The Helm equivalent is `helm dependency build`.",
                "",
                "Given a <source>, first add it as `diderot add` does (declare it in diderot.yaml, pin it in "
                        + "diderot.lock), then install that one skill. The other skills are left as they are "
                        + "on disk." })
public class InstallCommand implements Callable<Integer> {

    @Parameters(index = "0", arity = "0..1", paramLabel = "<source>",
            description = "A skill to add and install: oci://<registry>/<repository>, "
                    + "git+<url>[#path-inside-repo], <catalog>/<name>, or just <name> (see `diderot add`). "
                    + "Without it, install everything diderot.lock pins.")
    String source;

    @Mixin
    AddOptions addOptions;

    @Option(names = { "-C", "--directory" }, defaultValue = ".",
            description = "Project root containing diderot.lock (default: current directory).")
    Path directory;

    @Option(names = "--target",
            description = "Agent layout(s) to install into (claude, agents). Repeatable. Defaults to the manifest's "
                    + "targets.")
    List<String> targets;

    @Spec
    CommandSpec spec;

    @Override
    public Integer call() {
        PrintWriter out = spec.commandLine().getOut();
        Path root = directory.toAbsolutePath().normalize();
        try {
            String only = null;
            if (source != null) {
                only = AddCommand.add(spec, root, source, addOptions);
            } else if (!addOptions.given().isEmpty()) {
                throw new IllegalArgumentException(addOptions.given()
                        + " only applies with a <source> to add: `diderot install <source> "
                        + addOptions.given() + "`.");
            }
            new Workspace(root, new GitCli(GitCli.defaultCacheRoot()),
                    new OrasClient(OrasClient.defaultCacheRoot()), out)
                    .install(targets, only);
            return 0;
        } catch (Exception e) {
            spec.commandLine().getErr().println("error: " + e.getMessage());
            return 1;
        }
    }
}
