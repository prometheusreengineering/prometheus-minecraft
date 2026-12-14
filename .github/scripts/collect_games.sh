#!/usr/bin/env bash
# Gathers what a Verity job's games left for the coverage job and pr-report.yml into <out>: Verity's junit.xml from
# <report dir> (one test suite per target), and the JaCoCo agent's game.exec and dumped classes from coverage/
# (verity_profile.sh). Warns about what's missing; never fails, so the upload after it always runs.
#   collect_games.sh <report dir> <out>
set -uo pipefail
report="${1:-}"
out="$2"
mkdir -p "$out"
# Verity gives Windows paths on Windows (D:\a\...)
report="$(cygpath -u "$report" 2>/dev/null || echo "$report")"
if [ -n "$report" ] && [ -f "$report/junit.xml" ]; then cp "$report/junit.xml" "$out/"; else echo "::warning::Verity wrote no junit.xml"; fi
if [ -f coverage/game.exec ]; then cp coverage/game.exec "$out/"; else echo "::warning::No game wrote coverage data"; fi
if [ -d coverage/classes ]; then cp -r coverage/classes "$out/"; fi
exit 0
