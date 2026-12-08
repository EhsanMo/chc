#!/usr/bin/env bash
# Quickstart: build the chc image, audit a small public repo, report wall times.
# Default repo is HikariCP, pinned to a fixed commit so the output is reproducible.
#
# Env vars:
#   CHC_QUICKSTART_URL   repo to clone (default: HikariCP).
#   CHC_QUICKSTART_REF   commit/branch/tag to check out, detached, in the quickstart's own
#                        clone (default: the pinned HikariCP SHA when CHC_QUICKSTART_URL is
#                        left at its default; empty — i.e. stay on HEAD — when
#                        CHC_QUICKSTART_URL is overridden without also setting this).
#   CHC_QUICKSTART_DIR   parent directory for a fresh scratch workdir (default: ${TMPDIR:-/tmp}).
#                        The script creates chc-quickstart.XXXXXX inside it and never deletes
#                        anything it did not create.
set -euo pipefail

default_repo_url="https://github.com/brettwooldridge/HikariCP.git"
default_ref=""
if [[ "${CHC_QUICKSTART_URL:-$default_repo_url}" == "$default_repo_url" ]]; then
  default_ref="a4d93f4f85517f90e632b795486d7102e933d7ff"
fi

repo_url="${CHC_QUICKSTART_URL:-$default_repo_url}"
ref="${CHC_QUICKSTART_REF-$default_ref}"
parent="${CHC_QUICKSTART_DIR:-${TMPDIR:-/tmp}}"
mkdir -p "$parent"
workdir="$(cd "$(mktemp -d "$parent/chc-quickstart.XXXXXX")" && pwd)"
repo="$workdir/$(basename "$repo_url" .git)"
out="$workdir/out"
heap="${JAVA_OPTS:--Xmx4g}"

mkdir -p "$out"

echo "==> Cloning $(basename "$repo_url" .git)"
git clone --quiet "$repo_url" "$repo"

if [[ -n "$ref" ]]; then
  echo "==> Checking out $ref (detached, in this scratch clone only)"
  # -c core.fsmonitor=false for this one invocation only: some machines default it to true
  # (global gitconfig), which makes `checkout` spawn git's built-in fsmonitor daemon and drop a
  # unix-socket .git/fsmonitor--daemon.ipc — a file type that doesn't survive the Docker bind
  # mount below and makes the containerized `chc audit` fail reading /data/.git.
  git -C "$repo" -c core.fsmonitor=false checkout --quiet --detach "$ref"
fi

echo "==> Building the chc image"
start=$SECONDS
docker build -t chc .
built=$SECONDS

echo "==> Auditing $repo"
docker run --rm \
  --user "$(id -u):$(id -g)" \
  -v "$repo:/data:ro" \
  -v "$out:/out" \
  -e JAVA_OPTS="$heap" \
  chc audit /data -o /out
audited=$SECONDS

echo
echo "==> Quickstart complete"
echo "    build:  $((built - start)) s"
echo "    audit:  $((audited - built)) s"
echo "    total:  $((audited - start)) s"
echo "    output: $out"
echo "    workdir: $workdir (kept: the clone and output are in it; delete it when done)"
ls -1 "$out"
