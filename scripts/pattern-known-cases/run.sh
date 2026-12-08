#!/usr/bin/env bash
# Runs PatternDetector over corpus clones and checks hand-picked, documented pattern instances
# from real code (cases.tsv): "+" rows must be reported, "-" rows must not.
# Revisions the cases were written against:
#   netty a54bbf9952 · commons-collections a6094d11c1 · commons-io edd1cd734d
#   commons-lang d83eabf4ac · guava 14c81e523a · gson b3f4ca2008 · log4j2 dd04ae859e
#   undertow 09f35bbc00
set -euo pipefail

here="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
repo="$(cd "$here/../.." && pwd)"
corpus_dir="${CORPUS_DIR:?set CORPUS_DIR to the folder holding the cloned corpus repos}"
work="$(mktemp -d)"
trap 'rm -rf "$work"' EXIT

(cd "$repo" && mvn -o -q compile dependency:build-classpath -Dmdep.outputFile="$work/cp.txt")
cp="$repo/target/classes:$(cat "$work/cp.txt")"
javac -cp "$cp" -d "$work" "$here/KnownCases.java"
java -Xmx12g -cp "$work:$cp" KnownCases "$corpus_dir" "$here/cases.tsv"
