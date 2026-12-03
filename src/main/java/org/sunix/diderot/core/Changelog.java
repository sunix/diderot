package org.sunix.diderot.core;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The release notes a skill carries in its own {@code CHANGELOG.md}, as release-please writes them:
 * newest first, one {@code ## [1.4.0](…) (date)} heading per release, one bullet per change. It is a
 * convention, not a guarantee, so anything that doesn't look like it gives no releases rather than
 * an error.
 */
public final class Changelog {

    /** One release and its changes, each reduced to one line of plain text. */
    public record Release(String version, List<String> changes) {
    }

    private static final Pattern HEADING = Pattern.compile("^##\\s+\\[?v?(\\d+\\.\\d+\\.\\d+[0-9A-Za-z.+-]*)\\]?.*");
    private static final Pattern BULLET = Pattern.compile("^\\s*[*-]\\s+(.*)");
    private static final Pattern LINK = Pattern.compile("\\[([^\\]]*)\\]\\([^)]*\\)");
    private static final Pattern SCOPE = Pattern.compile("^\\*\\*[^*]+:\\*\\*\\s*");
    private static final Pattern COMMIT = Pattern.compile("\\s*\\([0-9a-f]{7,40}\\)");

    private Changelog() {
    }

    /** The releases in {@code markdown}, newest first as written; empty when none is recognised. */
    public static List<Release> parse(String markdown) {
        List<Release> releases = new ArrayList<>();
        String version = null;
        List<String> changes = null;
        for (String line : markdown.replace("\r\n", "\n").split("\n")) {
            Matcher heading = HEADING.matcher(line);
            if (heading.matches()) {
                if (version != null) {
                    releases.add(new Release(version, List.copyOf(changes)));
                }
                version = heading.group(1);
                changes = new ArrayList<>();
                continue;
            }
            Matcher bullet = BULLET.matcher(line);
            if (version != null && bullet.matches()) {
                changes.add(plain(bullet.group(1)));
            }
        }
        if (version != null) {
            releases.add(new Release(version, List.copyOf(changes)));
        }
        return releases;
    }

    /**
     * The releases listed above {@code version}: what came after it. All of them when {@code version}
     * is null or not in the list, since nothing then says where the reader is.
     */
    public static List<Release> newerThan(List<Release> releases, String version) {
        for (int i = 0; i < releases.size(); i++) {
            if (releases.get(i).version().equals(version)) {
                return releases.subList(0, i);
            }
        }
        return releases;
    }

    /**
     * {@code * **making-of:** repeat goal/built/proof ([#39](…)) ([5c9701f](…))} becomes
     * {@code repeat goal/built/proof (#39)}: the scope is the skill being shown, and the commit
     * hash means nothing outside the repository it came from.
     */
    static String plain(String bullet) {
        String text = LINK.matcher(bullet).replaceAll("$1");
        text = SCOPE.matcher(text).replaceFirst("");
        text = COMMIT.matcher(text).replaceAll("");
        return text.strip();
    }
}
