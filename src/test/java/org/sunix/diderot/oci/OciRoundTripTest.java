package org.sunix.diderot.oci;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.GZIPOutputStream;

import org.apache.commons.compress.archivers.tar.TarArchiveEntry;
import org.apache.commons.compress.archivers.tar.TarArchiveOutputStream;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.api.io.TempDir;
import org.sunix.diderot.testutil.TestRegistry;
import org.testcontainers.containers.GenericContainer;
import org.sunix.diderot.core.GitTreeHasher;
import org.sunix.diderot.core.LockFile;
import org.sunix.diderot.core.Workspace;
import org.sunix.diderot.git.GitCli;

/**
 * Full OCI cycle against a real registry (registry:2 in a container): push a skill directory,
 * resolve + lock it from a manifest, install it, tamper with it, repair it. Skipped when no
 * container runtime is available.
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class OciRoundTripTest {

    static GenericContainer<?> registry;
    static String registryHostPort;

    @TempDir
    Path tmp;

    @BeforeAll
    void startRegistry() throws Exception {
        registry = TestRegistry.start();
        registryHostPort = TestRegistry.hostPort(registry);
    }

    @AfterAll
    void stopRegistry() throws Exception {
        if (registry != null) {
            registry.stop();
        }
    }

    @Test
    void pushUpdateInstallDriftRepair() throws Exception {
        // The skill to publish.
        Path skillDir = tmp.resolve("making-of");
        Files.createDirectories(skillDir.resolve("templates"));
        Files.writeString(skillDir.resolve("SKILL.md"), "---\nname: making-of\n---\nInstructions.\n");
        Files.writeString(skillDir.resolve("templates/MAKING-OF.md"), "# template\n");
        String sourceTreeDigest = "tree:" + GitTreeHasher.treeSha(skillDir);

        OrasClient oras = new OrasClient(tmp.resolve("oci-cache"));
        String repository = registryHostPort + "/skills/making-of";
        String pushedDigest = oras.push(skillDir, repository + ":v1");
        assertTrue(pushedDigest.startsWith("sha256:"));

        // A consumer project declaring that OCI source.
        Path project = tmp.resolve("project");
        Files.createDirectories(project);
        Files.writeString(project.resolve("diderot.yaml"), """
                skills:
                  - name: making-of
                    source: oci://%s
                    version: v1
                targets: [claude]
                """.formatted(repository));
        StringWriter output = new StringWriter();
        Workspace workspace = new Workspace(project, new GitCli(tmp.resolve("git-cache")),
                oras, new PrintWriter(output, true));

        LockFile lock = workspace.update();
        assertEquals(pushedDigest, lock.skills.get(0).resolved,
                "the lock pins the exact manifest digest the push produced");
        assertEquals(sourceTreeDigest, lock.skills.get(0).digest,
                "the locked content digest equals the source directory's tree hash: "
                        + "what was pushed is byte-for-byte what got locked");

        workspace.install(null);
        Path installed = project.resolve(".claude/skills/making-of");
        assertTrue(Files.isRegularFile(installed.resolve("SKILL.md")));
        assertTrue(Files.isRegularFile(installed.resolve("templates/MAKING-OF.md")));
        assertEquals(0, workspace.status(null));

        Files.writeString(installed.resolve("SKILL.md"), "tampered\n");
        assertEquals(1, workspace.status(null), "drift in an OCI-sourced skill is detected");
        workspace.install(null);
        assertEquals(0, workspace.status(null), "reinstall from the digest-pinned cache repairs it");
    }

    @Test
    void updateRefusesAnArtifactWithoutSkillMd() throws Exception {
        Path notASkill = tmp.resolve("not-a-skill");
        Files.createDirectories(notASkill);
        Files.writeString(notASkill.resolve("README.md"), "no SKILL.md here\n");
        OrasClient oras = new OrasClient(tmp.resolve("oci-cache-2"));
        String repository = registryHostPort + "/skills/not-a-skill";
        oras.push(notASkill, repository + ":v1");

        Path project = tmp.resolve("project-2");
        Files.createDirectories(project);
        Files.writeString(project.resolve("diderot.yaml"), """
                skills:
                  - name: not-a-skill
                    source: oci://%s
                    version: v1
                """.formatted(repository));
        Workspace workspace = new Workspace(project, new GitCli(tmp.resolve("git-cache-2")),
                oras, new PrintWriter(new StringWriter(), true));

        var e = org.junit.jupiter.api.Assertions.assertThrows(Exception.class, workspace::update);
        assertTrue(e.getMessage().contains("SKILL.md"));
        try (var slots = Files.list(tmp.resolve("oci-cache-2"))) {
            assertTrue(slots.noneMatch(slot -> Files.exists(slot.resolve("content"))),
                    "an artifact refused for having no SKILL.md is not cached, "
                            + "or every later run would be served the same refusal");
        }
    }

    /**
     * The Agent Skills OCI format ({@code skills-oci push}): its one tarball carries no unpack
     * annotation, so the ORAS SDK alone would store it as a {@code .tar.gz} file. The manifest is
     * written by hand over the registry API so nothing diderot pushes can make this pass by accident.
     */
    @Test
    void pullsASkillPublishedInTheAgentSkillsFormat() throws Exception {
        Path skillDir = tmp.resolve("agent-skill-src/my-skill");
        Files.createDirectories(skillDir.resolve("scripts"));
        Files.writeString(skillDir.resolve("SKILL.md"), "---\nname: my-skill\n---\nFrom skills-oci.\n");
        Files.writeString(skillDir.resolve("scripts/run.sh"), "echo hi\n");
        String sourceTreeDigest = "tree:" + GitTreeHasher.treeSha(skillDir);

        String repository = registryHostPort + "/skills/my-skill";
        String pushedDigest = pushAgentSkillsArtifact(repository, "1.0.0", tarGz(skillDir));

        Path project = tmp.resolve("project-agentskills");
        Files.createDirectories(project);
        Files.writeString(project.resolve("diderot.yaml"), """
                skills:
                  - name: my-skill
                    source: oci://%s
                    version: 1.0.0
                targets: [claude]
                """.formatted(repository));
        // The slot diderot 0.9.0 cached for this artifact, holding the unextracted tarball
        Path staleSlot = tmp.resolve("oci-cache-as").resolve(pushedDigest.replace(':', '-'))
                .resolve("content");
        Files.createDirectories(staleSlot);
        Files.write(staleSlot.resolve("my-skill.tar.gz"), tarGz(skillDir));

        Workspace workspace = new Workspace(project, new GitCli(tmp.resolve("git-cache-as")),
                new OrasClient(tmp.resolve("oci-cache-as")), new PrintWriter(new StringWriter(), true));

        LockFile lock = workspace.update();
        assertEquals(pushedDigest, lock.skills.get(0).resolved);
        assertEquals(sourceTreeDigest, lock.skills.get(0).digest,
                "the locked content is the published directory, not the tarball an older diderot cached");

        workspace.install(null);
        Path installed = project.resolve(".claude/skills/my-skill");
        assertEquals("---\nname: my-skill\n---\nFrom skills-oci.\n",
                Files.readString(installed.resolve("SKILL.md")));
        assertTrue(Files.isRegularFile(installed.resolve("scripts/run.sh")));
        assertEquals(0, workspace.status(null));
    }

    /**
     * The SDK's {@code uncompressuntar} decompresses into a {@code oras*.tar} temp file it never
     * deletes: one left behind in the temp directory per pull, for as long as the machine lives.
     * diderot now downloads the layer as {@code layer-*.tar.gz} next to the content it extracts, so
     * the cache slot is where a leak would show: after a pull it holds {@code content} and nothing
     * else.
     */
    @Test
    void pullingAnAgentSkillLeavesNothingInTheTempDirectory() throws Exception {
        Path skillDir = tmp.resolve("no-leak-src/no-leak");
        Files.createDirectories(skillDir);
        Files.writeString(skillDir.resolve("SKILL.md"), "---\nname: no-leak\n---\n");
        String repository = registryHostPort + "/skills/no-leak";
        pushAgentSkillsArtifact(repository, "1.0.0", tarGz(skillDir));
        Path cache = tmp.resolve("oci-cache-no-leak");
        OrasClient oras = new OrasClient(cache);
        String digest = oras.resolveDigest(repository + ":1.0.0");

        List<String> before = orasTempTars();
        oras.cachedPull(repository, digest);

        List<String> leftBehind = orasTempTars().stream().filter(n -> !before.contains(n)).toList();
        assertEquals(List.of(), leftBehind, "a pull leaves no decompressed tar in java.io.tmpdir");
        try (var slot = Files.list(cache.resolve(digest.replace(':', '-')))) {
            assertEquals(List.of("content"), slot.map(p -> p.getFileName().toString()).toList(),
                    "the downloaded layer is gone from the cache slot");
        }
    }

    /**
     * Someone else's tarball is extracted, so an entry climbing out of the skill directory must be
     * refused, with the reason in the message: the CLI prints the message and nothing else.
     */
    @Test
    void refusesAnAgentSkillsTarballThatEscapesItsDirectory() throws Exception {
        String repository = registryHostPort + "/skills/escape";
        pushAgentSkillsArtifact(repository, "1.0.0", tarGz(Map.of(
                "escape/SKILL.md", "---\nname: escape\n---\n",
                "escape/../../escaped.txt", "written outside the cache slot\n")));
        Path cache = tmp.resolve("oci-cache-escape");
        OrasClient oras = new OrasClient(cache);
        String digest = oras.resolveDigest(repository + ":1.0.0");

        var e = org.junit.jupiter.api.Assertions.assertThrows(Exception.class,
                () -> oras.cachedPull(repository, digest));

        assertTrue(e.getMessage().contains("outside"), "the refusal says why: " + e.getMessage());
        assertTrue(e.getMessage().contains(repository), "and names the artifact: " + e.getMessage());
        try (var found = Files.walk(tmp)) {
            assertTrue(found.noneMatch(p -> p.getFileName().toString().equals("escaped.txt")),
                    "nothing was written outside the skill directory");
        }
        assertTrue(Files.notExists(cache.resolve(digest.replace(':', '-')).resolve("content")),
                "and nothing was cached");
    }

    /**
     * Copilot's first case on #90, in the Agent Skills format: {@code a -> ..}, {@code b -> a/..},
     * then {@code b/payload}. Each name stays inside, but on disk {@code b} goes through {@code a}
     * and {@code payload} lands above the extraction directory. Since #94 both formats are extracted
     * by {@link SkillArchive}, which follows the links the way the filesystem will.
     */
    @Test
    void refusesAnAgentSkillsTarballWritingThroughChainedSymlinks() throws Exception {
        var bytes = new ByteArrayOutputStream();
        try (var tar = new TarArchiveOutputStream(new GZIPOutputStream(bytes))) {
            byte[] skill = "---\nname: chain\n---\n".getBytes(StandardCharsets.UTF_8);
            var skillMd = new TarArchiveEntry("chain/SKILL.md");
            skillMd.setSize(skill.length);
            tar.putArchiveEntry(skillMd);
            tar.write(skill);
            tar.closeArchiveEntry();
            for (String[] link : new String[][] {{"chain/a", ".."}, {"chain/b", "a/.."}}) {
                var entry = new TarArchiveEntry(link[0], TarArchiveEntry.LF_SYMLINK);
                entry.setLinkName(link[1]);
                tar.putArchiveEntry(entry);
                tar.closeArchiveEntry();
            }
            byte[] payload = "written through two links\n".getBytes(StandardCharsets.UTF_8);
            var entry = new TarArchiveEntry("chain/b/payload");
            entry.setSize(payload.length);
            tar.putArchiveEntry(entry);
            tar.write(payload);
            tar.closeArchiveEntry();
        }
        String repository = registryHostPort + "/skills/chain";
        pushAgentSkillsArtifact(repository, "1.0.0", bytes.toByteArray());
        Path cache = tmp.resolve("oci-cache-chain");
        OrasClient oras = new OrasClient(cache);
        String digest = oras.resolveDigest(repository + ":1.0.0");

        var e = org.junit.jupiter.api.Assertions.assertThrows(Exception.class,
                () -> oras.cachedPull(repository, digest));

        assertTrue(e.getMessage().contains("symlink"), "the refusal says why: " + e.getMessage());
        try (var found = Files.walk(cache)) {
            assertTrue(found.noneMatch(p -> p.getFileName().toString().equals("payload")),
                    "nothing was written through the links");
        }
    }

    /**
     * A known limit, not a feature: an index is handed to the SDK's {@code pullArtifact}, which
     * stores the spec's layer as a file because it carries no unpack annotation. The pull must end
     * in the same refusal as any artifact without a {@code SKILL.md}, and cache nothing.
     */
    @Test
    void anAgentSkillBehindAnImageIndexIsRefusedAsNotASkill() throws Exception {
        Path skillDir = tmp.resolve("indexed-as-src/indexed-as");
        Files.createDirectories(skillDir);
        Files.writeString(skillDir.resolve("SKILL.md"), "---\nname: indexed-as\n---\n");
        String repository = registryHostPort + "/skills/indexed-as";
        String manifestDigest = pushAgentSkillsArtifact(repository, "manifest", tarGz(skillDir));
        String indexDigest = pushIndexByHand(repository, "1.0.0", manifestDigest);
        Path cache = tmp.resolve("oci-cache-indexed-as");
        OrasClient oras = new OrasClient(cache);

        var e = org.junit.jupiter.api.Assertions.assertThrows(OrasClient.NotASkillException.class,
                () -> oras.cachedPull(repository, indexDigest));

        assertTrue(e.getMessage().contains("no SKILL.md"), e.getMessage());
        assertTrue(Files.notExists(cache.resolve(indexDigest.replace(':', '-')).resolve("content")),
                "nothing was cached");
    }

    /**
     * #109: a layer can be tiny and announce an entry bigger than any skill. The pull is refused
     * with the artifact's name and the limit, and the cache slot is left empty, the half-extracted
     * {@code pulling} folder included.
     */
    @Test
    void refusesALayerThatWouldExpandPastTheSizeLimitAndLeavesTheSlotEmpty() throws Exception {
        var entry = new TarArchiveEntry("bomb/SKILL.md");
        entry.setSize(SkillArchive.MAX_BYTES + 1);
        byte[] header = new byte[512];
        entry.writeEntryHeader(header);
        var gz = new ByteArrayOutputStream();
        try (var out = new GZIPOutputStream(gz)) {
            out.write(header);
        }
        String repository = registryHostPort + "/skills/bomb";
        pushAgentSkillsArtifact(repository, "1.0.0", gz.toByteArray());
        Path cache = tmp.resolve("oci-cache-bomb");
        OrasClient oras = new OrasClient(cache);
        String digest = oras.resolveDigest(repository + ":1.0.0");

        var e = org.junit.jupiter.api.Assertions.assertThrows(IOException.class,
                () -> oras.cachedPull(repository, digest));

        assertTrue(e.getMessage().contains(repository) && e.getMessage().contains("256 MiB"), e.getMessage());
        try (var slot = Files.list(cache.resolve(digest.replace(':', '-')))) {
            assertEquals(List.of(), slot.map(p -> p.getFileName().toString()).toList(),
                    "a refused pull leaves nothing in the cache slot");
        }
    }

    /**
     * Copilot's second case on #90: a skill reached through an image index. {@code pullArtifact}
     * walks an index, {@code getManifest} refuses one, so reading the manifest first must not cost
     * that path.
     */
    @Test
    void pullsASkillPublishedBehindAnImageIndex() throws Exception {
        Path skillDir = tmp.resolve("indexed");
        Files.createDirectories(skillDir);
        Files.writeString(skillDir.resolve("SKILL.md"), "---\nname: indexed\n---\n");
        String repository = registryHostPort + "/skills/indexed";
        OrasClient oras = new OrasClient(tmp.resolve("oci-cache-indexed"));
        String manifestDigest = oras.push(skillDir, repository + ":manifest");
        String indexDigest = pushIndexByHand(repository, "1.0.0", manifestDigest);

        Path content = oras.cachedPull(repository, indexDigest);

        assertEquals("---\nname: indexed\n---\n", Files.readString(content.resolve("SKILL.md")));
    }

    /**
     * Copilot's third case: a layer that isn't gzip. The CLI prints the message alone, so it has to
     * name the artifact, and an empty layer must not print {@code error: null}.
     */
    @Test
    void aLayerThatIsNotGzipIsRefusedNamingTheArtifact() throws Exception {
        for (var layer : Map.of("not-gzip", "plain text".getBytes(StandardCharsets.UTF_8),
                "empty", new byte[0]).entrySet()) {
            String repository = registryHostPort + "/skills/" + layer.getKey();
            pushAgentSkillsArtifact(repository, "1.0.0", layer.getValue());
            OrasClient oras = new OrasClient(tmp.resolve("oci-cache-" + layer.getKey()));
            String digest = oras.resolveDigest(repository + ":1.0.0");

            var e = org.junit.jupiter.api.Assertions.assertThrows(IOException.class,
                    () -> oras.cachedPull(repository, digest));

            assertTrue(e.getMessage() != null && e.getMessage().contains(repository),
                    layer.getKey() + ": the message names the artifact: " + e.getMessage());
            assertTrue(!e.getMessage().endsWith("null"), layer.getKey() + ": and says why: " + e.getMessage());
        }
    }

    private static List<String> orasTempTars() throws Exception {
        try (var files = Files.list(Path.of(System.getProperty("java.io.tmpdir")))) {
            return files.map(p -> p.getFileName().toString())
                    .filter(n -> n.startsWith("oras") && n.endsWith(".tar"))
                    .sorted().toList();
        }
    }

    /** A tar+gzip of the given entries, names written as is: the way to build a hostile archive. */
    private static byte[] tarGz(Map<String, String> entries) throws Exception {
        var bytes = new ByteArrayOutputStream();
        try (var tar = new TarArchiveOutputStream(new GZIPOutputStream(bytes))) {
            for (var file : new java.util.TreeMap<>(entries).entrySet()) {
                byte[] data = file.getValue().getBytes(StandardCharsets.UTF_8);
                var entry = new TarArchiveEntry(file.getKey());
                entry.setSize(data.length);
                tar.putArchiveEntry(entry);
                tar.write(data);
                tar.closeArchiveEntry();
            }
        }
        return bytes.toByteArray();
    }

    private static byte[] tarGz(Path dir) throws Exception {
        var bytes = new ByteArrayOutputStream();
        try (var tar = new TarArchiveOutputStream(new GZIPOutputStream(bytes));
                var walk = Files.walk(dir)) {
            for (Path p : walk.sorted().toList()) {
                String name = dir.getParent().relativize(p).toString().replace('\\', '/');
                var entry = new TarArchiveEntry(p.toFile(), Files.isDirectory(p) ? name + "/" : name);
                tar.putArchiveEntry(entry);
                if (Files.isRegularFile(p)) {
                    Files.copy(p, tar);
                }
                tar.closeArchiveEntry();
            }
        }
        return bytes.toByteArray();
    }

    private String pushAgentSkillsArtifact(String repository, String tag, byte[] layer) throws Exception {
        String name = repository.substring(repository.indexOf('/') + 1);
        byte[] config = "{}".getBytes(StandardCharsets.UTF_8);
        String layerDigest = pushBlob(name, layer);
        String configDigest = pushBlob(name, config);
        String manifest = """
                {
                  "schemaVersion": 2,
                  "mediaType": "application/vnd.oci.image.manifest.v1+json",
                  "artifactType": "application/vnd.agentskills.skill.v1",
                  "config": {
                    "mediaType": "application/vnd.agentskills.skill.config.v1+json",
                    "digest": "%s",
                    "size": %d
                  },
                  "layers": [
                    {
                      "mediaType": "application/vnd.agentskills.skill.content.v1.tar+gzip",
                      "digest": "%s",
                      "size": %d,
                      "annotations": {
                        "org.opencontainers.image.title": "my-skill.tar.gz"
                      }
                    }
                  ]
                }
                """.formatted(configDigest, config.length, layerDigest, layer.length);
        HttpResponse<String> put = HttpClient.newHttpClient().send(HttpRequest
                .newBuilder(URI.create("http://" + registryHostPort + "/v2/" + name + "/manifests/" + tag))
                .header("Content-Type", "application/vnd.oci.image.manifest.v1+json")
                .PUT(HttpRequest.BodyPublishers.ofString(manifest)).build(),
                HttpResponse.BodyHandlers.ofString());
        assertEquals(201, put.statusCode(), put.body());
        return put.headers().firstValue("Docker-Content-Digest").orElseThrow();
    }

    /** An OCI image index pointing at one manifest already in the repository. */
    private String pushIndexByHand(String repository, String tag, String manifestDigest) throws Exception {
        String name = repository.substring(repository.indexOf('/') + 1);
        HttpClient http = HttpClient.newHttpClient();
        HttpResponse<byte[]> manifest = http.send(HttpRequest
                .newBuilder(URI.create("http://" + registryHostPort + "/v2/" + name + "/manifests/" + manifestDigest))
                .header("Accept", "application/vnd.oci.image.manifest.v1+json").build(),
                HttpResponse.BodyHandlers.ofByteArray());
        assertEquals(200, manifest.statusCode());
        String index = """
                {
                  "schemaVersion": 2,
                  "mediaType": "application/vnd.oci.image.index.v1+json",
                  "manifests": [
                    { "mediaType": "application/vnd.oci.image.manifest.v1+json", "digest": "%s", "size": %d }
                  ]
                }
                """.formatted(manifestDigest, manifest.body().length);
        HttpResponse<String> put = http.send(HttpRequest
                .newBuilder(URI.create("http://" + registryHostPort + "/v2/" + name + "/manifests/" + tag))
                .header("Content-Type", "application/vnd.oci.image.index.v1+json")
                .PUT(HttpRequest.BodyPublishers.ofString(index)).build(),
                HttpResponse.BodyHandlers.ofString());
        assertEquals(201, put.statusCode(), put.body());
        return put.headers().firstValue("Docker-Content-Digest").orElseThrow();
    }

    private String pushBlob(String name, byte[] blob) throws Exception {
        String digest = "sha256:" + HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(blob));
        HttpClient http = HttpClient.newHttpClient();
        HttpResponse<Void> start = http.send(HttpRequest
                .newBuilder(URI.create("http://" + registryHostPort + "/v2/" + name + "/blobs/uploads/"))
                .POST(HttpRequest.BodyPublishers.noBody()).build(),
                HttpResponse.BodyHandlers.discarding());
        assertEquals(202, start.statusCode());
        String location = start.headers().firstValue("Location").orElseThrow();
        URI upload = URI.create("http://" + registryHostPort).resolve(location);
        String separator = upload.getQuery() == null ? "?" : "&";
        HttpResponse<String> put = http.send(HttpRequest
                .newBuilder(URI.create(upload + separator + "digest=" + digest))
                .header("Content-Type", "application/octet-stream")
                .PUT(HttpRequest.BodyPublishers.ofByteArray(blob)).build(),
                HttpResponse.BodyHandlers.ofString());
        assertEquals(201, put.statusCode(), put.body());
        return digest;
    }

    /**
     * Ranges against a real registry. Every release carries different content, so the assertions
     * prove the right *release* was installed and not merely that some digest matched - and the
     * expected digest is whatever the push of 1.2.3 returned, never a value written down here.
     */
    @Test
    void aCaretRangeResolvesToTheHighestPublishedRelease() throws Exception {
        OrasClient oras = new OrasClient(tmp.resolve("oci-cache-3"));
        String repository = registryHostPort + "/skills/ranged";
        Map<String, String> pushed = new LinkedHashMap<>();
        for (String version : List.of("1.0.0", "1.1.0", "1.2.3", "2.0.0", "1.3.0-rc.1")) {
            pushed.put(version, publish(oras, repository, version, "Release " + version + ".\n"));
        }
        // The moving tags a registry always carries beside its releases.
        publish(oras, repository, "latest", "Whatever is newest.\n");
        publish(oras, repository, "main", "Whatever is on main.\n");

        Path project = tmp.resolve("project-3");
        Files.createDirectories(project);
        Files.writeString(project.resolve("diderot.yaml"), """
                skills:
                  - name: ranged
                    source: oci://%s
                    version: "^1.0.0"
                targets: [claude]
                """.formatted(repository));
        StringWriter output = new StringWriter();
        Workspace workspace = new Workspace(project, new GitCli(tmp.resolve("git-cache-3")),
                oras, new PrintWriter(output, true));

        LockFile lock = workspace.update();

        assertEquals("1.2.3", lock.skills.get(0).tag,
                "^1.0.0 excludes 2.0.0 as a major bump, 1.3.0-rc.1 as a pre-release, "
                        + "and latest/main as unparseable");
        assertEquals(pushed.get("1.2.3"), lock.skills.get(0).resolved,
                "the lock pins the exact manifest digest that publishing 1.2.3 produced");
        assertTrue(output.toString().contains(":1.2.3@"),
                "update names the tag it chose, since a range makes the answer invisible otherwise");

        workspace.install(null);
        assertEquals("---\nname: ranged\nversion: 1.2.3\n---\nRelease 1.2.3.\n",
                Files.readString(project.resolve(".claude/skills/ranged/SKILL.md")),
                "the content on disk is 1.2.3's, so the range resolved to a release and not just a digest");
        assertEquals(0, workspace.status(null));
    }

    /** A range nothing satisfies must say what the repository does publish, not just fail. */
    @Test
    void anUnsatisfiableRangeListsThePublishedVersions() throws Exception {
        OrasClient oras = new OrasClient(tmp.resolve("oci-cache-4"));
        String repository = registryHostPort + "/skills/narrow";
        publish(oras, repository, "1.0.0", "Release 1.0.0.\n");
        publish(oras, repository, "2.0.0", "Release 2.0.0.\n");
        publish(oras, repository, "latest", "Newest.\n");

        Path project = tmp.resolve("project-4");
        Files.createDirectories(project);
        Files.writeString(project.resolve("diderot.yaml"), """
                skills:
                  - name: narrow
                    source: oci://%s
                    version: "^9.0.0"
                """.formatted(repository));
        Workspace workspace = new Workspace(project, new GitCli(tmp.resolve("git-cache-4")),
                oras, new PrintWriter(new StringWriter(), true));

        var e = org.junit.jupiter.api.Assertions.assertThrows(Exception.class, workspace::update);
        assertTrue(e.getMessage().contains("^9.0.0"), "the range that failed is named: " + e.getMessage());
        assertTrue(e.getMessage().contains("2.0.0") && e.getMessage().contains("1.0.0"),
                "and so is what the repository actually publishes: " + e.getMessage());
    }

    /** A literal tag stays literal: it must not be reinterpreted as a range. */
    @Test
    void latestResolvesTheMovingTagRatherThanTheNewestRelease() throws Exception {
        OrasClient oras = new OrasClient(tmp.resolve("oci-cache-5"));
        String repository = registryHostPort + "/skills/moving";
        publish(oras, repository, "1.0.0", "Release 1.0.0.\n");
        String movingDigest = publish(oras, repository, "latest", "The moving one.\n");
        publish(oras, repository, "2.0.0", "Release 2.0.0.\n");

        Path project = tmp.resolve("project-5");
        Files.createDirectories(project);
        Files.writeString(project.resolve("diderot.yaml"), """
                skills:
                  - name: moving
                    source: oci://%s
                    version: latest
                """.formatted(repository));
        Workspace workspace = new Workspace(project, new GitCli(tmp.resolve("git-cache-5")),
                oras, new PrintWriter(new StringWriter(), true));

        LockFile lock = workspace.update();
        assertEquals(movingDigest, lock.skills.get(0).resolved,
                "`latest` is the tag named latest - not 2.0.0, which is what a range parser "
                        + "reading it as >=0.0.0 would have picked");
    }

    /**
     * `add` with no `--version` has to write the default the *source* uses, not the model's. Writing
     * git's `HEAD` into an oci:// entry resolves fine and reads as the wrong vocabulary.
     */
    @Test
    void addWithNoVersionWritesLatestForARegistrySource() throws Exception {
        OrasClient oras = new OrasClient(tmp.resolve("oci-cache-6"));
        String repository = registryHostPort + "/skills/defaulted";
        publish(oras, repository, "latest", "Whatever is newest.\n");

        Path project = tmp.resolve("project-6");
        Files.createDirectories(project);
        StringWriter errors = new StringWriter();
        int code = new picocli.CommandLine(new org.sunix.diderot.commands.AddCommand())
                .setOut(new PrintWriter(new StringWriter(), true))
                .setErr(new PrintWriter(errors, true))
                .execute("oci://" + repository, "-C", project.toString());

        assertEquals(0, code, errors.toString());
        assertTrue(Files.readString(project.resolve("diderot.yaml")).contains("version: latest"),
                "a registry's moving default is `latest`: "
                        + Files.readString(project.resolve("diderot.yaml")));
    }

    /** Publishes one version of a throwaway skill and returns the manifest digest it produced. */
    private String publish(OrasClient oras, String repository, String tag, String body) throws Exception {
        String skillName = repository.substring(repository.lastIndexOf('/') + 1);
        Path dir = tmp.resolve("src-" + skillName + "-" + tag);
        Files.createDirectories(dir);
        Files.writeString(dir.resolve("SKILL.md"),
                "---\nname: " + skillName + "\nversion: " + tag + "\n---\n" + body);
        return oras.push(dir, repository + ":" + tag);
    }
}
