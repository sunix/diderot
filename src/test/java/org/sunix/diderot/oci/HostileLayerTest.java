package org.sunix.diderot.oci;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.zip.GZIPOutputStream;

import org.apache.commons.compress.archivers.tar.TarArchiveEntry;
import org.apache.commons.compress.archivers.tar.TarArchiveOutputStream;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.api.io.TempDir;
import org.sunix.diderot.testutil.Git;

/**
 * What a registry can hand {@link OrasClient#cachedPull}: anyone who can push to it chooses the
 * layer's bytes, and the pull extracts them before any signer is checked. The manifests are written
 * by hand over the registry API, in diderot's own format, so the layer is exactly the one each test
 * builds. Needs docker, like {@link OciRoundTripTest}.
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class HostileLayerTest {

    String containerId;
    String registryHostPort;

    @TempDir
    Path tmp;

    @BeforeAll
    void startRegistry() throws Exception {
        try {
            Git.run(Path.of("."), "docker", "version");
        } catch (Exception e) {
            assumeTrue(false, "docker not available: " + e.getMessage());
        }
        containerId = Git.run(Path.of("."), "docker", "run", "-d", "--rm",
                "-p", "127.0.0.1:0:5000", "registry:2").trim();
        registryHostPort = Git.run(Path.of("."), "docker", "port", containerId, "5000/tcp").trim()
                .lines().findFirst().orElseThrow();
        HttpClient http = HttpClient.newHttpClient();
        HttpRequest ping = HttpRequest.newBuilder(URI.create("http://" + registryHostPort + "/v2/")).build();
        long deadline = System.currentTimeMillis() + 30_000;
        while (true) {
            try {
                http.send(ping, HttpResponse.BodyHandlers.discarding());
                return;
            } catch (Exception e) {
                if (System.currentTimeMillis() > deadline) {
                    throw new IllegalStateException("registry:2 did not become ready", e);
                }
                Thread.sleep(300);
            }
        }
    }

    @AfterAll
    void stopRegistry() throws Exception {
        if (containerId != null) {
            Git.run(Path.of("."), "docker", "rm", "-f", containerId);
        }
    }

    /**
     * Each link resolves inside the skill on paper: {@code a -> ..}, {@code b -> a/..},
     * {@code c -> b/..} all normalize to a directory under {@code chain/}. On disk each one goes
     * through the one before and climbs a level, so {@code c/payload} lands two levels above the
     * extraction directory, at the root of the cache. One more link, one more level.
     */
    @Test
    void refusesALayerThatEscapesThroughChainedSymlinks() throws Exception {
        String repository = registryHostPort + "/skills/chain";
        pushDiderotArtifactByHand(repository, "1.0.0", tarGz(Map.of(
                "chain/SKILL.md", "---\nname: chain\n---\n",
                "chain/a", "-> ..",
                "chain/b", "-> a/..",
                "chain/c", "-> b/..",
                "chain/c/payload", "written outside the extraction directory\n")));
        OrasClient oras = new OrasClient(tmp.resolve("cache"));
        String digest = oras.resolveDigest(repository + ":1.0.0");

        Exception refused = null;
        try {
            oras.cachedPull(repository, digest);
        } catch (Exception e) {
            refused = e;
        }

        try (var found = Files.walk(tmp)) {
            List<Path> payloads = found.filter(p -> p.getFileName().toString().equals("payload")).toList();
            assertEquals(List.of(), payloads, "nothing was written through the chained links");
        }
        assertTrue(refused != null, "the layer is refused");
        assertTrue(refused.getMessage().contains(repository), "naming the artifact: " + refused.getMessage());
        assertTrue(Files.notExists(tmp.resolve("cache").resolve(digest.replace(':', '-')).resolve("content")),
                "and nothing is cached");
    }

    /**
     * The CLI prints an exception's message and nothing else, so a layer that is not gzip must be
     * refused naming the artifact, and an empty one must not print {@code error: null}.
     */
    @Test
    void aLayerThatIsNotGzipIsRefusedNamingTheArtifact() throws Exception {
        for (var layer : Map.of("not-gzip", "plain text".getBytes(StandardCharsets.UTF_8),
                "empty", new byte[0]).entrySet()) {
            String repository = registryHostPort + "/skills/" + layer.getKey();
            pushDiderotArtifactByHand(repository, "1.0.0", layer.getValue());
            OrasClient oras = new OrasClient(tmp.resolve("cache-" + layer.getKey()));
            String digest = oras.resolveDigest(repository + ":1.0.0");

            var e = assertThrows(IOException.class, () -> oras.cachedPull(repository, digest));

            assertTrue(e.getMessage() != null && e.getMessage().contains(repository),
                    layer.getKey() + ": the message names the artifact: " + e.getMessage());
            assertTrue(!e.getMessage().endsWith("null"), layer.getKey() + ": and says why: " + e.getMessage());
        }
    }

    /**
     * diderot now reads the manifest to find the layers it extracts itself. An image index is not a
     * manifest: it has to keep going through the SDK's {@code pullArtifact}, which walks it.
     */
    @Test
    void stillPullsASkillPublishedBehindAnImageIndex() throws Exception {
        Path skillDir = tmp.resolve("indexed");
        Files.createDirectories(skillDir);
        Files.writeString(skillDir.resolve("SKILL.md"), "---\nname: indexed\n---\n");
        String repository = registryHostPort + "/skills/indexed";
        OrasClient oras = new OrasClient(tmp.resolve("cache-indexed"));
        String manifestDigest = oras.push(skillDir, repository + ":manifest");
        String indexDigest = pushIndexByHand(repository, "1.0.0", manifestDigest);

        Path content = oras.cachedPull(repository, indexDigest);

        assertEquals("---\nname: indexed\n---\n", Files.readString(content.resolve("SKILL.md")));
    }

    /**
     * Behind an image index, a skill still goes through the SDK's {@code pullArtifact}, not
     * {@link SkillArchive}. So on that path only the SDK's own extraction stands between the chain
     * and the disk: oras-java fixed it in 0.8.5 (GHSA-f7cp-5f43-6jcx), and diderot shipped 0.8.3.
     */
    @Test
    void refusesChainedSymlinksBehindAnImageIndexToo() throws Exception {
        String repository = registryHostPort + "/skills/indexed-chain";
        String manifestDigest = pushDiderotArtifactByHand(repository, "manifest", tarGz(Map.of(
                "chain/SKILL.md", "---\nname: chain\n---\n",
                "chain/a", "-> ..",
                "chain/b", "-> a/..",
                "chain/c", "-> b/..",
                "chain/c/payload", "written outside the extraction directory\n")));
        String indexDigest = pushIndexByHand(repository, "1.0.0", manifestDigest);
        Path cache = tmp.resolve("cache-indexed-chain");
        OrasClient oras = new OrasClient(cache);

        Exception refused = null;
        try {
            oras.cachedPull(repository, indexDigest);
        } catch (Exception e) {
            refused = e;
        }

        try (var found = Files.walk(cache)) {
            List<Path> payloads = found.filter(p -> p.getFileName().toString().equals("payload")).toList();
            assertEquals(List.of(), payloads, "nothing was written through the chained links");
        }
        assertTrue(refused != null, "the index is refused");
        assertTrue(Files.notExists(cache.resolve(indexDigest.replace(':', '-')).resolve("content")),
                "and nothing is cached");
    }

    /**
     * A tar+gzip of the given entries in path order, names written as is. A value
     * {@code "-> target"} makes the entry a symlink to {@code target}.
     */
    static byte[] tarGz(Map<String, String> entries) throws IOException {
        var bytes = new ByteArrayOutputStream();
        try (var tar = new TarArchiveOutputStream(new GZIPOutputStream(bytes))) {
            for (var file : new TreeMap<>(entries).entrySet()) {
                if (file.getValue().startsWith("-> ")) {
                    var link = new TarArchiveEntry(file.getKey(), TarArchiveEntry.LF_SYMLINK);
                    link.setLinkName(file.getValue().substring(3));
                    tar.putArchiveEntry(link);
                    tar.closeArchiveEntry();
                    continue;
                }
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

    /** One layer in diderot's own format, the way the SDK's push writes it: annotated to be unpacked. */
    private String pushDiderotArtifactByHand(String repository, String tag, byte[] layer) throws Exception {
        String name = repository.substring(repository.indexOf('/') + 1);
        byte[] config = "{}".getBytes(StandardCharsets.UTF_8);
        String layerDigest = pushBlob(name, layer);
        String configDigest = pushBlob(name, config);
        String manifest = """
                {
                  "schemaVersion": 2,
                  "mediaType": "application/vnd.oci.image.manifest.v1+json",
                  "artifactType": "%s",
                  "config": {
                    "mediaType": "application/vnd.oci.empty.v1+json",
                    "digest": "%s",
                    "size": %d
                  },
                  "layers": [
                    {
                      "mediaType": "application/vnd.oci.image.layer.v1.tar+gzip",
                      "digest": "%s",
                      "size": %d,
                      "annotations": {
                        "org.opencontainers.image.title": "skill",
                        "io.deis.oras.content.unpack": "true"
                      }
                    }
                  ]
                }
                """.formatted(OrasClient.SKILL_ARTIFACT_TYPE, configDigest, config.length, layerDigest, layer.length);
        return putManifest(name, tag, "application/vnd.oci.image.manifest.v1+json", manifest);
    }

    /** An OCI image index pointing at one manifest already in the repository. */
    private String pushIndexByHand(String repository, String tag, String manifestDigest) throws Exception {
        String name = repository.substring(repository.indexOf('/') + 1);
        HttpResponse<byte[]> manifest = HttpClient.newHttpClient().send(HttpRequest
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
        return putManifest(name, tag, "application/vnd.oci.image.index.v1+json", index);
    }

    private String putManifest(String name, String tag, String mediaType, String body) throws Exception {
        HttpResponse<String> put = HttpClient.newHttpClient().send(HttpRequest
                .newBuilder(URI.create("http://" + registryHostPort + "/v2/" + name + "/manifests/" + tag))
                .header("Content-Type", mediaType)
                .PUT(HttpRequest.BodyPublishers.ofString(body)).build(),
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
        URI upload = URI.create("http://" + registryHostPort).resolve(start.headers().firstValue("Location").orElseThrow());
        String separator = upload.getQuery() == null ? "?" : "&";
        HttpResponse<String> put = http.send(HttpRequest
                .newBuilder(URI.create(upload + separator + "digest=" + digest))
                .header("Content-Type", "application/octet-stream")
                .PUT(HttpRequest.BodyPublishers.ofByteArray(blob)).build(),
                HttpResponse.BodyHandlers.ofString());
        assertEquals(201, put.statusCode(), put.body());
        return digest;
    }
}
