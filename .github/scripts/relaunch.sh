#!/usr/bin/env bash
# Sets up one launch of the relaunch job: the same few games started again and again on one instance each (Verity's
# run.keepInstances), so they find what the launch before left in their prometheus folder, as a returning player does.
#   relaunch.sh <fresh|cached|update|offline|tampered|nodigest|paths>
#
#   fresh     an empty prometheus folder: download the core and the probe (the release tagged ci)
#   cached    the same release again: everything is up to date, nothing is downloaded
#   update    a new release (tag ci2, jars with another hash): both are downloaded, the old ones deleted
#   offline   the fake GitHub stopped: the cached core, patches.json and probe are used
#   tampered  the cached core and probe changed on disk: both are ignored and downloaded again
#   nodigest  a new release (tag ci3) whose JSON has no digest, as releases before GitHub added it: trusted, with a warning
#   paths     core.path and patch.minecraft-probe.path name the build's jars: used as they are, nothing downloaded
#
# Every launch also serves two extra patches (fake_github.py --extras): one that needs a newer core and one whose jar
# is broken, which the core must skip and survive. Restarts the fake GitHub as the launch needs it and writes
# verity-relaunch.json from verity.json (after verity_profile.sh): RELAUNCH_TARGETS only, instances kept, and the
# probe told which launch this is (ProbeChecks). Run from the repository root.
set -euo pipefail

launch="$1"
fake="http://127.0.0.1:47900"
state=relaunch-state

stop_fake() {
  if [ "${RUNNER_OS:-}" = Windows ]; then
    powershell -NoProfile -Command "Get-CimInstance Win32_Process | Where-Object { \$_.CommandLine -like '*fake_github.py*' } | ForEach-Object { Invoke-CimMethod -InputObject \$_ -MethodName Terminate | Out-Null }"
  else
    pkill -f fake_github.py || true
  fi
  for _ in $(seq 1 30); do
    curl -s -o /dev/null "$fake/patches.json" || return 0
    sleep 1
  done
  echo "the fake GitHub did not stop" >&2
  exit 1
}

start_fake() {
  stop_fake
  pwsh -NoProfile -File .github/scripts/fake_github.ps1 --extras "$@"
}

tag=ci
case "$launch" in
  fresh)
    start_fake
    ;;
  cached)
    start_fake
    ;;
  update)
    tag=ci2
    start_fake --tag ci2 --variant 2
    ;;
  offline)
    tag=ci2
    stop_fake
    ;;
  tampered)
    tag=ci2
    start_fake --tag ci2 --variant 2
    # One more byte at the end of each cached jar: the same name, another hash.
    changed=0
    while IFS= read -r jar; do
      printf 'x' >> "$jar"
      echo "changed $jar"
      changed=$((changed + 1))
    done < <(find .verity-home/instances \( -path '*/cache/core/prometheus-core-*.jar' -o -path '*/cache/patches/minecraft-probe/*.jar' \) -type f)
    if [ "$changed" -eq 0 ]; then
      echo "no cached jars to change under .verity-home/instances" >&2
      exit 1
    fi
    ;;
  nodigest)
    tag=ci3
    start_fake --tag ci3 --variant 3 --no-digest
    ;;
  paths)
    tag=ci3
    start_fake --tag ci3 --variant 3 --no-digest
    ;;
  *)
    echo "unknown launch: $launch" >&2
    exit 1
    ;;
esac

# The core the launch serves, so the probe knows which jar to expect; offline, the one the last launch served.
if [ "$launch" = offline ]; then
  sha256="$(cat "$state")"
elif [ "$launch" = paths ]; then
  sha256="$(sha256sum loader/prometheus-core.jar | cut -c1-64)"
else
  sha256="$(curl -fsSL "$fake/prometheusreengineering/prometheus-minecraft/releases/latest/download/prometheus-core.jar.sha256" | cut -c1-64)"
  echo "$sha256" > "$state"
fi

# Every launch after the first checks the probe's release tag (update.interval 0), as an hour later would.
interval=60
[ "$launch" = fresh ] || [ "$launch" = cached ] || interval=0

# paths: the jars the loader is told to use instead of downloading (a path Java on Windows reads too)
root="$(cygpath -m "$PWD" 2>/dev/null || pwd)"
paths='[]'
if [ "$launch" = paths ]; then
  paths="$(jq -cn --arg core "$root/loader/prometheus-core.jar" --arg probe "$root/loader/prometheus-probe.jar" \
    '["-Dprometheus.core.path=" + $core, "-Dprometheus.patch.minecraft-probe.path=" + $probe]')"
fi

jq --arg launch "$launch" --arg sha256 "$sha256" --arg tag "$tag" --arg interval "$interval" --argjson paths "$paths" \
   --argjson targets "$(jq -c '[.[] | {select: {minecraft: .minecraft, loaders: [.loader]}}]' <<< "$RELAUNCH_TARGETS_JSON")" '
    .name = "prometheus-loader-relaunch"
    | .targets = $targets
    | .run.keepInstances = true
    | .jvm.args = [.jvm.args[] | select((startswith("-Dprometheus.probe.coreSha256=") or startswith("-Dprometheus.probe.tag=")) | not)]
        + ["-Dprometheus.probe.coreSha256=" + $sha256, "-Dprometheus.probe.tag=" + $tag,
           "-Dprometheus.probe.launch=" + $launch, "-Dprometheus.probe.extras=true",
           "-Dprometheus.update.interval=" + $interval] + $paths' verity.json > verity-relaunch.json
echo "launch $launch: tag $tag, core $sha256, update.interval $interval"
jq -c '.targets' verity-relaunch.json
