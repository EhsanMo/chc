#!/usr/bin/env bash
# Runs the labelled ADAPTER/BRIDGE benchmark (src/test/resources/pattern-benchmark) and prints
# every case's verdict and, per label, how many cases match their expectation. Fixtures are
# self-contained: no corpus clone is needed.
set -euo pipefail

repo="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"
work="$(mktemp -d)"
trap 'rm -rf "$work"' EXIT

(cd "$repo" && mvn -o -q test-compile dependency:build-classpath \
  -Dmdep.includeScope=test -Dmdep.outputFile="$work/cp.txt")
java -cp "$repo/target/test-classes:$repo/target/classes:$(cat "$work/cp.txt")" \
  chc.patterns.benchmark.PatternBenchmark "$@"
