package org.sunix.diderot.oci;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.zip.GZIPInputStream;

import org.sunix.diderot.core.GitTreeHasher;

import land.oras.Annotations;
import land.oras.ArtifactType;
import land.oras.ContainerRef;
import land.oras.Layer;
import land.oras.Manifest;
import land.oras.Registry;
import land.oras.Tags;
import land.oras.utils.Const;
import land.oras.utils.SupportedAlgorithm;

/**
 * The OCI counterpart of GitCli: the only class that talks to container registries, built on the
 * ORAS Java SDK. Skills are pushed as OCI artifacts (one tar+gzip layer, auto-unpacked on pull) and
 * pulled into a local content cache keyed by manifest digest — a digest-addressed directory can
 * never go stale.
 */
public class OrasClient {

    /** The artifactType identifying a diderot skill in a registry. */
    public static final String SKILL_ARTIFACT_TYPE = "application/vnd.diderot.skill.v1";

    /** The artifactType {@code skills-oci push} writes. */
    public static final String AGENT_SKILLS_ARTIFACT_TYPE = "application/vnd.agentskills.skill.v1";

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
     * <p>An artifact without a {@code SKILL.md} is never cached, and a cached slot without one is
     * pulled again: a digest-addressed slot would otherwise serve it on every later run.
     *
     * @throws NotASkillException when the artifact holds no {@code SKILL.md}
     */
    public Path cachedPull(String repository, String digest) throws IOException {
        Path slot = cacheRoot.resolve(digest.replace(':', '-'));
        Path content = slot.resolve("content");
        if (Files.isDirectory(content) && !holdsSkill(content)) {
            // diderot 0.9.0 and earlier cached Agent Skills artifacts as their unextracted tarball
            deleteRecursively(content);
        }
        if (!Files.isDirectory(content)) {
            Path pulling = slot.resolve("pulling");
            deleteRecursively(pulling);
            Files.createDirectories(pulling);
            String ref = repository + "@" + digest;
            Registry registry = registryFor(ref);
            ContainerRef containerRef = ContainerRef.parse(ref);
            try {
                List<Layer> layers = skillLayers(registry, containerRef);
                if (layers == null) {
                    registry.pullArtifact(containerRef, pulling, true);
                } else {
                    for (Layer layer : layers) {
                        extractLayer(registry, containerRef, layer, pulling);
                    }
                }
                if (!holdsSkill(pulling)) {
                    throw new NotASkillException("no SKILL.md in " + ref);
                }
                Files.move(pulling, content, StandardCopyOption.ATOMIC_MOVE);
            } catch (IOException | RuntimeException e) {
                // a refused pull may have written up to the size limit: don't keep it until the next pull
                try {
                    deleteRecursively(pulling);
                } catch (IOException cleanup) {
                    e.addSuppressed(cleanup);
                }
                throw e;
            }
        }
        return contentRoot(content);
    }

    private static boolean holdsSkill(Path pulled) throws IOException {
        return Files.isRegularFile(contentRoot(pulled).resolve("SKILL.md"));
    }

    public static final class NotASkillException extends IOException {
        NotASkillException(String message) {
            super(message);
        }
    }

    /**
     * The layers of a skill, which diderot extracts itself, or {@code null} for anything else, which
     * goes through the SDK's {@code pullArtifact} as before. That includes an image index, which
     * {@code getManifest} would refuse while {@code pullArtifact} walks it.
     *
     * <p>Two formats are skills: diderot's own, whose layers carry the SDK's unpack annotation, and
     * the Agent Skills format {@code skills-oci push} writes, whose one content layer doesn't. The
     * SDK would store that layer as a file, so it is extracted here too.
     *
     * <p>Extracting here rather than in the SDK is about whose tarball this is: anyone who can push
     * to the registry, and it is extracted before any signer is checked. The SDK's {@code untar}
     * checks entry names, and chained symlinks get past that (see {@link SkillArchive}).
     */
    private static List<Layer> skillLayers(Registry registry, ContainerRef ref) throws IOException {
        String mediaType = registry.getDescriptor(ref).getMediaType();
        if (Const.DEFAULT_INDEX_MEDIA_TYPE.equals(mediaType) || Const.DOCKER_INDEX_MEDIA_TYPE.equals(mediaType)) {
            return null;
        }
        Manifest manifest = registry.getManifest(ref);
        List<Layer> all = manifest.getLayers() == null ? List.of() : manifest.getLayers();
        if (AGENT_SKILLS_ARTIFACT_TYPE.equals(manifest.getArtifactTypeAsString())) {
            List<Layer> content = all.stream()
                    .filter(layer -> AGENT_SKILLS_CONTENT_MEDIA_TYPE.equals(layer.getMediaType()))
                    .toList();
            if (content.size() != 1) {
                throw new IOException("Expected one " + AGENT_SKILLS_CONTENT_MEDIA_TYPE + " layer in " + ref
                        + ", found " + content.size());
            }
            return content;
        }
        if (!SKILL_ARTIFACT_TYPE.equals(manifest.getArtifactTypeAsString())) {
            return null;
        }
        List<Layer> unpacked = all.stream()
                .filter(layer -> layer.getAnnotations() != null
                        && "true".equals(layer.getAnnotations().get(Const.ANNOTATION_ORAS_UNPACK)))
                .toList();
        for (Layer layer : unpacked) {
            if (!layer.getMediaType().endsWith("tar+gzip")) {
                throw new IOException("Unsupported layer " + layer.getMediaType() + " in " + ref);
            }
        }
        return unpacked.isEmpty() ? null : unpacked;
    }

    /** Fetches one tar+gzip layer, checks it against its digest, and extracts it with {@link SkillArchive}. */
    private static void extractLayer(Registry registry, ContainerRef ref, Layer layer, Path dest) throws IOException {
        String digest = layer.getDigest();
        Path blob = Files.createTempFile(dest.getParent(), "layer-", ".tar.gz");
        try {
            registry.fetchBlob(ref.withDigest(digest), blob);
            String actual = SupportedAlgorithm.fromDigest(digest).digest(blob);
            if (!digest.equals(actual)) {
                throw new IOException("Layer digest mismatch in " + ref + ": expected " + digest
                        + ", got " + actual);
            }
            // Two resources: if GZIPInputStream rejects the header, the file stream is still closed.
            try (InputStream raw = Files.newInputStream(blob); InputStream tar = new GZIPInputStream(raw)) {
                SkillArchive.extract(tar, dest);
            } catch (IOException e) {
                String why = e.getMessage() != null ? e.getMessage()
                        : "not a readable tar+gzip layer (" + e.getClass().getSimpleName() + ")";
                throw new IOException("Refusing the content of " + ref + ": " + why, e);
            }
        } finally {
            Files.deleteIfExists(blob);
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
