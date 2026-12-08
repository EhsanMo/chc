"""Release-level hold-out check of the volatility estimate v-hat.

For every rolling window of the study, v-hat(d) is the share of training
release transitions in which server d changed its public interface (same rule as
compute_vhat in reference/run_multiproject_study_v5.py: only transitions where d
exists at both endpoints count). The window's test transition is
train_end -> test_tag. For each dependency target d that exists at both ends of the
test transition, the outcome is whether d's interface changed there.

Reported per system (windows pooled) and over all systems:
  train_rate  pooled share of training transitions with a change (dependency targets)
  test_rate   share of targets whose interface changed in the test transition
  auc         Mann-Whitney AUC of v-hat for changed vs unchanged targets, within
              window, ties counted 1/2 (unit: one target per window)
  win/tie/loss share of (changed, unchanged) pairs where v-hat is higher/equal/lower

Usage: python3 vhat_holdout_check.py RESULTS_DIR

RESULTS_DIR is required. It holds one folder per system with interface_changes_<sys>.csv and
edges_<sys>_w*.csv, as written by reference/run_multiproject_study_v5.py.
"""
from __future__ import annotations

import csv
import re
import sys
from collections import defaultdict
from pathlib import Path

SYSTEMS = ["cassandra", "hadoop", "kafka", "netty", "spark"]
WIN_RE = re.compile(r"edges_(?P<sys>[a-z]+)_(?P<wid>w\d+)_(?P<start>.+)_to_(?P<end>.+)_test_(?P<test>.+)\.csv$")


def tag(name: str, tags: set[str]) -> str:
    # file names replace '.' by '_' in tags; map back to the tag in interface_changes
    for t in tags:
        if t.replace(".", "_").replace("/", "_") == name:
            return t
    raise KeyError(name)


def load_changes(path: Path):
    change, both, pairs = {}, {}, []
    for r in csv.DictReader(path.open()):
        k = (r["fqn"], r["from_tag"], r["to_tag"])
        change[k] = int(r["interface_visible_existing_change"])
        both[k] = int(r["existed_both"])
        pairs.append((r["from_tag"], r["to_tag"]))
    # releases are chained; rebuild the chain from the transition pairs
    nxt = dict(pairs)
    starts = set(nxt) - set(nxt.values())
    chain = [starts.pop()]
    while chain[-1] in nxt:
        chain.append(nxt[chain[-1]])
    return change, both, chain


def auc_counts(pos: list[float], neg: list[float]):
    win = tie = 0
    for p in pos:
        for n in neg:
            if p > n:
                win += 1
            elif p == n:
                tie += 1
    return win, tie, len(pos) * len(neg)


def main(root: Path) -> None:
    print("system   windows  targets  train_rate  test_rate  ratio   auc    win   tie   loss")
    tot = defaultdict(int)
    for sysname in SYSTEMS:
        d = root / sysname
        change, both, chain = load_changes(d / f"interface_changes_{sysname}.csv")
        tags = set(chain)
        s = defaultdict(int)
        nwin = 0
        for ef in sorted(d.glob(f"edges_{sysname}_w*.csv")):
            m = WIN_RE.match(ef.name)
            start, end, test = (tag(m[g], tags) for g in ("start", "end", "test"))
            i, j = chain.index(start), chain.index(end)
            assert chain.index(test) == j + 1, ef.name
            train = list(zip(chain[i:j], chain[i + 1 : j + 1]))
            targets = {r["server_fqn"] for r in csv.DictReader(ef.open())}
            pos, neg = [], []
            for t in targets:
                vals = [change.get((t, a, b), 0) for a, b in train if both.get((t, a, b), 0)]
                s["train_n"] += len(vals)
                s["train_k"] += sum(vals)
                vhat = sum(vals) / len(vals) if vals else 0.0
                k = (t, end, test)
                if both.get(k, 0):
                    (pos if change.get(k, 0) else neg).append(vhat)
            s["test_n"] += len(pos) + len(neg)
            s["test_k"] += len(pos)
            w, ti, n = auc_counts(pos, neg)
            s["win"] += w
            s["tie"] += ti
            s["pairs"] += n
            nwin += 1
        for k, v in s.items():
            tot[k] += v
        tot["windows"] += nwin
        report(sysname, nwin, s)
    report("all", tot["windows"], tot)


def report(name: str, nwin: int, s) -> None:
    tr = s["train_k"] / s["train_n"]
    te = s["test_k"] / s["test_n"]
    auc = (s["win"] + 0.5 * s["tie"]) / s["pairs"] if s["pairs"] else float("nan")
    p = s["pairs"] or 1
    print(
        f"{name:9}{nwin:7}{s['test_n']:9}{tr:12.4f}{te:11.4f}{te / tr:7.2f}{auc:7.3f}"
        f"{s['win'] / p:6.3f}{s['tie'] / p:6.3f}{(s['pairs'] - s['win'] - s['tie']) / p:7.3f}"
    )


if __name__ == "__main__":
    if len(sys.argv) != 2:
        sys.exit("usage: vhat_holdout_check.py RESULTS_DIR")
    main(Path(sys.argv[1]))
