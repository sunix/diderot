package org.sunix.diderot.selfupdate;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.sunix.diderot.selfupdate.Installation.Method;

/** Each channel records itself, and a record is believed only by the binary it names. */
class InstallationTest {

    @TempDir
    Path tmp;

    Path home;
    Path receipt;
    Path binary;

    @BeforeEach
    void setUp() throws Exception {
        home = tmp.resolve("home");
        receipt = home.resolve(".config/diderot/install.properties");
        binary = home.resolve(".local/bin/diderot");
        Files.createDirectories(binary.getParent());
        Files.writeString(binary, "pretend binary");
    }

    private void writeReceipt(Path recordedBinary) throws Exception {
        Files.createDirectories(receipt.getParent());
        Files.writeString(receipt, """
                # Written by install.sh.
                method=install-script
                binary=%s
                install_dir=%s
                version=v0.8.0
                """.formatted(recordedBinary, recordedBinary.getParent()));
    }

    private Installation detect(Map<String, String> properties, Optional<Path> executable, boolean nativeImage) {
        return Installation.detect(properties::get, receipt, executable, nativeImage);
    }

    @Test
    void theInstallerReceiptGivesTheInstallerCommand() throws Exception {
        writeReceipt(binary);

        Installation found = detect(Map.of(), Optional.of(binary), true);

        assertEquals(Method.INSTALL_SCRIPT, found.method());
        assertEquals("curl -fsSL " + Installation.INSTALLER + " | sh", found.upgradeCommand(home).orElseThrow());
    }

    @Test
    void aCustomInstallDirTravelsToTheShellThatRunsTheInstaller() throws Exception {
        Path elsewhere = tmp.resolve("opt/bin/diderot");
        Files.createDirectories(elsewhere.getParent());
        Files.writeString(elsewhere, "pretend binary");
        writeReceipt(elsewhere);

        String command = detect(Map.of(), Optional.of(elsewhere), true).upgradeCommand(home).orElseThrow();

        // `DIDEROT_INSTALL_DIR=… curl … | sh` would set it for curl, not for the installer.
        assertEquals("curl -fsSL " + Installation.INSTALLER + " | DIDEROT_INSTALL_DIR="
                + elsewhere.getParent() + " sh", command);
    }

    @Test
    void aReceiptForAnotherBinaryIsNotBelieved() throws Exception {
        writeReceipt(binary);
        Path downloadedByHand = tmp.resolve("Downloads/diderot");
        Files.createDirectories(downloadedByHand.getParent());
        Files.writeString(downloadedByHand, "another copy");

        Installation found = detect(Map.of(), Optional.of(downloadedByHand), true);

        assertEquals(Method.NATIVE_UNKNOWN, found.method());
        assertTrue(found.upgradeCommand(home).isEmpty(), "no command it cannot stand behind");
        assertTrue(found.upgradeAdvice(home).contains(Installation.RELEASES), found.upgradeAdvice(home));
    }

    @Test
    void aReceiptWhoseBinaryWasDeletedIsNotBelieved() throws Exception {
        writeReceipt(home.resolve(".local/bin/gone"));

        assertEquals(Method.NATIVE_UNKNOWN, detect(Map.of(), Optional.of(binary), true).method());
    }

    @Test
    void aDamagedReceiptIsNoReceipt() throws Exception {
        Files.createDirectories(receipt.getParent());
        Files.writeString(receipt, "method=install-script\nbinary=\0\n");

        assertEquals(Method.NATIVE_UNKNOWN, detect(Map.of(), Optional.of(binary), true).method());
    }

    @Test
    void theJbangAliasSaysSoItself() {
        Installation found = detect(Map.of("diderot.install", "jbang"), Optional.empty(), false);

        assertEquals(Method.JBANG, found.method());
        assertEquals("jbang app install --force diderot@sunix", found.upgradeCommand(home).orElseThrow());
    }

    @Test
    void aBareJarHasNothingToUpgradeInPlace() throws Exception {
        writeReceipt(binary);

        Installation found = detect(Map.of(), Optional.of(binary), false);

        assertEquals(Method.JAR, found.method(), "a receipt describes a native binary, never a jar");
        assertTrue(found.upgradeAdvice(home).startsWith("download diderot.jar from "), found.upgradeAdvice(home));
    }
}
