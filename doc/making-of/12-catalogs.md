# Finding a skill without knowing its URL

*Part twelve of [diderot's making-of](../../MAKING-OF.md): catalogs. `diderot search` finds a
skill by what it does, and `diderot add making-of` declares it without anybody typing a registry
URL. A catalog turned out to need nothing more than the `SKILL.md` files a skill repository already
has.*

> [Part eleven](11-confirming-the-signer.md) ended on what was still missing: every example started
> from `oci://ghcr.io/sunix/skills/making-of`, typed in full. That is
> [#64](https://github.com/sunix/diderot/issues/64), and this part builds it.

## What `add making-of` did before

The goal fits in one line: `diderot add making-of`, in an empty directory, should end with a
`diderot.yaml` that declares the right source. Before writing anything, I asked the released 0.5.0
binary for the three commands this part is about:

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
`diderot catalog add acme <url>` works without the person adding it knowing where acme publishes.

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

The real ai-skills gets its descriptor in its own PR, the same one line plus a comment. Until
that merges, the default catalog still works, and `add` declares `git+…#skills/…` sources, which
carry no signature.

## Following one `diderot add making-of` through the code

From the top. `AddCommand.call` sees an argument with no scheme and calls its `lookUp`, which loads
`CatalogConfig` (the file, or the built-in sunix) and asks `Catalogs.list` for every catalog's
skills. `list` calls `read` once per catalog and turns any exception into a `Problem`, which
`AddCommand` prints as a warning. `read` is where the outside world is: `GitCli.ensureFresh`
clones or fetches, `listFiles` and `readFile` read the tree without a checkout, and `Yaml.readMap`
parses the frontmatter and the descriptor.

`Catalogs.lookUp` then picks exactly one `Skill` or throws, and its `source` becomes `declared`.
From there `add` is the command parts six and eleven built. `Workspace.resolve` pulls, verifies and
asks, and `ManifestEditor.add` writes the entry. Nothing in `Workspace` knows that catalogs exist.

The whole suite on the branch: 98 tests, the 81 already on `main` and the 17 new ones, none
skipped and none failing.

`search` is the same path without the second half: `list`, then `Catalogs.search` to filter, then
formatting.

The tests follow the same layers. `CatalogsTest` builds real git repositories with `SkillRepo` and
checks `read` alone: which source a skill becomes. `SearchCommandTest`, `AddFromCatalogTest` and
`CatalogCommandTest` go through picocli with a `--catalogs-file` in a temporary directory, so none
of them touches the real `~/.config`.

## What this leaves open

**Picking from the results.** `search` prints and stops. With a terminal, it could offer to add
the results you choose. #64 listed that as a later step, and it still is.

**A skill the registry doesn't have.** With a descriptor, `add` declares
`oci://<prefix>/<directory>` without checking that the repository exists. A skill that was never
published there fails at resolution, with the registry's error. Falling back to the git source
would hide a publishing problem behind an unsigned skill, so it doesn't, but the message could say
what happened more plainly.

**`catalogs.yaml` is rewritten whole.** `catalog add` and `catalog remove` write the file with the
same YAML mapper as `diderot.lock`, so a comment written by hand is lost. That is fine for a file
the commands own, and it's the opposite of the choice part six made for `diderot.yaml`. If people
start editing it by hand, it will need the same line splicing.

**Every `search` costs one fetch per catalog.** That is the price of never missing a fresh skill.
Offline, `search` prints one warning per catalog it couldn't fetch, and exits 1 when none could be
read.
