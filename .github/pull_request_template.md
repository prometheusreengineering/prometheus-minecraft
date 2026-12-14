<!-- Title: Conventional Commits, e.g. `fix: load patches on NeoForge 26.3` or `feat: add the minecraft-foo patch`. -->

## What and why

<!-- What this changes, and the problem it solves. Link the issue: "Fixes #123". -->

## How it was tested

<!-- `mvn verify` runs the tests and checks coverage. Say what you checked in game, on which Minecraft versions and
loaders, with which client. To try it in every patch's CI before releasing, start their test workflow with
`loader_ref` set to this branch. -->

## Checklist

- [ ] `mvn verify` passes (100% line and branch coverage for `core` and `stage0-legacy`).
- [ ] New code targets Java 8 (no `var`, `List.of`, `Path.of`, records, ...).
- [ ] Anything that can live in the core is in the core; stage 0 still depends on nothing but the JDK and the
      platform APIs its hooks implement.
- [ ] The stage 0 ↔ core contract only grew (keys added, `Stage0.CONTRACT` bumped), so old and new halves still work
      together.
- [ ] Nothing new can crash the game, or call GitHub's API on every launch.
- [ ] I followed the [AI policy](https://github.com/prometheusreengineering/prometheus-minecraft/blob/main/CONTRIBUTING.md#ai): I wrote or understand every line, and I'm the one discussing
      this PR.
