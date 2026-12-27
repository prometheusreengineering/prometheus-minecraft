# CLAUDE.md

The Prometheus loader. It finds which patches apply to the running game, downloads them from GitHub
releases and loads them. Each patch is a repo of its own ([lunar](https://github.com/prometheusreengineering/lunar),
[essential](https://github.com/prometheusreengineering/essential), ...), listed in `patches.json`.

Shared code lives in [minecraft-lib](https://github.com/prometheusreengineering/lib) (package
`ing.prometheusreengineer.minecraft`). Its `CLAUDE.md` has the rules for the lib itself: logging, `Settings`, the
provided-dependency versions.

Where this is going, why, and what's left: [docs/ROADMAP.md](docs/ROADMAP.md).

## Architecture

```
installed: prometheus-<version>.jar   (stage0/, JDK only, rarely changes)
   │  one hook per platform, the first to fire claims the JVM
   │  downloads + verifies the core from a fixed URL, or uses the cached one
   ▼
GitHub release of this repo: prometheus-core.jar + .sha256   (core/ + minecraft-lib, unrenamed)
   │  reads patches.json, keeps the patches whose target class is present (on a class loader, or in a jar
   │  in the mods folder or beside stage 0: NeoForge runs stage 0 before it loads mods)
   │  downloads + verifies each, adds it to the class path, registers its mixin configs,
   │  then calls each patch's PrometheusPatch.init on the game's side (PatchInit)
   ▼
GitHub release of each patch repo: the patch jar
```

- **Stage 0 → core** passes only JDK types: `Bootstrap.run(Map<String, Object>)`, called by reflection. The core
  runs in a child-first class loader. The keys are documented on `Stage0.CONTRACT`.
- **Stage 0 finds the core through fixed URLs, not the API.** `releases/latest/download/prometheus-core.jar.sha256`
  says which core is the latest, and the jar is only downloaded when that hash changes. No JSON, and none of the 60 API
  calls an hour. So those two asset names are part of what every installed stage 0 depends on: **never rename them.**
- **An old jar may be left next to the new one.** 2.1.3 changed the file name and the mod id (`prometheus-minecraft` →
  `prometheus-loader`; `prometheus` is another mod's), so the game takes the two for different mods. Two names keep that
  working, and `Stage0.claim` then starts only one:
  - `Automatic-Module-Name` stays `prometheus.minecraft`, what Forge and NeoForge derive from the old file names. With
    another one, both modules hold the same packages, and the game crashes at start.
  - Fabric's language adapter key isn't the old `prometheus`: two mods with one key break the class path setup, and
    nothing is unlocked.
- **Patches have no entry points of their own.** Each declares its `PrometheusPatch` in
  `META-INF/services/ing.prometheusreengineer.minecraft.patch.PrometheusPatch`. The core reads that file from the jar,
  leaves the classes in system properties (`prometheus.loader.pending`), and `PatchInit.runPending()` calls them
  through the game's class loader, where the patches' copy of the lib is. Two ways in, whichever comes first:
  - **Directly**, where stage 0 passes `gameClassLoader` (contract 2: Fabric's Knot, LaunchWrapper's
    `LaunchClassLoader`). On Fabric that's language adapter time, before any mod's entrypoint (Dawn needs it that early).
  - **From the core's own mixin config** (`prometheus-core.mixins.json`, no mixins), whose plugin (`PatchInitPlugin`)
    Mixin loads with the game's class loader when it prepares the configs: ModLauncher (the GAME layer only exists after
    the scan) and NeoForge without ModLauncher. FML 11+ registers it from the core jar's `MixinConfigs` manifest entry,
    as it does for every `FMLModType: GAMELIBRARY` jar; that's also how a patch's mixin config gets there, so patch jars
    keep `MixinConfigs` and `FMLModType: GAMELIBRARY` in their manifest (metadata, not an entry point).

  A patch's `init` runs before its target's classes load, so it must never touch them (they'd miss the mixins).
  From the mixin config it also runs inside Mixin's lock, while a class is being transformed: `init` must never wait
  for another thread that loads classes (a parallel stream is enough), or the game hangs. minecraft-lib 1.1.0's
  log did exactly that on a patch's first line; 1.1.1 asks the class loaders on the calling thread.
- **The core jar is the only minecraft-lib jar in the game.** It puts its own jar on the class path, so patches compile
  against the lib as `provided`. The core's child-first loader and the game's class path each load their own classes
  from it, so the core and the patches don't share the lib's static state. The core calls `Log.setOwner("loader")`.
- **Logs:** `<prometheus folder>/logs/stage0.log` (stage 0) and `loader.log` (core). The prometheus folder is
  `%APPDATA%/.minecraft/prometheus` on Windows (`OS.getConfigFolder()`).
  Every line follows the lib's format and style (its CLAUDE.md): `2026-12-04 19:19:05.965 INFO  [main]
  (Prometheus/loader/releases) essential: downloaded ...`, lowercase topic names, lowercase messages without a closing
  period, and patches named by project (`essential: loaded ...`), never by their `patches.json` display name.
- **Caches:** `<prometheus folder>/cache/`: `core/`, `patches/<repo>/`, `patches.json`. Each jar folder keeps a
  `.properties` file with the file and its SHA-256, plus the tag and asset for patches. Cached cores are named by hash:
  `prometheus-core-<sha256>.jar`.

## Modules

| Module | Artifact | What |
|---|---|---|
| `stage0-legacy/` | `prometheus-stage0-legacy` | The ModLauncher 2-8 half of the transformation service (`LegacyBase`), compiled against ModLauncher 8.0.9. |
| `stage0/` | `prometheus` → `prometheus-<version>.jar` | The jar users install. The platform hooks, `CoreResolver`, and copies of `Settings`/`OS` (in `Settings.java`). |
| `core/` | `prometheus-core` → `prometheus-core.jar` and `prometheus-core.jar.sha256` | `Bootstrap` (patch loading) and `ReleaseResolver` (patch jars), with minecraft-lib shaded in, unrenamed. |
| `probe/` | `prometheus-probe` → `prometheus-probe.jar` | A patch for CI only, never released: its checks (`ProbeChecks`) report through Verity what the loader did in game. No unit tests, no coverage minimum. |

### Stage 0 hooks (`stage0/src/main/java/ing/prometheusreengineer/minecraft/loader/stage0/`)

| Hook | Platform | Registered in |
|---|---|---|
| `fabric/FabricHook` | Fabric: a language adapter (before any entrypoint) starts stage 0, `preLaunch` registers the mixin configs (Mixin isn't running yet when language adapters load) and has Mixin select them, again if another mod's config plugin interrupts the pass | `fabric.mod.json` `languageAdapters` and `entrypoints` |
| `launchwrapper/LaunchWrapperHook` | Forge 1.8-1.12 (`ITweaker`) | `META-INF/MANIFEST.MF` `TweakClass` |
| `modlauncher/ModLauncherHook` | Forge 1.14+, NeoForge ≤ 1.21.1 (`ITransformationService`) | `META-INF/services/cpw.mods.modlauncher.api.ITransformationService` |
| `neoforge/NeoForgeLocator` | NeoForge without ModLauncher, FML 11+ (`IModFileCandidateLocator`) | `META-INF/services/net.neoforged.neoforgespi.locating.IModFileCandidateLocator` |

- **One service class for every ModLauncher version.** ModLauncher 2-8 declare `void beginScanning(IEnvironment)`,
  and 9+ a `List<Resource> beginScanning(IEnvironment)`. They can't be in one source file, but the JVM tells methods
  apart by their full descriptor, so they can share one class at runtime.
  - The real `LegacyBase` (in `stage0-legacy`) has the 2-8 methods.
  - `stage0/.../modlauncher/LegacyBase.java` is a **stub** so `ModLauncherHook` compiles against ModLauncher 10.
  - `maven-dependency-plugin` overwrites the stub's class with the real one at `prepare-package`.
  - Keep the stub's members the same as the real one's, apart from the 2-8 methods.
- **ModLauncher 2-8 (Forge 1.14-1.16):**
  - `runScan` only shows the jars to launch plugins: Mixin reads their configs from there.
  - `initialize` registers the mixin configs, after every service's `onLoad`: MixinBootstrap (Forge 1.14.4 and 1.15)
    only wires Mixin's service in its own `onLoad`, and initializing Mixin before that crashes ModLauncher 4.
  - `LegacyLocator` (through `additionalClassesLocator`/`additionalResourcesLocator`) is what puts them in the game's
    class loader.
  - ModLauncher keeps every service's prefixes in one static set, and **throws on a duplicate or invalid one, which
    crashes the launch**. `LegacyLocator` leaves out anything already claimed, `net.minecraft.*` and generic
    root-level files.
  - ModLauncher 3.2-6.x (Forge 1.14.4-1.16.1) invert their resource-name check and refuse every name that isn't a
    class ("Bad resources specified"), so `LegacyLocator.resources` serves resources only from ModLauncher 7 (its
    `EnumerationHelper` exists). The patches' classes still load there; only their non-class resources don't.
- **ModLauncher 9+:** the jars become GAME-layer resources (`ModernResources`), with the mods they patch, from
  `completeScan`. ModLauncher 9-11 drop GAME resources returned by `beginScanning` (checked in 9.1.3, 10.2.4 and
  11.0.4), and a jar in the PLUGIN layer can't read the mod it patches ("module prometheus.essential does not read
  module essential", Forge 1.18.2).
  - Nothing reads the patches' own `MixinConfigs` there (they aren't mods), so `completeScan` registers the configs,
    with the jars on the context class loader while Mixin reads them. It never calls `MixinBootstrap.init()`: Mixin
    is a ModLauncher service there, and the call crashes on Java 21.
  - `ModLauncherHook.layered` (`IModuleLayerManager` exists) picks between this and the 2-8 route, which still
    registers from `initialize`.
- **Mixin 0.8.7** (Forge 1.21+) reads a config added with `addConfiguration(String)` with no environment, and one that
  names none fails ("this.env is null"). `ModLauncherHook.addConfiguration` uses the `IMixinConfigSource` overload,
  which takes the default environment, when Mixin has it (found by reflection: older Mixin doesn't).
- **NeoForge 1.21.1 fires both hooks**, ModLauncher first, each from a different class loader. That's why
  `Stage0.claim` uses a system property, not a static field.
- Every hook calls `Stage0.run(...)`, which claims the JVM first. Platform API types stay inside the hook class for
  that platform, so the other hooks never load them.

## Rules

- **Java 8, checked at compile time.** The pom compiles with `--release 8`, so a call to API newer than Java 8 (`List.of`,
  `Path.of`, records and so on) fails the build. The module system is only reached through reflection.
  The tests are compiled for Java 25 (`testRelease`), like everything that doesn't run in game, so building needs JDK 25.
  `ModLauncherHook.hasClass` (is this ModLauncher 9+?) is the one deliberate check, done by reflection.
- **Stage 0 almost never changes.** Users only get a new stage 0 by reinstalling, so anything that can live in the
  core goes in the core. Stage 0 depends on nothing but the JDK and the platform APIs its hooks implement (all
  `provided`). It must not use minecraft-lib, so `Settings.java` and `Stage0Log` are its own copies. **Keep
  `Settings`/`OS` and `Stage0Log`'s line layout in sync with the lib.**
- **The stage 0 ↔ core contract only grows.** An old stage 0 can run a new core, and the other way round. Only add
  keys to the map, bump `Stage0.CONTRACT` when you do, and make the core cope with a key that's missing. Never rename
  or remove `Bootstrap.run(Map)`.
- **Never crash the game.** Every hook and `Bootstrap.run` catch everything. The worst case is no patches this launch,
  with a log line saying why.
- **Respect GitHub's rate limit.** The unauthenticated API allows 60 calls an hour per IP. Updates are still checked
  every launch, without it: stage 0 reads the core's `.sha256`, and each patch asks `github.com/<owner>/<repo>/releases/latest`
  for its tag (the redirect to `/releases/tag/<tag>`, not followed). A patch calls the API only when that tag isn't
  the cached one, and once per `update.interval` (default 60 minutes). Every-launch checks wait `update.timeout`
  (default 5 s) at most, then use the cache. Never call the API every launch.
- **Verify before loading.** A downloaded patch is checked against the asset's `digest` (`sha256:<hex>`) and the core
  against its `.sha256`, and every cached jar against the hash stored when it was downloaded. A core without a hash is
  refused. These catch damaged downloads, not a compromised release: the hash comes from the same place as the jar.
- **Never write over a jar that may be open.** Another running game keeps the jar open, and Windows then refuses to
  replace it. Download to a new name, and delete old jars one at a time, best effort.
- **`patches.json` is read from `main` by every installed core.** One entry per patch repo: `name`, `classPaths` (any
  one present means the target is installed; the core loads it with `Class.forName`, so never a class the patch's mixins
  target) and `repositoryName` (`Patch`). Optional: `project` (the patch's folder
  and log name, default the repo name without `minecraft-`) and `minCore` (the oldest core the patch works with; older
  cores skip it). Loaders from before stage 0 are not
  supported anymore: they expected `classPath` as a single string. A format change breaks every core older than it,
  so prefer adding fields, which Gson ignores in older cores.

## Settings

`-Dprometheus.<key>=<value>` or `PROMETHEUS_<KEY>` (`Settings`):

| Key | Default | |
|---|---|---|
| `offline` | `false` | Never contact GitHub, use the cache |
| `update.interval` | `60` | Minutes between the patches' release API calls when their tag hasn't changed |
| `update.timeout` | `5000` | Milliseconds the every-launch checks wait before using the cache |
| `core.path` | | Use this core jar instead of downloading one |
| `patch.<repo>.path` | | Use this jar for a patch, ex: `patch.lunar.path` |
| `core.url` | `.../releases/latest/download/prometheus-core.jar` | Where the core is downloaded from, with its `.sha256` next to it |
| `patches.url` | raw `patches.json` on `main` | Where the core reads the patch list |
| `github.api` | `https://api.github.com` | Another API host for the patches (tests, a mirror) |
| `github.web` | `https://github.com` | Another web host for the patches' tag check (tests, a mirror) |
| `http.timeout` | `10000` | Milliseconds |
| `debug` | `false` | Debug lines in the logs |
| `folder` | | Another prometheus folder |

## Build

There may be no `mvn` on the PATH. IntelliJ's bundled Maven works:
`%APPDATA%/JetBrains/IntelliJIdea<version>/plugins/maven-plugin/lib/maven3/bin/mvn`.

1. The build takes `minecraft-lib` at `minecraft-lib.version` (parent pom) from `https://maven.prometheusreengineer.ing/`.
   For an unreleased version, clone [minecraft-lib](https://github.com/prometheusreengineering/lib) and run
   `mvn install` in it first. Only the build uses that server, never a game.
2. `mvn package` in **this repo's root** (`prometheus-parent`). Running it in `stage0/` alone fails, because Maven
   then can't see `stage0-legacy`. To build only stage 0: `mvn -pl stage0 -am package`.

Output: `stage0/target/prometheus-<version>.jar`, `core/target/prometheus-core.jar` and
`core/target/prometheus-core.jar.sha256`. Ignore `original-*.jar` and the `stage0-legacy` jar.

Check after a build:

- the real `LegacyBase` is in the stage 0 jar (about 1 KB, with `runScan`):
  `javap -p -cp stage0/target/prometheus-[0-9]*.jar ing.prometheusreengineer.minecraft.loader.stage0.modlauncher.LegacyBase`
- the classes are Java 8 (`major version: 52` in `javap -v`)
- the core jar contains `ing/prometheusreengineer/minecraft/**` and keeps its own manifest
  (`FMLModType: GAMELIBRARY`, `Automatic-Module-Name: prometheus.core`)
- `prometheus-core.jar.sha256` is the hash of the final jar: compare it with `sha256sum core/target/prometheus-core.jar`

Compiler annotation processing is off (`<proc>none</proc>`), because Mixin's processor crashes javac without Gson on
the processor path.

## Testing

JUnit 5 in each module's `src/test/java`, run by `mvn test` (and so by `mvn package`). They never touch the network.

- **Coverage (JaCoCo):** each module's report is `target/site/jacoco/index.html`, and `mvn verify` fails below the
  minimum.
  - The minimum is 100% of lines and branches for `core` and `stage0-legacy`.
  - `stage0` is lower: the hooks' Mixin calls (`Mixins.addConfiguration` on LaunchWrapper and Fabric,
    `MixinBootstrap.init`, `MixinEnvironment.getDefaultEnvironment`) only work inside a running game. Everything
    else is covered.
  - Keep it that way: every new line gets a test.
- **Package-private seams:** a path a test can't reach on its own gets one, and the public behavior stays the same.
  - `ModLauncherHook.layered` and `addConfiguration(Class, String)`
  - `LegacyLocator.resources(String)`
  - `CoreResolver.moveIntoPlace(.., Mover)` and `digest(String)`
  - `Bootstrap.jarsIn(.., Lister)` and `Stage0Log.jar(Class)`
  - `LegacyLocator.unclaimed(.., owner, field)` and `url(String)`
  - `LaunchWrapperHook.url(URI)`
  - `Stage0.version(InputStream)` and `Bootstrap.version(InputStream)`
  - the file helpers in `CoreResolver` and `ReleaseResolver`
- **`FakeGitHub`:** each module has its own, on the loopback address. The core's has the releases API, asset downloads
  and `patches.json`. Stage 0's has the fixed URLs, with their redirects, and the jar sent whole, chunked or cut short.
- **Stage 0's fake core:** `stage0/src/test/java/ing/prometheusreengineer/minecraft/loader/core/Bootstrap.java`.
  - `TestSupport.fakeCore` jars it, and points `core.path` at that jar.
  - It loads in stage 0's child-first class loader, so tests drive it through `test.bootstrap.*` system properties.
- **Test folders:** tests that load a jar (stage 0 never closes the core's class loader) or write `loader.log` use
  `TestSupport.folder()` under `target/test-folders`, not `@TempDir`, because Windows won't delete a file that's
  still open.
- **The platform hooks are tested against the real platform jars:**
  - a `LaunchClassLoader`
  - Fabric's `FabricLoaderImpl` and launcher, set by reflection
  - NeoForge's interfaces as JDK proxies
- **Test-only dependencies:** minecraft-lib (for `Env`, to set environment variables) and SLF4J (which NeoForge's
  classes need).

## CI

`.github/workflows/verity.yml` runs on every push to `main`, every pull request and daily (new Minecraft and loader
versions can break the loader with no change here). No account, token or secret is involved, so pull requests from
forks run it as is.

- **Unit tests:** `mvn -B verify` (the tests and every module's coverage minimum) on Linux (`build`) and Windows
  (`windows-tests`), on JDK 25.
- **Every release version in game**, with [Verity](https://github.com/prometheusreengineering/verity): Forge 1.8-1.12.2
  and 1.14.4+, every NeoForge, Fabric 1.16.5+ and Ornithe 1.7.10-1.14.4 (Fabric Loader on old versions) on Linux, the
  newest patch of each line on Windows (`verity.json`). Verity's plan job splits them into shards.
  - Only stage 0 is installed, as players do. `.github/scripts/fake_github.py` serves what the loader asks GitHub for
    on 127.0.0.1:47900, from the `build` job's `loader/`: the core built from this commit at its fixed URL, through
    GitHub's two redirects, `patches.json` listing only the probe, and the probe as the latest release (tag `ci`) of
    `minecraft-probe`, with the tag check's redirect and the API's `digest`. `verity_profile.sh` points the games at
    it with `core.url`, `patches.url`, `github.api` and `github.web`, never `core.path`, so the real download, verify
    and cache paths run in every game. `fake_github.ps1` starts it so it outlives its step (WMI on Windows).
  - The probe targets stage 0's own class, so it applies in every game. `ProbeChecks` waits for its mixin at the head
    of `net.minecraft.client.main.Main#main`, checks that it was initialized before that and on the game's class
    loader, reads `stage0.log`, `loader.log` and the caches (which hook fired, the core and the probe downloaded and
    verified, no WARN or ERROR line), lets the game run on for `prometheus.probe.runSec` (60 s), then dumps coverage
    and finishes. Verity isolates each game's home, so each has its own prometheus folder.
  - **Relaunch:** the `relaunch` job starts five games (Forge 1.8.9, 1.16.5 and 1.20.1, NeoForge and Fabric 1.21.1) seven
    times each on one instance (`run.keepInstances`), on Linux and Windows. `relaunch.sh <launch>` restarts the fake
    GitHub as each launch needs and writes `verity-relaunch.json`; `ProbeChecks` checks the launch it's told
    (`prometheus.probe.launch`) and allows only that launch's warnings:
    - `fresh` downloads, and `cached` finds everything up to date;
    - `update` gets a new release (`--tag ci2 --variant 2`) and deletes the old jars;
    - `offline` uses the cache with the fake stopped;
    - `tampered` re-downloads cached jars that were changed on disk;
    - `nodigest` gets a release without the asset digest (`--no-digest`);
    - `paths` gets `core.path` and `patch.minecraft-probe.path` pointing at the build's jars.

    Every launch also lists two extra patches (`--extras`): one needing core 99.0.0, which is skipped, and a broken
    one, which fails to load while the probe still loads. `relaunch_collect.sh` labels each launch's results
    `<target> launch N <name>`.
  - The loader never brings Mixin; on Forge a mod does. Forge 1.8-1.12.2, 1.14.4 and 1.15.x have none of their own,
    so `.github/scripts/mixin_deps.py` adds a Mixin 0.7.11 jar with `TweakClass: MixinTweaker` (as 1.8.9 mods ship
    it) and MixinBootstrap, the mod players install on 1.14.4 and 1.15. Forge bundles Mixin from 1.16.
  - Every Forge and NeoForge game from 1.13 starts with an empty `config/fml.toml` (`.github/verity/fml.toml`).
    Without one, Forge creates it on the first start and its file watcher reloads it while Forge is still adding the
    keys it misses, which sometimes crashed 1.16.1 with a `ConcurrentModificationException` in `FMLConfig`.
- **Coverage:** every game runs with the JaCoCo agent (`includes=ing.prometheusreengineer.minecraft.loader.*`, so not
  the probe or minecraft-lib), and the probe dumps it before `Verity.finish()`. The `coverage` job merges the unit
  tests (each module's `jacoco.exec` against its classes; stage0's stub `LegacyBase` left out) with the games (against
  the classes each game ran, `game_coverage.py`) by source line, over the three modules' source roots
  (stage0-legacy first, since its `LegacyBase` is the one the jar ships). So the hooks' Mixin calls, which no unit test
  can reach, are covered by the games.
- **Reporting:** `pr-report.yml` (on `workflow_run`, so it only runs from `main`) posts one embed per run to Discord's CI channel (`pr_report.py discord`, with the org secret `DISCORD_CI_WEBHOOK`; nothing without it) and the Tests, Games and Coverage
  check runs on the commit, with no pull request comments; a failing scheduled run keeps a "Daily Verity run failing"
  issue open, and `main` runs push the unit tests, Verity and coverage badges to the orphan `badges` branch. A merge
  whose code a successful run already tested skips every job (`duplicates`). `coverage_report.py`, `game_coverage.py` and `pr_report.py` (the `ci` action), the `duplicates` step (`skip-duplicates`) and what `pr-report.yml` does (`report.yml`) come from [prometheusreengineering/.github](https://github.com/prometheusreengineering/.github): change them there, never here. The `paths-ignore` list is the standard one in its GUIDELINES.md.
- **Locally:** `mvn package`, put stage 0, `prometheus-core.jar`, `prometheus-probe.jar` and the CI `patches.json` (see
  the `build` job) in `loader/`, run `mixin_deps.py deps`, `fake_github.py loader` and `verity_profile.sh`, then
  `verity run verity.json --only <targets>`. Don't commit the rewritten `verity.json`.

Beyond CI:

- **In game:**
  - Put only the stage 0 jar in `mods/`, and start with
    `-Dprometheus.core.path=<path>/core/target/prometheus-core.jar`.
  - Check `stage0.log` for which hook fired and `loader.log` for `N applicable patches` and `<patch>: loaded`.
  - Record the result in the README's **Compatibility** tables.
- **ModLauncher internals:** the ModLauncher jars are on Maven (`cpw.mods:modlauncher`,
  `net.minecraftforge:modlauncher`, `net.neoforged.fancymodloader:loader`). Their classes can be read with `javap`.
  The tests compile against ModLauncher 10, so checking something against an older ModLauncher's own code (like
  `LegacyLocator` against 8's `TransformationServiceDecorator`) needs a small harness run with that version.

## Releasing

Push a `v<version>` tag, with its notes in `.github/release-notes/<tag>.md`: `release.yml` builds that version and
creates the GitHub release with all three files, `prometheus-<version>.jar`, `prometheus-core.jar` and
`prometheus-core.jar.sha256`. Stage 0 reads the last two from the latest release, so a latest release without them
means no core updates. Users only need a new stage 0 jar when stage 0 itself changed.

## Style

- Commits: `type: message` (`feat:`, `fix:`, `build:`, `docs:`, `chore:`), small, and each one builds on its own.
- Short lowercase `//` comments that explain why. Javadoc on classes and non-obvious methods, including which
  platform versions something was checked on.
- `org.jetbrains.annotations` (`@NotNull`, `@Nullable`). In stage 0 it's `provided`: the annotations only exist at
  compile time, so the stage 0 jar still needs nothing but the JDK.
- Utility classes are `final` with a private constructor.

## Known gaps

- The probe stands in for the real patches here. Their own CI starts each with its client and the loader's latest
  release (Lunar Client through lunar's own scripts, since Verity can't launch it), and can try a loader
  branch by hand with `loader_ref`.
- CI runs the fixed-URL core download in game only against `fake_github.py`, which copies GitHub's redirects. Nothing
  in CI downloads from a real release (the patches' CI passes `core.path` and runs offline), so check a new release's
  assets by hand.
- The relaunch job covers a few games, one per hook; a cache or update bug on one version only would show there only
  if that version's hook differs.
- The full list, and the reasoning behind the design: [docs/ROADMAP.md](docs/ROADMAP.md).
