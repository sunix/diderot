package org.sunix.diderot.testutil;

import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.nio.file.Path;

import dev.sigstore.KeylessVerifier;
import dev.sigstore.TrustedRootProvider;
import dev.sigstore.oidc.client.OidcClients;
import dev.sigstore.oidc.client.TokenStringOidcClient;
import org.sunix.diderot.oci.Signing;

/**
 * The sigstore the signing tests sign against, and who they sign as.
 *
 * <p>By default {@link LocalSigstore}, started in containers: nothing outside this repository can
 * turn the tests red. {@code -Ddiderot.sigstore=staging} runs the same tests against sigstore's
 * staging instance with its published testing token, as the scheduled canary workflow does, to
 * learn early when the real thing changes (making-of parts 20 and 21).
 *
 * <p>Skips the calling test class when its sigstore can't be reached at all (no docker, or no
 * network for staging). A local sigstore that docker can't start is a failure, not a skip.
 */
public record TestSigstore(Signing signing, String identity, String issuer, Path trustedRoot) {

    public static TestSigstore get() throws Exception {
        if ("staging".equals(System.getProperty("diderot.sigstore"))) {
            try {
                SigstoreConformanceToken.fetch();
            } catch (Exception e) {
                assumeTrue(false, "sigstore conformance-testing token unreachable: " + e.getMessage());
            }
            return new TestSigstore(
                    Signing.staging(OidcClients.of(TokenStringOidcClient.from(SigstoreConformanceToken.provider()))),
                    "untrusted-sa@sigstore-conformance.iam.gserviceaccount.com", "https://accounts.google.com", null);
        }
        try {
            Git.run(Path.of("."), "docker", "version");
        } catch (Exception e) {
            assumeTrue(false, "docker not available: " + e.getMessage());
        }
        LocalSigstore local = LocalSigstore.get();
        return new TestSigstore(local.signing(), LocalSigstore.IDENTITY, LocalSigstore.ISSUER, local.trustedRoot());
    }

    /** A bare sigstore-java verifier trusting the same sigstore, for tests that go around {@link Signing}. */
    public KeylessVerifier.Builder verifier() {
        KeylessVerifier.Builder builder = KeylessVerifier.builder();
        return trustedRoot == null
                ? builder.sigstoreStagingDefaults()
                : builder.trustedRootProvider(TrustedRootProvider.from(trustedRoot));
    }
}
