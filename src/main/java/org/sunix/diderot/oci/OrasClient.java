package org.sunix.diderot.oci;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.DigestInputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Base64;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.sunix.diderot.core.GitTreeHasher;

import land.oras.Annotations;
import land.oras.ArtifactType;
import land.oras.ContainerRef;
import land.oras.Layer;
import land.oras.Manifest;
import land.oras.Registry;
import land.oras.Tags;

/**
 * The OCI counterpart of GitCli: the only class that talks to container registries, built on the
 * ORAS Java SDK. Skills are pushed as OCI artifacts (one tar+gzip layer, auto-unpacked on pull) and
 * pulled into a local content cache keyed by manifest digest — a digest-addressed directory can
 * never go stale.
 */
public class OrasClient {

    /** The artifactType identifying a diderot skill in a registry. */
    public static final String SKILL_ARTIFACT_TYPE = "application/vnd.diderot.skill.v1";

    /**
     * The artifactType of the Agent Skills OCI format ({@code skills-oci push}). Read-only: diderot
     * pulls these but always pushes its own type.
     */
    public static final String AGENT_SKILLS_ARTIFACT_TYPE = "application/vnd.agentskills.skill.v1";

    /** The single layer of an Agent Skills artifact: the skill directory as a gzipped tarball. */
    static final String AGENT_SKILLS_CONTENT_MEDIA_TYPE = "application/vnd.agentskills.skill.content.v1.tar+gzip";

    /** Manifest annotation carrying the git-tree digest of the pushed directory. */
    public static final String TREE_DIGEST_ANNOTATION = "org.sunix.diderot.tree-digest";

    /**
     * Manifest annotation carrying the sigstore bundle, base64-encoded. The signature travels with
     * the artifact rather than beside it — see {@link #push(Path, String, String)}.
     */
    public static final String SIGNATURE_ANNOTATION = "org.sunix.diderot.signature";

    private final Path cacheRoot;

    public OrasClient(Path cacheRoot) {
        this.cacheRoot = cacheRoot;
    }

    public static Path defaultCacheRoot() {
        String xdg = System.getenv("XDG_CACHE_HOME");
        Path base = xdg != null && !xdg.isBlank() ? Path.of(xdg)
                : Path.of(System.getProperty("user.home"), ".cache");
        return base.resolve("diderot").resolve("oci");
    }

    /** Resolves a tag reference (e.g. {@code ghcr.io/owner/skill:v1}) to its manifest digest. */
    public String resolveDigest(String reference) {
        return registryFor(reference).getDescriptor(ContainerRef.parse(reference)).getDigest();
    }

    /**
     * Every tag the repository advertises, in registry order. The SDK's single-argument
     * {@code getTags} already follows the pagination links and accumulates the pages (with a guard
     * against a registry that keeps pointing at itself), so a long tag list needs no paging here.
     */
    public List<String> listTags(String repository) {
        Tags tags = registryFor(repository).getTags(ContainerRef.parse(repository));
        return tags.tags() == null ? List.of() : List.copyOf(tags.tags());
    }

    /**
     * Ensures the artifact pinned by {@code digest} is present in the local cache and returns the
     * directory holding the skill content. Pulls at most once per digest; cached content is
     * immutable by construction (digest-addressed).
     *
     * <p>An artifact without a {@code SKILL.md} is refused before it reaches the cache: cached under
     * its digest, it would be served from there on every later run until the cache was cleared.
     *
     * @throws NotASkillException when the artifact holds no {@code SKILL.md}
     */
    public Path cachedPull(String repository, String digest) throws IOException {
        Path slot = cacheRoot.resolve(digest.replace(':', '-'));
        Path content = slot.resolve("content");
        if (!Files.isDirectory(content)) {
            Path pulling = slot.resolve("pulling");
            deleteRecursively(pulling);
            Files.createDirectories(pulling);
            String ref = repository + "@" + digest;
            Registry registry = registryFor(ref);
            ContainerRef containerRef = ContainerRef.parse(ref);
            Manifest manifest = registry.getManifest(containerRef);
            if (AGENT_SKILLS_ARTIFACT_TYPE.equals(manifest.getArtifactTypeAsString())) {
                pullAgentSkill(registry, containerRef, manifest, pulling);
            } else {
                registry.pullArtifact(containerRef, pulling, true);
            }
            if (!Files.isRegularFile(contentRoot(pulling).resolve("SKILL.md"))) {
                deleteRecursively(pulling);
                throw new NotASkillException("no SKILL.md in " + ref);
            }
            Files.move(pulling, content, StandardCopyOption.ATOMIC_MOVE);
        }
        return contentRoot(content);
    }

    /** The pulled artifact is not a skill: it carries no {@code SKILL.md}. */
    public static final class NotASkillException extends IOException {
        NotASkillException(String message) {
            super(message);
        }
    }

    /**
     * The ORAS SDK only extracts layers annotated {@code io.deis.oras.content.unpack}, which the
     * Agent Skills format does not set (and the SDK rejects its media type when it is set), so its
     * one tarball is fetched and extracted here instead.
     */
    private static void pullAgentSkill(Registry registry, ContainerRef ref, Manifest manifest, Path dest)
            throws IOException {
        List<Layer> layers = manifest.getLayers() == null ? List.of() : manifest.getLayers().stream()
                .filter(layer -> AGENT_SKILLS_CONTENT_MEDIA_TYPE.equals(layer.getMediaType()))
                .toList();
        if (layers.size() != 1) {
            throw new IOException("Expected one " + AGENT_SKILLS_CONTENT_MEDIA_TYPE + " layer in " + ref
                    + ", found " + layers.size());
        }
        Layer layer = layers.get(0);
        Path blob = Files.createTempFile(dest.getParent(), "layer-", ".tar.gz");
        try {
            registry.fetchBlob(ref.withDigest(layer.getDigest()), blob);
            verifyDigest(blob, layer.getDigest());
            SafeUntar.extractGzip(blob, dest);
        } finally {
            Files.deleteIfExists(blob);
        }
    }

    /** The manifest pins the layer by digest; a blob that does not match it is never extracted. */
    private static void verifyDigest(Path blob, String expected) throws IOException {
        int colon = expected.indexOf(':');
        String algorithm = switch (colon < 0 ? "" : expected.substring(0, colon)) {
            case "sha256" -> "SHA-256";
            case "sha512" -> "SHA-512";
            default -> throw new IOException("Unsupported layer digest: " + expected);
        };
        MessageDigest md;
        try {
            md = MessageDigest.getInstance(algorithm);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
        try (InputStream in = new DigestInputStream(Files.newInputStream(blob), md)) {
            in.transferTo(OutputStream.nullOutputStream());
        }
        String actual = expected.substring(0, colon + 1) + HexFormat.of().formatHex(md.digest());
        if (!actual.equals(expected)) {
            throw new IOException("Layer digest mismatch: expected " + expected + ", got " + actual);
        }
    }

    /**
     * Pushes a skill directory as an OCI artifact and returns the manifest digest. The directory
     * travels as one tar+gzip layer (the SDK sets the unpack annotation); the manifest carries the
     * diderot artifactType and the git-tree digest of the directory for provenance.
     */
    public String push(Path skillDir, String reference) throws IOException {
        return push(skillDir, reference, null);
    }

    /**
     * Pushes a skill directory, carrying {@code bundleJson} with it when one is given.
     *
     * <p>The signature rides <em>inside</em> the artifact, as a manifest annotation, which is only
     * possible because what it attests is the content rather than this manifest — a signature over
     * the manifest digest would change the digest it attests and has to live somewhere else, which
     * is the whole reason the OCI referrers machinery exists. Helm does the same thing with its
     * provenance file, as a layer; an annotation is used here because
     * {@link #cachedPull(String, String)} extracts every layer, and a bundle landing in the skill
     * directory would change the content digest it is attesting.
     */
    public String push(Path skillDir, String reference, String bundleJson) throws IOException {
        Map<String, String> annotations = new LinkedHashMap<>();
        annotations.put(TREE_DIGEST_ANNOTATION, "tree:" + GitTreeHasher.treeSha(skillDir));
        if (bundleJson != null) {
            annotations.put(SIGNATURE_ANNOTATION, Base64.getEncoder()
                    .encodeToString(bundleJson.getBytes(StandardCharsets.UTF_8)));
        }
        Manifest manifest = registryFor(reference).pushArtifact(
                ContainerRef.parse(reference),
                ArtifactType.from(SKILL_ARTIFACT_TYPE),
                Annotations.ofManifest(annotations),
                land.oras.LocalPath.of(skillDir));
        return manifest.getDescriptor().getDigest();
    }

    /**
     * The signature carried by the artifact at {@code digest}, or empty when it carries none.
     * One manifest fetch, no discovery: the bundle is where the artifact is.
     */
    public Optional<String> fetchSignature(String repository, String digest) {
        Manifest manifest = registryFor(repository)
                .getManifest(ContainerRef.parse(repository).withDigest(digest));
        Map<String, String> annotations = manifest.getAnnotations();
        if (annotations == null) {
            return Optional.empty();
        }
        return Optional.ofNullable(annotations.get(SIGNATURE_ANNOTATION))
                .map(encoded -> new String(Base64.getDecoder().decode(encoded), StandardCharsets.UTF_8));
    }

    /**
     * A pulled directory artifact extracts as {@code <dest>/<original-dir-name>/…}; the skill
     * content root is that single child directory. Fall back to the destination itself when the
     * layout differs.
     */
    private static Path contentRoot(Path pulled) throws IOException {
        try (var children = Files.list(pulled)) {
            var entries = children.toList();
            if (entries.size() == 1 && Files.isDirectory(entries.get(0))) {
                return entries.get(0);
            }
        }
        return pulled;
    }

    /** Plain HTTP for local registries (tests, localhost:5000-style); TLS + docker-config auth otherwise. */
    private static Registry registryFor(String reference) {
        String host = reference.split("/", 2)[0];
        if (host.startsWith("localhost") || host.startsWith("127.")) {
            return Registry.builder().insecure().build();
        }
        return Registry.builder().defaults().build();
    }

    private static void deleteRecursively(Path path) throws IOException {
        if (!Files.exists(path, java.nio.file.LinkOption.NOFOLLOW_LINKS)) {
            return;
        }
        try (var walk = Files.walk(path)) {
            for (Path p : walk.sorted(java.util.Comparator.reverseOrder()).toList()) {
                Files.delete(p);
            }
        }
    }
}
