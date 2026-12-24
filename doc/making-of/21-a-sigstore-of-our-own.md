# A Sigstore of our own

*Part twenty-one of [diderot's making-of](../../MAKING-OF.md): after [part 20](20-release-day-reds.md), every pull request
was red because of a server diderot doesn't run. The signing tests now start their own Sigstore in
five containers, sign and verify against it for real, and stop it when the JVM exits. Sigstore
staging gets a daily canary instead of a vote on every pull request. Issue
[#106](https://github.com/sunix/diderot/issues/106).*

*Last updated: 2026-12-24.*

## In short

diderot's signing tests used to sign against Sigstore's *staging* instance. When staging changed
its trust root on 2026-12-18 (part 20), all of them failed, on `main` and on every pull request,
with nothing changed in diderot.

The tests now start a private Sigstore made of the same servers Sigstore itself runs: Fulcio for
the certificate, a CT log, Rekor for the transparency log, a timestamp authority, and a small
OIDC issuer for the identity. Their keys are made by the test, and their addresses go to
sigstore-java in two local files instead of being downloaded through TUF. No signature is faked
or skipped: the certificate, the log entry and the timestamp are real. They just come from
servers that live for the length of a `mvn verify`. Testcontainers starts them, and removes them
even when the test JVM is killed.

Staging hasn't been dropped. A scheduled workflow runs the same tests against it every morning.
It's red today, for part 20's reason, and will go green the day sigstore-java releases its P-384
support.

## The goal

Sun asked it in French, after part 20: could we have a staging of our own, launched only during
the tests? The success criterion fits in one test class run twice. Here is the setup of
[SigningTest](../../src/test/java/org/sunix/diderot/oci/SigningTest.java) now; the five tests
below it didn't change:

```java
@BeforeAll
static void setUp() throws Exception {
    sigstore = TestSigstore.get();
    signing = sigstore.signing();
    IDENTITY = sigstore.identity();
    ISSUER = sigstore.issuer();
}
```

`TestSigstore.get()` picks the Sigstore: staging when `-Ddiderot.sigstore=staging` is set, the
local one otherwise. Against staging, the five tests fail exactly as in part 20, before any
assertion runs, because sigstore-java can't build a signer:

```console
$ ./mvnw -B test -Dtest=SigningTest -Ddiderot.sigstore=staging
[ERROR] Tests run: 5, Failures: 0, Errors: 5, Skipped: 0, Time elapsed: 2.470 s <<< FAILURE! -- in org.sunix.diderot.oci.SigningTest
[ERROR]   SigningTest.anEmptyPolicyAcceptsASignatureFromAnybody:84 » IO Could not build a sigstore signer: The role has not been signed by enough keys. [Theshold: 2, Actual: 0]
[ERROR]   SigningTest.signedDigestVerifiesAgainstItself:49 » IO Could not build a sigstore signer: The role has not been signed by enough keys. [Theshold: 2, Actual: 0]
...
```

The goal is the same command without the property: the same five tests green, with nothing on the
network but `localhost`.

## Five servers for one signature

*No commit: the spike ran outside the repository, a plain Java `main` with diderot's sigstore-java
and containers started by hand. Its findings are on
[#106](https://github.com/sunix/diderot/issues/106#issuecomment-7913863778).*

Before any test code, I ran a spike outside the repository: a plain Java `main` with diderot's
sigstore-java on the classpath (2.2.0, not the 2.4.0 part 20 named: see the correction near the
end), and containers started by hand. The question was what the
*smallest* Sigstore is that sigstore-java's signer accepts. The answer is five servers.

I expected two: Fulcio, which takes an identity token and returns a short-lived certificate, and
Rekor, which records the signature in a transparency log. Plus something to stand in for Google or
GitHub as the OIDC issuer. Fulcio only needs to fetch a discovery document and a key set from it,
so an `nginx` serving two static files is enough, and the spike mints its own tokens with the
matching key. Reading the signer's code before running anything added a fourth, the timestamp
authority, for a reason explained below. So the first attempt started four containers on a docker
network of their own. `$S` is the spike's scratch directory, where a small Python script had
written the OIDC files, Fulcio's issuer config and Rekor's Ed25519 key:

```console
$ docker network create sigspike
$ docker run -d --name sp-oidc --network sigspike --network-alias oidc \
    -v $S/oidc:/usr/share/nginx/html:ro nginx:alpine \
    sh -c "sed -i 's/listen  *80;/listen 8080;/' /etc/nginx/conf.d/default.conf && nginx -g 'daemon off;'"
$ docker run -d --name sp-fulcio --network sigspike --network-alias fulcio \
    -p 127.0.0.1:15555:5555 -p 127.0.0.1:15554:5554 -v $S/fulcio:/etc/fulcio-config:ro \
    ghcr.io/sigstore/fulcio:v1.10.2 serve --ca=ephemeralca --ct-log-url= --port=5555 --grpc-port=5554
$ docker run -d --name sp-tsa --network sigspike -p 127.0.0.1:13000:3000 \
    ghcr.io/sigstore/timestamp-server:latest timestamp-server serve --host=0.0.0.0 --port=3000 --timestamp-signer=memory
$ docker run -d --name sp-rekor --network sigspike -p 127.0.0.1:13003:3000 \
    -v $S/pki:/pki:ro --tmpfs /tmp/posixlog \
    ghcr.io/sigstore/rekor-tiles/posix:v2.4.11 rekor-server serve --http-address=0.0.0.0 \
    --grpc-address=0.0.0.0 --hostname=rekor-local --storage-dir=/tmp/posixlog \
    --signer-filepath=/pki/rekor-priv.pem --checkpoint-interval=1s
```

Two things in there were guesses that the errors below corrected. Fulcio makes up its own CA
(`--ca=ephemeralca`) and has no CT log (`--ct-log-url=` empty), and Rekor signs its checkpoints as
`rekor-local`, the name Rekor's own docker-compose uses. The ports are fixed, which was fine by
hand and is the first thing the fixture changed. The nginx `sed` makes it listen on 8080, so the
issuer was `http://oidc:8080` in the spike.

The first real signing attempt answered with this:

```console
Caused by: io.netty.handler.ssl.NotSslRecordException: not an SSL/TLS record: 000006040000000000000500004000
```

That's an HTTP/2 SETTINGS frame read as if it were TLS. sigstore-java talks to Fulcio over gRPC,
and `KeylessSigner` builds that client without any "insecure" option, so it always speaks TLS. So
Fulcio got a certificate for `localhost`, and the JVM a trust store holding the JDK's CAs plus that
certificate:

```console
$ openssl req -x509 -newkey ec -pkeyopt ec_paramgen_curve:P-256 -nodes -keyout key.pem -out cert.pem \
    -days 2 -subj "/CN=localhost" -addext "subjectAltName=DNS:localhost,IP:127.0.0.1"
$ cp $JAVA_HOME/lib/security/cacerts truststore.p12
$ keytool -importcert -noprompt -alias fulcio-local -file cert.pem -keystore truststore.p12 -storepass changeit
$ docker run -d --name sp-fulcio ... -v $S/tls:/tls:ro ghcr.io/sigstore/fulcio:v1.10.2 serve \
    --ca=ephemeralca --ct-log-url= --port=5555 --grpc-port=5554 \
    --grpc-tls-certificate=/tls/cert.pem --grpc-tls-key=/tls/key.pem
```

The `...` is the same network, ports and config mount as before. The spike itself then runs with
`-Djavax.net.ssl.trustStore=$S/tls/truststore.p12`.

The next attempt got a certificate, then refused it:

```console
Caused by: java.security.cert.CertificateException: Detached SCTs are not supported
```

That's the first server nobody planned. A Fulcio certificate is supposed to be logged in a
Certificate Transparency log, and the log's promise (the SCT) is embedded in the certificate
itself. With no CT log configured, Fulcio returns the certificate with a *detached* SCT, and
sigstore-java's
[FulcioClientGrpc](https://github.com/sigstore/sigstore-java/blob/v2.2.0/sigstore-java/src/main/java/dev/sigstore/fulcio/client/FulcioClientGrpc.java)
throws on it. The *verifier* can be told to skip the SCT check; the signer can't. So a CT log it
is: TesseraCT, the Go implementation the transparency-dev project publishes as an image. Its
startup taught me one more thing:

```console
level=ERROR msg="Can't initialize CT HTTP Server" error="newCertValidationOpts(): failed to parse ExtKeyUsages: unknown extended key usage: CodeSigning"
```

So it runs without `--ext_key_usages`. It also has to be told at startup which root it accepts
certificates from. That rules out Fulcio's `ephemeralca`, which makes up its CA when it starts. The
spike made the CA itself, with a Python script using the `cryptography` library: a P-256 key, a
self-signed certificate with the code-signing usage, and the key written as PKCS#8 encrypted with
the password `fulcio`, which `fileca` decrypts with `--fileca-key-passwd`. The script wrote the CT log's own key too. Then
the two containers that share that CA:

```console
$ docker run -d --name sp-ct --network sigspike --network-alias ct -p 127.0.0.1:16962:6962 \
    -v $S/ct:/etc/ctfe:ro -v $S/ca:/etc/fulcio:ro --tmpfs /ctfe \
    ghcr.io/transparency-dev/tesseract/posix:latest --private_key=/etc/ctfe/privkey.pem \
    --origin=ct-local --storage_dir=/ctfe --roots_pem_file=/etc/fulcio/root.pem --http_endpoint=0.0.0.0:6962
$ docker run -d --name sp-fulcio --network sigspike --network-alias fulcio \
    -p 127.0.0.1:15555:5555 -p 127.0.0.1:15554:5554 \
    -v $S/fulcio:/etc/fulcio-config:ro -v $S/tls:/tls:ro -v $S/ca:/etc/fulcio:ro \
    ghcr.io/sigstore/fulcio:v1.10.2 serve --ca=fileca --fileca-cert=/etc/fulcio/root.pem \
    --fileca-key=/etc/fulcio/root.key --fileca-key-passwd=fulcio --ct-log-url=http://ct:6962 \
    --port=5555 --grpc-port=5554 --grpc-tls-certificate=/tls/cert.pem --grpc-tls-key=/tls/key.pem
```

Look at `--ct-log-url=http://ct:6962`: Fulcio reaches the log by its network alias, inside
`sigspike`, and the same `/etc/fulcio/root.pem` is mounted in both.

The timestamp authority was already in the first command set, and that came from reading the
signer rather than from an error. Rekor v1 needs Trillian and a MySQL database. Rekor v2, "on
tiles", is one container writing to a directory. But sigstore-java only signs with Rekor v2 if the
signing config also has a timestamp authority (`No suitable tsa target was found in signing
config` in its source). Sigstore's own `timestamp-server` image signs with an in-memory key. Its
`--help`, read after the spike worked, has `--disable-ntp-monitoring`, which stops it from calling
NTP servers on the internet: the spike ran without it, and the fixture adds it.

Then the log entry came back, and verification refused its checkpoint:

```console
Caused by: dev.sigstore.rekor.client.RekorVerificationException: No matching checkpoint signature found for transparency log: localhost
```

A checkpoint is the log's signed statement of its own size and root hash. A signed note can carry
several signatures, each with a name, and sigstore-java picks the one whose name is the host of
the log's URL in the trusted root. In
[RekorVerifier](https://github.com/sigstore/sigstore-java/blob/v2.2.0/sigstore-java/src/main/java/dev/sigstore/rekor/client/RekorVerifier.java):

```java
Optional<CheckpointSignature> matchingSig =
    parsedCheckpoint.getSignatures().stream()
        .filter(sig -> sig.getIdentity().equals(tlog.getBaseUrl().getHost()))
        .findFirst();
```

The trusted root says `http://localhost:13003`, so Rekor has to sign its checkpoints as
`localhost`, not the `rekor-local` of the first command set:

```console
$ docker run -d --name sp-rekor --network sigspike -p 127.0.0.1:13003:3000 \
    -v $S/pki:/pki:ro --tmpfs /tmp/posixlog \
    ghcr.io/sigstore/rekor-tiles/posix:v2.4.11 rekor-server serve --http-address=0.0.0.0 \
    --grpc-address=0.0.0.0 --hostname=localhost --storage-dir=/tmp/posixlog \
    --signer-filepath=/pki/rekor-priv.pem --checkpoint-interval=1s
```
 And the log ID in the trusted root has to be the signed-note key
ID for that name, `sha256("localhost\n" + 0x01 + raw Ed25519 key)`, whose first four bytes the
verifier compares with the signature's key hint.

The last error is the one I'd call a bug:

```console
Exception in thread "main" java.lang.IllegalStateException: Some of the fields were not initialized: verification_material.tlog_entries[0].log_index, verification_material.tlog_entries[0].inclusion_proof.log_index, verification_material.tlog_entries[0].inclusion_proof.hashes; bundle JSON: {
```

The signature, certificate and log entry were all fine. It's `Bundle.toJson()` failing on the
*first* entry of a brand-new log: its index is 0 and its inclusion proof has no hashes. Why
sigstore-java takes that for missing fields, what it means for diderot, and the issue it became
are in [The first entry of a log](#the-first-entry-of-a-log), below. For the spike, the way past it
was to sign once and throw the result away.

After that, the spike, run as a single-file Java program against diderot's own classpath, printed:

```console
$ java -Djavax.net.ssl.trustStore=$S/tls/truststore.p12 -Djavax.net.ssl.trustStorePassword=changeit \
    -cp "$(cat $S/cp.txt)" Spike.java $S
signed, bundle of 4753 chars
verify as signer@diderot.test: OK
verify as someone-else@diderot.test: REFUSED (No provided certificate identities matched …)
```

`cp.txt` holds diderot's test classpath, from `mvn dependency:build-classpath`, so the spike used
exactly the sigstore-java the tests would use. Then, with all five running, how much memory they
take:

```console
$ docker stats --no-stream --format '{{.Name}} {{.MemUsage}}' sp-oidc sp-fulcio sp-tsa sp-rekor sp-ct
sp-oidc 10.62MiB / 7.638GiB
sp-fulcio 10.53MiB / 7.638GiB
sp-tsa 9.328MiB / 7.638GiB
sp-rekor 8.828MiB / 7.638GiB
sp-ct 14.8MiB / 7.638GiB
```

About 54 MB together. On the machine where a native build froze the session in part 18, that
mattered. Once the findings were on #106, `docker rm -f sp-oidc sp-fulcio sp-tsa sp-rekor sp-ct`
and `docker network rm sigspike` removed it all.

## A Sigstore described by two files

*Commit [`fa6ad61`](https://github.com/sunix/diderot/commit/fa6ad61e5ecbff3e814338ff5acce4d0e3ca17ae) `feat(signing): a Sigstore described by two files`.
Open [Signing.java](../../src/main/java/org/sunix/diderot/oci/Signing.java) at `privateInstance`,
then `signDigest` and `verifySignature`, at the `if (trustedRoot != null)` in each. Nothing calls the new branch yet:
after this commit the signing tests still talk to staging and fail as they do on `main`.*

Everything the spike learned has to reach sigstore-java through one class, and the production side
needed one new way to build it. In `signDigest`, look at what the private branch sets that the
other two don't:

```java
if (trustedRoot != null) {
    builder.trustedRootProvider(TrustedRootProvider.from(trustedRoot))
            .signingConfigProvider(SigningConfigProvider.from(signingConfig))
            .signingAlgorithm(AlgorithmRegistry.SigningAlgorithm.PKIX_ECDSA_P256_SHA_256)
            .minSigningCertificateLifetime(Duration.ofMinutes(5))
            .enableRekorV2(true);
} else if (staging) {
    builder.sigstoreStagingDefaults();
} else {
    builder.sigstorePublicDefaults();
}
```

`sigstoreStagingDefaults()` and `sigstorePublicDefaults()` quietly set the signing algorithm and
the minimum certificate lifetime. Without them the builder dies with a bare
`NullPointerException`, the spike's very first error, so the private branch sets both. Only
`Signing.privateInstance(...)` reaches that branch, and only the tests call it. `diderot push` still
calls `production()`.

## The fixture: a private Sigstore in five containers

*Commit [`53163cd`](https://github.com/sunix/diderot/commit/53163cdc4214ea74557a619463802a693614a48b) `test(signing): the fixture, a private Sigstore in five containers`.
Open [LocalSigstore.java as of this commit](https://github.com/sunix/diderot/blob/53163cdc4214ea74557a619463802a693614a48b/src/test/java/org/sunix/diderot/testutil/LocalSigstore.java) at `get`, then
`start`, which reads top to bottom, and `sec1`;
[TestSigstore.java](../../src/test/java/org/sunix/diderot/testutil/TestSigstore.java) at `get`; and
[SigningTest.java](../../src/test/java/org/sunix/diderot/oci/SigningTest.java) at `setUp`. The
`LocalSigstore` link points at this commit's version, because the Testcontainers commit rewrites
its container half.*

What the spike did by hand, [LocalSigstore](../../src/test/java/org/sunix/diderot/testutil/LocalSigstore.java)
first did from Java with `docker run`, the way the registry tests already started `registry:2`.
The Testcontainers commit, two sections down, replaces the container half; the keys, the files and
the order stayed. Here is the first version's `get()`, the only way in:

```java
public static synchronized LocalSigstore get() throws Exception {
    if (instance == null) {
        LocalSigstore started = new LocalSigstore();
        Runtime.getRuntime().addShutdownHook(new Thread(started::stop));
        try {
            started.start();
        } catch (Exception e) {
            throw new IllegalStateException("the local sigstore did not start: " + e.getMessage()
                    + started.logs(), e);
        }
        instance = started;
    }
    return instance;
}
```

There is one Sigstore per test JVM, shared by the three classes that sign. It costs a few seconds
once, not three times. The shutdown hook is registered *before* `start()`, so a stack that fails
halfway through still gets cleaned up. When it does fail, the exception carries the last lines of
every container's log. The first Java run needed exactly that: Fulcio had exited before `docker
port` could ask for its port, and with `docker run --rm` its log was gone with it. The containers
now run without `--rm`, and `stop()` removes them.

`start()` reads top to bottom in the spike's order: keys, files, containers, then the two JSON
files sigstore-java reads. All keys are generated in the JVM. Two of them failed in ways the spike,
which made them with Python, never showed:

```console
level=ERROR msg="Failed to parse private key" error="x509: unknown elliptic curve"
FATAL	app/serve.go:530	loading tls certificate and key file: tls: failed to parse private key: x509: failed to parse private key (use ParseECPrivateKey instead for this key format)
```

BouncyCastle's PEM writer, given a JDK EC key, writes an `EC PRIVATE KEY` without the name of its
curve, and Go's parser won't guess. The TLS key is now written as plain PKCS#8, and the CT log's in
SEC1 with the curve named, as `openssl ec` would:

```java
private static String sec1(KeyPair key) throws IOException {
    var spki = SubjectPublicKeyInfo.getInstance(key.getPublic().getEncoded());
    var sec1 = new org.bouncycastle.asn1.sec.ECPrivateKey(256, ((ECPrivateKey) key.getPrivate()).getS(),
            spki.getPublicKeyData(), new X962Parameters(SECObjectIdentifiers.secp256r1));
    return pem("EC PRIVATE KEY", sec1.getEncoded());
}
```

Each container publishes its port on `127.0.0.1:0`, a free port docker picks, read back with
`docker port`, the way the registry tests already do. Inside the docker network they reach each
other by name: Fulcio fetches `http://oidc/.well-known/openid-configuration` and submits to
`http://ct:6962`. The images are pinned by digest, so a test run always gets the servers the spike
validated:

```java
static final String FULCIO = "ghcr.io/sigstore/fulcio:v1.10.2@sha256:79e6617a9b16e35e9743df3efd51dcc28777b36da49b7bf9940beb0ff79e809f";
static final String REKOR = "ghcr.io/sigstore/rekor-tiles/posix:v2.4.11@sha256:55ca133864486dbd5257751edbd57999c530566c03005bbfa7cf4f7f7890b021";
```

Once every server answers, the test writes `trusted_root.json`: which CA, CT log, Rekor log and
timestamp authority to believe, with their keys. It also writes `signing_config.json`: which URL to
call for each. That pair is what TUF normally delivers. Then it signs the throwaway first entry.

The same commit moves `SigningTest`, the goal's test, onto it through `TestSigstore`, which the
next section explains. Run with the two other signing classes, which still talk to staging, this
commit leaves 15 errors where `main` has 20. They're the 14 and the one in the classes the next commit
moves, and the 5 of `SigningTest` are gone:

```console
$ ./mvnw -B test -Dtest='SigningTest,SignatureVerificationTest,SignatureTravelsWithTheSkillTest'
Tests run: 17, Failures: 0, Errors: 14, Skipped: 0, Time elapsed: 6.211 s
Tests run: 2, Failures: 0, Errors: 1, Skipped: 0, Time elapsed: 1.487 s
Tests run: 5, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 11.85 s -- in org.sunix.diderot.oci.SigningTest
```

## Every signing test on the private Sigstore

*Commit [`34d1e94`](https://github.com/sunix/diderot/commit/34d1e949f235da81fcfe17e7e3bb7a0a47b9a2fa) `test(signing): every signing test on the private Sigstore`.
Open [SignatureVerificationTest.java](../../src/test/java/org/sunix/diderot/core/SignatureVerificationTest.java)
and [SignatureTravelsWithTheSkillTest.java](../../src/test/java/org/sunix/diderot/oci/SignatureTravelsWithTheSkillTest.java)
at `startRegistryAndSigner`, the lines after the registry starts, and
[TestSigstore.java](../../src/test/java/org/sunix/diderot/testutil/TestSigstore.java) at `get`.*

`TestSigstore` came with the previous commit, for `SigningTest`; this one moves the two remaining
classes onto it. It's where the choice between the two Sigstores lives, and it returns who
the tokens authenticate as, along with the `Signing`. That's why `IDENTITY` and `ISSUER` stopped
being constants in the tests: the staging token signs as
`untrusted-sa@sigstore-conformance.iam.gserviceaccount.com` for `https://accounts.google.com`, and
the local issuer as `signer@diderot.test` for `http://oidc`. In the previous commit, one test
of `SigningTest`, `anEmptyPolicyAcceptsASignatureFromAnybody`, went around `Signing` with a bare
verifier built by `sigstoreStagingDefaults()`; it now asks `sigstore.verifier()`, which trusts
whichever Sigstore signed.

There's one change in what gets skipped. Since the previous commit, `SigningTest` needs docker
by default, where it used to need only the network, like the two registry test classes that sign. Without docker it is
skipped, as they already were. A docker that can't *start* the stack is a failure, not a skip:
skipping would bring back a green that proves nothing.

After this commit, the three classes that sign are green, on the same machine as the 15 errors
above:

```console
$ ./mvnw -B test -Dtest='SigningTest,SignatureVerificationTest,SignatureTravelsWithTheSkillTest'
Tests run: 17, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 30.64 s -- in org.sunix.diderot.core.SignatureVerificationTest
Tests run: 2, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 3.223 s -- in org.sunix.diderot.oci.SignatureTravelsWithTheSkillTest
Tests run: 5, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 7.137 s -- in org.sunix.diderot.oci.SigningTest
```

## Testcontainers, on Sun's suggestion

*Commit [`982d375`](https://github.com/sunix/diderot/commit/982d3750209e81773810f6dd53fa002cfed31cef) `test: Testcontainers instead of docker run, on Sun's suggestion`.
Open [LocalSigstore.java](../../src/test/java/org/sunix/diderot/testutil/LocalSigstore.java) at
`container` and `file`, then `start` from `Network network = Network.newNetwork()` down;
[TestRegistry.java](../../src/test/java/org/sunix/diderot/testutil/TestRegistry.java) at `start`; and
the `testcontainers` dependency at the end of [pom.xml](../../pom.xml)'s test dependencies.*

Sun read the pull request and asked: doesn't Quarkus run test containers for you, with
Testcontainers behind the scenes? It does, through Dev Services, but only for services an extension
knows how to start, such as Postgres, Kafka or Keycloak, and only in `@QuarkusTest` classes, which
boot the application. diderot's tests are plain JUnit calling the classes directly, and no
extension knows Sigstore. Testcontainers itself, though, works in plain JUnit, and it fixes the
weakest point of the first version. A shutdown hook doesn't run when the JVM is killed: a test
stopped from the IDE, or a `kill -9`. To see it, I ran the first version's `SigningTest`, killed the
test JVM once the stack was up, and waited:

```console
before: 4 sigstore containers
+30s: 5 left
jovial_fermi ghcr.io/sigstore/timestamp-server:v2.2.2
funny_galileo ghcr.io/sigstore/rekor-tiles/posix:v2.4.11
cranky_bell ghcr.io/sigstore/fulcio:v1.10.2
elegant_dhawan 60287b00c714
laughing_satoshi nginx:1.31.11-alpine
diderot-sigstore-6f6cf6d8
```

Five servers and a network, running until someone notices. Testcontainers removes them in a
different way, without any code in the JVM: one more container, Ryuk, which gets its own
explanation below, right after the run that shows it working.

The Quarkus BOM already manages Testcontainers (2.0.5), so the `pom.xml` change is one test
dependency with no version. In `LocalSigstore`, every container now goes through one small method:

```java
private GenericContainer<?> container(String image, Network network, String alias) {
    GenericContainer<?> container = new GenericContainer<>(DockerImageName.parse(image))
            .withNetwork(network)
            .withNetworkAliases(alias)
            .withStartupTimeout(Duration.ofMinutes(2));
    containers.add(container);
    return container;
}
```

and each server reads as what it needs. Here's Fulcio:

```java
GenericContainer<?> fulcio = container(FULCIO, network, "fulcio")
        .withCopyToContainer(file(fulcioConfig), "/etc/fulcio-config/config.yaml")
        .withCopyToContainer(file(pem(caCert)), "/etc/fulcio/root.pem")
        .withCopyToContainer(file(encryptedPkcs8(caKey.getPrivate(), "fulcio")), "/etc/fulcio/root.key")
        .withCopyToContainer(file(pem(tlsCert)), "/tls/cert.pem")
        .withCopyToContainer(file(pem("PRIVATE KEY", tlsKey.getPrivate().getEncoded())), "/tls/key.pem")
        .withCommand("serve", "--ca=fileca", ...)
        .withExposedPorts(5554, 5555)
        .waitingFor(Wait.forHttp("/api/v2/trustBundle").forPort(5555));
```

Three things went away with this. `withCopyToContainer` copies the keys into the container, so
there are no bind mounts, no temporary directories, and no permission changes for a server that
runs as another user. `waitingFor` replaced my polling loops. And the hand-written
`docker port` parsing became `getMappedPort`. That last one was also hiding a fault: my wait on
Fulcio's gRPC port opened a TCP connection to the mapped port, and docker's port proxy accepts that
connection whether or not anything listens behind it. It never waited for anything.

`waitingFor` needs a real URL for each server, and I guessed one wrong. TesseraCT answers 404 on
`/checkpoint`, which made Testcontainers retry the CT log for 78 seconds before giving up:

```console
Could not start container: org.testcontainers.containers.ContainerLaunchException: Timed out waiting for URL to be accessible (http://localhost:32771/checkpoint should return HTTP 200)
Caused by: java.lang.RuntimeException: HTTP response code was: 404
```

It waits on `/ct/v1/get-roots` now, an RFC 6962 endpoint the log keeps. The four servers that
don't depend on each other start together with `Startables.deepStart(oidc, ct, rekor, tsa)`, and
Fulcio starts after them because it reads the issuer's discovery document on startup. Timed one by
one on this machine, each takes about a second, and the throwaway first signature takes four.

The same `kill -9`, with Testcontainers:

```console
before: 5 sigstore containers
killed the test JVM at 19:41:32
[ERROR] The forked VM terminated without properly saying goodbye. VM crash or System.exit called?
+10s: 2 left
+20s: 0 left
```

### What Ryuk is

Ryuk is Testcontainers' reaper, a small container whose only job is to remove the other containers
of a test run once the JVM that started them is gone. Testcontainers starts it before the first
container of a session, from the `testcontainers/ryuk` image, with the docker socket mounted, so
that it can remove containers it didn't start itself.

The link between Ryuk and the containers is a label. Everything Testcontainers creates for a session
carries `org.testcontainers.sessionId=<uuid>`: containers, networks, volumes. The test JVM opens a
TCP connection to Ryuk, sends that label as a filter, and keeps the connection open for as long as
it runs. Ryuk's own log, from a normal `SigningTest` run on this machine, shows the whole cycle:

```console
$ docker logs testcontainers-ryuk-2a58006a-c83f-47c4-b0e4-36fcef047df9
time=2026-12-21T19:37:54.280Z level=INFO msg=starting connection_timeout=1m0s reconnection_timeout=10s request_timeout=10s shutdown_timeout=10m0s remove_retries=10 retry_offset=-1s changes_retry_interval=1s port=8080 verbose=false
time=2026-12-21T19:37:54.319Z level=INFO msg="client connected" address=172.17.0.1:36666 clients=1
time=2026-12-21T19:37:54.329Z level=INFO msg="adding filter" type=label values="[org.testcontainers=true org.testcontainers.lang=java org.testcontainers.version=2.0.5 org.testcontainers.sessionId=2a58006a-c83f-47c4-b0e4-36fcef047df9]"
time=2026-12-21T19:38:19.071Z level=INFO msg="client disconnected" address=172.17.0.1:36666 clients=0
time=2026-12-21T19:38:29.077Z level=INFO msg="prune check" clients=0
time=2026-12-21T19:38:31.671Z level=INFO msg="client processing stopped"
```

Read it top to bottom. The JVM connects and hands over its session's label. Twenty-five seconds
later the tests are done and the connection drops. Ryuk then waits the `reconnection_timeout` of
ten seconds, in case the JVM comes back, and prunes everything carrying the label. When nothing is
left, it removes itself too. That wait is why `docker ps` still listed the five servers for a few
seconds after Maven printed `BUILD SUCCESS`, and why the `kill -9` run above needed twenty seconds to
reach zero.

The connection is what makes the difference with a shutdown hook. A shutdown hook is code the JVM
has to run on its way out, and a `kill -9` gives it no way out: the process is gone before any of
its code runs. An open socket, though, belongs to the operating system as much as to the process.
When the process dies, however it dies, the kernel closes its sockets, and Ryuk sees the
disconnect. Nothing in diderot's test code has to cooperate.

There is a price for that. Ryuk needs the docker socket, and some CI environments refuse a
container with access to it. Testcontainers can do without Ryuk with
`TESTCONTAINERS_RYUK_DISABLED=true`, and then cleanup falls back to the JVM stopping its containers
itself, which is exactly what a `kill -9` skips. Nothing in diderot's CI sets that variable, so
Ryuk is on there by default. The CI log can't confirm it, though: Testcontainers' own logging isn't
wired to any output in these tests, and the word "ryuk" appears nowhere in it.

The four classes that started `registry:2` with their own `docker run` and the same polling loop,
copied four times, now call [TestRegistry](../../src/test/java/org/sunix/diderot/testutil/TestRegistry.java):

```java
public static GenericContainer<?> start() {
    assumeTrue(DockerClientFactory.instance().isDockerAvailable(), "docker not available");
    GenericContainer<?> registry = new GenericContainer<>(DockerImageName.parse("registry:2"))
            .withExposedPorts(5000)
            .waitingFor(Wait.forHttp("/v2/"));
    registry.start();
    return registry;
}
```

Over the seven test files, 147 lines in and 303 out. The suite is still all green:

```console
$ ./mvnw -B verify
[INFO] Tests run: 145, Failures: 0, Errors: 0, Skipped: 0
[INFO] BUILD SUCCESS
[INFO] Total time:  02:11 min
```

That's slower than the 01:23 below, and I couldn't pin down why on this machine. It had kind clusters
and a dozen other containers running, and `SignatureVerificationTest` alone measured 43 s once and
64 s the next time with the same code. CI's runner is the fairer clock, so here are the two commits
of this pull request on it:

| on CI | `docker run` | Testcontainers |
|---|---|---|
| `SignatureVerificationTest` (starts the Sigstore) | 39.40 s | 35.62 s |
| `SigningTest` | 7.66 s | 6.73 s |
| `mvn verify`, total | 01:08 min | 01:30 min |

The signing classes got slightly faster, since four servers now start in parallel. The 22 extra
seconds overall come from outside them. Pulling the Ryuk image and connecting to docker are
one-time costs, but I haven't measured how they split.

## The canary

*Commit [`93716c5`](https://github.com/sunix/diderot/commit/93716c549f62db0dec1e84a3e33c1e0d376fcc52) `ci: the canary, signing against Sigstore staging daily`.
Open [sigstore-staging-canary.yml](../../.github/workflows/sigstore-staging-canary.yml), the
comment at the top and the last line.*

[sigstore-staging-canary.yml](../../.github/workflows/sigstore-staging-canary.yml) runs the three
signing classes with `-Ddiderot.sigstore=staging` every day at 06:17 UTC, and on request. It isn't a
check on pull requests. Its job is the one staging did by accident in part 20: telling us, before
the public instance does, that Sigstore is about to change something sigstore-java can't read. It
will be red until sigstore-java releases the P-384 support it merged in
[#1357](https://github.com/sigstore/sigstore-java/pull/1357), and that's useful too: the day it goes
green is the day to merge Dependabot's upgrade.

## The first entry of a log

*No commit: a reading of sigstore-java's code, a reproduction outside diderot, and an issue upstream,
[sigstore/sigstore-java#1396](https://github.com/sigstore/sigstore-java/issues/1396). The workaround
it explains is in `LocalSigstore.start`, its last lines, from
[`53163cd`](https://github.com/sunix/diderot/commit/53163cdc4214ea74557a619463802a693614a48b) on.*

When sigstore-java signs, it hands back a bundle: the signature, the certificate, and the proof that
the signature is in Rekor's log. `Bundle.toJson()` writes it out, and before it does, it checks that
every field the Sigstore spec marks REQUIRED is there. Open
[BundleWriter](https://github.com/sigstore/sigstore-java/blob/v2.2.0/sigstore-java/src/main/java/dev/sigstore/bundle/BundleWriter.java)
at `writeBundle`:

```java
List<String> missingFields = BundleVerifier.findMissingFields(bundle);
// TODO(#1018): Update handling of integrated_time once it becomes an optional field
// integrated_time is a required field in the Bundle spec
missingFields.removeIf(f -> f.endsWith("integrated_time"));
if (!missingFields.isEmpty()) {
  throw new IllegalStateException(
      "Some of the fields were not initialized: " ...
```

The check is in
[BundleVerifier](https://github.com/sigstore/sigstore-java/blob/v2.2.0/sigstore-java/src/main/java/dev/sigstore/bundle/BundleVerifier.java),
in the private `findMissingFields`, and the interesting part is how it decides that a field is
present:

```java
if (field.isRepeated()) {
  if (message.getRepeatedFieldCount(field) != 0) {
    // Repeated field has values => OK
    continue;
  }
} else if (message.hasField(field)) {
  // Field is present => OK
  continue;
}
// Field is missing
missing.add(prefix + field.getName());
```

Both tests are wrong for one legitimate case. In protobuf 3, a number field has no "unset" state of
its own: `hasField` answers false whenever the value is the default, 0. So `log_index: 0`, the index
of the first entry of any log, reads as missing. A list counts as present only if it has an element,
and the inclusion proof of the only leaf of a one-leaf tree has no hashes, mathematically. A new
log's first entry hits both. The `integrated_time` line in `writeBundle` is the same problem, already
met for another field and patched one field at a time
([#1018](https://github.com/sigstore/sigstore-java/issues/1018), still open).

To make sure of it without five servers, I took the P-256 sample bundle from sigstore-java's own
test resources, which comes from the public log with an index around 1.6 billion. I removed what
protobuf's JSON leaves out for an entry at index 0 of a one-leaf tree:

```console
$ jq '.verificationMaterial.tlogEntries[0] |= (del(.logIndex, .inclusionProof.logIndex, .inclusionProof.hashes) | .inclusionProof.treeSize = "1")' \
    PKIX_ECDSA_P256_SHA_256.sigstore.json > entry0.json
```

Then I ran a ten-line program that reads each file with `Bundle.from` and writes it back with
`toJson()`, on diderot's own classpath:

```console
$ java -cp "$(cat cp.txt)" Repro.java sample.json entry0.json
sample.json: toJson() OK
entry0.json: Some of the fields were not initialized: verification_material.tlog_entries[0].log_index, verification_material.tlog_entries[0].inclusion_proof.log_index, verification_material.tlog_entries[0].inclusion_proof.hashes
```

The output was the same with 2.4.0, the latest release, on a classpath of its own. On sigstore-java's `main`, as of
`33bca50` on 2026-12-23, `BundleWriter` and `findMissingFields` haven't changed. The issue has the
program and both commands, so the maintainers can run it without any of this setup.

**What it means for diderot.** Three different answers, depending on where diderot signs.

- *The tests*: yes, every run. The private Rekor starts empty, so the first signature of every test
  JVM is entry 0.
- *`diderot push`*: practically never. It signs against the public Rekor v1, whose index is global
  across its shards and in the billions; it won't be 0 again. The theoretical case is a future
  diderot on Rekor v2, whose public shards each start at 0, signing first on a brand-new shard.
- *Verification*: not at all. Only writing runs the check; `Bundle.from` reads such a bundle
  without complaint, so diderot can verify one made by any other tool.

One more detail, if it ever happened: the signature would already be in the log when `toJson()`
throws, and `Signing.signDigest` would report it with its generic message, "Could not build a
sigstore signer". That message would point at the wrong step.

**The workaround.** The last lines of `LocalSigstore.start` sign once, before any test runs, and
throw the result away:

```java
// A new log's first entry has index 0 and an inclusion proof with no hashes. Protobuf's
// JSON leaves both out, and sigstore-java's Bundle.toJson() then refuses the bundle as
// incomplete. One throwaway signature takes index 0.
try {
    signing().signDigest("sha256:" + HexFormat.of().formatHex(new byte[32]));
} catch (IOException expected) {
    // the first entry, as above
}
```

That signature takes index 0. Every real one after it has an index of 1 or more, and an inclusion
proof with at least one hash, since the tree then has at least two leaves. It works because the
Sigstore is started once per JVM and shared: three classes, one entry 0. It costs the four seconds
measured for it in the Testcontainers section. The `catch` is broader than it should be. It
swallows any `IOException`, not only this one, but it can't hide a failure. If the seed failed for
another reason, say Fulcio being down, the first real test would fail on the same cause one step
later, never pass.

## A correction to part 20: diderot is on sigstore-java 2.2.0

*No commit: a check of the dependency tree, made while reproducing the bug above.*

Part 20 says diderot uses sigstore-java 2.4.0. It doesn't. The repro's classpath had a
`sigstore-java-2.2.0.jar` in it, and the dependency tree agrees:

```console
$ ./mvnw -q dependency:tree -Dincludes=dev.sigstore
org.sunix:diderot:jar:0.10.0
\- dev.sigstore:sigstore-java:jar:2.2.0:compile
```

I had read 2.4.0's sources, the latest release, and taken it for diderot's. Part 20's conclusion holds
all the same. 2.2.0's TUF client also only accepts P-256 keys, in `Verifiers.newVerifier`:

```java
if (isEcdsaKey(key) && key.getScheme().equals("ecdsa-sha2-nistp256")) {
```

The P-384 support merged upstream is in neither release, so upgrading to 2.4.0 wouldn't change
that. The code this part quotes from Fulcio's and Rekor's clients and from the bundle check is
identical in 2.2.0, and its links now point there.

Part 20 also said Dependabot would propose the upgrade. It hasn't proposed 2.4.0, which has been out
since October. The most likely reason is in `.github/dependabot.yml`: `open-pull-requests-limit: 5`
for Maven, and five Maven pull requests are open, #98 to #102. Until some of them are merged or
closed, Dependabot opens no new Maven pull request, the sigstore-java one included.

## What Sun and I went back and forth on

Sun didn't follow part 20 at first, and talked it over with ChatGPT before coming back. That's
where part 20's "In short" comes from. Sun's question came with it: could we have a staging of our
own, started only for the tests? I said yes, but only after the
spike. Part 20 had already found that sigstore-java can be pointed at local files, but nobody had
checked that its *signer* would accept a Sigstore without a CT log or a timestamp authority. It
won't, and that's the spike's main finding.

Testcontainers was Sun's idea, as a question about Quarkus. I split it in two: Dev Services and
`@QuarkusTest` don't fit tests that never boot the application, but Testcontainers on its own does,
and the `kill -9` above shows what it buys.

Part 20 had said switching the staging tests off was Sun's call, and the call didn't have to be
made: nothing is switched off. The tests run against a real Sigstore on every pull request, and
against staging every day. The only thing a pull request no longer depends on is a server diderot
doesn't run.

## Proof

The runs below are from the first, `docker run` version; the Testcontainers runs are in the
section above. The same class as the goal, without the property:

```console
$ ./mvnw -B test -Dtest=SigningTest
[INFO] Tests run: 5, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 12.51 s -- in org.sunix.diderot.oci.SigningTest
[INFO] Tests run: 5, Failures: 0, Errors: 0, Skipped: 0
[INFO] BUILD SUCCESS
```

Twelve seconds, including starting five servers. These five tests are worth reading again with
the local Sigstore in mind. `verificationFailsClosedWhenSomebodyElseSignedIt` and
`anEmptyPolicyAcceptsASignatureFromAnybody` are the refusals: a genuine signature checked against
the wrong identity has to throw, and it does. `theBundleSaysWhoSignedAndWhoVouchedForThem` reads
`signer@diderot.test` and `http://oidc` back out of a certificate Fulcio issued. If the local stack
were faking anything, those are the tests that would notice.

Then the whole suite, which before this change had 20 errors on `main`:

```console
$ ./mvnw -B verify
[INFO] Tests run: 17, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 27.94 s -- in org.sunix.diderot.core.SignatureVerificationTest
[INFO] Tests run: 2, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 3.619 s -- in org.sunix.diderot.oci.SignatureTravelsWithTheSkillTest
[INFO] Tests run: 5, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 7.129 s -- in org.sunix.diderot.oci.SigningTest
...
[INFO] Tests run: 145, Failures: 0, Errors: 0, Skipped: 0
[INFO] BUILD SUCCESS
[INFO] Total time:  01:23 min
```

145 tests, none skipped. And after a normal exit, the shutdown hook left nothing behind:

```console
$ docker ps -a --format '{{.Names}} {{.Image}}' | grep -E "fulcio|rekor|tesseract|timestamp|nginx"
$ docker network ls | grep diderot-sigstore; echo "left: $?"
left: 1
```

## What this leaves open

**The entry-0 bug is upstream now.** It's
[sigstore/sigstore-java#1396](https://github.com/sigstore/sigstore-java/issues/1396), with a
reproduction that needs no server. Once a release fixes it, the throwaway signature in
`LocalSigstore.start` can go, and with it four seconds of every test run.

**The upgrade is still needed.** This makes diderot's CI independent of staging. It doesn't
protect released binaries the day the *public* root moves to P-384. Only the sigstore-java release
does that, as part 20 said.

**Pinned images don't update themselves.** The digests sit in a Java file, where Dependabot doesn't
look. Moving to newer Fulcio or Rekor versions is a manual change, made the way this one was:
check that the five tests still sign.
