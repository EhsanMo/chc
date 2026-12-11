#!/usr/bin/env bash
set -euo pipefail

if (( $# == 0 )); then
  printf 'Usage: %s <repo> [<repo> ...]\n' "$0" >&2
  exit 2
fi

script_dir="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
chc="$script_dir/../bin/chc"
out="${OUT:-/tmp/chc-leak}"

for repo in "$@"; do
  name="$(basename -- "$repo")"
  head="$out/$name-head"
  cut="$out/$name-cut"
  "$chc" audit "$repo" -o "$head" >/dev/null
  "$chc" audit "$repo" --structure-at-cut -o "$cut" >/dev/null

  python3 - "$name" "$head/audit.json" "$cut/audit.json" <<'PY'
import json
from pathlib import Path
import sys


def read_metrics(path):
    with Path(path).open(encoding="utf-8") as report:
        return {row["name"]: row for row in json.load(report)["scorecardHoldout"]}


def format_auc(value):
    return "NA" if value is None else f"{value:.6f}"


name, head_path, cut_path = sys.argv[1:]
head = read_metrics(head_path)
cut = read_metrics(cut_path)
print(f"\n{name} holdout (delta = cut - HEAD)")
print(f"{'Metric':<38} {'HEAD AUC':>10} {'Cut AUC':>10} {'Delta':>10} {'HEAD n':>7} {'Cut n':>7}")
for metric in dict.fromkeys([*head, *cut]):
    head_row = head.get(metric, {})
    cut_row = cut.get(metric, {})
    head_auc, cut_auc = head_row.get("auc"), cut_row.get("auc")
    delta = "NA" if head_auc is None or cut_auc is None else f"{cut_auc - head_auc:+.6f}"
    print(f"{metric:<38} {format_auc(head_auc):>10} {format_auc(cut_auc):>10} {delta:>10} "
          f"{head_row.get('n', 'NA'):>7} {cut_row.get('n', 'NA'):>7}")
PY
done
