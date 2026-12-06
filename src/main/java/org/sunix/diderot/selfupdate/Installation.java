package org.sunix.diderot.selfupdate;

import java.io.IOException;
import java.io.Reader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Optional;
import java.util.Properties;
import java.util.function.Function;

/**
 * How this copy of diderot was installed, and so how to upgrade it (#79).
 *
 * <p>Nothing here is guessed from where the executable happens to live. Each install channel
 * records itself: {@code install.sh} writes {@code $XDG_CONFIG_HOME/diderot/install.properties},
 * the JBang alias passes {@code -Ddiderot.install=jbang}. A wrong upgrade command is worse than
 * none, so when there is no record, the answer says so and points to the releases page.
 *
 * <p>The receipt names the binary it describes, and is believed only by that binary: a copy deleted
 * by hand, or a second copy installed some other way, never reads a record that is not its own.
 */
public record Installation(Method method, Path installDir) {

    public static final String RELEASES = "https://github.com/sunix/diderot/releases/latest";
    public static final String INSTALLER = "https://raw.githubusercontent.com/sunix/diderot/main/install.sh";

    public enum Method {
        /** {@code curl … install.sh | sh}, with a receipt naming this binary. */
        INSTALL_SCRIPT,
        /** {@code jbang app install diderot@sunix}, or {@code jbang diderot@sunix}. */
        JBANG,
        /** A native binary with no record of how it got here: downloaded by hand, or moved. */
        NATIVE_UNKNOWN,
        /** {@code java -jar diderot.jar}: there is nothing to upgrade in place. */
        JAR
    }

    /** What the receipt, the system properties and the runtime say, for this process. */
    public static Installation detect() {
        return detect(System::getProperty, receiptPath(System::getenv), ownExecutable(), inNativeImage());
    }

    static Installation detect(Function<String, String> properties, Path receipt, Optional<Path> executable,
            boolean nativeImage) {
        if ("jbang".equals(properties.apply("diderot.install"))) {
            return new Installation(Method.JBANG, null);
        }
        if (nativeImage) {
            Optional<Installation> recorded = readReceipt(receipt, executable);
            if (recorded.isPresent()) {
                return recorded.get();
            }
            return new Installation(Method.NATIVE_UNKNOWN, null);
        }
        return new Installation(Method.JAR, null);
    }

    /** {@code $XDG_CONFIG_HOME/diderot/install.properties}, next to the catalog list. */
    public static Path receiptPath(Function<String, String> env) {
        String xdg = env.apply("XDG_CONFIG_HOME");
        Path base = xdg != null && !xdg.isBlank() ? Path.of(xdg)
                : Path.of(System.getProperty("user.home"), ".config");
        return base.resolve("diderot").resolve("install.properties");
    }

    private static Optional<Installation> readReceipt(Path receipt, Optional<Path> executable) {
        if (executable.isEmpty() || !Files.isRegularFile(receipt)) {
            return Optional.empty();
        }
        Properties props = new Properties();
        try (Reader reader = Files.newBufferedReader(receipt)) {
            props.load(reader);
            String binary = props.getProperty("binary");
            if (!"install-script".equals(props.getProperty("method")) || binary == null
                    || !sameFile(Path.of(binary), executable.get())) {
                return Optional.empty();
            }
            String dir = props.getProperty("install_dir");
            return Optional.of(new Installation(Method.INSTALL_SCRIPT,
                    dir != null ? Path.of(dir) : Path.of(binary).getParent()));
        } catch (IOException | RuntimeException e) {
            // An unreadable receipt is no receipt: never a reason for a command to fail.
            return Optional.empty();
        }
    }

    private static boolean sameFile(Path a, Path b) {
        try {
            return Files.isSameFile(a, b);
        } catch (IOException e) {
            return false;
        }
    }

    private static Optional<Path> ownExecutable() {
        return ProcessHandle.current().info().command().map(Path::of);
    }

    private static boolean inNativeImage() {
        return System.getProperty("org.graalvm.nativeimage.imagecode") != null;
    }

    /** One line saying how this copy was installed, for {@code diderot --version}. */
    public String described() {
        return switch (method) {
            case INSTALL_SCRIPT -> "installed with install.sh in " + installDir;
            case JBANG -> "installed with JBang";
            case NATIVE_UNKNOWN -> "native binary, with no record of how it was installed";
            case JAR -> "running from a jar";
        };
    }

    /** The command that upgrades this copy, or empty when no command would be honest. */
    public Optional<String> upgradeCommand(Path home) {
        return switch (method) {
            case INSTALL_SCRIPT -> Optional.of("curl -fsSL " + INSTALLER + " | "
                    + (installDir == null || installDir.equals(home.resolve(".local/bin")) ? ""
                            : "DIDEROT_INSTALL_DIR=" + installDir + " ")
                    + "sh");
            case JBANG -> Optional.of("jbang app install --force diderot@sunix");
            case NATIVE_UNKNOWN, JAR -> Optional.empty();
        };
    }

    /** What to tell somebody who wants the new release: the command, or where to get it. */
    public String upgradeAdvice(Path home) {
        return upgradeCommand(home).orElse(method == Method.JAR
                ? "download diderot.jar from " + RELEASES
                : "download it from " + RELEASES + ", or reinstall with the one-liner in the README");
    }
}
