# Roadmap: the loader as the only way in

Prometheus is moving from "every patch is its own mod, plus a loader that downloads them" to "the loader is the only way
in". This page is the plan, why each decision was made, and what's done. Last updated 2026-11-06.

## Why

Before, each patch (Lunar, Essential, Dawn) also loaded by itself, through its own mod metadata. Shared code was going
to be [minecraft-lib](https://github.com/prometheusreengineering/minecraft-lib), and every patch would have bundled its
own renamed copy of it.

Instead, the loader becomes the only entry point:

- **One minecraft-lib jar in the game**, unrenamed, so there are no copies to keep in sync.
- **Everything updates itself.** The lib ships inside the loader's auto-updated core.
- **One place handles platforms.** The loader deals with Fabric, Forge and NeoForge, so patches don't each need entry
  points for every platform.

## Architecture

```
installed: prometheus-<version>-minecraft.jar   (stage 0, Java 8, JDK only, rarely changes)
   │  one hook per platform: Fabric language adapter | LaunchWrapper tweaker | ModLauncher service | NeoForge locator
   │  downloads + verifies the core from a fixed URL, or uses the cached one when offline
   ▼
GitHub release: prometheus-core.jar + .sha256   (loader logic + minecraft-lib, unrenamed)
   │  reads patches.json, keeps the patches whose target is installed
   │  downloads + verifies each, adds it to the class path, registers its mixin configs, calls PrometheusPatch.init
   ▼
GitHub releases of each patch: lunar, essential, dawn
   (compiled against minecraft-lib as provided)
```

- **Stage 0 → core** passes only JDK types: stage 0 calls `Bootstrap.run(Map<String, Object>)` by reflection, so it
  doesn't matter which class loader each side lives in. The keys are versioned by `Stage0.CONTRACT`.
- **One release instead of two.** The lib ships inside the core, so there's no matrix of loader and lib versions, and
  a new lib, even a new major version, never needs a new stage 0.
- **Stage 0 knows as little as possible.** It's the one jar users can't easily update, so it reads two fixed URLs
  (`releases/latest/download/prometheus-core.jar` and its `.sha256`) instead of the REST API, and parses no JSON. The
  cost is that those two names can never change. We tried moving the update logic into the lib, with a self-updating
  stage 1 (`stage0-core-stage1-backup`), and dropped it: a core release already updates the lib, and it added a lib/core
  version matrix, a second download host, and a new stage 0 for every lib major version.
- **Downloads are safe.**
  - Patches are checked against the SHA-256 GitHub publishes for the release asset, and the core against its `.sha256`.
  - Both are checked every launch: the core's `.sha256`, and each patch's latest tag through github.com's
    `releases/latest` redirect. Neither is the REST API (60 calls an hour unauthenticated), which a patch calls only
    for a new tag and once per `update.interval`.
  - Offline launches use the last verified cache.
  - A jar that another running game may have open is never overwritten.

## Findings that shaped it

### One ModLauncher service for every version

ModLauncher 2-8 (Forge 1.14-1.16) declares `void beginScanning(IEnvironment)`, and 9+ declares
`List<Resource> beginScanning(IEnvironment)` under the same name. No single source file can implement both. But the
JVM tells methods apart by their full descriptor, so both can exist in one class at runtime:

- `LegacyBase` is compiled against ModLauncher 8 (`stage0-legacy`) and has the 2-8 methods.
- `ModLauncherHook` extends it and is compiled against ModLauncher 10 with a stub of `LegacyBase`.
- The build swaps the real `LegacyBase` in.

Checked in game on Forge 1.14.4, 1.15.2, 1.16.5, 1.18.2, 1.21.1 and 26.3, and NeoForge 1.21.1. On every version
ModLauncher calls `onLoad`, then `initialize`, the scan, then `transformers`.

### ModLauncher 4-8 doesn't load scanned jars

On Forge 1.15-1.16, the jars returned by `runScan` only reach launch plugins: Mixin reads their configs from there.
They never reach the game's class loader, so Mixin found a patch's config but not its classes. ModLauncher 4-10 also
asks each service for `additionalClassesLocator`/`additionalResourcesLocator`, and stage 0 serves the patch jars
through those (`LegacyLocator`). ModLauncher throws on a package another service already claimed, which crashes the
launch, so those are skipped.

### NeoForge without ModLauncher

NeoForge on FML 11+ (NeoForge 26.x) has no ModLauncher. FML rejects a jar in `mods/` without a mod toml unless it
declares an "early service". `IModFileCandidateLocator` is the one with the same signature in FML 4, 11 and 12, and its
pipeline also adds the patch jars as mod files. On NeoForge 1.21.1 (FML 4 plus ModLauncher 11) both hooks fire, each
from a different class loader. That's why the "first hook wins" claim is a JVM-wide system property rather than a
static field.

### Dropped

- **Forge 1.13.2:** Forge itself doesn't start.
- **Forge 1.14.4:** stage 0 starts, but ModLauncher 2 has no way to put patch jars in the game's class loader.
  Essential doesn't support 1.14 anyway.

## Phases

### Phase 1: minecraft-lib. Done.

- The patch contract: `PrometheusPatch.init(PatchContext)`, declared in `META-INF/services`.
- What the core needs: `AtomicFiles`, `Hashing`, `Http` (verified, atomic downloads), `Settings`, and a logger that
  behaves the same on every platform.
- Compiled against the oldest game dependencies (Gson 2.2.4, Log4j 2.0-beta9), and the API only grows.
- 100% line and branch coverage, enforced by the build.

### Phase 2: the loader split into stage 0 and the core. Done, not released.

- `patches.json` lists several target classes per patch (`classPaths`), so Essential is one entry instead of four.
  Loaders from before stage 0 can't read this format, which is intended.
- To release: merge it, then publish a release with the stage 0 jar, `prometheus-core.jar` and
  `prometheus-core.jar.sha256` attached.

### Phase 3: the patches. Done, in pull requests, not released.

[minecraft-essential](https://github.com/prometheusreengineering/minecraft-essential),
[minecraft-lunar](https://github.com/prometheusreengineering/minecraft-lunar) and
[minecraft-dawn](https://github.com/prometheusreengineering/minecraft-dawn) each:

- use minecraft-lib as `provided` (Essential keeps its own `GsonUtil`, for Essential's relocated Gson);
- have no entry points or mod metadata. The manifest keeps `FMLModType: GAMELIBRARY` and `MixinConfigs`, which is
  how FML without ModLauncher finds their mixin configs;
- declare one `PrometheusPatch` in `META-INF/services`:
  - Essential's and Lunar's only log: both start from their mixins;
  - Dawn's does what its language adapter did.

Dawn bundles and relocates jsonproxy and verity-api with maven-shade-plugin, because the loader loads no nested jars.

**How the core calls `init`.** The core runs in stage 0's class loader, with its own copy of the lib, so it never
calls a patch itself:

1. It leaves the patches' `PrometheusPatch` classes in system properties.
2. `PatchInit.runPending()` calls them from the game's class loader, where the patches' copy of the lib is.
3. That happens from whichever of these runs first:
   - **Directly**, where stage 0 passes `gameClassLoader` (contract 2): Fabric (Knot) and LaunchWrapper.
   - **From the core's own mixin config**, whose plugin Mixin loads through the game's class loader: ModLauncher, and
     FML without ModLauncher (which reads the config from the core jar's manifest).

In the plugin, `init` runs inside Mixin's lock. A patch must not wait there for another thread that loads classes:
minecraft-lib 1.1.0's logger did, and hung ModLauncher games at random.

**Verified:** Essential's Verity passed all its checks through stage 0 on every Minecraft version and loader Essential
ships for, on Linux and Windows. The README's Compatibility section has the table. Lunar and Dawn are left to check by
hand.

## Verification

- **The game matrix:** install only stage 0. Check that `logs/loader.log` names the platform and lists every
  applicable patch as loaded, and that each patch's `init` ran (its own log file appears). Test:
  - Forge 1.8.9 and 1.12.2
  - Forge 1.16.5, 1.20.1 and 1.21.x
  - NeoForge 1.21.1 and 1.21.8
  - Fabric 1.16.5, 1.21.x and 26.x
  - Lunar 1.8.9 and on Fabric
  - Dawn 26.3: its cosmetics show in game
- **Failure cases:**
  - Offline after one online launch: patches load from the cache.
  - Offline on a fresh install: a clear log line, and the game still starts.
  - A corrupted cached jar: it's detected and downloaded again.
  - Two launches within the update interval: the second makes no API calls, only the tag and hash checks.
