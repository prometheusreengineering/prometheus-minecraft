#!/usr/bin/env bash
# Gathers what a Verity job's games left for the coverage job and pr-report.yml into <out>: Verity's junit.xml from
# <report dir> (one test suite per target), and the JaCoCo agent's game.exec and dumped classes from coverage/
# (verity_profile.sh). Warns about what's missing; never fails, so the upload after it always runs. Each game in
# TARGETS (comma separated, the job's matrix.targets) without a result, because the job failed before it ran, gets a
# failing one (pr_report.py missing-games), so it counts as failed rather than dropping out of the count.
#   collect_games.sh <report dir> <out>
set -uo pipefail
report="${1:-}"
out="$2"
mkdir -p "$out"
# Verity gives Windows paths on Windows (D:\a\...)
report="$(cygpath -u "$report" 2>/dev/null || echo "$report")"
if [ -n "$report" ] && [ -f "$report/junit.xml" ]; then cp "$report/junit.xml" "$out/"; else echo "::warning::Verity wrote no junit.xml"; fi
if [ -n "${TARGETS:-}" ]; then
  py=python3; [ "${RUNNER_OS:-}" = Windows ] && py=python
  "$py" -I "$PROMETHEUS_CI/pr_report.py" missing-games --junit "$out/junit.xml" --games "$TARGETS" || true
fi
if [ -f coverage/game.exec ]; then cp coverage/game.exec "$out/"; else echo "::warning::No game wrote coverage data"; fi
if [ -d coverage/classes ]; then cp -r coverage/classes "$out/"; fi
exit 0
