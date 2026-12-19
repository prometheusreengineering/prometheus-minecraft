# Contributing

Want help contributing? Join the [Discord](https://discord.gg/BFDWmPfmXg)!

## Code Contributions

The loader comes in two parts, so the jar players install almost never has to change:

- `stage0/`: the jar users install (`prometheus-<version>-minecraft.jar`). It only depends on the JDK, and should
  rarely change.
  - One hook per platform: a Fabric language adapter, the LaunchWrapper tweaker (Forge 1.8-1.12), a ModLauncher
    transformation service (Forge 1.14+ and NeoForge up to 1.21.1), and a NeoForge locator (FML 11+, which has no
    ModLauncher).
  - The first hook to run downloads the core from this repo's latest release, verifies it and caches it, then starts
    it.
- `stage0-legacy/`: half of the ModLauncher hook. The `void beginScanning` of ModLauncher 2-8 can't share a source file
  with the `List` one of 9+, so this half is compiled separately and swapped into the stage0 jar.
- `core/`: the loader logic plus [minecraft-lib](https://github.com/prometheusreengineering/minecraft-lib)
  (`prometheus-core.jar`). It's downloaded and updated automatically, and loads the patches listed in `patches.json`.

[CLAUDE.md](CLAUDE.md) has the details, and [docs/ROADMAP.md](docs/ROADMAP.md) where this is going.

Please use [Conventional Commits](https://www.conventionalcommits.org/en/v1.0.0/) in your pull request titles.

### Building and testing

Use JDK 21+ (CI uses 25): the platform APIs we compile against (modern Forge, NeoForge) are newer class files.
Everything still targets Java 8, and the build checks it: a call to API newer than Java 8 fails to compile.

1. Only for an unreleased [minecraft-lib](https://github.com/prometheusreengineering/minecraft-lib): `mvn install` in
   it. Released versions come from the Prometheus Maven repo.
2. `mvn package` in this repo's root (`prometheus-parent`), not in `stage0/`: stage0 needs the `stage0-legacy` module
   built in the same run. To build only stage0, use `mvn -pl stage0 -am package`. This builds
   `stage0/target/prometheus-<version>-minecraft.jar`, `core/target/prometheus-core.jar` and
   `core/target/prometheus-core.jar.sha256`.

The tests run as part of `package`, and never need the network. `mvn verify` also checks coverage: each module's report
is in `target/site/jacoco/index.html`.

On every pull request, CI also starts the loader in game on every release version of Forge, NeoForge and Fabric it
supports, on Linux and Windows, with [Verity](https://github.com/prometheusreengineering/verity). Only stage 0 is
installed, as players do, and a fake GitHub on the runner serves the core built from your change and a test patch
(`probe/`), so the real download, verify and loading paths run. The test patch's checks say what worked. No account is
involved, so pull requests from forks run it too. The Tests, Games and Coverage checks on the pull request show the
results, and the Coverage check marks the lines your change added that neither a unit test nor a game ran. The CI
section of [CLAUDE.md](CLAUDE.md) explains how it works and how to run it locally.

The patches' CI ([minecraft-lunar](https://github.com/prometheusreengineering/minecraft-lunar),
[minecraft-essential](https://github.com/prometheusreengineering/minecraft-essential),
[minecraft-dawn](https://github.com/prometheusreengineering/minecraft-dawn),
[minecraft-polyplus](https://github.com/prometheusreengineering/minecraft-polyplus),
[minecraft-labyclient](https://github.com/prometheusreengineering/minecraft-labyclient)) starts every game with the loader's
latest release. To try a loader change in all of them before releasing it, start their test workflow by hand with
`loader_ref` set to your branch.

### Running it in game

1. Put your `stage0/target/prometheus-<version>-minecraft.jar` in a game's `mods` folder, with the client a patch is
   for (Lunar Client, Essential, Dawn, PolyPlus or
   LabyMod).
2. Add this JVM argument, so stage 0 starts your core instead of downloading the released one:
   ```
   -Dprometheus.core.path=<this repo>/core/target/prometheus-core.jar
   ```
   Add `-Dprometheus.debug=true` for debug lines, and `-Dprometheus.patch.<repo>.path=<jar>` to load a patch you
   built, e.g. `-Dprometheus.patch.minecraft-lunar.path=...`.
3. Start the game. The loader logs to `logs/stage0.log` and `logs/loader.log` in the Prometheus folder
   (`%APPDATA%\.minecraft\prometheus` on Windows, `~/Library/Application Support/prometheus` on macOS,
   `~/.local/share/prometheus` on Linux).

Remove the arguments afterwards, or the loader keeps loading those jars.

### Rules

[CLAUDE.md](CLAUDE.md#rules) has all of them; the ones that matter most:

- Java 8 bytecode only: no `var`, `List.of`, `Path.of`, records and so on.
- Anything that can live in the core goes in the core: players only get a new stage 0 by reinstalling it. Stage 0
  depends on nothing but the JDK and the platform APIs its hooks implement.
- The stage 0 ↔ core contract only grows: an old stage 0 must run a new core, and the other way round.
- Never crash the game: the worst case is no patches this launch, with a log line saying why.
- Respect GitHub's rate limit: never call its API on every launch.

### Releasing

Write the release notes in `.github/release-notes/v<version>.md` (in [the pattern every release follows](https://github.com/prometheusreengineering/.github/blob/main/RELEASE_NOTES.md)), bump the version in `pom.xml`, commit, then push a tag
like `v2.0.3`. The release workflow builds and tests that version (the tag sets it, `-minecraft` for stage 0) and
creates the GitHub release with all three files: the stage 0 jar, `prometheus-core.jar` and
`prometheus-core.jar.sha256`, and those notes (GitHub's generated ones if the file is missing).
Stage 0 reads the last two from the latest release, by those exact names, and checks the jar against the hash. Users
only need a new stage0 jar if stage 0 itself changed.

### Adding patches

Add your entry to `patches.json`. Every installed core reads it from `main`, so a format change breaks older cores:
prefer adding fields.

```json
{
    "name": "", // name of the patch (used for logging)
    "classPaths": [""], // classes of the target, one per platform if they differ (the patch applies if any of them is present)
    "repositoryName": "" // name of the github repository (used to download the patch from release)
}
```

- The core loads a `classPaths` class to check it's there, before any patch is registered: never name a class the
  patch's mixins target, or it loads without them.
- Give the patch jar an `Automatic-Module-Name` without dots (`prometheus_labyclient`) if it can run in LabyMod on
  Forge or NeoForge: LabyMod puts that name in the mixin handlers' method names, and a dot there is an illegal method
  name that crashes the game.

### AI

The use of AI-generated code is allowed so long as
 - It is used alongside human-generated code (fully vibe-coded PRs are not allowed)
 - You are the one creating and discussing the PR. We do not want to talk to your agent.
 - You are able to explain the code your agent has written as if you wrote it.
