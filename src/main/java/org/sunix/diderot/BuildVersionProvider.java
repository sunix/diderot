package org.sunix.diderot;

import java.nio.file.Path;

import org.eclipse.microprofile.config.ConfigProvider;
import org.sunix.diderot.selfupdate.Installation;

import picocli.CommandLine.IVersionProvider;

/**
 * Reports the version Maven actually built, rather than a string hand-maintained in an
 * annotation. Release automation bumps the pom; a hardcoded literal would quietly keep
 * claiming the old number in every published binary.
 *
 * <p>It also says how this copy was installed and how to upgrade it (#79): the one place a person
 * debugging an upgrade notice would look first.
 */
public class BuildVersionProvider implements IVersionProvider {

    public static String version() {
        return ConfigProvider.getConfig()
                .getOptionalValue("quarkus.application.version", String.class)
                .orElse("unknown");
    }

    @Override
    public String[] getVersion() {
        Installation installation = Installation.detect();
        Path home = Path.of(System.getProperty("user.home"));
        return new String[] {
                "diderot " + version(),
                installation.described(),
                "upgrade: " + installation.upgradeAdvice(home) };
    }
}
