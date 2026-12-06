package org.sunix.diderot.selfupdate;

import java.io.IOException;
import java.io.InputStream;
import java.io.PrintWriter;
import java.io.Reader;
import java.net.HttpURLConnection;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import java.util.Properties;
import java.util.concurrent.Callable;
import java.util.function.Function;

import org.semver4j.Semver;
import org.sunix.diderot.BuildVersionProvider;

import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * Notices when a newer diderot has been released, and says how to upgrade this copy (#35).
 *
 * <p>The rules it obeys: it never breaks a run (every failure is swallowed, nothing changes the
 * exit code), it costs at most one network call a day (the answer, or the failure, is cached), it
 * speaks once, on stderr, after the command's own output, and {@code DIDEROT_NO_UPDATE_CHECK} turns
 * it off before any file or network is touched. Only {@code update} and {@code push} call it: they
 * already need the network, while {@code install} and {@code status} stay offline.
 *
 * <p>GitHub's {@code /releases/latest} is the newest release that is not a pre-release, so nobody is
 * told about a release candidate they never asked for.
 */
public final class UpdateCheck {

    static final String LATEST_API = "https://api.github.com/repos/sunix/diderot/releases/latest";
    static final Duration TTL = Duration.ofDays(1);
    private static final int TIMEOUT_MILLIS = 2000;

    private final Function<String, String> env;
    private final Path cache;
    private final Clock clock;
    private final Callable<String> latestTag;

    UpdateCheck(Function<String, String> env, Path cache, Clock clock, Callable<String> latestTag) {
        this.env = env;
        this.cache = cache;
        this.clock = clock;
        this.latestTag = latestTag;
    }

    /** Prints the notice on {@code err} when there is something to say, and never throws. */
    public static void noticeIfNewer(PrintWriter err) {
        try {
            UpdateCheck check = new UpdateCheck(System::getenv, cachePath(System::getenv), Clock.systemUTC(),
                    UpdateCheck::fetchLatestTag);
            check.notice(BuildVersionProvider.version(), Installation.detect(),
                    Path.of(System.getProperty("user.home")), err);
        } catch (RuntimeException e) {
            // Never a reason for a command to fail, nor to print a stack trace.
        }
    }

    void notice(String current, Installation installation, Path home, PrintWriter err) {
        newerThan(current).ifPresent(latest -> {
            err.println();
            err.printf("diderot %s is available (you have %s):%n", latest, current);
            err.println("  " + installation.upgradeAdvice(home));
            err.println("(DIDEROT_NO_UPDATE_CHECK=1 turns this check off.)");
            err.flush();
        });
    }

    /** The latest release, without its {@code v}, when it is newer than {@code current}. */
    Optional<String> newerThan(String current) {
        String off = env.apply("DIDEROT_NO_UPDATE_CHECK");
        if (off != null && !off.isBlank()) {
            return Optional.empty();
        }
        Semver mine = Semver.parse(current);
        if (mine == null) {
            return Optional.empty();
        }
        return latest().map(UpdateCheck::withoutV)
                .filter(latest -> {
                    Semver theirs = Semver.parse(latest);
                    return theirs != null && theirs.isGreaterThan(mine);
                });
    }

    /** From the cache when it is younger than a day, otherwise from GitHub, and cached either way. */
    private Optional<String> latest() {
        Instant now = clock.instant();
        Properties cached = readCache();
        String checked = cached.getProperty("checked");
        if (checked != null) {
            try {
                if (Duration.between(Instant.ofEpochSecond(Long.parseLong(checked)), now).compareTo(TTL) < 0) {
                    return Optional.ofNullable(cached.getProperty("latest")).filter(s -> !s.isBlank());
                }
            } catch (NumberFormatException ignored) {
                // A damaged cache is an expired one.
            }
        }
        String tag;
        try {
            tag = latestTag.call();
        } catch (Exception e) {
            // Offline, rate-limited, firewalled: remember that it was tried, so the next command
            // does not pay the timeout again, and keep the last answer that was known.
            tag = cached.getProperty("latest", "");
        }
        writeCache(now, tag);
        return Optional.ofNullable(tag).filter(s -> !s.isBlank());
    }

    private Properties readCache() {
        Properties props = new Properties();
        if (Files.isRegularFile(cache)) {
            try (Reader reader = Files.newBufferedReader(cache)) {
                props.load(reader);
            } catch (IOException | RuntimeException ignored) {
                // Unreadable means empty.
            }
        }
        return props;
    }

    private void writeCache(Instant now, String tag) {
        try {
            Files.createDirectories(cache.getParent());
            Files.writeString(cache, "checked=" + now.getEpochSecond() + "\nlatest=" + (tag == null ? "" : tag) + "\n");
        } catch (IOException | RuntimeException ignored) {
            // A read-only home only means checking again next time.
        }
    }

    /** {@code $XDG_CACHE_HOME/diderot/latest-release}, next to the git and OCI caches. */
    static Path cachePath(Function<String, String> env) {
        String xdg = env.apply("XDG_CACHE_HOME");
        Path base = xdg != null && !xdg.isBlank() ? Path.of(xdg)
                : Path.of(System.getProperty("user.home"), ".cache");
        return base.resolve("diderot").resolve("latest-release");
    }

    private static String withoutV(String tag) {
        return tag.startsWith("v") ? tag.substring(1) : tag;
    }

    private static String fetchLatestTag() throws IOException {
        HttpURLConnection connection = (HttpURLConnection) URI.create(LATEST_API).toURL().openConnection();
        connection.setConnectTimeout(TIMEOUT_MILLIS);
        connection.setReadTimeout(TIMEOUT_MILLIS);
        connection.setRequestProperty("Accept", "application/vnd.github+json");
        connection.setRequestProperty("User-Agent", "diderot");
        try (InputStream in = connection.getInputStream()) {
            String tag = new ObjectMapper().readTree(in).path("tag_name").asText("");
            if (tag.isBlank()) {
                throw new IOException("no tag_name in " + LATEST_API);
            }
            return tag;
        } finally {
            connection.disconnect();
        }
    }
}
