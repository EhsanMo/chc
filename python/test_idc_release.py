"""Tests for idc_release.py: a three-tag toy repo run through the CLI in a subprocess."""
from __future__ import annotations

import csv
import os
import subprocess
import sys
from pathlib import Path

import pytest

SCRIPT = Path(__file__).resolve().parent / "idc_release.py"
SRC = "core/src/main/java/demo"

A_SRC = """package demo;
public class A {
    private B b;
    private C c;
    public void run() {}
}
"""
C_SRC = """package demo;
public class C {
    public int k() { return 0; }
}
"""


def b_src(param: str) -> str:
    return f"package demo;\npublic class B {{\n    public int m({param} x) {{ return 0; }}\n}}\n"


def git(repo: Path, *args: str) -> str:
    return subprocess.run(["git", "-C", str(repo), *args], check=True, capture_output=True, text=True).stdout


def make_repo(tmp_path: Path, src: str = SRC) -> Path:
    repo = tmp_path / "toy"
    repo.mkdir()
    subprocess.run(["git", "init", "-q", str(repo)], check=True)
    (repo / src).mkdir(parents=True)
    versions = [("r1", "int"), ("r2", "String"), ("r3", "long")]
    for i, (tag, param) in enumerate(versions):
        (repo / src / "A.java").write_text(A_SRC)
        (repo / src / "C.java").write_text(C_SRC)
        (repo / src / "B.java").write_text(b_src(param))
        git(repo, "add", "-A")
        stamp = f"2020-01-0{i + 1}T00:00:00Z"  # distinct dates, so the order check is meaningful
        subprocess.run(["git", "-C", str(repo), "-c", "user.name=t", "-c", "user.email=t@example.org", "commit", "-q", "-m", tag],
                       check=True, capture_output=True, env={**os.environ, "GIT_AUTHOR_DATE": stamp, "GIT_COMMITTER_DATE": stamp})
        git(repo, "tag", tag)
    return repo


@pytest.fixture
def toy_repo(tmp_path: Path) -> Path:
    return make_repo(tmp_path)


def run_cli(*args: str, cwd: Path) -> subprocess.CompletedProcess:
    return subprocess.run([sys.executable, str(SCRIPT), *args], cwd=cwd, capture_output=True, text=True)


def read_rows(path: Path) -> list[dict[str, str]]:
    with path.open(newline="", encoding="utf-8") as fh:
        return list(csv.DictReader(fh))


def test_count_only_gives_out_degree_without_idc(toy_repo: Path, tmp_path: Path):
    out = tmp_path / "count.csv"
    proc = run_cli("--repo", str(toy_repo), "--tags", "r1", "r2", "r3", "--out", str(out), "--count-only", "--work-dir", str(tmp_path / "w1"), cwd=tmp_path)
    assert proc.returncode == 0, proc.stderr
    assert out.read_text() == "fqn,out_degree\ndemo.A,2\n"


def test_full_idc_is_vhat_b_plus_vhat_c(toy_repo: Path, tmp_path: Path):
    # B changes at both transitions (r1->r2, r2->r3) and exists in both: vhat(B) = (1+1)/2 = 1.0.
    # C never changes: vhat(C) = 0.0. So IDC(A) = 1.0.
    out = tmp_path / "idc.csv"
    proc = run_cli("--repo", str(toy_repo), "--tags", "r1", "r2", "r3", "--out", str(out), cwd=tmp_path)
    assert proc.returncode == 0, proc.stderr
    assert out.read_text().splitlines()[0] == "fqn,out_degree,IDC"
    rows = read_rows(out)
    assert rows == [{"fqn": "demo.A", "out_degree": "2", "IDC": "1.0"}]
    for stage in ("clone", "parse r1", "parse r3", "interface_diff+vhat", "idc", "write", "total", "peak_rss"):
        assert stage in proc.stderr


def test_repo_working_tree_is_untouched(toy_repo: Path, tmp_path: Path):
    def state():
        files = {p.relative_to(toy_repo).as_posix(): p.read_bytes() for p in (toy_repo / SRC).iterdir()}
        return git(toy_repo, "rev-parse", "HEAD"), git(toy_repo, "status", "--porcelain"), files

    before = state()
    proc = run_cli("--repo", str(toy_repo), "--tags", "r1", "r2", "r3", "--out", str(tmp_path / "x.csv"), cwd=tmp_path)
    assert proc.returncode == 0, proc.stderr
    assert state() == before


def test_missing_tag_is_an_error(toy_repo: Path, tmp_path: Path):
    proc = run_cli("--repo", str(toy_repo), "--tags", "r1", "r2", "nope", "--out", str(tmp_path / "x.csv"), cwd=tmp_path)
    assert proc.returncode != 0
    assert "nope" in proc.stderr


def test_full_mode_needs_two_tags(toy_repo: Path, tmp_path: Path):
    proc = run_cli("--repo", str(toy_repo), "--tags", "r3", "--out", str(tmp_path / "x.csv"), cwd=tmp_path)
    assert proc.returncode != 0


def test_existing_snapshot_cache_is_refused(toy_repo: Path, tmp_path: Path):
    work = tmp_path / "work"
    (work / "snapshot_cache").mkdir(parents=True)
    (work / "snapshot_cache" / "idc_release_toy_r1.pkl").write_bytes(b"stale")
    proc = run_cli("--repo", str(toy_repo), "--tags", "r1", "r2", "r3", "--out", str(tmp_path / "x.csv"), "--work-dir", str(work), cwd=tmp_path)
    assert proc.returncode != 0
    assert "already populated" in proc.stderr


def test_duplicate_tags_are_refused(toy_repo: Path, tmp_path: Path):
    proc = run_cli("--repo", str(toy_repo), "--tags", "r1", "r2", "r2", "--out", str(tmp_path / "x.csv"), cwd=tmp_path)
    assert proc.returncode != 0
    assert "distinct" in proc.stderr


def test_out_of_order_tags_warn_and_run(toy_repo: Path, tmp_path: Path):
    # v5 takes the release order as given, even when it differs from commit-date order
    proc = run_cli("--repo", str(toy_repo), "--tags", "r2", "r1", "r3", "--out", str(tmp_path / "x.csv"), cwd=tmp_path)
    assert proc.returncode == 0, proc.stderr
    assert "chronological" in proc.stderr
    assert (tmp_path / "x.csv").exists()


def test_study_name_without_flag_is_refused(toy_repo: Path, tmp_path: Path):
    # a clone named like a study system must not pick up its configuration implicitly
    proc = run_cli("--repo", str(toy_repo), "--tags", "r1", "r2", "--out", str(tmp_path / "x.csv"), "--name", "netty",
                   "--work-dir", str(tmp_path / "wn"), cwd=tmp_path)
    assert proc.returncode != 0
    assert "--study-config" in proc.stderr
    assert not (tmp_path / "wn" / "netty").exists()  # refused before any clone


def test_unknown_study_config_is_refused(toy_repo: Path, tmp_path: Path):
    proc = run_cli("--repo", str(toy_repo), "--tags", "r1", "r2", "--out", str(tmp_path / "x.csv"), "--study-config", "nope",
                   "--work-dir", str(tmp_path / "wu"), cwd=tmp_path)
    assert proc.returncode != 0
    assert "not a bundled configuration" in proc.stderr


def test_main_only_keeps_root_level_src_main_java(tmp_path: Path):
    repo = make_repo(tmp_path, "src/main/java/demo")  # single-module layout: no leading directory
    out = tmp_path / "main.csv"
    proc = run_cli("--repo", str(repo), "--tags", "r3", "--out", str(out), "--count-only", "--main-only", "--work-dir", str(tmp_path / "wm"), cwd=tmp_path)
    assert proc.returncode == 0, proc.stderr
    assert out.read_text() == "fqn,out_degree\ndemo.A,2\n"
