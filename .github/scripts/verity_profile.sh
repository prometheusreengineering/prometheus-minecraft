#!/usr/bin/env bash
# Rewrites a Verity profile (verity.json by default) for a CI job: the games' loader is pointed at the fake GitHub
# (.github/scripts/fake_github.py, started from loader/ on 127.0.0.1:47900), so stage 0 downloads the core from its
# fixed URL and the core downloads the probe from its release, as in a player's game: no core.path or
# patch.<repo>.path. Run from the repository root with loader/ (stage 0, prometheus-core.jar, prometheus-probe.jar and
# patches.json, from the build job) and deps/ (.github/scripts/mixin_deps.py) in place.
#
# Each game keeps its own prometheus folder: Verity points APPDATA and the XDG folders into the game's instance
# (run.isolateHome), so every game downloads the core and the probe itself.
#
# With jacoco/jacocoagent.jar present (the verity job downloads it), every game also runs with the JaCoCo agent,
# measuring the loader's classes (stage 0 and the core, not the probe or minecraft-lib) into coverage/game.exec; the
# probe writes it before Verity stops the game. The game's class loaders change the bytecode, so the agent keeps the
# classes as each game ran them in coverage/classes: the data only matches those ("$PROMETHEUS_CI/game_coverage.py").
set -euo pipefail

profile="${1:-verity.json}"
# a path Java on Windows reads too (D:/a/..., not /d/a/...)
root="$(cygpath -m "$PWD" 2>/dev/null || pwd)"
fake="http://127.0.0.1:47900"
sha256="$(sha256sum loader/prometheus-core.jar | cut -c1-64)"

agent=""
if [ -f jacoco/jacocoagent.jar ]; then
  mkdir -p coverage
  # inclnolocationclasses: the game's class loaders define the loader's classes without a code source
  agent="-javaagent:$root/jacoco/jacocoagent.jar=destfile=$root/coverage/game.exec,append=true,classdumpdir=$root/coverage/classes,inclnolocationclasses=true,includes=ing.prometheusreengineer.minecraft.loader.*"
fi

jq --arg fake "$fake" --arg sha256 "$sha256" --arg agent "$agent" \
   '.jvm.args += [
        "-Dprometheus.core.url=" + $fake + "/prometheusreengineering/prometheus-minecraft/releases/latest/download/prometheus-core.jar",
        "-Dprometheus.patches.url=" + $fake + "/patches.json",
        "-Dprometheus.github.api=" + $fake + "/api",
        "-Dprometheus.github.web=" + $fake,
        "-Dprometheus.probe.coreSha256=" + $sha256,
        "-Dprometheus.probe.tag=ci"
      ] + (if $agent == "" then [] else [$agent] end)' "$profile" > profile.tmp.json
mv profile.tmp.json "$profile"
