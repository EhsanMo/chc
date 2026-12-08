#!/usr/bin/env python3
"""Release-level IDC for one Java project, reusing the bundled reference mining driver read-only
(reference/run_multiproject_study_v5.py).

All --tags are training releases in release (version) order, as in v5; the LAST tag is the scored
release. Transitions run over tags[0]..tags[-1] as in v5 window_transitions.
--repo is never checked out: the work is done in a private `git clone --local`.
"""
from __future__ import annotations

import argparse
import csv
import importlib.util
import re
import shutil
import subprocess
import sys
import tempfile
import time
from collections import defaultdict
from pathlib import Path

HERE = Path(__file__).resolve().parent
REF_DIR = HERE / "reference"
REF_PATH = REF_DIR / "run_multiproject_study_v5.py"
CACHE_VERSION = "idc_release"


def load_reference():
    sys.dont_write_bytecode = True  # never write __pycache__ into the read-only reference folder
    if str(REF_DIR) not in sys.path:
        sys.path.insert(0, str(REF_DIR))
    spec = importlib.util.spec_from_file_location("run_multiproject_study_v5", REF_PATH)
    module = importlib.util.module_from_spec(spec)
    sys.modules[spec.name] = module
    spec.loader.exec_module(module)
    return module


def log(stage: str, seconds: float | None = None, extra: str = "") -> None:
    timing = f": {seconds:.2f} s" if seconds is not None else ""
    print(f"[idc_release] {stage}{timing}{(' ' + extra) if extra else ''}", file=sys.stderr, flush=True)


def peak_rss_mb():
    """Peak resident memory of this process in MB, or None where the resource module is missing."""
    try:
        import resource  # POSIX only; Windows has no resource module
    except ImportError:
        return None
    rss = resource.getrusage(resource.RUSAGE_SELF).ru_maxrss
    return rss / 1e6 if sys.platform == "darwin" else rss / 1e3  # macOS: bytes; Linux: kilobytes


def parse_args(argv):
    p = argparse.ArgumentParser(description="Release-level IDC (v5 reference) for one Java project")
    p.add_argument("--repo", required=True, type=Path, help="existing local clone (never checked out)")
    p.add_argument("--tags", required=True, nargs="+", help="tags in release (version) order, as in v5; the last one is scored")
    p.add_argument("--out", required=True, type=Path, help="output CSV")
    p.add_argument("--work-dir", type=Path, help="kept if given; default is a temp dir removed at the end")
    p.add_argument("--count-only", action="store_true", help="only parse the last tag; omit IDC")
    p.add_argument("--main-only", action="store_true", help="also require /src/main/java/ in the path")
    p.add_argument("--name", help="project name (default: basename of --repo)")
    p.add_argument("--study-config", metavar="NAME",
                   help="apply the bundled configuration for this study system (spark, kafka, cassandra, netty, hadoop); "
                        "without it a generic configuration is used")
    args = p.parse_args(argv)
    minimum = 1 if args.count_only else 2
    if len(args.tags) < minimum:
        p.error(f"need at least {minimum} tag(s)")
    safe = [re.sub(r"[^A-Za-z0-9_.-]+", "_", t) for t in args.tags]  # v5 snapshot cache file naming
    if len(set(args.tags)) != len(args.tags) or len(set(safe)) != len(safe):
        p.error("tags must be distinct (also after v5's cache-name sanitising)")
    return args


def prepare_clone(repo: Path, clone: Path) -> None:
    if not clone.exists():
        proc = subprocess.run(["git", "clone", "--local", "--no-checkout", str(repo), str(clone)], capture_output=True, text=True)
        if proc.returncode:
            raise SystemExit(f"clone of {repo} failed: {proc.stderr.strip()}")
        return
    if not (clone / ".git").exists():
        raise SystemExit(f"{clone} exists but is not a git clone")
    origin = subprocess.run(["git", "-C", str(clone), "remote", "get-url", "origin"], capture_output=True, text=True).stdout.strip()
    if Path(origin).resolve() != repo:
        raise SystemExit(f"{clone} origin is {origin}, expected {repo}")
    # a retained clone may hold stale tags: refresh them from --repo
    proc = subprocess.run(["git", "-C", str(clone), "fetch", "--quiet", "--force", "--tags", "origin"], capture_output=True, text=True)
    if proc.returncode:
        raise SystemExit(f"refreshing tags in {clone} failed: {proc.stderr.strip()}")


def study(args, repo: Path, work: Path) -> int:
    t_total = time.perf_counter()
    name = args.name or repo.name
    tags = args.tags
    scored = tags[-1]
    cache_dir = work / "snapshot_cache"
    stale = sorted(cache_dir.glob(f"{CACHE_VERSION}_*.pkl")) if cache_dir.exists() else []
    if stale:
        # the v5 cache is keyed by tag name only, so a reused pickle could come from another commit or filter
        raise SystemExit(f"snapshot cache already populated ({len(stale)} file(s), e.g. {stale[0]}); remove them")

    mod = load_reference()
    if args.study_config:
        if args.study_config not in mod.PROJECT_BY_NAME:
            raise SystemExit(f"--study-config {args.study_config!r} is not a bundled configuration: {sorted(mod.PROJECT_BY_NAME)}")
        config = mod.PROJECT_BY_NAME[args.study_config]
    else:
        if name in mod.PROJECT_BY_NAME:
            # the reference driver keys some filters on the project name, so a generic run must not reuse a study name
            raise SystemExit(f"project name {name!r} is a bundled study system; pass --study-config {name} or a different --name")
        config = mod.ProjectConfig(
            name=name,
            repo=str(repo),
            include_roots=("",),
            tag_regex=re.compile(".*"),
            version_regex=re.compile(r"^\D*(\d+)\.(\d+)\.?(\d*)"),
            selection="pinned",
            source_exts=(".java",),
        )
        mod.PROJECT_BY_NAME[name] = config
    if args.main_only:
        original = mod.wanted_source
        mod.wanted_source = lambda path, cfg: original(path, cfg) and "/src/main/java/" in "/" + path.as_posix()

    clone = work / name
    t = time.perf_counter()
    prepare_clone(repo, clone)
    log("clone", time.perf_counter() - t)
    missing = [tag for tag in tags if subprocess.run(["git", "-C", str(clone), "rev-parse", "--verify", "--quiet", "--end-of-options", f"{tag}^{{commit}}"], capture_output=True).returncode]
    if missing:
        raise SystemExit(f"tags not found in {repo}: {missing}")
    dates = [int(subprocess.run(["git", "-C", str(clone), "log", "-1", "--format=%ct", "--end-of-options", f"{tag}^{{commit}}"], capture_output=True, text=True).stdout) for tag in tags]
    if dates != sorted(dates):
        # v5 orders releases by version. A maintenance-line patch can be dated after a later minor,
        # so this only warns.
        print(f"[idc_release] warning: tags are not in chronological (commit date) order: {tags}; "
              "transitions follow the given order, as in v5", file=sys.stderr)

    cache_dir.mkdir(parents=True, exist_ok=True)
    snaps = {}
    for tag in ([scored] if args.count_only else tags):
        t = time.perf_counter()
        snaps[tag] = mod.snapshot(clone, tag, cache_dir, config, CACHE_VERSION)
        log(f"parse {tag}", time.perf_counter() - t, f"({len(snaps[tag].entities)} entities, {len(snaps[tag].edges)} edges)")
    snap = snaps[scored]

    outgoing: dict[str, set[str]] = {}
    for client, server in snap.edges:
        outgoing.setdefault(client, set()).add(server)

    if args.count_only:
        fields = ["fqn", "out_degree"]
        rows = [{"fqn": f, "out_degree": len(outgoing[f])} for f in sorted(outgoing)]
    else:
        t = time.perf_counter()
        interface_rows = mod.compute_interface_changes(tags, snaps)
        key = lambda r: (str(r["fqn"]), str(r["from_tag"]), str(r["to_tag"]))  # noqa: E731
        change_existing = {key(r): int(r["interface_visible_existing_change"]) for r in interface_rows}
        exists_both = {key(r): int(r["existed_both"]) for r in interface_rows}
        transitions = mod.window_transitions(tags, tags[0], scored)
        vhat = {fqn: mod.compute_vhat(transitions, change_existing, exists_both, fqn) for fqn in set(snap.entities) | {s for _, s in snap.edges}}
        log("interface_diff+vhat", time.perf_counter() - t)

        t = time.perf_counter()
        fields = ["fqn", "out_degree", "IDC"]
        rows = [
            {"fqn": f, "out_degree": len(outgoing[f]), "IDC": repr(float(sum(vhat.get(s, (0.0, 0))[0] for s in outgoing[f])))}
            for f in sorted(outgoing)
        ]
        log("idc", time.perf_counter() - t)

    t = time.perf_counter()
    args.out.parent.mkdir(parents=True, exist_ok=True)
    with args.out.open("w", newline="", encoding="utf-8") as fh:
        writer = csv.DictWriter(fh, fieldnames=fields)
        writer.writeheader()
        writer.writerows(rows)
    log("write", time.perf_counter() - t, str(args.out))

    log("total", time.perf_counter() - t_total)
    rss_mb = peak_rss_mb()
    rss_text = f" peak_rss={rss_mb:.1f} MB" if rss_mb is not None else ""
    print(f"[idc_release] classes scored={len(rows)} edges={len(snap.edges)} entities={len(snap.entities)}{rss_text}", file=sys.stderr)
    return 0


def main(argv=None) -> int:
    args = parse_args(argv)
    repo = args.repo.resolve()
    if not repo.is_dir():
        raise SystemExit(f"--repo is not a directory: {repo}")
    own_work = args.work_dir is None
    work = Path(tempfile.mkdtemp(prefix="idc_release_")) if own_work else args.work_dir.resolve()
    work.mkdir(parents=True, exist_ok=True)
    try:
        return study(args, repo, work)
    finally:
        if own_work:
            shutil.rmtree(work, ignore_errors=True)


if __name__ == "__main__":
    raise SystemExit(main())
