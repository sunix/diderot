package org.sunix.diderot.testutil;

import static org.junit.jupiter.api.Assumptions.assumeTrue;

import org.testcontainers.DockerClientFactory;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.utility.DockerImageName;

/**
 * A real OCI registry for a test class: {@code registry:2}, started by Testcontainers, which removes
 * it when the JVM exits even if {@code @AfterAll} never runs. Skips the calling class without docker.
 */
public final class TestRegistry {

    private TestRegistry() {
    }

    public static GenericContainer<?> start() {
        assumeTrue(DockerClientFactory.instance().isDockerAvailable(), "docker not available");
        GenericContainer<?> registry = new GenericContainer<>(DockerImageName.parse("registry:2"))
                .withExposedPorts(5000)
                .waitingFor(Wait.forHttp("/v2/"));
        registry.start();
        return registry;
    }

    /** What an {@code oci://} reference needs: host and mapped port, e.g. {@code localhost:32768}. */
    public static String hostPort(GenericContainer<?> registry) {
        return registry.getHost() + ":" + registry.getMappedPort(5000);
    }
}
