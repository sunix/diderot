package org.sunix.diderot.oci;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Optional;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.api.io.TempDir;
import org.testcontainers.containers.GenericContainer;
import org.sunix.diderot.core.ContentDigest;
import org.sunix.diderot.testutil.TestSigstore;
import org.sunix.diderot.testutil.TestRegistry;


/**
 * A signature over content, carried by the artifact it belongs to: signed once, published under two
 * tags, and readable back from either — which is what signing the content rather than the manifest
 * buys. Real registry in a container, real signature from the test sigstore; skipped without docker.
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class SignatureTravelsWithTheSkillTest {

    static GenericContainer<?> registry;
    static String registryHostPort;
    static Signing signing;

    @TempDir
    Path tmp;

    @BeforeAll
    void startRegistryAndSigner() throws Exception {
        registry = TestRegistry.start();
        registryHostPort = TestRegistry.hostPort(registry);
        TestSigstore sigstore = TestSigstore.get();
        signing = sigstore.signing();
    }

    @AfterAll
    void stopRegistry() throws Exception {
        if (registry != null) {
            registry.stop();
        }
    }

    @Test
    void oneSignatureCoversTheSameContentUnderEveryTag() throws Exception {
        Path skillDir = skillDirectory("two-tags");
        String repository = registryHostPort + "/skills/two-tags";
        OrasClient oras = new OrasClient(tmp.resolve("cache-two-tags"));

        // Signed once, over the content — then published twice, as a release and as a floating tag.
        String bundle = signing.signDigest(ContentDigest.sha256Of(skillDir));
        String pinnedDigest = oras.push(skillDir, repository + ":1.0.0", bundle);
        Thread.sleep(1100); // the created annotation the SDK stamps has second granularity
        String floatingDigest = oras.push(skillDir, repository + ":latest", bundle);

        assertNotEquals(pinnedDigest, floatingDigest,
                "identical content still produces two manifests, which is issue #21 — the SDK "
                        + "stamps a fresh created timestamp on every push");
        assertEquals(Optional.of(bundle), oras.fetchSignature(repository, pinnedDigest));
        assertEquals(Optional.of(bundle), oras.fetchSignature(repository, floatingDigest),
                "the same signature came back through the other tag: what it attests is the "
                        + "content, which both manifests carry");
    }

    @Test
    void anUnsignedPushCarriesNothing() throws Exception {
        Path skillDir = skillDirectory("unsigned");
        String repository = registryHostPort + "/skills/unsigned";
        OrasClient oras = new OrasClient(tmp.resolve("cache-unsigned"));

        String digest = oras.push(skillDir, repository + ":v1");

        assertEquals(Optional.empty(), oras.fetchSignature(repository, digest),
                "a missing signature is an empty answer, not an error");
    }

    private Path skillDirectory(String name) throws Exception {
        Path skillDir = tmp.resolve(name).resolve("making-of");
        Files.createDirectories(skillDir);
        Files.writeString(skillDir.resolve("SKILL.md"), "---\nname: making-of\n---\nInstructions.\n");
        return skillDir;
    }
}
