package org.sunix.diderot.testutil;

import java.io.IOException;
import java.io.StringWriter;
import java.math.BigInteger;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.KeyStore;
import java.security.MessageDigest;
import java.security.PrivateKey;
import java.security.PublicKey;
import java.security.SecureRandom;
import java.security.Signature;
import java.security.cert.CertificateFactory;
import java.security.cert.X509Certificate;
import java.security.interfaces.ECPrivateKey;
import java.security.interfaces.ECPublicKey;
import java.security.spec.ECGenParameterSpec;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.Date;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import com.fasterxml.jackson.databind.ObjectMapper;
import dev.sigstore.oidc.client.OidcClients;
import dev.sigstore.oidc.client.TokenStringOidcClient;
import org.bouncycastle.asn1.sec.SECObjectIdentifiers;
import org.bouncycastle.asn1.x500.X500Name;
import org.bouncycastle.asn1.x509.SubjectPublicKeyInfo;
import org.bouncycastle.asn1.x9.X962Parameters;
import org.bouncycastle.asn1.x509.BasicConstraints;
import org.bouncycastle.asn1.x509.ExtendedKeyUsage;
import org.bouncycastle.asn1.x509.Extension;
import org.bouncycastle.asn1.x509.GeneralName;
import org.bouncycastle.asn1.x509.GeneralNames;
import org.bouncycastle.asn1.x509.KeyPurposeId;
import org.bouncycastle.asn1.x509.KeyUsage;
import org.bouncycastle.cert.X509v3CertificateBuilder;
import org.bouncycastle.cert.jcajce.JcaX509CertificateConverter;
import org.bouncycastle.cert.jcajce.JcaX509ExtensionUtils;
import org.bouncycastle.cert.jcajce.JcaX509v3CertificateBuilder;
import org.bouncycastle.jce.provider.BouncyCastleProvider;
import org.bouncycastle.openssl.jcajce.JcaPEMWriter;
import org.bouncycastle.openssl.jcajce.JcaPKCS8Generator;
import org.bouncycastle.openssl.jcajce.JceOpenSSLPKCS8EncryptorBuilder;
import org.bouncycastle.operator.jcajce.JcaContentSignerBuilder;
import org.sunix.diderot.oci.Signing;
import org.testcontainers.DockerClientFactory;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.Network;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.images.builder.Transferable;
import org.testcontainers.lifecycle.Startables;
import org.testcontainers.utility.DockerImageName;

/**
 * A private sigstore, started in containers for the duration of the tests (#106), so that signing
 * is tested for real without sigstore's staging instance: on 2026-12-18 staging rotated its TUF
 * root to P-384 keys that sigstore-java 2.4.0 can't read, and every signing test failed (making-of
 * part 20). Here nothing changes unless this file does.
 *
 * <p>Five containers on one network, the smallest set sigstore-java's signer accepts:
 * <ul>
 * <li>an OIDC issuer: nginx serving a discovery document and a key set; the tokens are minted
 * here, signed with the matching key;</li>
 * <li>Fulcio, which turns a token into a short-lived certificate, from a CA generated here;</li>
 * <li>a CT log (TesseraCT), because without one Fulcio returns a detached SCT, which the signer
 * refuses;</li>
 * <li>Rekor v2, the transparency log;</li>
 * <li>a timestamp authority, which the signer requires when the log is Rekor v2.</li>
 * </ul>
 * sigstore-java is pointed at them with two files instead of TUF: {@code trusted_root.json} and
 * {@code signing_config.json}, see {@link Signing#privateInstance}.
 *
 * <p>Started once per test JVM with Testcontainers, shared by the signing tests of three classes,
 * and removed by Testcontainers when the JVM exits.
 */
public final class LocalSigstore {

    /** Who the minted tokens authenticate as, and the issuer Fulcio writes into the certificate. */
    public static final String IDENTITY = "signer@diderot.test";
    public static final String ISSUER = "http://oidc";

    // Pinned by digest: what the spike on #106 validated, and nothing else until someone checks.
    static final String NGINX = "nginx:1.31.11-alpine@sha256:25a0ee122bb000ec1286aa01f6dd34c8e01fb1a2c730e723398c513093cdc2c8";
    static final String FULCIO = "ghcr.io/sigstore/fulcio:v1.10.2@sha256:79e6617a9b16e35e9743df3efd51dcc28777b36da49b7bf9940beb0ff79e809f";
    static final String CT_LOG = "ghcr.io/transparency-dev/tesseract/posix@sha256:60287b00c71401a317cc22035c666302dd77e6d8d7e471a7544b68446fe9c2b1";
    static final String REKOR = "ghcr.io/sigstore/rekor-tiles/posix:v2.4.11@sha256:55ca133864486dbd5257751edbd57999c530566c03005bbfa7cf4f7f7890b021";
    static final String TSA = "ghcr.io/sigstore/timestamp-server:v2.2.2@sha256:f51add454ad771fc1268d9b77ac82a3510928ef955b3c02dbd6a728152ba9fc0";

    private static LocalSigstore instance;

    private final Path dir;
    private final ObjectMapper json = new ObjectMapper();
    private final List<GenericContainer<?>> containers = new ArrayList<>();
    private KeyPair oidcKey;

    private LocalSigstore() throws IOException {
        dir = Files.createTempDirectory("diderot-sigstore");
        dir.toFile().deleteOnExit();
    }

    /**
     * The shared instance, started on first use. Testcontainers removes the containers when the JVM
     * exits, however it exits: its Ryuk container watches the JVM's connection, not a shutdown hook.
     */
    public static synchronized LocalSigstore get() throws Exception {
        if (instance == null) {
            LocalSigstore started = new LocalSigstore();
            try {
                started.start();
            } catch (Exception e) {
                started.containers.forEach(GenericContainer::stop);
                throw new IllegalStateException("the local sigstore did not start: " + e.getMessage(), e);
            }
            instance = started;
        }
        return instance;
    }

    /** A {@link Signing} that signs and verifies against this sigstore, with a fresh token each time. */
    public Signing signing() {
        return Signing.privateInstance(trustedRoot(), dir.resolve("signing_config.json"),
                OidcClients.of(TokenStringOidcClient.from(new TokenStringOidcClient.TokenStringProvider() {
                    @Override
                    public String getTokenString(Map<String, String> env) throws Exception {
                        return mintToken();
                    }

                    @Override
                    public boolean isEnabled(Map<String, String> env) {
                        return true;
                    }
                })));
    }

    public Path trustedRoot() {
        return dir.resolve("trusted_root.json");
    }

    private void start() throws Exception {
        // Where the tests reach the containers: localhost, unless DOCKER_HOST says otherwise. Fulcio's
        // TLS certificate and Rekor's checkpoint name both have to say the same.
        String host = DockerClientFactory.instance().dockerHostIpAddress();

        // The OIDC issuer: a key, its JWKS, and a discovery document pointing at it.
        oidcKey = ecKeyPair();
        ECPublicKey oidcPublic = (ECPublicKey) oidcKey.getPublic();
        String jwks = json.writeValueAsString(Map.of("keys", List.of(Map.of(
                "kty", "EC", "crv", "P-256", "kid", "test", "alg", "ES256", "use", "sig",
                "x", base64Url(unsigned32(oidcPublic.getW().getAffineX())),
                "y", base64Url(unsigned32(oidcPublic.getW().getAffineY()))))));
        String discovery = json.writeValueAsString(Map.of(
                "issuer", ISSUER, "jwks_uri", ISSUER + "/jwks",
                "response_types_supported", List.of("id_token"),
                "subject_types_supported", List.of("public"),
                "id_token_signing_alg_values_supported", List.of("ES256")));
        String fulcioConfig = json.writeValueAsString(Map.of("OIDCIssuers", Map.of(
                ISSUER, Map.of("IssuerURL", ISSUER, "ClientID", "sigstore", "Type", "email"))));

        // Fulcio's CA, made in advance rather than by --ca=ephemeralca: the CT log has to be told
        // which root it accepts before Fulcio starts. Fulcio wants the key as encrypted PKCS#8.
        KeyPair caKey = ecKeyPair();
        X509Certificate caCert = caCertificate(caKey);
        KeyPair ctKey = ecKeyPair();
        KeyPair rekorKey = KeyPairGenerator.getInstance("Ed25519").generateKeyPair();

        // sigstore-java always talks TLS to Fulcio's gRPC port (KeylessSigner offers no way to
        // allow plaintext), so Fulcio gets a certificate for the docker host and the JVM trusts it.
        KeyPair tlsKey = ecKeyPair();
        X509Certificate tlsCert = serverCertificate(tlsKey, host);
        trust(tlsCert);

        Network network = Network.newNetwork();
        GenericContainer<?> oidc = container(NGINX, network, "oidc")
                .withCopyToContainer(file(jwks), "/usr/share/nginx/html/jwks")
                .withCopyToContainer(file(discovery), "/usr/share/nginx/html/.well-known/openid-configuration")
                .withExposedPorts(80)
                .waitingFor(Wait.forHttp("/.well-known/openid-configuration"));
        GenericContainer<?> ct = container(CT_LOG, network, "ct")
                .withCopyToContainer(file(sec1(ctKey)), "/etc/ctfe/privkey.pem")
                .withCopyToContainer(file(pem(caCert)), "/etc/fulcio/root.pem")
                .withTmpFs(Map.of("/ctfe", "rw"))
                .withCommand("--private_key=/etc/ctfe/privkey.pem", "--origin=ct-local", "--storage_dir=/ctfe",
                        "--roots_pem_file=/etc/fulcio/root.pem", "--http_endpoint=0.0.0.0:6962")
                .withExposedPorts(6962)
                .waitingFor(Wait.forHttp("/ct/v1/get-roots"));
        // The checkpoint's signer name has to be the host the trusted root gives for the log:
        // sigstore-java picks the checkpoint signature by tlog.getBaseUrl().getHost().
        GenericContainer<?> rekor = container(REKOR, network, "rekor")
                .withCopyToContainer(file(pem(rekorKey.getPrivate())), "/pki/key.pem")
                .withTmpFs(Map.of("/tmp/posixlog", "rw"))
                .withCommand("rekor-server", "serve", "--http-address=0.0.0.0", "--grpc-address=0.0.0.0",
                        "--hostname=" + host, "--storage-dir=/tmp/posixlog", "--signer-filepath=/pki/key.pem",
                        "--checkpoint-interval=1s")
                .withExposedPorts(3000)
                .waitingFor(Wait.forHttp("/healthz"));
        GenericContainer<?> tsa = container(TSA, network, "tsa")
                .withCommand("timestamp-server", "serve", "--host=0.0.0.0", "--port=3000",
                        "--timestamp-signer=memory", "--disable-ntp-monitoring")
                .withExposedPorts(3000)
                .waitingFor(Wait.forHttp("/api/v1/timestamp/certchain"));
        // Fulcio reads the issuer's discovery document when it starts, so it starts last.
        GenericContainer<?> fulcio = container(FULCIO, network, "fulcio")
                .withCopyToContainer(file(fulcioConfig), "/etc/fulcio-config/config.yaml")
                .withCopyToContainer(file(pem(caCert)), "/etc/fulcio/root.pem")
                .withCopyToContainer(file(encryptedPkcs8(caKey.getPrivate(), "fulcio")), "/etc/fulcio/root.key")
                .withCopyToContainer(file(pem(tlsCert)), "/tls/cert.pem")
                .withCopyToContainer(file(pem("PRIVATE KEY", tlsKey.getPrivate().getEncoded())), "/tls/key.pem")
                .withCommand("serve", "--ca=fileca", "--fileca-cert=/etc/fulcio/root.pem",
                        "--fileca-key=/etc/fulcio/root.key", "--fileca-key-passwd=fulcio", "--ct-log-url=http://ct:6962",
                        "--port=5555", "--grpc-port=5554", "--grpc-tls-certificate=/tls/cert.pem",
                        "--grpc-tls-key=/tls/key.pem")
                .withExposedPorts(5554, 5555)
                .waitingFor(Wait.forHttp("/api/v2/trustBundle").forPort(5555));

        Startables.deepStart(oidc, ct, rekor, tsa).join();
        fulcio.start();

        String fulcioGrpc = host + ":" + fulcio.getMappedPort(5554);
        String fulcioHttp = "http://" + host + ":" + fulcio.getMappedPort(5555);
        String rekorUrl = "http://" + host + ":" + rekor.getMappedPort(3000);
        String tsaUrl = "http://" + host + ":" + tsa.getMappedPort(3000);
        String tsaChain = HttpClient.newHttpClient().send(
                HttpRequest.newBuilder(URI.create(tsaUrl + "/api/v1/timestamp/certchain")).build(),
                HttpResponse.BodyHandlers.ofString()).body();

        writeTrustedRoot(caCert, ctKey.getPublic(), rekorKey.getPublic(), certificates(tsaChain),
                host, fulcioHttp, rekorUrl, tsaUrl);
        writeSigningConfig("https://" + fulcioGrpc, rekorUrl, tsaUrl + "/api/v1/timestamp");

        // A new log's first entry has index 0 and an inclusion proof with no hashes. Protobuf's
        // JSON leaves both out, and sigstore-java's Bundle.toJson() then refuses the bundle as
        // incomplete. One throwaway signature takes index 0.
        try {
            signing().signDigest("sha256:" + HexFormat.of().formatHex(new byte[32]));
        } catch (IOException expected) {
            // the first entry, as above
        }
    }

    private GenericContainer<?> container(String image, Network network, String alias) {
        GenericContainer<?> container = new GenericContainer<>(DockerImageName.parse(image))
                .withNetwork(network)
                .withNetworkAliases(alias)
                .withStartupTimeout(Duration.ofMinutes(2));
        containers.add(container);
        return container;
    }

    /** A file for a container, readable by whatever user the server inside runs as. */
    private static Transferable file(String content) {
        return Transferable.of(content.getBytes(StandardCharsets.UTF_8), 0644);
    }

    private void writeTrustedRoot(X509Certificate ca, PublicKey ct, PublicKey rekor, List<X509Certificate> tsaChain,
            String host, String fulcioUrl, String rekorUrl, String tsaUrl) throws Exception {
        Map<String, Object> validFor = Map.of("start", "2026-01-01T00:00:00Z");
        byte[] rekorRaw = Arrays.copyOfRange(rekor.getEncoded(), rekor.getEncoded().length - 32, rekor.getEncoded().length);
        // A signed-note key ID: sha256(name, newline, 0x01 for Ed25519, the raw key). The verifier
        // compares its first four bytes with the checkpoint signature's key hint.
        byte[] rekorLogId = sha256(concat((host + "\n").getBytes(StandardCharsets.UTF_8), new byte[] {1}, rekorRaw));
        Map<String, Object> root = new LinkedHashMap<>();
        root.put("mediaType", "application/vnd.dev.sigstore.trustedroot+json;version=0.1");
        root.put("tlogs", List.of(Map.of("baseUrl", rekorUrl, "hashAlgorithm", "SHA2_256",
                "publicKey", Map.of("rawBytes", base64(rekor.getEncoded()), "keyDetails", "PKIX_ED25519", "validFor", validFor),
                "logId", Map.of("keyId", base64(rekorLogId)))));
        root.put("certificateAuthorities", List.of(Map.of(
                "subject", Map.of("organization", "diderot tests", "commonName", "fulcio local"), "uri", fulcioUrl,
                "certChain", Map.of("certificates", List.of(Map.of("rawBytes", base64(ca.getEncoded())))),
                "validFor", validFor)));
        // An RFC 6962 log ID is the SHA-256 of the log's public key.
        root.put("ctlogs", List.of(Map.of("baseUrl", "http://ct:6962", "hashAlgorithm", "SHA2_256",
                "publicKey", Map.of("rawBytes", base64(ct.getEncoded()), "keyDetails", "PKIX_ECDSA_P256_SHA_256", "validFor", validFor),
                "logId", Map.of("keyId", base64(sha256(ct.getEncoded()))))));
        List<Map<String, Object>> chain = new ArrayList<>();
        for (X509Certificate c : tsaChain) {
            chain.add(Map.of("rawBytes", base64(c.getEncoded())));
        }
        root.put("timestampAuthorities", List.of(Map.of(
                "subject", Map.of("organization", "diderot tests", "commonName", "tsa local"), "uri", tsaUrl,
                "certChain", Map.of("certificates", chain), "validFor", validFor)));
        write(trustedRoot(), json.writerWithDefaultPrettyPrinter().writeValueAsString(root));
    }

    private void writeSigningConfig(String fulcio, String rekor, String tsa) throws IOException {
        Map<String, Object> validFor = Map.of("start", "2026-01-01T00:00:00Z");
        Map<String, Object> config = new LinkedHashMap<>();
        config.put("mediaType", "application/vnd.dev.sigstore.signingconfig.v0.2+json");
        config.put("caUrls", List.of(service(fulcio, 1, validFor)));
        config.put("oidcUrls", List.of());
        config.put("rekorTlogUrls", List.of(service(rekor, 2, validFor)));
        config.put("tsaUrls", List.of(service(tsa, 1, validFor)));
        config.put("rekorTlogConfig", Map.of("selector", "ANY"));
        config.put("tsaConfig", Map.of("selector", "ANY"));
        write(dir.resolve("signing_config.json"), json.writerWithDefaultPrettyPrinter().writeValueAsString(config));
    }

    private static Map<String, Object> service(String url, int version, Map<String, Object> validFor) {
        return Map.of("url", url, "majorApiVersion", version, "validFor", validFor, "operator", "diderot-tests");
    }

    /** An ES256 ID token for {@link #IDENTITY}, valid ten minutes, signed with the issuer's key. */
    private String mintToken() throws Exception {
        long now = Instant.now().getEpochSecond();
        String header = base64Url(json.writeValueAsBytes(Map.of("alg", "ES256", "kid", "test", "typ", "JWT")));
        String body = base64Url(json.writeValueAsBytes(Map.of("iss", ISSUER, "aud", "sigstore",
                "sub", IDENTITY, "email", IDENTITY, "email_verified", true,
                "iat", now, "nbf", now, "exp", now + 600)));
        Signature es256 = Signature.getInstance("SHA256withECDSAinP1363Format");
        es256.initSign(oidcKey.getPrivate());
        es256.update((header + "." + body).getBytes(StandardCharsets.US_ASCII));
        return header + "." + body + "." + base64Url(es256.sign());
    }

    // --- keys and certificates ---

    private static KeyPair ecKeyPair() throws Exception {
        KeyPairGenerator generator = KeyPairGenerator.getInstance("EC");
        generator.initialize(new ECGenParameterSpec("secp256r1"));
        return generator.generateKeyPair();
    }

    private static X509Certificate caCertificate(KeyPair key) throws Exception {
        X500Name name = new X500Name("O=diderot tests,CN=fulcio local");
        X509v3CertificateBuilder builder = certificateBuilder(name, key)
                .addExtension(Extension.basicConstraints, true, new BasicConstraints(true))
                .addExtension(Extension.keyUsage, true, new KeyUsage(KeyUsage.keyCertSign | KeyUsage.cRLSign))
                .addExtension(Extension.extendedKeyUsage, false, new ExtendedKeyUsage(KeyPurposeId.id_kp_codeSigning))
                .addExtension(Extension.subjectKeyIdentifier, false,
                        new JcaX509ExtensionUtils().createSubjectKeyIdentifier(key.getPublic()));
        return sign(builder, key.getPrivate());
    }

    /** A TLS certificate for the docker host, plus localhost and 127.0.0.1 whatever that is. */
    private static X509Certificate serverCertificate(KeyPair key, String host) throws Exception {
        List<GeneralName> names = new ArrayList<>(List.of(
                new GeneralName(GeneralName.dNSName, "localhost"),
                new GeneralName(GeneralName.iPAddress, "127.0.0.1")));
        if (!host.equals("localhost") && !host.equals("127.0.0.1")) {
            names.add(new GeneralName(host.matches("[0-9.]+|.*:.*") ? GeneralName.iPAddress : GeneralName.dNSName, host));
        }
        X509v3CertificateBuilder builder = certificateBuilder(new X500Name("CN=" + host), key)
                .addExtension(Extension.subjectAlternativeName, false,
                        new GeneralNames(names.toArray(GeneralName[]::new)));
        return sign(builder, key.getPrivate());
    }

    private static JcaX509v3CertificateBuilder certificateBuilder(X500Name name, KeyPair key) {
        Instant now = Instant.now();
        return new JcaX509v3CertificateBuilder(name, new BigInteger(64, new SecureRandom()),
                Date.from(now.minusSeconds(300)), Date.from(now.plusSeconds(2 * 24 * 3600)), name, key.getPublic());
    }

    private static X509Certificate sign(X509v3CertificateBuilder builder, PrivateKey key) throws Exception {
        return new JcaX509CertificateConverter()
                .getCertificate(builder.build(new JcaContentSignerBuilder("SHA256withECDSA").build(key)));
    }

    /**
     * The JDK's CAs plus {@code certificate}, made the JVM's trust store, so the TLS connection to
     * Fulcio is trusted and every other HTTPS call in the tests still is.
     */
    private void trust(X509Certificate certificate) throws Exception {
        Path cacerts = Path.of(System.getProperty("java.home"), "lib", "security", "cacerts");
        KeyStore store = KeyStore.getInstance(cacerts.toFile(), "changeit".toCharArray());
        store.setCertificateEntry("diderot-local-fulcio", certificate);
        Path file = dir.resolve("truststore.p12");
        file.toFile().deleteOnExit();
        KeyStore p12 = KeyStore.getInstance("PKCS12");
        p12.load(null, null);
        for (String alias : java.util.Collections.list(store.aliases())) {
            if (store.isCertificateEntry(alias)) {
                p12.setCertificateEntry(alias, store.getCertificate(alias));
            }
        }
        try (var out = Files.newOutputStream(file)) {
            p12.store(out, "changeit".toCharArray());
        }
        System.setProperty("javax.net.ssl.trustStore", file.toString());
        System.setProperty("javax.net.ssl.trustStorePassword", "changeit");
        System.setProperty("javax.net.ssl.trustStoreType", "PKCS12");
    }

    private static List<X509Certificate> certificates(String pems) throws Exception {
        CertificateFactory factory = CertificateFactory.getInstance("X.509");
        List<X509Certificate> certificates = new ArrayList<>();
        Matcher m = Pattern.compile("-----BEGIN CERTIFICATE-----.*?-----END CERTIFICATE-----", Pattern.DOTALL).matcher(pems);
        while (m.find()) {
            certificates.add((X509Certificate) factory.generateCertificate(
                    new java.io.ByteArrayInputStream(m.group().getBytes(StandardCharsets.US_ASCII))));
        }
        return certificates;
    }

    private static String pem(Object object) throws IOException {
        StringWriter out = new StringWriter();
        try (JcaPEMWriter writer = new JcaPEMWriter(out)) {
            writer.writeObject(object);
        }
        return out.toString();
    }

    private static String pem(String type, byte[] der) {
        return "-----BEGIN " + type + "-----\n"
                + Base64.getMimeEncoder(64, "\n".getBytes(StandardCharsets.US_ASCII)).encodeToString(der)
                + "\n-----END " + type + "-----\n";
    }

    /**
     * An EC key the way OpenSSL's {@code ec} command writes it, naming its curve: Go's
     * {@code x509.ParseECPrivateKey} answers "unknown elliptic curve" to one that doesn't, which is
     * what BouncyCastle's PEM writer produces from a JDK key.
     */
    private static String sec1(KeyPair key) throws IOException {
        var spki = SubjectPublicKeyInfo.getInstance(key.getPublic().getEncoded());
        var sec1 = new org.bouncycastle.asn1.sec.ECPrivateKey(256, ((ECPrivateKey) key.getPrivate()).getS(),
                spki.getPublicKeyData(), new X962Parameters(SECObjectIdentifiers.secp256r1));
        return pem("EC PRIVATE KEY", sec1.getEncoded());
    }

    private static String encryptedPkcs8(PrivateKey key, String password) throws Exception {
        var encryptor = new JceOpenSSLPKCS8EncryptorBuilder(JcaPKCS8Generator.AES_256_CBC)
                .setPRF(JcaPKCS8Generator.PRF_HMACSHA256)
                .setProvider(new BouncyCastleProvider())
                .setPassword(password.toCharArray()).build();
        StringWriter out = new StringWriter();
        try (JcaPEMWriter writer = new JcaPEMWriter(out)) {
            writer.writeObject(new JcaPKCS8Generator(key, encryptor));
        }
        return out.toString();
    }

    // --- small helpers ---

    private static void write(Path file, String content) throws IOException {
        Files.writeString(file, content);
        file.toFile().deleteOnExit();
    }

    private static byte[] unsigned32(BigInteger value) {
        byte[] bytes = value.toByteArray();
        byte[] out = new byte[32];
        int length = Math.min(bytes.length, 32);
        System.arraycopy(bytes, bytes.length - length, out, 32 - length, length);
        return out;
    }

    private static byte[] sha256(byte[] bytes) throws Exception {
        return MessageDigest.getInstance("SHA-256").digest(bytes);
    }

    private static byte[] concat(byte[]... parts) {
        int length = 0;
        for (byte[] part : parts) {
            length += part.length;
        }
        byte[] out = new byte[length];
        int at = 0;
        for (byte[] part : parts) {
            System.arraycopy(part, 0, out, at, part.length);
            at += part.length;
        }
        return out;
    }

    private static String base64(byte[] bytes) {
        return Base64.getEncoder().encodeToString(bytes);
    }

    private static String base64Url(byte[] bytes) {
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }
}
