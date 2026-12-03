package org.sunix.diderot.core;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.List;

import org.junit.jupiter.api.Test;
import org.sunix.diderot.core.Changelog.Release;

/** Release notes as release-please writes them in each skill directory, read as plain lines. */
class ChangelogTest {

    /** Copied from ai-skills' skills/documentation/making-of/CHANGELOG.md, trimmed to two releases. */
    static final String RELEASE_PLEASE = """
            # Changelog

            ## [1.4.0](https://github.com/sunix/ai-skills/compare/making-of-v1.3.0...making-of-v1.4.0) (2026-09-02)


            ### Features

            * **making-of:** repeat goal/built/proof per point, paired on the same test ([#39](https://github.com/sunix/ai-skills/issues/39)) ([5c9701f](https://github.com/sunix/ai-skills/commit/5c9701fe4f5a8770a799bffdbb839c0de5675cb7))

            ## [1.3.0](https://github.com/sunix/ai-skills/compare/making-of-v1.2.0...making-of-v1.3.0) (2026-08-31)


            ### Features

            * **making-of:** annotated screenshots when a session drives a UI ([#37](https://github.com/sunix/ai-skills/issues/37)) ([0a1b2c3](https://github.com/sunix/ai-skills/commit/0a1b2c3d4e5f60718293a4b5c6d7e8f901234567))


            ### Bug Fixes

            * keep the index in sync ([9f8e7d6](https://github.com/sunix/ai-skills/commit/9f8e7d6c5b4a39281706f5e4d3c2b1a098765432))
            """;

    @Test
    void releasePleaseNotesBecomeOneLinePerChangeWithoutScopeOrCommit() {
        assertEquals(List.of(
                new Release("1.4.0", List.of("repeat goal/built/proof per point, paired on the same test (#39)")),
                new Release("1.3.0", List.of("annotated screenshots when a session drives a UI (#37)",
                        "keep the index in sync"))),
                Changelog.parse(RELEASE_PLEASE));
    }

    @Test
    void newerThanIsWhatIsListedAboveTheGivenVersion() {
        List<Release> releases = Changelog.parse(RELEASE_PLEASE);

        assertEquals(List.of("1.4.0"), Changelog.newerThan(releases, "1.3.0").stream().map(Release::version).toList());
        assertEquals(List.of(), Changelog.newerThan(releases, "1.4.0"));
        assertEquals(releases, Changelog.newerThan(releases, null), "nothing says where the reader is: everything");
    }

    @Test
    void anythingElseGivesNoReleasesRatherThanAnError() {
        assertEquals(List.of(), Changelog.parse("# Notes\n\nWe changed things.\n- a bullet before any release\n"));
        assertEquals(List.of(new Release("2.0.0", List.of("plain"))), Changelog.parse("## 2.0.0\n- plain\n"),
                "a heading without a link still names a release");
    }
}
