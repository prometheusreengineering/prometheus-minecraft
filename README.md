# prometheus-minecraft

The Prometheus loader for Minecraft: install it once, and it finds which Prometheus patches fit your game, downloads
them and keeps them up to date.

[![Download Count](https://img.shields.io/github/downloads/prometheusreengineering/prometheus-minecraft/total?style=for-the-badge)](https://github.com/prometheusreengineering/prometheus-minecraft/releases/)
[![Discord](https://img.shields.io/discord/1197794960985043034?style=for-the-badge&label=Discord&color=rgb(88%2C%20101%2C%20242)%20)](https://discord.gg/BFDWmPfmXg)
[![Unit tests](https://img.shields.io/endpoint?url=https%3A%2F%2Fraw.githubusercontent.com%2Fprometheusreengineering%2Fprometheus-minecraft%2Fbadges%2Funit-tests.json&style=for-the-badge)](https://github.com/prometheusreengineering/prometheus-minecraft/actions/workflows/verity.yml)
[![Verity](https://img.shields.io/endpoint?url=https%3A%2F%2Fraw.githubusercontent.com%2Fprometheusreengineering%2Fprometheus-minecraft%2Fbadges%2Fgames.json&style=for-the-badge)](https://github.com/prometheusreengineering/prometheus-minecraft/actions/workflows/verity.yml)
[![Coverage](https://img.shields.io/endpoint?url=https%3A%2F%2Fraw.githubusercontent.com%2Fprometheusreengineering%2Fprometheus-minecraft%2Fbadges%2Fcoverage.json&style=for-the-badge)](https://github.com/prometheusreengineering/prometheus-minecraft/actions/workflows/verity.yml)

## Installing

Download `prometheus-<version>-minecraft.jar` from the
[latest release](https://github.com/prometheusreengineering/prometheus-minecraft/releases/latest) and put it in your
`mods` folder. In Lunar Client, that's the mods folder for the version you play, e.g.
`~/.lunarclient/profiles/1.21/mods/fabric-1.21.11/`.

That's all: the patches themselves aren't for you to download. At each start the loader checks which clients are
installed and loads their patch:

| Patch                                                                                   | For                  |
|:----------------------------------------------------------------------------------------|----------------------|
| [minecraft-lunar](https://github.com/prometheusreengineering/minecraft-lunar)           | Lunar Client         |
| [minecraft-essential](https://github.com/prometheusreengineering/minecraft-essential)   | Essential Mod        |
| [minecraft-dawn](https://github.com/prometheusreengineering/minecraft-dawn)             | Dawn (Feather)       |
| [minecraft-polyplus](https://github.com/prometheusreengineering/minecraft-polyplus)     | PolyPlus (OneClient) |
| [minecraft-labyclient](https://github.com/prometheusreengineering/minecraft-labyclient) | LabyMod              |

## Features

- **The right patches, found for you**: it looks at what's installed and loads only the patches that apply.
- **Always up to date**: patches and the loader's core update themselves from GitHub releases, so you only reinstall
  this jar in the rare case its own part changes.
- **Checked downloads**: every patch and core is verified against its hash before it loads.
- **Never crashes your game**: if something goes wrong, that launch runs without patches and the log says why.
- **Works offline**: without a connection it uses what it downloaded last time.

## Compatibility

| Loader   | Versions            |
|:---------|---------------------|
| Forge    | 1.8–1.12.2, 1.14.4+ |
| NeoForge | 1.20.2+             |
| Fabric   | 1.16.5+             |
| Ornithe  | 1.7.10–1.14.4       |

Every release version in these ranges is started in game with the loader every day: all of them on Linux, the newest
of each line on Windows.

The loader doesn't bring Mixin. Forge 1.8–1.12.2, 1.14.4 and 1.15 don't have it, so patches load there only when a mod
that brings it is installed, such as MixinBootstrap on 1.14.4 and 1.15. Forge 1.16+, NeoForge, Fabric and Ornithe
ship it.

### How it hooks in

Stage 0 has one hook per loader, and the first one that runs claims the launch:

| Loader                    | Hook                                                                                       |
|:--------------------------|--------------------------------------------------------------------------------------------|
| Forge 1.8–1.12.2          | LaunchWrapper tweaker; patches are initialized right away through `LaunchClassLoader`       |
| Forge 1.14.4–1.16         | ModLauncher 4–8, plus `LegacyLocator` to reach the game's class loader                     |
| Forge 1.17+               | ModLauncher 9+, patches in the GAME layer                                                   |
| NeoForge with ModLauncher | ModLauncher, as on Forge; the NeoForge locator may fire too, and the first hook claims the launch |
| NeoForge without ModLauncher (FML 11+) | NeoForge locator (`IModFileCandidateLocator`, FML without ModLauncher); FML reads the mixin configs from their `MixinConfigs` manifest entry |
| Fabric                    | Language adapter (stage 0, the jars and patch init through Knot), then `preLaunch` (mixin configs) |

On ModLauncher, patches are initialized from the core's own mixin config once Mixin selects it.

### Not covered

- **Forge 1.14.4–1.16.1:** patches' classes load, but not their other files (ModLauncher before 7 refuses every
  resource that isn't a class).
- **Forge 1.13.2:** Forge itself doesn't start.

## Files

The loader keeps its files in one folder, shared by every instance and launcher:

| OS      | Folder                                                 |
|:--------|--------------------------------------------------------|
| Windows | `%APPDATA%\.minecraft\prometheus`                       |
| macOS   | `~/Library/Application Support/prometheus`             |
| Linux   | `~/.local/share/prometheus`, or under `$XDG_DATA_HOME`  |

To use another folder, set the `PROMETHEUS_FOLDER` environment variable. Inside it:

| File                                                        | What it holds                                                 |
|:------------------------------------------------------------|---------------------------------------------------------------|
| `logs/stage0.log`, `logs/loader.log`                        | What the loader did. Attach them to bug reports.              |
| `logs/<patch>.log`                                          | What each patch did, e.g. `lunar.log`.                        |
| `cache/`                                                    | The core, the patches and `patches.json`, as last downloaded. |
| `lunar/`, `essential/`, `dawn/`, `polyplus/`, `labyclient/` | Each patch's own files.                                       |

## Settings

Settings, as `-Dprometheus.<key>=<value>` or `PROMETHEUS_<KEY>`:

| Key | Default | |
|---|---|---|
| `offline` | `false` | Never contact GitHub, use the cache |
| `update.interval` | `60` | Minutes between the patches' release API calls when their tag hasn't changed |
| `update.timeout` | `5000` | Milliseconds the every-launch checks wait before using the cache |
| `core.path` | | Use this core jar instead of downloading one (development) |
| `patch.<repo>.path` | | Use this jar for a patch, ex: `patch.minecraft-lunar.path` (development) |
| `debug` | `false` | Debug lines in the logs |
| `folder` | | Another prometheus folder |

## Disclaimer

This project is intended for educational purposes only. We are not responsible for any damage caused by this project.

Prometheus is not affiliated with or endorsed by Mojang, Microsoft, or any client or mod it patches, or their
developers. Using Prometheus may go against those clients' terms of service: you use it at your own risk, including
to your accounts.

## License

AGPL-3.0-or-later © Prometheus Reengineering
