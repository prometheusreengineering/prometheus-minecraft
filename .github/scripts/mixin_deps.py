#!/usr/bin/env python3
"""Downloads the Mixin the in-game checks need where the game has none, into <dir>.

  mixin_deps.py <dir>

The loader registers patches' mixin configs but never brings Mixin itself: on Forge, a mod does (Lunar's client and
Essential bring their own). In CI only stage 0 and the probe are installed, so:

  - Forge 1.8-1.12.2 (LaunchWrapper): <dir>/mixin-tweaker.jar, Mixin 0.7.11 (what 1.8.9 mods ship) with
    `TweakClass: org.spongepowered.asm.launch.MixinTweaker` in its manifest, so FML starts it from the mods folder.
    The published jar is signed and has no TweakClass; its signature files are left out, as a mod shading it does.
  - Forge 1.14.4 and 1.15.x (ModLauncher, before Forge bundled Mixin in 1.16): <dir>/mixinbootstrap.jar, MixinBootstrap, the mod
    players install for it.

Forge 1.16+, NeoForge and Fabric ship Mixin. Only the standard library, so it runs on any runner.
"""
import io
import os
import sys
import time
import urllib.request
import zipfile

MIXIN = "https://repo.spongepowered.org/maven/org/spongepowered/mixin/0.7.11-SNAPSHOT/mixin-0.7.11-20180703.121122-1.jar"
MIXIN_BOOTSTRAP = "https://github.com/LXGaming/MixinBootstrap/releases/download/v1.1.0/_MixinBootstrap-1.1.0.jar"
MANIFEST = ("Manifest-Version: 1.0\r\n"
            "TweakClass: org.spongepowered.asm.launch.MixinTweaker\r\n"
            "TweakOrder: 0\r\n"
            "\r\n")


def download(url):
    for attempt in range(5):
        try:
            request = urllib.request.Request(url, headers={"User-Agent": "prometheus-minecraft-ci"})
            with urllib.request.urlopen(request, timeout=60) as response:
                return response.read()
        except OSError as e:
            if attempt == 4:
                raise
            sys.stderr.write("%s: %s, retrying\n" % (url, e))
            time.sleep(15)


def is_signature(name):
    upper = name.upper()
    return upper.startswith("META-INF/") and (upper.endswith((".SF", ".RSA", ".DSA", ".EC")) or upper == "META-INF/MANIFEST.MF")


def main(argv):
    if len(argv) != 1:
        raise SystemExit(__doc__)
    folder = argv[0]
    os.makedirs(folder, exist_ok=True)

    with zipfile.ZipFile(io.BytesIO(download(MIXIN))) as source, \
            zipfile.ZipFile(os.path.join(folder, "mixin-tweaker.jar"), "w", zipfile.ZIP_DEFLATED) as out:
        out.writestr("META-INF/MANIFEST.MF", MANIFEST)
        for entry in source.infolist():
            if not is_signature(entry.filename):
                out.writestr(entry, source.read(entry))

    with open(os.path.join(folder, "mixinbootstrap.jar"), "wb") as out:
        out.write(download(MIXIN_BOOTSTRAP))
    print("wrote mixin-tweaker.jar and mixinbootstrap.jar to %s" % folder)
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
