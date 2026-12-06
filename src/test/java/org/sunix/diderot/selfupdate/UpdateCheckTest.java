package org.sunix.diderot.selfupdate;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.Callable;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.sunix.diderot.selfupdate.Installation.Method;

/** The rules of #35, each with a fake GitHub that counts how often it was asked. */
class UpdateCheckTest {

    static final Instant NOW = Instant.parse("2026-12-06T10:00:00Z");

    @TempDir
    Path tmp;

    final AtomicInteger calls = new AtomicInteger();

    private Callable<String> github(String tag) {
        return () -> {
            calls.incrementAndGet();
            return tag;
        };
    }

    private Callable<String> offline() {
        return () -> {
            calls.incrementAndGet();
            throw new IOException("connect timed out");
        };
    }

    private UpdateCheck check(Map<String, String> env, Instant now, Callable<String> latest) {
        return new UpdateCheck(env::get, tmp.resolve("cache/diderot/latest-release"),
                Clock.fixed(now, ZoneOffset.UTC), latest);
    }

    @Test
    void aNewerReleaseIsAnnouncedWithTheCommandForThisInstallation() {
        StringWriter err = new StringWriter();
        Installation viaInstaller = new Installation(Method.INSTALL_SCRIPT, tmp.resolve("home/.local/bin"));

        check(Map.of(), NOW, github("v0.9.0"))
                .notice("0.8.0", viaInstaller, tmp.resolve("home"), new PrintWriter(err, true));

        assertEquals("""

                diderot 0.9.0 is available (you have 0.8.0):
                  curl -fsSL https://raw.githubusercontent.com/sunix/diderot/main/install.sh | sh
                (DIDEROT_NO_UPDATE_CHECK=1 turns this check off.)
                """, err.toString());
    }

    @Test
    void theSameOrAnOlderReleaseSaysNothing() {
        assertEquals(Optional.empty(), check(Map.of(), NOW, github("v0.8.0")).newerThan("0.8.0"));
        assertEquals(Optional.empty(), check(Map.of(), NOW.plus(Duration.ofDays(2)), github("v0.7.1"))
                .newerThan("0.8.0"));
        assertEquals(Optional.empty(), check(Map.of(), NOW.plus(Duration.ofDays(4)), github("v0.9.0"))
                .newerThan("1.0.0-SNAPSHOT"), "a build from main is ahead of the last release");
    }

    @Test
    void oneNetworkCallADayAtMost() {
        assertEquals(Optional.of("0.9.0"), check(Map.of(), NOW, github("v0.9.0")).newerThan("0.8.0"));
        assertEquals(Optional.of("0.9.0"), check(Map.of(), NOW.plus(Duration.ofHours(23)), github("v0.9.1"))
                .newerThan("0.8.0"), "within the day, the cached answer");
        assertEquals(1, calls.get());

        assertEquals(Optional.of("0.9.1"), check(Map.of(), NOW.plus(Duration.ofHours(25)), github("v0.9.1"))
                .newerThan("0.8.0"), "after a day, asked again");
        assertEquals(2, calls.get());
    }

    @Test
    void offlineIsSilentAndNotRetriedOnEveryCommand() {
        assertEquals(Optional.empty(), check(Map.of(), NOW, offline()).newerThan("0.8.0"));
        assertEquals(Optional.empty(), check(Map.of(), NOW.plus(Duration.ofMinutes(5)), offline())
                .newerThan("0.8.0"));

        assertEquals(1, calls.get(), "the failure is cached too: the timeout is paid once a day, not per command");
    }

    @Test
    void offlineKeepsTheLastAnswerItKnew() {
        check(Map.of(), NOW, github("v0.9.0")).newerThan("0.8.0");

        assertEquals(Optional.of("0.9.0"), check(Map.of(), NOW.plus(Duration.ofDays(2)), offline())
                .newerThan("0.8.0"));
    }

    @Test
    void theOptOutComesBeforeAnyFileOrNetwork() {
        assertEquals(Optional.empty(), check(Map.of("DIDEROT_NO_UPDATE_CHECK", "1"), NOW, github("v0.9.0"))
                .newerThan("0.8.0"));

        assertEquals(0, calls.get());
        assertTrue(Files.notExists(tmp.resolve("cache")), "not even the cache directory was created");
    }

    @Test
    void aDamagedCacheIsAnExpiredOne() throws Exception {
        Path cache = tmp.resolve("cache/diderot/latest-release");
        Files.createDirectories(cache.getParent());
        Files.writeString(cache, "checked=yesterday\nlatest=v0.1.0\n");

        assertEquals(Optional.of("0.9.0"), check(Map.of(), NOW, github("v0.9.0")).newerThan("0.8.0"));
        assertEquals(1, calls.get());
    }
}
