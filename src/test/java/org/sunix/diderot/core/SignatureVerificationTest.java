package org.sunix.diderot.core;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.io.IOException;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.api.io.TempDir;
import org.sunix.diderot.git.GitCli;
import org.sunix.diderot.oci.OrasClient;
import org.sunix.diderot.oci.Signing;
import org.sunix.diderot.testutil.Git;
import org.sunix.diderot.testutil.SigstoreConformanceToken;

import dev.sigstore.oidc.client.OidcClients;
import dev.sigstore.oidc.client.TokenStringOidcClient;

/**
 * What a pinned signer is worth, end to end: a skill pushed to a real registry, signed for real
 * against sigstore's staging instance, and resolved by a project that pins who may sign it. The
 * cases that matter are the refusals — wrong signer, and no signature at all — and what they leave
 * behind, which must be nothing. Skipped without a container runtime or a path to the test token.
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class SignatureVerificationTest {

    /** Who sigstore's published testing token authenticates as. */
    private static final String IDENTITY = "untrusted-sa@sigstore-conformance.iam.gserviceaccount.com";
    private static final String ISSUER = "https://accounts.google.com";
    /** The publisher a project trusts — and nobody who can sign in these tests. */
    private static final String PUBLISHER =
            "https://github.com/sunix/ai-skills/.github/workflows/push-skill-to-oci.yml@refs/heads/main";

    static String containerId;
    static String registryHostPort;
    static Signing signing;

    @TempDir
    Path tmp;

    @BeforeAll
    void startRegistryAndSigner() throws Exception {
        try {
            Git.run(Path.of("."), "docker", "version");
        } catch (Exception e) {
            assumeTrue(false, "docker not available: " + e.getMessage());
        }
        containerId = Git.run(Path.of("."), "docker", "run", "-d", "--rm",
                "-p", "127.0.0.1:0:5000", "registry:2").trim();
        registryHostPort = Git.run(Path.of("."), "docker", "port", containerId, "5000/tcp")
                .trim().lines().findFirst().orElseThrow();
        HttpClient http = HttpClient.newHttpClient();
        HttpRequest ping = HttpRequest.newBuilder(URI.create("http://" + registryHostPort + "/v2/")).build();
        long deadline = System.currentTimeMillis() + 30_000;
        while (true) {
            try {
                http.send(ping, HttpResponse.BodyHandlers.discarding());
                break;
            } catch (Exception e) {
                if (System.currentTimeMillis() > deadline) {
                    throw new IllegalStateException("registry:2 did not become ready", e);
                }
                Thread.sleep(300);
            }
        }
        try {
            SigstoreConformanceToken.fetch();
        } catch (Exception e) {
            assumeTrue(false, "sigstore conformance-testing token unreachable: " + e.getMessage());
        }
        signing = Signing.staging(
                OidcClients.of(TokenStringOidcClient.from(SigstoreConformanceToken.provider())));
    }

    @AfterAll
    void stopRegistry() throws Exception {
        if (containerId != null) {
            Git.run(Path.of("."), "docker", "rm", "-f", containerId);
        }
    }

    @Test
    void updateVerifiesAndRecordsTheSignerItPinned() throws Exception {
        String repository = publishSigned("trusted");
        Path project = project("trusted-consumer", repository, IDENTITY, ISSUER);
        StringWriter output = new StringWriter();

        LockFile lock = workspace(project, output).update();

        assertEquals(IDENTITY, lock.skills.get(0).signer.identity,
                "the lock records who was verified, so a human can read it back");
        assertEquals(ISSUER, lock.skills.get(0).signer.issuer);
        assertTrue(output.toString().contains("signer ok"), output.toString());
    }

    @Test
    void theOneLineAddPrintsSaysTheSignatureWasChecked() throws Exception {
        String repository = publishSigned("add-reports");
        Path project = Files.createDirectories(tmp.resolve("add-reports-consumer"));
        Manifest.ManifestSkill skill = new Manifest.ManifestSkill();
        skill.name = "making-of";
        skill.source = "oci://" + repository;
        skill.version = "v1";
        skill.signer = new Signer(IDENTITY, ISSUER);
        StringWriter output = new StringWriter();

        LockFile.LockedSkill locked = workspace(project, output).resolve(skill);

        assertEquals(IDENTITY, locked.signer.identity);
        assertTrue(output.toString().contains("signer ok"),
                "`add` resolves through the same check as `update`, and has to say so: a line that "
                        + "omits it reads exactly like a project where nothing was verified — "
                        + output);
    }

    @Test
    void updateFailsClosedWhenSomebodyElseSignedIt() throws Exception {
        String repository = publishSigned("wrong-signer");
        Path project = project("wrong-signer-consumer", repository, PUBLISHER, ISSUER);

        IOException refusal = assertThrows(IOException.class,
                () -> workspace(project, new StringWriter()).update());

        assertTrue(refusal.getMessage().contains("not by the expected signer"), refusal.getMessage());
        assertTrue(refusal.getMessage().contains(PUBLISHER), "the refusal names what was expected");
        assertTrue(refusal.getMessage().contains(IDENTITY), "and who actually signed it");
        assertFalse(Files.exists(project.resolve("diderot.lock")),
                "nothing was written: the project keeps whatever it had");
    }

    @Test
    void updateFailsClosedWhenNothingIsSignedAtAll() throws Exception {
        String repository = publishUnsigned("unsigned");
        Path project = project("unsigned-consumer", repository, IDENTITY, ISSUER);

        IOException refusal = assertThrows(IOException.class, () -> workspace(project, new StringWriter()).update());

        assertTrue(refusal.getMessage().contains("carries no signature"), refusal.getMessage());
        assertFalse(Files.exists(project.resolve("diderot.lock")));
    }

    @Test
    void installReChecksInsteadOfTrustingTheLock() throws Exception {
        String repository = publishSigned("shared-lock");
        Path project = project("shared-lock-consumer", repository, IDENTITY, ISSUER);
        workspace(project, new StringWriter()).update();
        workspace(project, new StringWriter()).install(null);

        // The lockfile stays exactly as a teammate produced it; only the pin changes — which is
        // what a project does the day it learns who its publisher actually is.
        Files.writeString(project.resolve("diderot.yaml"),
                manifestYaml(repository, PUBLISHER, ISSUER));

        // install re-checks, and never asks: changing who is trusted is update's job.
        IOException refusal = assertThrows(IOException.class,
                () -> workspace(project, new StringWriter()).confirmingWith(neverAsked()).install(null));
        assertTrue(refusal.getMessage().contains("not by the expected signer"), refusal.getMessage());
    }

    @Test
    void anUnpinnedSkillIsInstalledWithoutAnyCheck() throws Exception {
        String repository = publishUnsigned("no-pin");
        Path project = project("no-pin-consumer", repository, null, null);
        StringWriter output = new StringWriter();

        LockFile lock = workspace(project, output).update();

        assertEquals(null, lock.skills.get(0).signer, "nothing pinned, nothing recorded");
        assertFalse(output.toString().contains("signer ok"));
    }

    // --- #63: a signer the project has not trusted yet is shown and has to be confirmed -------

    @Test
    void addShowsTheSignerAndPinsItOnceConfirmed() throws Exception {
        String repository = publishSigned("add-confirmed");
        Manifest.ManifestSkill skill = unpinnedSkill(repository);
        StringWriter output = new StringWriter();
        List<String> asked = new ArrayList<>();

        LockFile.LockedSkill locked = workspace(tmp.resolve("add-confirmed-consumer"), output)
                .confirmingWith(answering(true, asked))
                .resolve(skill, Workspace.UnpinnedSigner.REQUIRE);

        assertEquals(List.of("  Trust this signer for making-of?"), asked);
        assertTrue(output.toString().contains("signed by   " + IDENTITY),
                "the identity is on screen before the question: " + output);
        assertEquals(IDENTITY, skill.signer.identity, "accepted means pinned in the entry add writes");
        assertEquals(ISSUER, skill.signer.issuer);
        assertEquals(IDENTITY, locked.signer.identity, "and verified, so the lock says so");
    }

    @Test
    void addRefusesWhenTheSignerIsDeclined() throws Exception {
        String repository = publishSigned("add-declined");
        Manifest.ManifestSkill skill = unpinnedSkill(repository);

        IOException refusal = assertThrows(IOException.class,
                () -> workspace(tmp.resolve("add-declined-consumer"), new StringWriter())
                        .confirmingWith(answering(false, new ArrayList<>()))
                        .resolve(skill, Workspace.UnpinnedSigner.REQUIRE));

        assertTrue(refusal.getMessage().contains("not trusted"), refusal.getMessage());
        assertEquals(null, skill.signer);
    }

    @Test
    void addWithNoTerminalRefusesAndSaysHowToProceed() throws Exception {
        String repository = publishSigned("add-headless");
        Manifest.ManifestSkill skill = unpinnedSkill(repository);
        StringWriter output = new StringWriter();

        IOException refusal = assertThrows(IOException.class,
                () -> workspace(tmp.resolve("add-headless-consumer"), output)
                        .confirmingWith(Confirm.nobody())
                        .resolve(skill, Workspace.UnpinnedSigner.REQUIRE));

        // The identity is printed first: the refusal tells the reader to look at it.
        assertTrue(output.toString().contains("signed by   " + IDENTITY), output.toString());
        assertEquals("Skill 'making-of' is signed, and there is no terminal to confirm the signer on."
                + " Read the identity above, then pass --yes to trust it, or --no-pin-signer to"
                + " declare the skill without a signer. Nothing was written.", refusal.getMessage());
    }

    @Test
    void anUnsignedSkillIsAddedWithoutAQuestion() throws Exception {
        String repository = publishUnsigned("add-unsigned");
        Manifest.ManifestSkill skill = unpinnedSkill(repository);

        workspace(tmp.resolve("add-unsigned-consumer"), new StringWriter())
                .confirmingWith(neverAsked())
                .resolve(skill, Workspace.UnpinnedSigner.REQUIRE);

        assertEquals(null, skill.signer, "nothing signed, nothing to confirm");
    }

    @Test
    void updateDoesNotAskAboutASignerAlreadyPinned() throws Exception {
        String repository = publishSigned("update-same");
        Path project = project("update-same-consumer", repository, IDENTITY, ISSUER);
        String manifest = Files.readString(project.resolve("diderot.yaml"));

        workspace(project, new StringWriter()).confirmingWith(neverAsked()).update();

        assertEquals(manifest, Files.readString(project.resolve("diderot.yaml")));
    }

    @Test
    void updateOffersToPinASignedSkillWithNoPinnedSigner() throws Exception {
        String repository = publishSigned("update-offer");
        Path project = project("update-offer-consumer", repository, null, null);
        List<String> asked = new ArrayList<>();

        LockFile lock = workspace(project, new StringWriter())
                .confirmingWith(answering(true, asked)).update();

        assertEquals(List.of("  Pin this signer for making-of in diderot.yaml?"), asked);
        assertEquals(manifestYaml(repository, IDENTITY, ISSUER),
                Files.readString(project.resolve("diderot.yaml")),
                "the pin lands in the entry, and only there");
        assertEquals(IDENTITY, lock.skills.get(0).signer.identity);
    }

    @Test
    void updateWithNoTerminalLeavesAnUnpinnedSkillAsItWas() throws Exception {
        String repository = publishSigned("update-offer-headless");
        Path project = project("update-offer-headless-consumer", repository, null, null);
        StringWriter output = new StringWriter();

        LockFile lock = workspace(project, output).confirmingWith(Confirm.nobody()).update();

        assertEquals(manifestYaml(repository, null, null), Files.readString(project.resolve("diderot.yaml")),
                "it never pinned before, so a pipeline running update is not broken by this");
        assertEquals(null, lock.skills.get(0).signer);
        assertTrue(output.toString().contains("update --yes"), output.toString());
    }

    @Test
    void updateAsksBeforeTrustingANewSignerAndRePinsOnYes() throws Exception {
        String repository = publishSigned("update-changed");
        Path project = project("update-changed-consumer", repository, PUBLISHER, ISSUER);
        StringWriter output = new StringWriter();
        List<String> asked = new ArrayList<>();

        LockFile lock = workspace(project, output).confirmingWith(answering(true, asked)).update();

        assertEquals(List.of("  Trust the new signer for making-of?"), asked);
        assertTrue(output.toString().contains("pinned      " + PUBLISHER), "what was trusted before: " + output);
        assertTrue(output.toString().contains("signed by   " + IDENTITY), "and who signs it now: " + output);
        assertEquals(manifestYaml(repository, IDENTITY, ISSUER), Files.readString(project.resolve("diderot.yaml")));
        assertEquals(IDENTITY, lock.skills.get(0).signer.identity);
    }

    @Test
    void updateKeepsRefusingANewSignerThatIsDeclinedOrCannotBeAskedAbout() throws Exception {
        String repository = publishSigned("update-changed-no");
        Path project = project("update-changed-no-consumer", repository, PUBLISHER, ISSUER);
        String manifest = Files.readString(project.resolve("diderot.yaml"));

        IOException declined = assertThrows(IOException.class, () -> workspace(project, new StringWriter())
                .confirmingWith(answering(false, new ArrayList<>())).update());
        IOException headless = assertThrows(IOException.class, () -> workspace(project, new StringWriter())
                .confirmingWith(Confirm.nobody()).update());

        // The registry digest changes with every run, so it is masked before comparing.
        String refused = "Skill 'making-of': " + repository + "@sha256:… is signed, but not by the expected signer.\n"
                + "       expected  " + PUBLISHER + "\n"
                + "       found     " + IDENTITY + "\n"
                + "       Nothing was written.";
        assertEquals(refused, withoutDigest(declined.getMessage()), "no: the refusal as before");
        assertEquals(refused + "\n       No terminal to confirm the new signer on: run in a terminal, or pass"
                + " --yes once you have read the identity above.", withoutDigest(headless.getMessage()),
                "nobody to ask: the same refusal, then the way forward");
        assertEquals(manifest, Files.readString(project.resolve("diderot.yaml")));
        assertFalse(Files.exists(project.resolve("diderot.lock")), "nothing was written");
    }

    @Test
    void aRefusalLaterInTheManifestLeavesAnEarlierConfirmedPinUnwritten() throws Exception {
        // First skill: pinned to PUBLISHER, now signed by IDENTITY, so update asks and gets a yes.
        // Second skill: pins a signer but carries no signature, so it refuses after that yes.
        String changed = publishSigned("pin-then-refuse-changed");
        String unsigned = publishUnsigned("pin-then-refuse-unsigned");
        Path project = tmp.resolve("pin-then-refuse-consumer");
        Files.createDirectories(project);
        String manifest = """
                skills:
                  - name: making-of
                    source: oci://%s
                    version: v1
                    signer:
                      identity: %s
                      issuer: %s
                  - name: other
                    source: oci://%s
                    version: v1
                    signer:
                      identity: %s
                      issuer: %s
                targets: [claude]
                """.formatted(changed, PUBLISHER, ISSUER, unsigned, IDENTITY, ISSUER);
        Files.writeString(project.resolve("diderot.yaml"), manifest);
        List<String> asked = new ArrayList<>();

        IOException refusal = assertThrows(IOException.class,
                () -> workspace(project, new StringWriter()).confirmingWith(answering(true, asked)).update());

        assertEquals(List.of("  Trust the new signer for making-of?"), asked, "the yes was given");
        assertTrue(refusal.getMessage().contains("carries no signature"), refusal.getMessage());
        assertEquals(manifest, Files.readString(project.resolve("diderot.yaml")),
                "the confirmed pin is not written when the run as a whole refuses");
        assertFalse(Files.exists(project.resolve("diderot.lock")), "nothing was written");
    }

    @Test
    void aSignatureCopiedFromOtherBytesIsRefusedWithoutAQuestion() throws Exception {
        // A genuine staging signature, but over a different SKILL.md: what somebody gets by copying
        // a real bundle onto content they changed. Its certificate names a real identity.
        Path otherBytes = tmp.resolve("other-bytes");
        Files.createDirectories(otherBytes);
        Files.writeString(otherBytes.resolve("SKILL.md"), "---\nname: making-of\n---\nSomething else.\n");
        String copied = signing.signDigest(ContentDigest.sha256Of(otherBytes));
        String repository = registryHostPort + "/skills/copied-signature";
        new OrasClient(tmp.resolve("cache-copied")).push(skillDirectory("copied-signature"), repository + ":v1", copied);
        Path project = project("copied-signature-consumer", repository, PUBLISHER, ISSUER);
        StringWriter output = new StringWriter();

        IOException refusal = assertThrows(IOException.class,
                () -> workspace(project, output).confirmingWith(neverAsked()).update());

        assertTrue(refusal.getMessage().contains("not by the expected signer"), refusal.getMessage());
        assertFalse(output.toString().contains("signed by"), "never shown as a signer to trust: " + output);
        assertFalse(Files.exists(project.resolve("diderot.lock")), "nothing was written");
    }

    private static Manifest.ManifestSkill unpinnedSkill(String repository) {
        Manifest.ManifestSkill skill = new Manifest.ManifestSkill();
        skill.name = "making-of";
        skill.source = "oci://" + repository;
        skill.version = "v1";
        return skill;
    }

    private static Confirm answering(boolean answer, List<String> asked) {
        return question -> {
            asked.add(question);
            return Optional.of(answer);
        };
    }

    private static String withoutDigest(String message) {
        return message.replaceAll("@sha256:[0-9a-f]+", "@sha256:…");
    }

    private static Confirm neverAsked() {
        return question -> {
            throw new AssertionError("asked when nothing needed confirming: " + question);
        };
    }

    /** Publishes a skill with a real staging signature over its content, riding in the manifest. */
    private String publishSigned(String name) throws Exception {
        Path skillDir = skillDirectory(name);
        String repository = registryHostPort + "/skills/" + name;
        String bundle = signing.signDigest(ContentDigest.sha256Of(skillDir));
        new OrasClient(tmp.resolve("cache-" + name)).push(skillDir, repository + ":v1", bundle);
        return repository;
    }

    private String publishUnsigned(String name) throws Exception {
        String repository = registryHostPort + "/skills/" + name;
        new OrasClient(tmp.resolve("cache-" + name)).push(skillDirectory(name), repository + ":v1");
        return repository;
    }

    private Path skillDirectory(String name) throws Exception {
        Path skillDir = tmp.resolve("skills").resolve(name).resolve("making-of");
        Files.createDirectories(skillDir);
        Files.writeString(skillDir.resolve("SKILL.md"), "---\nname: making-of\n---\nInstructions.\n");
        return skillDir;
    }

    private Path project(String name, String repository, String identity, String issuer) throws Exception {
        Path project = tmp.resolve(name);
        Files.createDirectories(project);
        Files.writeString(project.resolve("diderot.yaml"), manifestYaml(repository, identity, issuer));
        return project;
    }

    private static String manifestYaml(String repository, String identity, String issuer) {
        String pin = identity == null ? "" : """
                    signer:
                      identity: %s
                      issuer: %s
                """.formatted(identity, issuer);
        return """
                skills:
                  - name: making-of
                    source: oci://%s
                    version: v1
                %stargets: [claude]
                """.formatted(repository, pin);
    }

    private Workspace workspace(Path project, StringWriter output) {
        return new Workspace(project, new GitCli(tmp.resolve("git-cache")),
                new OrasClient(tmp.resolve("oci-cache")), signing, new PrintWriter(output, true));
    }
}
