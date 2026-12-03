# Finding a skill without knowing its URL

*Part twelve of [diderot's making-of](../../MAKING-OF.md): catalogs, from
[#64](https://github.com/sunix/diderot/issues/64).*

## The goal

[Part eleven](11-confirming-the-signer.md) ended with every example starting from
`oci://ghcr.io/sunix/skills/making-of`, typed in full. Nobody remembers a URL like that.
[#64](https://github.com/sunix/diderot/issues/64) asks for what package managers have had for a long
time: lists of skills to search, configured once per user, and a skill added by its name.

```console
$ diderot catalog list
NAME   SOURCE
sunix  git+https://github.com/sunix/ai-skills
$ diderot catalog add acme git+https://github.com/acme/skills    # as many catalogs as you like

$ diderot search release
sunix/release-please  Add a GitHub Actions workflow that automates semantic versioning, changelogs,…

$ diderot add release-please          # or sunix/release-please, if acme has one too
```

In short:

- **Several catalogs**, kept per user in `~/.config/diderot/catalogs.yaml`. With no file, the list
  is sunix/ai-skills alone. Removing it is allowed, and remembered.
- **`search [term]`** looks through all of them, by name and description.
- **`add <name>`** takes `<catalog>/<name>`, or a bare `<name>` when only one catalog has it.
  `diderot.yaml` records the skill's source, so a project never depends on anybody's catalogs.
- **The signed source when there is one.** A skill published to a registry should be added from
  there, so that part eleven's signer confirmation applies.

The issue also proposed how a catalog would work: a git repository scanned for `SKILL.md` files,
with an optional registry prefix. That is what got built first, and the second half of this part
is how two questions about companies changed it into a list where each skill gives a registry
source, a git source, or both.

## What `add making-of` did before

Before writing anything, I asked the released 0.5.0 binary for the three commands this part is
about:

```console
$ diderot catalog list
Unmatched arguments from index 0: 'catalog', 'list'
Did you mean: diderot status or diderot install or diderot update?
exit=2

$ diderot search making
Unmatched arguments from index 0: 'search', 'making'
exit=2

$ diderot add making-of
error: Unsupported source scheme: making-of (expected git+<url>[#path] or oci://<ref>)
exit=1
```

Two of them don't exist. The third does exist, and its error is the most useful line of the lot:
`add` already refuses anything without a scheme. So a name with no `oci://` or `git+` in front can
never be confused with a source, and that is where a catalog lookup can go.

## Three decisions before the code

#64 ended on two open questions, and Claude asked them back before writing anything, with a third
about how to ship it.

**Where does a catalog say it publishes to a registry?** ai-skills pushes every skill to
`ghcr.io/sunix/skills/<directory name>`, signed, and a registry source is the one that carries a
signature. Either diderot's own config knows that prefix, or the catalog says it in a small file
at its root. I picked the file, `diderot-catalog.yaml`. A catalog then describes itself, and
`diderot catalog add acme <url>` works without the person adding it knowing where acme publishes. That
file outlived the rest of this decision but not its content: [a catalog is a list](#a-catalog-is-a-list-and-the-skills-can-live-anywhere)
replaced the one-line prefix.

**How fresh is a catalog?** Clone on first use, then `git fetch` on every `search` and every
`add <name>`. That is what `update` already does for git sources. A daily cache would be faster
and would work offline, but it would also miss a skill published this morning, which is exactly
what somebody running `search` after hearing about it is looking for.

**How is it shipped?** One PR, one commit per point: the list of catalogs, `search`, then
`add <name>`. Picking skills interactively from the search results stays for later, as the issue
already said.

One more decision, which I didn't make: the issue sketched a `DEFAULT` column in `catalog list`.
Claude left it out, because nothing in the design gives "default" a meaning once the list exists.
sunix/ai-skills is only the list you get before configuring anything.

## A list of catalogs that remembers you removed the default

*Commit `dbe3f32` — feat(catalog): configure the catalogs to search, sunix/ai-skills by default.
Files: [`CatalogConfig.java`](../../src/main/java/org/sunix/diderot/core/CatalogConfig.java),
[`CatalogCommand.java`](../../src/main/java/org/sunix/diderot/commands/CatalogCommand.java),
[`CatalogCommandTest.java`](../../src/test/java/org/sunix/diderot/commands/CatalogCommandTest.java).*

The list is per user, in `$XDG_CONFIG_HOME/diderot/catalogs.yaml`, because which catalogs you
trust to search is about you, not about a project. The one subtle rule is in `CatalogConfig.load`,
the first branch:

```java
public static CatalogConfig load(Path file) throws IOException {
    if (!Files.isRegularFile(file)) {
        CatalogConfig config = new CatalogConfig();
        config.catalogs.add(new Catalog(DEFAULT_NAME, DEFAULT_SOURCE));
        return config;
    }
    // … otherwise the file is the whole list, even an empty one
}
```

No file means "never configured", and you get sunix/ai-skills. A file means "configured", and it
is the whole list. So removing the default doesn't delete the file, which would bring sunix back
on the next run. It writes `catalogs: []`. The test for that is the one I'd want to see before
trusting `catalog remove`:

```java
@Test
void removingTheDefaultIsRemembered() throws Exception {
    assertEquals(0, run("remove", "sunix", "--catalogs-file", file()), err.toString());
    assertEquals("removed catalog sunix\n", out.toString());

    run("list", "--catalogs-file", file());
    assertEquals("no catalogs configured — `diderot catalog add <name> git+<url>` adds one.\n",
            out.toString(), "the default does not come back once removed");
    assertEquals("catalogs: []\n", Files.readString(Path.of(file())));
}
```

`--catalogs-file` exists for tests like this one, and for anyone keeping two setups apart. The
other tests check that `list` alone writes nothing, and that `add` refuses three things: a name
already taken, a registry source (an OCI registry has no way to list "every skill under this
prefix"), and a name with a slash, which would make `<catalog>/<skill>` ambiguous.

```console
$ ./mvnw test -Dtest=CatalogCommandTest
[INFO] Tests run: 4, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 0.944 s -- in org.sunix.diderot.commands.CatalogCommandTest
[INFO] BUILD SUCCESS
```

## A catalog is a repository with `SKILL.md` files in it

*Commit `8b90340` — feat(search): find skills in the configured catalogs. Files:
[`Catalogs.java`](../../src/main/java/org/sunix/diderot/core/Catalogs.java),
[`SearchCommand.java`](../../src/main/java/org/sunix/diderot/commands/SearchCommand.java),
[`GitCli.java`](../../src/main/java/org/sunix/diderot/git/GitCli.java) (`listFiles`, `readFile`),
[`CatalogsTest.java`](../../src/test/java/org/sunix/diderot/core/CatalogsTest.java),
[`SearchCommandTest.java`](../../src/test/java/org/sunix/diderot/commands/SearchCommandTest.java).*

The thing I most wanted to avoid was an index file that somebody has to keep in sync with the
skills. It turned out to be unnecessary. Agents already require every `SKILL.md` to open with a
`name` and a `description`, and that is exactly a search result. Open `Catalogs.java` at `read`:

```java
Path repo = git.ensureFresh(ref.url());                   // clone once, fetch afterwards
String commit = git.resolveCommit(repo, "HEAD");          // the default branch, as just fetched
String oci = ociPrefix(repo, commit, prefix);             // from diderot-catalog.yaml, or null

for (String file : git.listFiles(repo, commit)) {
    // … keep only …/SKILL.md under the catalog's path
    Map<String, Object> front = frontmatter(git.readFile(repo, commit, file));
    String name = text(front.get("name"), dirName);
    String description = text(front.get("description"), "");
    String source = oci != null
            ? "oci://" + oci + "/" + dirName
            : "git+" + ref.url() + (dir.isEmpty() ? "" : "#" + dir);
    skills.add(new Skill(catalog.name, name, description, source));
}
```

Nothing is checked out. The catalog lives in the same bare clone cache `update` uses, and the two
new `GitCli` methods are `git ls-tree -r --name-only` and `git show <commit>:<path>`.

Look at the `source` line, because it decides what `add` will write later. With an OCI prefix, the
registry repository is named after the skill's **directory**, not its frontmatter name. That's not
a guess: ai-skills' publishing workflow pushes `ghcr.io/$owner/skills/$(basename "$dir")`. In
ai-skills the two names are the same, so a test that used ai-skills' layout couldn't tell them
apart. `CatalogsTest` makes them differ on purpose:

```java
SkillRepo.skill(repo, "skills/webapp/github-star-button", "star-button", "Stars.");
Files.writeString(repo.resolve(Catalogs.DESCRIPTOR), "oci: oci://ghcr.io/acme/skills/\n");
// …
assertEquals(List.of(new Catalogs.Skill("acme", "star-button", "Stars.",
        "oci://ghcr.io/acme/skills/github-star-button")), skills);
```

The descriptor in that test is written the sloppy way, with a scheme and a trailing slash, to check
both are tolerated. Three more tests cover a catalog without a descriptor (a `git+…#path` source),
a catalog narrowed to one directory with `#skills`, and a `SKILL.md` with no frontmatter, which is
named after its directory.

`search` is then a filter on name and description, one line per result, cut to fit 100 columns.
The test with no term shows the whole format at once:

```java
assertEquals("""
        acme/making-of       Keep a first-person making-of journal of how a project is built.
        acme/release-please  Add a GitHub Actions workflow that automates semantic versioning, changelogs,…
        """, out.toString());
```

My first version of that expected string cut the description at the wrong character. The code
was right and the test was wrong, which is the other thing a red run can tell you. A catalog that
can't be read is a warning, and the others are still searched. One unreachable git server shouldn't
hide everything else.

```console
$ ./mvnw test -Dtest='SearchCommandTest,CatalogsTest'
[INFO] Tests run: 4, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 3.176 s -- in org.sunix.diderot.commands.SearchCommandTest
[INFO] Tests run: 4, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 2.652 s -- in org.sunix.diderot.core.CatalogsTest
[INFO] BUILD SUCCESS
```

The run that convinced me was against the real catalog, from the jar, with an empty
`XDG_CONFIG_HOME` so the built-in default was in play:

```console
$ diderot search surge
sunix/pr-preview-surge  Add a GitHub Actions workflow that deploys a pull request preview of a stat…
sunix/push-to-surge     Add a GitHub Actions workflow that deploys a static site (Jekyll, Hugo, Vit…

$ diderot search
sunix/github-star-button  Add a GitHub star button with a live star count to a web page, using plai…
sunix/making-of           Create or update a first-person, blog-style "making-of" journal (MAKING-O…
sunix/pr-preview-surge    Add a GitHub Actions workflow that deploys a pull request preview of a st…
sunix/push-to-surge       Add a GitHub Actions workflow that deploys a static site (Jekyll, Hugo, V…
sunix/release-please      Add a GitHub Actions workflow that automates semantic versioning, changel…
```

Five skills, which is what `find skills -name SKILL.md` counts in ai-skills, and no
`catalogs.yaml` written by searching.

## `add making-of`, and what lands in `diderot.yaml`

*Commit `2e012f3` — feat(add): add a skill by name from the configured catalogs. Files:
[`AddCommand.java`](../../src/main/java/org/sunix/diderot/commands/AddCommand.java) (`call`, `lookUp`),
[`Catalogs.java`](../../src/main/java/org/sunix/diderot/core/Catalogs.java) (`lookUp`),
[`AddFromCatalogTest.java`](../../src/test/java/org/sunix/diderot/commands/AddFromCatalogTest.java).*

The change to `AddCommand.call` is four lines at the top, where the source used to be parsed
straight away:

```java
Catalogs.Skill listed = isSource(source) ? null : lookUp(source);
String declared = listed == null ? source : listed.source();
if (listed != null) {
    out.printf("found %-20s %s%n", listed.qualifiedName(), declared);
}
```

Everything after that uses `declared` instead of `source`, and that's the design decision this
point rests on: **`diderot.yaml` records the source, never the catalog.** A teammate who never
configured a catalog, or a CI job running `update`, reads `oci://ghcr.io/sunix/skills/making-of`
and needs nothing else. A catalog helps you find a skill. It is never needed to install one.

`Catalogs.lookUp` takes `<catalog>/<name>` or a bare `<name>`, and refuses rather than guesses. The
test with two catalogs offering the same skill shows what that looks like:

```java
@Test
void anAmbiguousBareNameIsRefusedWithTheFullNamesToChooseFrom() {
    assertEquals(1, add("making-of"));

    assertEquals("error: 'making-of' is offered by several catalogs: acme/making-of, other/making-of."
            + " Add one of them by its full name.\n", err.toString());
    assertFalse(Files.exists(project.resolve("diderot.yaml")), "nothing was written");
}
```

Picking the first catalog in the list would have been shorter. It would also mean that adding a
catalog could silently change what `add making-of` installs, in somebody else's checkout of the
same instructions. An unknown name points at `diderot search`, and an unknown catalog lists the
configured ones.

```console
$ ./mvnw test -Dtest='AddFromCatalogTest,AddRemoveTest'
[INFO] Tests run: 5, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 7.130 s -- in org.sunix.diderot.commands.AddFromCatalogTest
[INFO] Tests run: 10, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 6.030 s -- in org.sunix.diderot.commands.AddRemoveTest
[INFO] BUILD SUCCESS
```

`AddRemoveTest` is in that run because `add` with a full source must behave exactly as before.

### The same `add`, against the real registry

The unit tests use git catalogs on disk, so none of them goes near a registry or a signature. The
case that matters is ai-skills with its OCI prefix, and ai-skills didn't have a
`diderot-catalog.yaml` yet. So I cloned it into a scratch directory, added the one line
`oci: ghcr.io/sunix/skills`, configured that clone as the only catalog, and ran the jar from an
empty project directory, first with no terminal:

```console
$ diderot add making-of </dev/null
found local/making-of      oci://ghcr.io/sunix/skills/making-of
  signed by   https://github.com/sunix/ai-skills/.github/workflows/push-skill-to-oci.yml@refs/heads/main
  issuer      https://token.actions.githubusercontent.com
error: Skill 'making-of' is signed, and there is no terminal to confirm the signer on. Read the
       identity above, then pass --yes to trust it, or --no-pin-signer to declare the skill without
       a signer. Nothing was written.
exit=1

$ diderot add making-of --yes
found local/making-of      oci://ghcr.io/sunix/skills/making-of
  signed by   https://github.com/sunix/ai-skills/.github/workflows/push-skill-to-oci.yml@refs/heads/main
  issuer      https://token.actions.githubusercontent.com
locked making-of            ghcr.io/sunix/skills/making-of:latest@sha256:0f590367124b (tree:b22ca3276855157ff2b9974c95ea38cfb585fd49, signer ok)
added making-of            oci://ghcr.io/sunix/skills/making-of (latest, signer pinned)
exit=0
```

That is the opening red line, `diderot add making-of`, now going all the way. The name became
the registry source because of the descriptor. Part eleven's refusal applied unchanged, because a
skill found by name goes through the same `resolve(skill, REQUIRE)` as one typed in full. The
project directory was still empty after the first run, and after the second, `diderot.yaml` held
the source and the pinned signer.

That run used a scratch clone with a one-line descriptor. The real ai-skills was to get the same
line in its own PR, [ai-skills#48](https://github.com/sunix/ai-skills/pull/48), and it never
merged in that form.

## Two questions about companies

With the PRs open, I asked whether I could add skills from somewhere else to the sunix catalog.
Claude's answer was no, not as built: `read` lists the `SKILL.md` files of the catalog's own
repository, so a skill that lives in another repository has no way in. The options were copying it
into ai-skills, where my workflow would sign it and diderot would then show *my* identity for
somebody else's work, or making each user add the other repository as a second catalog. Neither
lets a catalog *recommend* a skill it doesn't host. Claude proposed a `skills:` list in the
descriptor for those.

Then the question I actually had in mind: in a company, skills often have to come through
Artifactory. Claude's answer separated two things. Which skill goes in `diderot.yaml` is the
project's business. Which host it is fetched from belongs to the machine, as with Maven's
`mirrorOf` or podman's `registries.conf`, and signing is what makes that safe. The bundle travels
in the manifest annotation, the lock pins the digest, and the manifest pins the signer, so a proxy
that served anything else would fail verification. Artifactory can be a transport you don't have to
trust. That mirror configuration isn't built here (it is in [what this leaves open](#what-this-leaves-open)).
The answer also had a weak side: Artifactory doesn't proxy `git clone`, so a catalog that is a git
repository full of `SKILL.md` files is the part that would *not* go through it.

Put together, a catalog that lists external skills is mostly a list already. I said so: *ok, so the
catalog would just be a yaml with a list of oci images and/or git.* Claude agreed and named the
precedent, Helm's `index.yaml`, and its cost: names and descriptions copied from `SKILL.md` can
drift, so ai-skills should generate the file and check it in CI rather than have it written by
hand.

Claude also said Helm dropped the index when charts moved to OCI, and that `helm search` doesn't
work on OCI registries. I asked whether that was still true of Helm 4. Checked against the 4.3.1
documentation, it is. `helm search` has two subcommands, `repo`, which reads "the metadata stored
on the system" (cached `index.yaml` files), and `hub`, which queries Artifact Hub. Neither
`helm search` nor `helm repo add` appears among the commands documented to take `oci://`. A
registry can list the tags of a repository you already know, not the repositories it holds. The
index has to live outside the registry, and Helm hasn't replaced it.

My last requirement shaped the format: *a skill should say whether it supports oci or git, or both
if it has both. By default take oci, because of the signature, but if that doesn't work (firewall?)
we can switch to git.*

## A catalog is a list, and the skills can live anywhere

*Commit `7e46ecf` — feat(catalog): a catalog is a list of skills, each with an oci and/or git
source. Files: [`Catalogs.java`](../../src/main/java/org/sunix/diderot/core/Catalogs.java) (`read`,
`parse`, `Skill.source`), [`CatalogsTest.java`](../../src/test/java/org/sunix/diderot/core/CatalogsTest.java),
[`SearchCommandTest.java`](../../src/test/java/org/sunix/diderot/commands/SearchCommandTest.java),
[`SkillRepo.java`](../../src/test/java/org/sunix/diderot/testutil/SkillRepo.java) (`catalog`).*

A catalog is now one file, `diderot-catalog.yaml`, in a git repository:

```yaml
skills:
  - name: making-of
    description: Keep a making-of journal.
    oci: oci://ghcr.io/sunix/skills/making-of
    git: git+https://github.com/sunix/ai-skills#skills/documentation/making-of
  - name: lint
    git: git+https://github.com/someone-else/tools#lint
```

`read` shrank to finding that file and handing it to `parse`. The `ls-tree` scan, the frontmatter
reader and the directory-name rule are gone, and so is `GitCli.listFiles`. Where `add` used to get
a single `source`, a `Skill` now carries both, and the default is one line:

```java
public record Skill(String catalog, String name, String description, String oci, String git) {
    public String source() {
        return oci != null ? oci : git;
    }
}
```

`parse` checks every entry and refuses the whole file over one bad entry, naming it. A catalog is
written for other people, and an entry skipped quietly would just be a skill nobody can find, while
its author never hears about it. `CatalogsTest.oneBadEntryRefusesTheFileAndNamesTheEntry` goes
through the five ways an entry can be wrong, the last of them being the first version's own
descriptor:

```java
assertEquals("diderot-catalog.yaml, skill 'a': git+https://example.com/a is not a registry source (oci://…).",
        refusal("""
                skills:
                  - name: a
                    oci: git+https://example.com/a
                """));
// …
assertEquals("diderot-catalog.yaml has no `skills:` list.", refusal("oci: ghcr.io/acme/skills\n"));
```

The red run is the new `SearchCommandTest` fixture, a catalog repository holding only the list and
no `SKILL.md` at all, run against the scanning `Catalogs` of the commit before:

```console
$ ./mvnw test -Dtest=SearchCommandTest        # with the previous Catalogs.java
[ERROR] Tests run: 4, Failures: 3, Errors: 0, Skipped: 0 -- in org.sunix.diderot.commands.SearchCommandTest
[ERROR]   SearchCommandTest.aTermMatchesTheDescriptionAndTheResultNamesItsCatalog:64 expected: <acme/making-of  Keep a first-person making-of journal of how a project is built.
[ERROR]   SearchCommandTest.aCatalogThatCannotBeReadIsReportedAndTheOthersAreStillSearched:95 expected: <acme/making-of  Keep a first-person making-of journal of how a project is built.
[ERROR]   SearchCommandTest.noTermListsEverySkillOneLineEach:72 sorted by name whatever the file's order, and the long description cut to a 100-column line ==> expected: <acme/making-of       Keep a first-person making-of journal of how a project is built.
[INFO] BUILD FAILURE

$ ./mvnw test -Dtest='CatalogsTest,SearchCommandTest,AddFromCatalogTest,CatalogCommandTest'
[INFO] Tests run: 17, Failures: 0, Errors: 0, Skipped: 0
[INFO] BUILD SUCCESS
```

The fourth search test still passed in the red run, and rightly: it searches for `kubernetes` and
expects nothing, which is also what a catalog read as empty gives.

## `--git`, and why it never switches by itself

*Commit `2135fc3` — feat(add): --git takes a catalog's git source when the registry is out of
reach. Files: [`AddCommand.java`](../../src/main/java/org/sunix/diderot/commands/AddCommand.java)
(`gitOption`, `chooseSource`, the hint in `call`),
[`Workspace.java`](../../src/main/java/org/sunix/diderot/core/Workspace.java) (`RegistryFailure`),
[`AddFromCatalogTest.java`](../../src/test/java/org/sunix/diderot/commands/AddFromCatalogTest.java).*

"If that doesn't work, we can switch to git" could be read two ways, and Claude chose the explicit
one. `add` doesn't fall back on its own. A registry that doesn't answer may be a firewall, or it
may be somebody keeping the signed source out of reach so that the unsigned one gets used. diderot
can't tell those apart, and the person running the command often can. So `add` fails, says what
the alternative is, and `--git` takes it:

```java
String hint = e instanceof Workspace.RegistryFailure && listed != null && !gitOption
        && listed.git() != null
        ? "\nIf the registry is out of reach (a firewall, for instance), the catalog also gives"
                + " a git source, which carries no signature: `diderot add " + listed.qualifiedName()
                + " --git`."
        : "";
```

`RegistryFailure` is the reason for the `Workspace` change. It is thrown only where the registry
fails to answer, when resolving a tag or listing tags. A refused signature is a plain `IOException`,
so the hint can never suggest switching transport to get around a signer.

The test points the registry source at `localhost:1`, a port that refuses connections:

```java
@Test
void anUnreachableRegistryIsReportedWithTheGitSourceToFallBackOn() throws Exception {
    assertEquals(1, add("acme/lint"));

    assertEquals(true, out.toString().startsWith("found acme/lint            oci://localhost:1/acme/skills/lint\n"),
            "with both sources, the registry one is tried: " + out);
    // … the registry's own error first, then:
    assertEquals(true, err.toString().endsWith("""

            If the registry is out of reach (a firewall, for instance), the catalog also gives a git \
            source, which carries no signature: `diderot add acme/lint --git`.
            """), err.toString());
    assertFalse(Files.exists(project.resolve("diderot.yaml")), "nothing was written, and nothing switched by itself");
}
```

No older commit has the hint, so the red run is a deliberate mutation: the `instanceof` test
replaced by `false`, then put back.

```console
$ ./mvnw test -Dtest='AddFromCatalogTest#anUnreachable*'      # hint removed
[ERROR]   AddFromCatalogTest.anUnreachableRegistryIsReportedWithTheGitSourceToFallBackOn:161 error: Skill 'lint': cannot resolve localhost:1/acme/skills/lint:latest (Unable to create HTTP request). Its tag list could not be read either (Unable to create HTTP request).
[INFO] BUILD FAILURE

$ ./mvnw test -Dtest=AddFromCatalogTest                       # restored
[INFO] Tests run: 8, Failures: 0, Errors: 0, Skipped: 0
[INFO] BUILD SUCCESS
```

The two other new tests check that `--git` declares the git source, and that it is refused where
there's nothing to choose: a skill with only a registry source, or an argument that is already a
source.

### Against ai-skills' generated catalog

ai-skills#48 now holds the list instead of the prefix. `scripts/diderot-catalog.py` generates it
from each `SKILL.md`, giving every skill both sources. It keeps entries whose git source points
somewhere else, which are written by hand, and a workflow runs it with `--check` on every pull
request. With a clone of that branch as the only catalog, from the jar:

```console
$ diderot add making-of --yes
found sunix/making-of      oci://ghcr.io/sunix/skills/making-of
  signed by   https://github.com/sunix/ai-skills/.github/workflows/push-skill-to-oci.yml@refs/heads/main
  issuer      https://token.actions.githubusercontent.com
locked making-of            ghcr.io/sunix/skills/making-of:latest@sha256:0f590367124b (tree:b22ca3276855157ff2b9974c95ea38cfb585fd49, signer ok)
added making-of            oci://ghcr.io/sunix/skills/making-of (latest, signer pinned)

$ diderot add making-of --git                                  # in another empty project
found sunix/making-of      git+https://github.com/sunix/ai-skills#skills/documentation/making-of
locked making-of            https://github.com/sunix/ai-skills@cff3dfc31824 (tree:b22ca3276855157ff2b9974c95ea38cfb585fd49)
added making-of            git+https://github.com/sunix/ai-skills#skills/documentation/making-of (HEAD)
```

Compare the two `tree:` digests: they are the same. Over the registry and over git, it is byte for
byte the same skill, and only the first one comes with a proof of who published it.

For the firewall, I ran the jar with its HTTPS sent to a proxy that doesn't exist
(`-Dhttps.proxyHost=127.0.0.1 -Dhttps.proxyPort=1`). That cuts the JVM off from ghcr.io but not git,
which runs as its own process:

```console
$ diderot add making-of </dev/null
found sunix/making-of      oci://ghcr.io/sunix/skills/making-of
Failed to execute request: java.net.ConnectException
	at java.net.http/jdk.internal.net.http.HttpClientImpl.send(HttpClientImpl.java:923)
	… (two full stack traces from the ORAS SDK)
error: Skill 'making-of': cannot resolve ghcr.io/sunix/skills/making-of:latest (Unable to create HTTP request). Its tag list could not be read either (Unable to create HTTP request).
If the registry is out of reach (a firewall, for instance), the catalog also gives a git source, which carries no signature: `diderot add sunix/making-of --git`.
exit=1

$ diderot add making-of --git
found sunix/making-of      git+https://github.com/sunix/ai-skills#skills/documentation/making-of
locked making-of            https://github.com/sunix/ai-skills@cff3dfc31824 (tree:b22ca3276855157ff2b9974c95ea38cfb585fd49)
added making-of            git+https://github.com/sunix/ai-skills#skills/documentation/making-of (HEAD)
exit=0
```

The last two lines of the error are diderot's, and they say the right thing. The stack traces
above them aren't diderot's: the ORAS SDK prints them on any connection failure. That predates this
part, and it is the first thing a person behind a firewall would see.

## Following one `diderot add making-of` through the code

From the top. `AddCommand.call` sees an argument with no scheme and calls its `lookUp`, which loads
`CatalogConfig` (the file, or the built-in sunix) and asks `Catalogs.list` for every catalog's
skills. `list` calls `read` once per catalog and turns any exception into a `Problem`, which
`AddCommand` prints as a warning. `read` is where the outside world is: `GitCli.ensureFresh`
clones or fetches, `blobExists` and `readFile` find `diderot-catalog.yaml` without a checkout, and
`parse` turns its entries into `Skill`s or refuses the file.

`Catalogs.lookUp` then picks exactly one `Skill` or throws. `chooseSource` takes its registry
source, or its git one with `--git`, and that becomes `declared`. From there `add` is the command
parts six and eleven built. `Workspace.resolve` pulls, verifies and asks, and `ManifestEditor.add`
writes the entry. If the registry doesn't answer, `Workspace` throws `RegistryFailure`, and `call`
adds the hint on its way out. Nothing in `Workspace` knows that catalogs exist.

`search` is the same path without the second half: `list`, then `Catalogs.search` to filter, then
formatting.

The tests follow the same layers. `CatalogsTest` checks `parse` on YAML strings, and `read` on real
git repositories built with `SkillRepo`. `SearchCommandTest`, `AddFromCatalogTest` and
`CatalogCommandTest` go through picocli with a `--catalogs-file` in a temporary directory, so none
of them touches the real `~/.config`.

The whole suite on the branch: 101 tests, the 81 already on `main` and 20 new ones, none skipped and
none failing.

## What this leaves open

**Mirrors.** The Artifactory question has its answer in principle and not in code: a per-machine
`mirrors:` setting that rewrites `ghcr.io` to a proxy, with `diderot.yaml` and the lock unchanged.
The stack trace above shows that the ORAS SDK already has a `withMirrorFallback`. Two things need
checking first: that sigstore's trust root (fetched through TUF) is reachable from behind the same
firewall, and that an Artifactory remote repository keeps manifest annotations, where the signature
travels. It deserves its own issue.

**A catalog over OCI.** A catalog is still a git repository, which Artifactory won't proxy. Publishing
`diderot-catalog.yaml` as an OCI artifact would let a company reach everything through one remote
repository.

**The ORAS stack traces.** A firewall's first impression of diderot is two screens of
`ConnectException`. They should be silenced, leaving diderot's own two lines.

**Picking from the results.** `search` prints and stops. With a terminal, it could offer to add
the results you choose. #64 listed that as a later step, and it still is.

**`catalogs.yaml` is rewritten whole.** `catalog add` and `catalog remove` write the file with the
same YAML mapper as `diderot.lock`, so a comment written by hand is lost. That is fine for a file
the commands own, and it's the opposite of the choice part six made for `diderot.yaml`. If people
start editing it by hand, it will need the same line splicing.

**Every `search` costs one fetch per catalog.** That is the price of never missing a fresh skill.
Offline, `search` prints one warning per catalog it couldn't fetch, and exits 1 when none could be
read.
