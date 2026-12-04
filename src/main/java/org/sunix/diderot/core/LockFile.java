package org.sunix.diderot.core;

import java.util.ArrayList;
import java.util.List;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

import io.quarkus.runtime.annotations.RegisterForReflection;

/** The generated lockfile, {@code diderot.lock}. Never edited by hand. */
@RegisterForReflection
@JsonIgnoreProperties(ignoreUnknown = true)
public class LockFile {

    public int lockfileVersion = 1;

    public List<LockedSkill> skills = new ArrayList<>();

    @RegisterForReflection
    @JsonIgnoreProperties(ignoreUnknown = true)
    public static class LockedSkill {
        public String name;
        /** The source as declared in the manifest. */
        public String source;
        /**
         * The version diderot.yaml declared when this entry was written ({@code latest},
         * {@code ^1.0.0}, a branch...). It lets {@code status} tell, offline, that diderot.yaml was
         * edited since: the lock then pins something nobody asks for any more. Absent from locks
         * written before 0.8.0.
         */
        public String declared;
        /** The commit SHA the version constraint resolved to at lock time. */
        public String resolved;
        /**
         * For registry sources, the tag the constraint resolved to - informational only, and
         * omitted for git sources where {@link #resolved} is already a readable commit. It exists
         * because a range leaves the answer invisible otherwise: {@code ^1.0.0} against an opaque
         * {@code sha256:...} tells a human nothing about which release they are on. Read it as
         * "at lock time, this tag pointed at that digest" - the digest stays the authority, since a
         * tag can be re-pushed and this field cannot notice.
         */
        public String tag;
        /**
         * The release the locked content says it is, from the {@code version.txt} release-please
         * keeps in each skill directory: {@code 1.5.0} when {@code latest} or a branch was locked.
         * Kept apart from the release of the installed copy, which {@code status} reads from the
         * disk: the two differ exactly when {@code update} moved the lock and {@code install} has
         * not run yet. Absent when the skill has no such file.
         */
        public String release;
        /**
         * Content digest of the skill directory: {@code tree:<git tree SHA-1>}. This is what install
         * verifies and status compares against — a tag can be re-pushed, a tree SHA cannot lie.
         */
        public String digest;
        /**
         * The signer verified at lock time, recorded so a human can read who vouched for what is
         * installed — and so a later step can tell a skill that lost its signature from one that
         * never had one. Absent for skills with no pinned signer.
         */
        public Signer signer;
    }
}
