# What's missing

The open work, most urgent first. The plan and the reasoning behind it are in [ROADMAP.md](ROADMAP.md). Last updated
2026-12-04.

## Before releasing

1. **Check Lunar and Dawn in game by hand.** Verity can't launch Lunar Client or Feather. Install only stage 0 and
   point the core and the patch at local builds (`-Dprometheus.core.path=...`,
   `-Dprometheus.patch.minecraft-lunar.path=...` or `-Dprometheus.patch.minecraft-dawn.path=...`). Then check that
   `loader.log` shows `initialized` for the patch, and that the patch works.
2. **Release in the right order.** Merging changes `patches.json` on `main`:
   - Loaders installed before stage 0 stop loading patches as soon as it's merged.
   - The new stage 0 does nothing until a release has `prometheus-core.jar` and its `.sha256`.
   - Patches converted to the loader do nothing when installed as mods.

   So, in this order:
   1. Release minecraft-lib 1.1.1. It fixes the Windows folder and a hang on ModLauncher.
   2. Release each converted patch, with its jar attached.
   3. Merge the loader and publish its release with all three files.
   4. Tell users to replace their jars with stage 0.
3. **Point minecraft-essential's Verity at the release.** It builds the loader and the lib from branches
   (`LOADER_REF`, `LIB_REF`) until they're released.

## Infrastructure

4. ~~**Automated tests for the loader.**~~ Done:
   - JUnit tests in every module, with JaCoCo coverage enforced by `mvn verify`
   - `core` and `stage0-legacy` at 100%
   - `stage0` at 100%, except the Mixin calls in the hooks, which only run in a game
5. **CI.** Nothing runs the loader's or minecraft-lib's tests on push, and loader releases are built and uploaded by
   hand. A GitHub Actions workflow could build both jars and attach them to the release, so neither one can be
   forgotten. minecraft-lunar has no CI either.
6. ~~**Publish minecraft-lib.**~~ Done: released versions are on `https://maven.prometheusreengineer.ing/`.

## Phase 3: the patches

7. ~~**The core calls `PrometheusPatch.init`.**~~ Done:
   - on Fabric and LaunchWrapper, directly through the game's class loader (contract 2);
   - elsewhere, from the core's own mixin config.
8. ~~**Convert the patches.**~~ Done, in pull requests: Essential, Lunar and Dawn use minecraft-lib as `provided`,
   have no entry points or mod metadata, and declare one `PrometheusPatch`.
9. ~~**Dawn.**~~ Done:
   - jsonproxy and Kotlin are bundled and relocated;
   - Dawn is in `patches.json`;
   - its init runs at Fabric language adapter time, as its own entry did.

   Still unchecked: whether `DAWN_API_URL` is set before Feather reads it (item 1).
10. ~~**Mixins on ModLauncher 1.21+.**~~ Done: the core registers them, and on FML without ModLauncher, FML reads the
    patch jar's `MixinConfigs` manifest entry. Patches keep only `FMLModType: GAMELIBRARY` and `MixinConfigs` in
    their manifest.
11. ~~**`minCore` in `patches.json`.**~~ Done: optional, and older cores ignore it.

## Risks to keep in mind

12. **`Env` uses `sun.misc.Unsafe` methods the JDK deprecated for removal** (JEP 471). Java 24+ warns when they're
    used, and Minecraft 26.x runs on Java 25, which is where Dawn uses `Env`. It works today, but a future Java will
    remove them.
13. **Stage 0 has its own copy of minecraft-lib's `Settings`/`OS`**, kept in sync by hand, because stage 0 can't
    depend on the lib.
14. **A patch's `init` runs inside Mixin's lock on ModLauncher.** It must never wait for another thread that loads
    classes, or the game hangs.
15. **Not checked in game yet:** Lunar with `Console.STDERR` as its default console.
