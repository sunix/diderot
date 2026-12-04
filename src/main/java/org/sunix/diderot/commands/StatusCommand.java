package org.sunix.diderot.commands;

import java.io.PrintWriter;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;

import org.sunix.diderot.core.LockFile.LockedSkill;
import org.sunix.diderot.core.Workspace;
import org.sunix.diderot.core.Workspace.SkillStatus;
import org.sunix.diderot.git.GitCli;
import org.sunix.diderot.oci.OrasClient;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;

import picocli.CommandLine.Command;
import picocli.CommandLine.Model.CommandSpec;
import picocli.CommandLine.Option;
import picocli.CommandLine.Spec;

@Command(name = "status", mixinStandardHelpOptions = true,
        description = "Say, for each skill, the version diderot.yaml declares, the one diderot.lock pins and "
                + "the one installed, and which command brings them back in line. Reads only those two "
                + "files and the disk: no network.")
public class StatusCommand implements Callable<Integer> {

    @Option(names = { "-C", "--directory" }, defaultValue = ".",
            description = "Project root containing diderot.lock (default: current directory).")
    Path directory;

    @Option(names = "--target",
            description = "Agent layout(s) to check (claude, agents). Repeatable. Defaults to the manifest's targets.")
    List<String> targets;

    @Option(names = "--json",
            description = "Print the same facts as JSON, with the digest, the resolved commit or manifest "
                    + "and the pinned signer, for scripts and agents. Exit code as without it.")
    boolean json;

    @Spec
    CommandSpec spec;

    @Override
    public Integer call() {
        PrintWriter out = spec.commandLine().getOut();
        try {
            Workspace workspace = new Workspace(directory.toAbsolutePath().normalize(),
                    new GitCli(GitCli.defaultCacheRoot()),
                    new OrasClient(OrasClient.defaultCacheRoot()), out);
            if (!json) {
                return workspace.status(targets) == 0 ? 0 : 1;
            }
            List<SkillStatus> statuses = workspace.inspect(targets);
            out.println(toJson(statuses));
            return statuses.stream().allMatch(SkillStatus::ok) ? 0 : 1;
        } catch (Exception e) {
            spec.commandLine().getErr().println("error: " + e.getMessage());
            return 1;
        }
    }

    /**
     * Built from maps rather than by serializing {@code SkillStatus}: the field names are this
     * command's contract with whoever parses it, so they are spelled out here, and maps need no
     * reflection configuration in the native binary.
     */
    static String toJson(List<SkillStatus> statuses) throws Exception {
        List<Map<String, Object>> skills = new ArrayList<>();
        for (SkillStatus status : statuses) {
            LockedSkill locked = status.locked();
            Map<String, Object> skill = new LinkedHashMap<>();
            skill.put("name", status.name());
            skill.put("state", status.state());
            skill.put("target", status.target());
            skill.put("path", status.path().toString());
            // The three places a version lives, in the order a change travels through them.
            skill.put("declared", status.declaredVersion());
            skill.put("reference", locked == null ? null : status.reference());
            skill.put("release", locked == null ? null : locked.release);
            skill.put("installed", status.installed());
            skill.put("source", locked != null ? locked.source : status.declared().source);
            skill.put("tag", locked == null ? null : locked.tag);
            skill.put("resolved", locked == null ? null : locked.resolved);
            skill.put("digest", locked == null ? null : locked.digest);
            if (locked != null && locked.signer != null) {
                Map<String, Object> signer = new LinkedHashMap<>();
                signer.put("identity", locked.signer.identity);
                signer.put("issuer", locked.signer.issuer);
                skill.put("signer", signer);
            } else {
                skill.put("signer", null);
            }
            skill.put("advice", status.advice());
            skills.add(skill);
        }
        Map<String, Object> root = new LinkedHashMap<>();
        root.put("skills", skills);
        return new ObjectMapper().enable(SerializationFeature.INDENT_OUTPUT).writeValueAsString(root);
    }
}
