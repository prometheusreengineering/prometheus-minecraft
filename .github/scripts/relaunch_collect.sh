#!/usr/bin/env bash
# Keeps one relaunch launch's results for pr-report.yml: Verity's junit.xml from <report dir> into <out>, each target's
# test suite named "<target> <label>" (launch 2 cached, ...) so every launch is its own row in the Tests and Games
# checks, and a failing suite for each of TARGETS that left none (pr_report.py missing-games). Never fails.
#   relaunch_collect.sh <report dir> <out> <label>
set -uo pipefail
report="$(cygpath -u "${1:-}" 2>/dev/null || echo "${1:-}")"
out="$2"
label="$3"
mkdir -p "$out"
if [ -n "$report" ] && [ -f "$report/junit.xml" ]; then
  sed "s/<testsuite name=\"\([^\"]*\)\"/<testsuite name=\"\1 $label\"/" "$report/junit.xml" > "$out/junit.xml"
else
  echo "::warning::Verity wrote no junit.xml for $label"
fi
py=python3; [ "${RUNNER_OS:-}" = Windows ] && py=python
"$py" -I "$PROMETHEUS_CI/pr_report.py" missing-games --junit "$out/junit.xml" --games "$TARGETS" --label "$label" || true
exit 0
