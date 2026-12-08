#!/usr/bin/env python3
"""Multi-project CC/IDC mining driver (v5): tree-sitter AST extraction.

Identical protocol, windows, metrics, outcome, and statistics to v4; the only
change is the extraction stage.  v4's regex/source-mask approximations for
entities, public-interface members, and dependency references are replaced by
real ASTs from tree-sitter (tree-sitter-java, tree-sitter-scala):

* Entities are top-level type declarations from the AST (nested types are not
  separate entities and their members do not leak into the enclosing type).
* Public interface members are read from declaration nodes with true modifier
  sets (interface members implicitly public; generics, records, enum body
  declarations, annotation elements handled).
* Dependency references come from type-identifier nodes, scoped type names,
  extends/implements clauses, and capitalized identifiers (static/object
  access), resolved import-first, then same-package, then unique simple name;
  ambiguous names are dropped, as in v4.
* Scala companion object + class pairs merge into one entity per FQN.

Keep v4 as the regex baseline; agreement between the two extractors is the
construct-validity evidence.
"""

from __future__ import annotations

import argparse
import csv
import datetime as dt
import hashlib
import math
import os
import platform
import re
import shutil
import statistics
import subprocess
import sys
from collections import Counter, defaultdict
from dataclasses import dataclass, field
from pathlib import Path
from typing import Iterable, Pattern

os.environ.setdefault("MPLCONFIGDIR", str(Path.cwd() / ".matplotlib-cache"))
os.environ.setdefault("XDG_CACHE_HOME", str(Path.cwd() / ".cache"))

try:
    import matplotlib

    matplotlib.use("Agg")
    import matplotlib.pyplot as plt
except Exception:  # pragma: no cover
    matplotlib = None
    plt = None


# ---------------------------------------------------------------------------
# Configuration
# ---------------------------------------------------------------------------


@dataclass(frozen=True)
class ProjectConfig:
    name: str
    repo: str
    include_roots: tuple[str, ...]
    tag_regex: Pattern[str]
    version_regex: Pattern[str]
    selection: str
    min_release: tuple[int, ...] | None = None
    max_release: tuple[int, ...] | None = None
    pr_regex: Pattern[str] = re.compile(r"\b(?:[A-Z]+-\d+|#\d+|gh-\d+)\b", re.I)
    source_exts: tuple[str, ...] = (".java", ".scala")


PROJECTS: tuple[ProjectConfig, ...] = (
    ProjectConfig(
        name="spark",
        repo="https://github.com/apache/spark",
        include_roots=("core/", "sql/", "mllib/", "graphx/", "streaming/"),
        tag_regex=re.compile(r"^v\d+\.\d+\.\d+$"),
        version_regex=re.compile(r"^v(\d+)\.(\d+)\.(\d+)$"),
        selection="last_patch_per_minor",
        min_release=(2, 0, 0),
        max_release=(3, 99, 99),
        pr_regex=re.compile(r"\b(?:SPARK-\d+|#\d+)\b", re.I),
        source_exts=(".scala", ".java"),
    ),
    ProjectConfig(
        name="kafka",
        repo="https://github.com/apache/kafka",
        include_roots=("clients/", "core/", "streams/", "connect/"),
        tag_regex=re.compile(r"^\d+\.\d+\.\d+$"),
        version_regex=re.compile(r"^(\d+)\.(\d+)\.(\d+)$"),
        selection="last_patch_per_minor",
        min_release=(3, 0, 0),
        max_release=(3, 99, 99),
        pr_regex=re.compile(r"\b(?:KAFKA-\d+|#\d+)\b", re.I),
        source_exts=(".java", ".scala"),
    ),
    ProjectConfig(
        name="cassandra",
        repo="https://github.com/apache/cassandra",
        include_roots=("src/java/",),
        tag_regex=re.compile(r"^cassandra-(?:4\.0|4\.1|5\.0)\.\d+$"),
        version_regex=re.compile(r"^cassandra-(\d+)\.(\d+)\.(\d+)$"),
        selection="evenly_spaced",
        min_release=(4, 0, 0),
        max_release=(5, 0, 99),
        pr_regex=re.compile(r"\b(?:CASSANDRA-\d+|#\d+)\b", re.I),
        source_exts=(".java",),
    ),
    ProjectConfig(
        name="netty",
        repo="https://github.com/netty/netty",
        include_roots=("",),
        tag_regex=re.compile(r"^netty-4\.1\.\d+\.Final$"),
        version_regex=re.compile(r"^netty-(\d+)\.(\d+)\.(\d+)\.Final$"),
        selection="evenly_spaced",
        min_release=(4, 1, 0),
        max_release=(4, 1, 999),
        pr_regex=re.compile(r"\b#\d+\b", re.I),
        source_exts=(".java",),
    ),
    ProjectConfig(
        name="hadoop",
        repo="https://github.com/apache/hadoop",
        include_roots=("hadoop-common-project/", "hadoop-hdfs-project/"),
        tag_regex=re.compile(r"^(?:rel/release-|release-)?3\.(?:3|4)\.\d+$"),
        version_regex=re.compile(r"^(?:rel/release-|release-)?(\d+)\.(\d+)\.(\d+)$"),
        selection="all_matching",
        min_release=(3, 3, 0),
        max_release=(3, 4, 99),
        pr_regex=re.compile(r"\b(?:HADOOP-\d+|HDFS-\d+|YARN-\d+|MAPREDUCE-\d+|#\d+)\b", re.I),
        source_exts=(".java",),
    ),
)

PROJECT_BY_NAME = {p.name: p for p in PROJECTS}
DEFAULT_PROJECTS = tuple(p.name for p in PROJECTS)

EXCLUDE_SEGMENTS = {
    "test",
    "tests",
    "it",
    "examples",
    "example",
    "python",
    "R",
    "docs",
    "doc",
    "dev",
    "licenses",
    "license",
    "target",
    "generated",
    "build",
    ".gradle",
}
EXCLUDE_SUBSTRINGS = (
    "/src/test/",
    "/src/it/",
    "/src/generated/",
    "/generated/",
    "/target/",
    "/build/",
)


# ---------------------------------------------------------------------------
# Data model
# ---------------------------------------------------------------------------


@dataclass
class Entity:
    fqn: str
    kind: str
    subsystem: str
    path: str
    package: str
    name: str
    members: set[str] = field(default_factory=set)
    imports: tuple[str, ...] = ()
    refs: tuple[str, ...] = ()


@dataclass
class ReleaseSnapshot:
    tag: str
    sha: str
    date: str
    entities: dict[str, Entity]
    path_to_fqns: dict[str, set[str]]
    edges: set[tuple[str, str]]


@dataclass(frozen=True)
class DiffResult:
    visible_any: int
    visible_existing: int
    added: int
    removed: int
    changed: int
    existed_before: int
    existed_after: int
    existed_both: int
    lifecycle: str


# ---------------------------------------------------------------------------
# Shell / git helpers
# ---------------------------------------------------------------------------


def run(cmd: list[str], cwd: Path | None = None, capture: bool = True) -> str:
    proc = subprocess.run(
        cmd,
        cwd=cwd,
        text=True,
        stdout=subprocess.PIPE if capture else None,
        stderr=subprocess.PIPE,
        check=False,
    )
    if proc.returncode:
        raise RuntimeError(f"command failed ({proc.returncode}): {' '.join(cmd)}\n{proc.stderr}")
    return proc.stdout if capture else ""


def ensure_repo(repo_dir: Path, config: ProjectConfig) -> None:
    if (repo_dir / ".git").exists():
        run(["git", "fetch", "--tags", "--force", "origin"], repo_dir, capture=False)
    else:
        repo_dir.parent.mkdir(parents=True, exist_ok=True)
        run(["git", "clone", "--filter=blob:none", "--no-checkout", config.repo, str(repo_dir)], capture=False)
        run(["git", "fetch", "--tags", "--force", "origin"], repo_dir, capture=False)


def checkout(repo_dir: Path, tag: str) -> None:
    run(["git", "checkout", "--force", tag], repo_dir, capture=False)
    run(["git", "clean", "-fdx"], repo_dir, capture=False)


def tag_sha(repo_dir: Path, tag: str) -> str:
    return run(["git", "rev-list", "-n", "1", tag], repo_dir).strip()


def tag_date(repo_dir: Path, tag: str) -> str:
    return run(["git", "log", "-1", "--format=%cI", f"{tag}^{{commit}}"], repo_dir).strip()


def tag_version(config: ProjectConfig, tag: str) -> tuple[int, ...] | None:
    m = config.version_regex.fullmatch(tag)
    return tuple(map(int, m.groups())) if m else None


def in_range(config: ProjectConfig, version: tuple[int, ...]) -> bool:
    return not ((config.min_release and version < config.min_release) or (config.max_release and version > config.max_release))


def evenly_spaced(items: list[str], count: int = 7) -> list[str]:
    if len(items) <= count:
        return items
    indexes = sorted({round(i * (len(items) - 1) / (count - 1)) for i in range(count)})
    return [items[i] for i in indexes]


def select_release_tags(repo_dir: Path, config: ProjectConfig, max_points: int | None = None) -> list[str]:
    tags = run(["git", "tag", "--list"], repo_dir).splitlines()
    matched: list[tuple[tuple[int, ...], str]] = []
    for tag in tags:
        if not config.tag_regex.fullmatch(tag):
            continue
        version = tag_version(config, tag)
        if version and in_range(config, version):
            matched.append((version, tag))
    matched.sort(key=lambda item: item[0])
    if config.selection == "last_patch_per_minor":
        latest: dict[tuple[int, int], tuple[tuple[int, ...], str]] = {}
        for version, tag in matched:
            key = version[:2]
            if key not in latest or version > latest[key][0]:
                latest[key] = (version, tag)
        tags_out = [latest[k][1] for k in sorted(latest)]
    elif config.selection == "evenly_spaced":
        tags_out = evenly_spaced([tag for _, tag in matched], max_points or 7)
    else:
        tags_out = [tag for _, tag in matched]
        if max_points and len(tags_out) > max_points:
            tags_out = tags_out[-max_points:]
    if len(tags_out) < 5:
        raise RuntimeError(f"{config.name}: need at least 5 release points, got {len(tags_out)}: {tags_out}")
    return tags_out


def resolve_windows(tags: list[str]) -> list[dict[str, str]]:
    # Train uses four release points / three transitions, then one test release.
    windows = []
    for i in range(max(0, len(tags) - 4)):
        windows.append(
            {
                "window_id": f"w{i + 1}",
                "train_start_tag": tags[i],
                "train_end_tag": tags[i + 3],
                "test_tag": tags[i + 4],
            }
        )
    return windows


def require_min_windows(windows: list[dict[str, str]], project: str, minimum: int = 3) -> None:
    # The brief requires at least three rolling windows per project.
    if len(windows) < minimum:
        raise RuntimeError(f"{project}: need at least {minimum} rolling windows, got {len(windows)}")


# ---------------------------------------------------------------------------
# Source helpers
# ---------------------------------------------------------------------------


# Tree-sitter parsers (compiler-grade AST extraction; replaces the v4 regexes).
from tree_sitter import Language, Parser  # noqa: E402
import tree_sitter_java  # noqa: E402
import tree_sitter_scala  # noqa: E402

_JAVA_LANG = Language(tree_sitter_java.language())
_SCALA_LANG = Language(tree_sitter_scala.language())
_PARSERS = {".java": Parser(_JAVA_LANG), ".scala": Parser(_SCALA_LANG)}

JAVA_TYPE_NODES = {
    "class_declaration": "class",
    "interface_declaration": "interface",
    "enum_declaration": "class",
    "record_declaration": "class",
    "annotation_type_declaration": "interface",
}
SCALA_TYPE_NODES = {
    "class_definition": "class",
    "trait_definition": "trait",
    "object_definition": "object",
}


def node_text(node) -> str:
    return node.text.decode("utf-8", "replace")


def normalize_type(t: str) -> str:
    return re.sub(r"\s+", " ", t.strip())


def modifier_words(node) -> set[str]:
    for c in node.children:
        if c.type == "modifiers":
            return set(re.split(r"[\s(),]+", node_text(c)))
    return set()


def subsystem_of(rel_path: str, config: ProjectConfig) -> str:
    parts = rel_path.split("/")
    if config.name == "cassandra":
        return "src-java"
    if config.name == "netty":
        return parts[0]
    if config.name == "hadoop":
        return parts[1] if len(parts) > 1 and parts[0].endswith("-project") else parts[0]
    return parts[0]


def wanted_source(path: Path, config: ProjectConfig) -> bool:
    rel = path.as_posix()
    if path.suffix not in config.source_exts:
        return False
    if not any(not root or rel.startswith(root) for root in config.include_roots):
        return False
    if any(s in f"/{rel}/" for s in EXCLUDE_SUBSTRINGS):
        return False
    parts = set(path.parts)
    if parts & EXCLUDE_SEGMENTS:
        return False
    if config.name == "netty" and "/src/main/java/" not in rel:
        return False
    if config.name in {"kafka", "spark", "hadoop"}:
        if "/src/main/" not in rel and not rel.startswith("src/java/"):
            return False
    return True


def expand_import(raw: str) -> list[str]:
    raw = raw.strip().replace(";", "")
    raw = raw.replace("{", ".{")
    if ".{" in raw and raw.endswith("}"):
        prefix, rest = raw.split(".{", 1)
        out = []
        for part in rest[:-1].split(","):
            part = part.strip()
            if not part or part in {"_", "*"}:
                continue
            if "=>" in part:
                part = part.split("=>", 1)[0].strip()
            out.append(f"{prefix}.{part}")
        return out
    if raw.endswith("._") or raw.endswith(".*"):
        return []
    return [raw]


def _java_param_types(params_node) -> str:
    types = []
    for p in params_node.named_children:
        t = p.child_by_field_name("type")
        if t is not None:
            suffix = "..." if p.type == "spread_parameter" else ""
            types.append(normalize_type(node_text(t)) + suffix)
    return ",".join(types)


def _java_members_from_body(body, kind: str, type_name: str) -> set[str]:
    """Public interface members of one Java type body (direct children only)."""
    members: set[str] = set()
    implicit_public = kind == "interface"
    for m in body.named_children:
        if m.type == "enum_body_declarations":
            members |= _java_members_from_body(m, kind, type_name)
            continue
        mods = modifier_words(m)
        if "private" in mods or "protected" in mods:
            continue
        public = "public" in mods or implicit_public
        if m.type == "method_declaration" and public:
            name = node_text(m.child_by_field_name("name"))
            params = _java_param_types(m.child_by_field_name("parameters"))
            ret = m.child_by_field_name("type")
            members.add(f"method {name}({params}):{normalize_type(node_text(ret)) if ret else ''}")
        elif m.type == "constructor_declaration" and public:
            params = _java_param_types(m.child_by_field_name("parameters"))
            members.add(f"ctor {type_name}({params})")
        elif m.type in {"field_declaration", "constant_declaration"} and public:
            typ = m.child_by_field_name("type")
            typ_s = normalize_type(node_text(typ)) if typ else ""
            for d in m.named_children:
                if d.type == "variable_declarator":
                    n = d.child_by_field_name("name")
                    if n is not None:
                        members.add(f"field {node_text(n)}:{typ_s}")
        elif m.type == "annotation_type_element_declaration":
            n = m.child_by_field_name("name")
            typ = m.child_by_field_name("type")
            if n is not None:
                members.add(f"method {node_text(n)}():{normalize_type(node_text(typ)) if typ else ''}")
    return members


def _java_members(type_node, kind: str, type_name: str) -> set[str]:
    body = type_node.child_by_field_name("body")
    members = _java_members_from_body(body, kind, type_name) if body is not None else set()
    # Record components are public accessors.
    if type_node.type == "record_declaration":
        params = type_node.child_by_field_name("parameters")
        if params is not None:
            for p in params.named_children:
                t = p.child_by_field_name("type")
                n = p.child_by_field_name("name")
                if t is not None and n is not None:
                    members.add(f"method {node_text(n)}():{normalize_type(node_text(t))}")
    return members


def _scala_val_names(node) -> list[str]:
    pat = node.child_by_field_name("pattern")
    if pat is None:
        for c in node.named_children:
            if c.type == "identifier":
                return [node_text(c)]
        return []
    if pat.type == "identifier":
        return [node_text(pat)]
    return [node_text(c) for c in pat.named_children if c.type == "identifier"]


def _scala_members(type_node) -> set[str]:
    members: set[str] = set()
    body = type_node.child_by_field_name("body")
    if body is None:
        for c in type_node.named_children:
            if c.type == "template_body":
                body = c
                break
    if body is not None:
        for m in body.named_children:
            mods = modifier_words(m)
            if "private" in mods or "protected" in mods:
                continue
            if m.type in {"function_definition", "function_declaration"}:
                name_node = m.child_by_field_name("name")
                if name_node is None:
                    continue
                params = "".join(
                    normalize_type(node_text(c)) for c in m.named_children if c.type == "parameters"
                )
                ret = m.child_by_field_name("return_type")
                members.add(f"def {node_text(name_node)}{params or '()'}:{normalize_type(node_text(ret)) if ret else ''}")
            elif m.type in {"val_definition", "val_declaration", "var_definition", "var_declaration"}:
                kw = "val" if m.type.startswith("val") else "var"
                typ = m.child_by_field_name("type")
                typ_s = normalize_type(node_text(typ)) if typ else ""
                for name in _scala_val_names(m):
                    members.add(f"{kw} {name}:{typ_s}")
    # Case-class parameters are public vals.
    if type_node.type == "class_definition" and any(c.type == "case" for c in type_node.children):
        for params in (c for c in type_node.named_children if c.type == "class_parameters"):
            for p in params.named_children:
                mods = modifier_words(p)
                if "private" in mods or "protected" in mods:
                    continue
                names = [c for c in p.named_children if c.type == "identifier"]
                typ = next((c for c in p.named_children if "type" in c.type), None)
                if names:
                    members.add(f"val {node_text(names[0])}:{normalize_type(node_text(typ)) if typ else ''}")
    return members


def _collect_refs(type_node) -> set[str]:
    """Type references inside a type declaration: type identifiers, scoped type
    names, and capitalized plain identifiers (static/object access)."""
    refs: set[str] = set()
    stack = [type_node]
    while stack:
        n = stack.pop()
        if n.type in {"type_identifier"}:
            refs.add(node_text(n))
        elif n.type in {"scoped_type_identifier", "scoped_identifier"}:
            t = node_text(n)
            if t and t[0].isupper() or "." in t:
                refs.add(normalize_type(t))
        elif n.type == "identifier":
            t = node_text(n)
            if t and t[0].isupper():
                refs.add(t)
        stack.extend(n.named_children)
    return refs


def _file_package_and_imports(root, suffix: str) -> tuple[str, list[str]]:
    package_parts: list[str] = []
    imports: list[str] = []
    stack = [root]
    while stack:
        n = stack.pop(0)
        if n.type in {"package_declaration", "package_clause"}:
            for c in n.named_children:
                if c.type in {"scoped_identifier", "identifier", "package_identifier"}:
                    package_parts.append(node_text(c))
                    break
        elif n.type == "import_declaration":
            raw = node_text(n)
            raw = re.sub(r"^\s*import\s+(static\s+)?", "", raw.strip())
            for imp in expand_import(raw):
                imports.append(imp)
        elif n.type in {"program", "compilation_unit"}:
            stack.extend(n.named_children)
    return ".".join(package_parts), imports


def _top_level_type_nodes(root, suffix: str):
    """Yield top-level type declaration nodes (Scala also inside package blocks)."""
    type_nodes = JAVA_TYPE_NODES if suffix == ".java" else SCALA_TYPE_NODES
    stack = list(root.named_children)
    while stack:
        n = stack.pop(0)
        if n.type in type_nodes:
            yield n
        elif n.type in {"package_clause", "package_object"}:
            stack.extend(n.named_children)
        elif n.type == "template_body" and n.parent is not None and n.parent.type == "package_clause":
            stack.extend(n.named_children)


def extract_entities_from_file(text: str, rel: Path, config: ProjectConfig) -> dict[str, Entity]:
    parser = _PARSERS.get(rel.suffix)
    if parser is None:
        return {}
    tree = parser.parse(text.encode("utf-8", "replace"))
    root = tree.root_node
    package, imports = _file_package_and_imports(root, rel.suffix)
    type_map = JAVA_TYPE_NODES if rel.suffix == ".java" else SCALA_TYPE_NODES
    entities: dict[str, Entity] = {}
    for node in _top_level_type_nodes(root, rel.suffix):
        mods = modifier_words(node)
        if "private" in mods or "protected" in mods:
            continue
        name_node = node.child_by_field_name("name")
        if name_node is None:
            continue
        name = node_text(name_node)
        kind = type_map[node.type]
        if rel.suffix == ".java":
            members = _java_members(node, kind, name)
        else:
            members = _scala_members(node)
        fqn = f"{package}.{name}" if package else name
        existing = entities.get(fqn)
        if existing is not None:
            # Scala companion object + class share the FQN: merge members/refs.
            members = existing.members | members
            refs = set(existing.refs) | _collect_refs(node)
        else:
            refs = _collect_refs(node)
        entities[fqn] = Entity(
            fqn=fqn,
            kind=kind if existing is None else existing.kind,
            subsystem=subsystem_of(rel.as_posix(), config),
            path=rel.as_posix(),
            package=package,
            name=name,
            members=members,
            imports=tuple(imports),
            refs=tuple(sorted(refs)),
        )
    return entities


def extract_entities(repo_dir: Path, config: ProjectConfig) -> dict[str, Entity]:
    entities: dict[str, Entity] = {}
    for path in repo_dir.rglob("*"):
        if not path.is_file():
            continue
        rel = path.relative_to(repo_dir)
        if not wanted_source(rel, config):
            continue
        try:
            text = path.read_text(encoding="utf-8", errors="ignore")
        except OSError:
            continue
        entities.update(extract_entities_from_file(text, rel, config))
    return entities


def path_map(entities: dict[str, Entity]) -> dict[str, set[str]]:
    result: dict[str, set[str]] = defaultdict(set)
    for fqn, ent in entities.items():
        result[ent.path].add(fqn)
    return result


def resolve_simple(simple: str, ent: Entity, import_map: dict[str, str], by_simple: dict[str, set[str]], entities: dict[str, Entity]) -> str | None:
    if simple in import_map and import_map[simple] in entities:
        return import_map[simple]
    same_pkg = f"{ent.package}.{simple}" if ent.package else simple
    if same_pkg in entities:
        return same_pkg
    matches = by_simple.get(simple, set())
    if len(matches) == 1:
        return next(iter(matches))
    return None


def extract_edges(repo_dir: Path, entities: dict[str, Entity]) -> set[tuple[str, str]]:
    by_simple: dict[str, set[str]] = defaultdict(set)
    for fqn, ent in entities.items():
        by_simple[ent.name].add(fqn)
    edges: set[tuple[str, str]] = set()
    for fqn, ent in entities.items():
        import_map: dict[str, str] = {}
        for imp in ent.imports:
            simple = imp.rsplit(".", 1)[-1]
            if imp in entities:
                import_map[simple] = imp
            else:
                # Static import (com.x.Foo.member): try the enclosing type.
                parent = imp.rsplit(".", 1)[0]
                if parent in entities:
                    import_map[parent.rsplit(".", 1)[-1]] = parent
        candidates: set[str] = set(import_map.values())
        for ref in ent.refs:
            if "." in ref:
                if ref in entities:
                    candidates.add(ref)
                continue
            server = resolve_simple(ref, ent, import_map, by_simple, entities)
            if server:
                candidates.add(server)
        for server in candidates:
            if server != fqn:
                edges.add((fqn, server))
    return edges



def snapshot(repo_dir: Path, tag: str, cache_dir: Path, config: ProjectConfig, cache_version: str) -> ReleaseSnapshot:
    cache_dir.mkdir(parents=True, exist_ok=True)
    safe_tag = re.sub(r"[^A-Za-z0-9_.-]+", "_", tag)
    cache_file = cache_dir / f"{cache_version}_{config.name}_{safe_tag}.pkl"
    if cache_file.exists():
        import pickle

        return pickle.loads(cache_file.read_bytes())
    checkout(repo_dir, tag)
    entities = extract_entities(repo_dir, config)
    edges = extract_edges(repo_dir, entities)
    snap = ReleaseSnapshot(
        tag=tag,
        sha=tag_sha(repo_dir, tag),
        date=tag_date(repo_dir, tag),
        entities=entities,
        path_to_fqns=path_map(entities),
        edges=edges,
    )
    import pickle

    cache_file.write_bytes(pickle.dumps(snap))
    return snap


# ---------------------------------------------------------------------------
# Metric / outcome computation
# ---------------------------------------------------------------------------


def interface_diff(a: Entity | None, b: Entity | None) -> DiffResult:
    before = a.members if a else set()
    after = b.members if b else set()
    added = len(after - before)
    removed = len(before - after)
    changed = min(added, removed)
    existed_before = int(a is not None)
    existed_after = int(b is not None)
    existed_both = int(a is not None and b is not None)
    if existed_both:
        visible_existing = int(bool(added or removed))
        lifecycle = "existing"
    else:
        visible_existing = 0
        if a is None and b is not None:
            lifecycle = "created"
        elif a is not None and b is None:
            lifecycle = "removed"
        else:
            lifecycle = "absent"
    visible_any = int(bool(added or removed) or lifecycle in {"created", "removed"})
    return DiffResult(visible_any, visible_existing, added, removed, changed, existed_before, existed_after, existed_both, lifecycle)


def compute_interface_changes(releases: list[str], snapshots: dict[str, ReleaseSnapshot]) -> list[dict[str, object]]:
    rows: list[dict[str, object]] = []
    for from_tag, to_tag in zip(releases, releases[1:]):
        left = snapshots[from_tag].entities
        right = snapshots[to_tag].entities
        for fqn in sorted(set(left) | set(right)):
            d = interface_diff(left.get(fqn), right.get(fqn))
            rows.append(
                {
                    "fqn": fqn,
                    "from_tag": from_tag,
                    "to_tag": to_tag,
                    "interface_visible_change": d.visible_any,
                    "interface_visible_existing_change": d.visible_existing,
                    "members_added": d.added,
                    "members_removed": d.removed,
                    "signatures_changed": d.changed,
                    "existed_before": d.existed_before,
                    "existed_after": d.existed_after,
                    "existed_both": d.existed_both,
                    "lifecycle": d.lifecycle,
                }
            )
    return rows


def window_transitions(releases: list[str], start: str, end: str) -> list[tuple[str, str]]:
    i = releases.index(start)
    j = releases.index(end)
    return list(zip(releases[i:j], releases[i + 1 : j + 1]))


def compute_vhat(
    transitions: list[tuple[str, str]], change_lookup_existing: dict[tuple[str, str, str], int], exists_both: dict[tuple[str, str, str], int], fqn: str
) -> tuple[float, int]:
    vals: list[int] = []
    for from_tag, to_tag in transitions:
        key = (fqn, from_tag, to_tag)
        if exists_both.get(key, 0):
            vals.append(change_lookup_existing.get(key, 0))
    if not vals:
        return 0.0, 0
    return sum(vals) / len(vals), len(vals)


def git_log_records(repo_dir: Path, from_tag: str, to_tag: str, config: ProjectConfig) -> list[dict[str, object]]:
    fmt = "%x1e%H%x1f%cI%x1f%s"
    out = run(["git", "log", "--reverse", "--name-only", f"--format={fmt}", f"{from_tag}..{to_tag}"], repo_dir)
    records: list[dict[str, object]] = []
    for block in out.split("\x1e"):
        block = block.strip("\n")
        if not block:
            continue
        lines = block.splitlines()
        header = lines[0].split("\x1f")
        if len(header) != 3:
            continue
        sha, date, subject = header
        files = [line.strip() for line in lines[1:] if line.strip()]
        issue = None
        m = config.pr_regex.search(subject)
        if m:
            issue = m.group(0)
        records.append({"sha": sha, "date": date, "subject": subject, "issue": issue, "files": files})
    return records


def touched_entities(files: Iterable[str], end_paths: dict[str, set[str]], previous_paths: dict[str, set[str]]) -> set[str]:
    result: set[str] = set()
    for file_path in files:
        if not file_path.endswith((".java", ".scala")):
            continue
        result.update(end_paths.get(file_path, set()))
        result.update(previous_paths.get(file_path, set()))
    return result


def dates_within_window(server_dates: list[dt.datetime], client_dates: list[dt.datetime], days: int) -> bool:
    """Symmetric window per the brief: client modified within `days` of the server change."""
    for sd in server_dates:
        for cd in client_dates:
            if abs((cd - sd).days) <= days:
                return True
    return False


def compute_cochange(
    repo_dir: Path,
    train_end: ReleaseSnapshot,
    test: ReleaseSnapshot,
    window: dict[str, str],
    changed_servers: set[str],
    config: ProjectConfig,
    days: int = 30,
) -> tuple[dict[str, int], dict[tuple[str, str], dict[str, int]]]:
    records = git_log_records(repo_dir, window["train_end_tag"], window["test_tag"], config)
    commit_entities: list[tuple[set[str], str | None, dt.datetime]] = []
    raw_counts: Counter[str] = Counter()
    entity_dates: dict[str, list[dt.datetime]] = defaultdict(list)
    entity_issues: dict[str, set[str]] = defaultdict(set)

    for rec in records:
        ents = touched_entities(rec["files"], test.path_to_fqns, train_end.path_to_fqns)
        if not ents:
            continue
        parsed_date = dt.datetime.fromisoformat(str(rec["date"]).replace("Z", "+00:00"))
        issue = str(rec["issue"]) if rec.get("issue") else None
        commit_entities.append((ents, issue, parsed_date))
        for ent in ents:
            raw_counts[ent] += 1
            entity_dates[ent].append(parsed_date)
            if issue:
                entity_issues[ent].add(issue)

    outgoing: dict[str, set[str]] = defaultdict(set)
    for client, server in train_end.edges:
        outgoing[client].add(server)

    pair_rows: dict[tuple[str, str], dict[str, int]] = {}
    for client, servers in outgoing.items():
        for server in servers:
            server_changed = int(server in changed_servers)
            same_commit = any(server_changed and client in ents and server in ents for ents, _, _ in commit_entities)
            same_issue = bool(server_changed and (entity_issues.get(client, set()) & entity_issues.get(server, set())))
            within_window = bool(server_changed) and dates_within_window(
                entity_dates.get(server, []), entity_dates.get(client, []), days
            )
            pair_rows[(client, server)] = {
                "client_fqn": client,
                "server_fqn": server,
                "server_changed": server_changed,
                "client_cochanged": int(server_changed and (same_commit or same_issue or within_window)),
                "same_commit": int(same_commit),
                "same_pr": int(same_issue),
                "within_30d": int(within_window),
            }
    return dict(raw_counts), pair_rows


# ---------------------------------------------------------------------------
# Statistics and outputs
# ---------------------------------------------------------------------------


def ranks(values: list[float]) -> list[float]:
    order = sorted(range(len(values)), key=lambda i: values[i])
    out = [0.0] * len(values)
    i = 0
    while i < len(order):
        j = i
        while j + 1 < len(order) and values[order[j + 1]] == values[order[i]]:
            j += 1
        rank = (i + j + 2) / 2.0
        for k in range(i, j + 1):
            out[order[k]] = rank
        i = j + 1
    return out


def percentile_ranks(values: list[float]) -> list[float]:
    if not values:
        return []
    rs = ranks(values)
    n = len(values)
    if n == 1:
        return [0.5]
    return [(r - 1) / (n - 1) for r in rs]


def pearson(x: list[float], y: list[float]) -> float:
    if len(x) < 2:
        return float("nan")
    mx, my = statistics.mean(x), statistics.mean(y)
    vx = sum((v - mx) ** 2 for v in x)
    vy = sum((v - my) ** 2 for v in y)
    if vx == 0 or vy == 0:
        return float("nan")
    return sum((a - mx) * (b - my) for a, b in zip(x, y)) / math.sqrt(vx * vy)


def spearman(x: list[float], y: list[float]) -> float:
    return pearson(ranks(x), ranks(y))


def residuals(y: list[float], x: list[float]) -> list[float]:
    if len(y) != len(x) or not y:
        return []
    mx, my = statistics.mean(x), statistics.mean(y)
    vx = sum((v - mx) ** 2 for v in x)
    if vx == 0:
        return [v - my for v in y]
    slope = sum((a - mx) * (b - my) for a, b in zip(x, y)) / vx
    intercept = my - slope * mx
    return [b - (intercept + slope * a) for a, b in zip(x, y)]


def partial_spearman(x: list[float], y: list[float], control: list[float]) -> float:
    return pearson(residuals(ranks(x), ranks(control)), residuals(ranks(y), ranks(control)))


def residuals_multi(y: list[float], xs: list[list[float]]) -> list[float]:
    """OLS residuals of y on multiple regressors plus intercept (normal equations)."""
    n = len(y)
    cols = [[1.0] * n] + xs
    m = len(cols)
    a = [[sum(cols[i][t] * cols[j][t] for t in range(n)) for j in range(m)] + [sum(cols[i][t] * y[t] for t in range(n))] for i in range(m)]
    # Gaussian elimination with partial pivoting; singular columns get zero weight.
    for col in range(m):
        pivot = max(range(col, m), key=lambda r: abs(a[r][col]))
        if abs(a[pivot][col]) < 1e-12:
            a[col] = [0.0] * (m + 1)
            continue
        a[col], a[pivot] = a[pivot], a[col]
        for r in range(m):
            if r != col and a[r][col]:
                f = a[r][col] / a[col][col]
                a[r] = [a[r][k] - f * a[col][k] for k in range(m + 1)]
    beta = [a[i][m] / a[i][i] if abs(a[i][i]) > 1e-12 else 0.0 for i in range(m)]
    return [y[t] - sum(beta[i] * cols[i][t] for i in range(m)) for t in range(n)]


def partial_spearman_multi(x: list[float], y: list[float], controls: list[list[float]]) -> float:
    rc = [ranks(c) for c in controls]
    return pearson(residuals_multi(ranks(x), rc), residuals_multi(ranks(y), rc))


def bootstrap_partial_multi_ci(x: list[float], y: list[float], controls: list[list[float]], reps: int = 600) -> tuple[float, float]:
    if len(x) < 3:
        return float("nan"), float("nan")
    seed_src = (len(x), round(sum(x), 8), round(sum(y), 8), tuple(round(sum(c), 8) for c in controls))
    seed = int(hashlib.sha256(repr(seed_src).encode()).hexdigest()[:8], 16)
    import random

    rng = random.Random(seed)
    vals: list[float] = []
    n = len(x)
    for _ in range(reps):
        idx = [rng.randrange(n) for _ in range(n)]
        rho = partial_spearman_multi([x[i] for i in idx], [y[i] for i in idx], [[c[i] for i in idx] for c in controls])
        if not math.isnan(rho):
            vals.append(rho)
    if not vals:
        return float("nan"), float("nan")
    vals.sort()
    return vals[int(0.025 * (len(vals) - 1))], vals[int(0.975 * (len(vals) - 1))]


def bootstrap_ci(x: list[float], y: list[float], reps: int = 600) -> tuple[float, float]:
    if len(x) < 3:
        return float("nan"), float("nan")
    seed = int(hashlib.sha256(repr((len(x), round(sum(x), 8), round(sum(y), 8))).encode()).hexdigest()[:8], 16)
    import random

    rng = random.Random(seed)
    vals: list[float] = []
    n = len(x)
    for _ in range(reps):
        idx = [rng.randrange(n) for _ in range(n)]
        rho = spearman([x[i] for i in idx], [y[i] for i in idx])
        if not math.isnan(rho):
            vals.append(rho)
    if not vals:
        return float("nan"), float("nan")
    vals.sort()
    return vals[int(0.025 * (len(vals) - 1))], vals[int(0.975 * (len(vals) - 1))]


def bootstrap_partial_ci(x: list[float], y: list[float], control: list[float], reps: int = 600) -> tuple[float, float]:
    if len(x) < 3:
        return float("nan"), float("nan")
    seed = int(hashlib.sha256(repr((len(x), round(sum(x), 8), round(sum(y), 8), round(sum(control), 8))).encode()).hexdigest()[:8], 16)
    import random

    rng = random.Random(seed)
    vals: list[float] = []
    n = len(x)
    for _ in range(reps):
        idx = [rng.randrange(n) for _ in range(n)]
        rho = partial_spearman([x[i] for i in idx], [y[i] for i in idx], [control[i] for i in idx])
        if not math.isnan(rho):
            vals.append(rho)
    if not vals:
        return float("nan"), float("nan")
    vals.sort()
    return vals[int(0.025 * (len(vals) - 1))], vals[int(0.975 * (len(vals) - 1))]


def write_csv(path: Path, rows: list[dict[str, object]], fields: list[str]) -> None:
    path.parent.mkdir(parents=True, exist_ok=True)
    with path.open("w", newline="", encoding="utf-8") as f:
        writer = csv.DictWriter(f, fieldnames=fields, extrasaction="ignore")
        writer.writeheader()
        for row in rows:
            writer.writerow({field: row.get(field, "") for field in fields})


def write_summary_md(path: Path, title: str, rows: list[dict[str, object]]) -> None:
    md = [f"# {title}", "", "| project | scope | metric | rho/mean | ci/min | ci/max | n |", "|---|---|---:|---:|---:|---:|---:|"]
    for row in rows:
        md.append(
            f"| {row.get('project', '')} | {row['scope']} | {row['metric']} | {float(row['spearman_rho']):.6g} | "
            f"{float(row['ci_low']):.6g} | {float(row['ci_high']):.6g} | {row['n']} |"
        )
    path.write_text("\n".join(md) + "\n", encoding="utf-8")


def plot_rank(path: Path, rows: list[dict[str, object]], title: str) -> None:
    if plt is None or not rows:
        return
    path.parent.mkdir(parents=True, exist_ok=True)
    fig, ax = plt.subplots(figsize=(9, 5))
    for metric in ("CC", "out_degree", "IDC"):
        ordered = sorted(rows, key=lambda r: (-float(r[metric]), str(r["fqn"])))
        ax.plot(range(1, len(ordered) + 1), [float(r["cochange"]) for r in ordered], label=metric, alpha=0.75)
    ax.set_xlabel("entity rank by metric")
    ax.set_ylabel("cochange")
    ax.set_title(title)
    ax.legend()
    fig.tight_layout()
    fig.savefig(path, dpi=160)
    plt.close(fig)


def plot_hist(path: Path, values: list[float], title: str, xlabel: str) -> None:
    if plt is None or not values:
        return
    path.parent.mkdir(parents=True, exist_ok=True)
    fig, ax = plt.subplots(figsize=(7, 4))
    ax.hist(values, bins=20)
    ax.set_title(title)
    ax.set_xlabel(xlabel)
    ax.set_ylabel("count")
    fig.tight_layout()
    fig.savefig(path, dpi=160)
    plt.close(fig)


def plot_change_types(path: Path, rows: list[dict[str, object]]) -> None:
    if plt is None or not rows:
        return
    totals: dict[str, Counter[str]] = defaultdict(Counter)
    for row in rows:
        label = f"{row['from_tag']}->{row['to_tag']}"
        totals[label]["interface_visible"] += int(row["interface_visible_changes"])
        totals[label]["internal_only"] += int(row["internal_only_changes"])
    labels = list(totals)
    if not labels:
        return
    fig, ax = plt.subplots(figsize=(11, 5))
    x = list(range(len(labels)))
    visible = [totals[label]["interface_visible"] for label in labels]
    internal = [totals[label]["internal_only"] for label in labels]
    ax.bar(x, visible, label="interface-visible")
    ax.bar(x, internal, bottom=visible, label="internal-only")
    ax.set_xticks(x)
    ax.set_xticklabels(labels, rotation=45, ha="right")
    ax.set_ylabel("entity count")
    ax.set_title("change-type counts by release transition")
    ax.legend()
    fig.tight_layout()
    path.parent.mkdir(parents=True, exist_ok=True)
    fig.savefig(path, dpi=160)
    plt.close(fig)


def metric_summary(project: str, scope: str, rows: list[dict[str, object]]) -> list[dict[str, object]]:
    y = [float(r["cochange"]) for r in rows]
    out: list[dict[str, object]] = []
    for metric in ("CC", "out_degree", "IDC"):
        x = [float(r[metric]) for r in rows]
        rho = spearman(x, y)
        lo, hi = bootstrap_ci(x, y)
        out.append({"project": project, "scope": scope, "metric": metric, "spearman_rho": rho, "ci_low": lo, "ci_high": hi, "n": len(rows)})
    x = [float(r["IDC"]) for r in rows]
    control = [float(r["out_degree"]) for r in rows]
    rho = partial_spearman(x, y, control)
    lo, hi = bootstrap_partial_ci(x, y, control)
    out.append({"project": project, "scope": scope, "metric": "partial_IDC_control_out_degree", "spearman_rho": rho, "ci_low": lo, "ci_high": hi, "n": len(rows)})
    # Control for the client's own historical interface volatility: this checks
    # that IDC is not merely proxying "entities near frequently-changed code" /
    # the classic past-change-predicts-future-change signal.
    vhat_self = [float(r["vhat_self"]) for r in rows]
    for label, controls in (
        ("partial_IDC_control_vhat_self", [vhat_self]),
        ("partial_IDC_control_out_degree_and_vhat_self", [control, vhat_self]),
    ):
        rho = partial_spearman_multi(x, y, controls)
        lo, hi = bootstrap_partial_multi_ci(x, y, controls)
        out.append({"project": project, "scope": scope, "metric": label, "spearman_rho": rho, "ci_low": lo, "ci_high": hi, "n": len(rows)})
    return out


def rows_within_window_ranks(rows: list[dict[str, object]]) -> list[dict[str, object]]:
    by_scope: dict[tuple[str, str], list[dict[str, object]]] = defaultdict(list)
    for r in rows:
        by_scope[(str(r.get("project", "")), str(r.get("window_id", "")))].append(r)
    transformed: list[dict[str, object]] = []
    for _, group in by_scope.items():
        metrics = {m: percentile_ranks([float(r[m]) for r in group]) for m in ("CC", "out_degree", "IDC", "cochange")}
        for idx, r in enumerate(group):
            out = dict(r)
            for m in ("CC", "out_degree", "IDC", "cochange"):
                out[m] = metrics[m][idx]
            transformed.append(out)
    return transformed


def disagreement_rows(rows: list[dict[str, object]], direction: str, left_metric: str = "CC", right_metric: str = "IDC", limit: int = 50) -> list[dict[str, object]]:
    left_vals = [float(r[left_metric]) for r in rows]
    right_vals = [float(r[right_metric]) for r in rows]
    left_rank = ranks(left_vals)
    right_rank = ranks(right_vals)
    enriched: list[dict[str, object]] = []
    for row, lr, rr in zip(rows, left_rank, right_rank):
        score = (lr - rr) if direction.startswith("high_") else (rr - lr)
        if score <= 0:
            continue
        out = dict(row)
        out["disagreement_direction"] = direction
        out["left_metric"] = left_metric
        out["right_metric"] = right_metric
        out["disagreement_score"] = score
        enriched.append(out)
    return sorted(enriched, key=lambda r: (-float(r["disagreement_score"]), str(r["fqn"])))[:limit]


def summarize_disagreement(rows: list[dict[str, object]], direction: str, left_metric: str = "CC", right_metric: str = "IDC") -> dict[str, object]:
    top = disagreement_rows(rows, direction, left_metric, right_metric)
    vals = [float(r["cochange"]) for r in top]
    return {
        "direction": direction,
        "n": len(top),
        "mean_cochange": statistics.mean(vals) if vals else float("nan"),
        "median_cochange": statistics.median(vals) if vals else float("nan"),
        "min_cochange": min(vals) if vals else float("nan"),
        "max_cochange": max(vals) if vals else float("nan"),
    }


def change_type_rows(repo_dir: Path, releases: list[str], snapshots: dict[str, ReleaseSnapshot], change_lookup_any: dict[tuple[str, str, str], int], config: ProjectConfig) -> list[dict[str, object]]:
    rows: list[dict[str, object]] = []
    for from_tag, to_tag in zip(releases, releases[1:]):
        touched: set[str] = set()
        for rec in git_log_records(repo_dir, from_tag, to_tag, config):
            touched.update(touched_entities(rec["files"], snapshots[to_tag].path_to_fqns, snapshots[from_tag].path_to_fqns))
        by_subsystem: dict[str, Counter[str]] = defaultdict(Counter)
        for fqn in touched:
            ent = snapshots[to_tag].entities.get(fqn) or snapshots[from_tag].entities.get(fqn)
            subsystem = ent.subsystem if ent else "unknown"
            if change_lookup_any.get((fqn, from_tag, to_tag), 0):
                by_subsystem[subsystem]["interface_visible_changes"] += 1
            else:
                by_subsystem[subsystem]["internal_only_changes"] += 1
        for subsystem, counts in sorted(by_subsystem.items()):
            rows.append(
                {
                    "from_tag": from_tag,
                    "to_tag": to_tag,
                    "subsystem": subsystem,
                    "interface_visible_changes": counts["interface_visible_changes"],
                    "internal_only_changes": counts["internal_only_changes"],
                    "touched_entities": counts["interface_visible_changes"] + counts["internal_only_changes"],
                }
            )
    return rows


def sanitize_window_id(window: dict[str, str]) -> str:
    raw = f"{window['window_id']}_{window['train_start_tag']}_to_{window['train_end_tag']}_test_{window['test_tag']}"
    return re.sub(r"[^A-Za-z0-9_.-]+", "_", raw).replace(".", "_")


# ---------------------------------------------------------------------------
# Project analysis
# ---------------------------------------------------------------------------


def analyze_project(config: ProjectConfig, work_dir: Path, out_root: Path, cache_version: str, max_release_points: int | None) -> tuple[list[dict[str, object]], list[dict[str, object]], str]:
    project_dir = out_root / config.name
    repo_dir = work_dir / config.name
    cache_dir = work_dir / "snapshot_cache"
    project_dir.mkdir(parents=True, exist_ok=True)

    ensure_repo(repo_dir, config)
    releases = select_release_tags(repo_dir, config, max_points=max_release_points)
    windows = resolve_windows(releases)
    require_min_windows(windows, config.name)

    snapshots = {tag: snapshot(repo_dir, tag, cache_dir, config, cache_version) for tag in releases}

    interface_rows = compute_interface_changes(releases, snapshots)
    for row in interface_rows:
        row["project"] = config.name
    interface_fields = [
        "fqn",
        "project",
        "from_tag",
        "to_tag",
        "interface_visible_change",
        "interface_visible_existing_change",
        "members_added",
        "members_removed",
        "signatures_changed",
        "existed_before",
        "existed_after",
        "existed_both",
        "lifecycle",
    ]
    write_csv(project_dir / f"interface_changes_{config.name}.csv", interface_rows, interface_fields)

    change_lookup_any = {(str(r["fqn"]), str(r["from_tag"]), str(r["to_tag"])): int(r["interface_visible_change"]) for r in interface_rows}
    change_lookup_existing = {(str(r["fqn"]), str(r["from_tag"]), str(r["to_tag"])): int(r["interface_visible_existing_change"]) for r in interface_rows}
    exists_both = {(str(r["fqn"]), str(r["from_tag"]), str(r["to_tag"])): int(r["existed_both"]) for r in interface_rows}

    change_rows = change_type_rows(repo_dir, releases, snapshots, change_lookup_any, config)
    write_csv(project_dir / "change_type_counts.csv", change_rows, ["from_tag", "to_tag", "subsystem", "interface_visible_changes", "internal_only_changes", "touched_entities"])
    plot_change_types(project_dir / "figures" / "change_type_counts.png", change_rows)

    summary_rows: list[dict[str, object]] = []
    all_entity_rows: list[dict[str, object]] = []
    sanity_lines: list[str] = []

    entity_fields = [
        "fqn",
        "kind",
        "subsystem",
        "project",
        "window_id",
        "train_start_tag",
        "train_end_tag",
        "test_tag",
        "out_degree",
        "in_degree",
        "CC",
        "IDC",
        "vhat_self",
        "vhat_denominator",
        "cochange",
        "raw_change_count",
    ]

    for window in windows:
        assert releases.index(window["train_start_tag"]) < releases.index(window["train_end_tag"]) < releases.index(window["test_tag"]), f"no-look-ahead failed: {config.name} {window}"
        train_end = snapshots[window["train_end_tag"]]
        test = snapshots[window["test_tag"]]
        transitions = window_transitions(releases, window["train_start_tag"], window["train_end_tag"])

        # Server changed entering test: include train-end removals and modifications;
        # creations are irrelevant for train-end outgoing edges but harmless here.
        changed_servers = {
            fqn
            for fqn in (set(train_end.entities) | set(test.entities))
            if interface_diff(train_end.entities.get(fqn), test.entities.get(fqn)).visible_any
        }

        raw_counts, pair_rows = compute_cochange(repo_dir, train_end, test, window, changed_servers, config)

        outgoing: dict[str, set[str]] = defaultdict(set)
        incoming: dict[str, set[str]] = defaultdict(set)
        undirected: dict[str, set[str]] = defaultdict(set)
        for client, server in train_end.edges:
            outgoing[client].add(server)
            incoming[server].add(client)
            undirected[client].add(server)
            undirected[server].add(client)

        vhat_cache = {fqn: compute_vhat(transitions, change_lookup_existing, exists_both, fqn) for fqn in set(train_end.entities) | {s for _, s in train_end.edges}}
        cochange_counts: Counter[str] = Counter()
        for pair in pair_rows.values():
            cochange_counts[str(pair["client_fqn"])] += int(pair["client_cochanged"])

        wid = sanitize_window_id(window)
        edge_rows = [{"client_fqn": c, "server_fqn": s, "project": config.name, "window_id": window["window_id"]} for c, s in sorted(train_end.edges)]
        write_csv(project_dir / f"edges_{config.name}_{wid}.csv", edge_rows, ["client_fqn", "server_fqn", "project", "window_id"])
        pair_out = []
        for row in pair_rows.values():
            r = dict(row)
            r["project"] = config.name
            r["window_id"] = window["window_id"]
            pair_out.append(r)
        write_csv(project_dir / f"cochange_pairs_{config.name}_{wid}.csv", pair_out, ["client_fqn", "server_fqn", "project", "window_id", "server_changed", "client_cochanged", "same_commit", "same_pr", "within_30d"])

        entity_rows: list[dict[str, object]] = []
        for fqn, ent in sorted(train_end.entities.items()):
            if not outgoing.get(fqn):
                continue
            idc = sum(vhat_cache.get(server, (0.0, 0))[0] for server in outgoing[fqn])
            vhat_self, denominator = vhat_cache.get(fqn, (0.0, 0))
            entity_rows.append(
                {
                    "fqn": fqn,
                    "kind": ent.kind,
                    "subsystem": ent.subsystem,
                    "project": config.name,
                    "window_id": window["window_id"],
                    "train_start_tag": window["train_start_tag"],
                    "train_end_tag": window["train_end_tag"],
                    "test_tag": window["test_tag"],
                    "out_degree": len(outgoing[fqn]),
                    "in_degree": len(incoming[fqn]),
                    "CC": len(undirected[fqn]),
                    "IDC": idc,
                    "vhat_self": vhat_self,
                    "vhat_denominator": denominator,
                    "cochange": cochange_counts[fqn],
                    "raw_change_count": raw_counts.get(fqn, 0),
                }
            )
        write_csv(project_dir / f"entities_{config.name}_{wid}.csv", entity_rows, entity_fields)
        plot_rank(project_dir / "figures" / f"rank_plot_{config.name}_{wid}.png", entity_rows, f"{config.name} {window['window_id']}")
        plot_hist(project_dir / "figures" / f"vhat_hist_{config.name}_{wid}.png", [float(r["vhat_self"]) for r in entity_rows], f"{config.name} {window['window_id']} vhat", "vhat")

        summary_rows.extend(metric_summary(config.name, window["window_id"], entity_rows))
        disagreement_window: list[dict[str, object]] = []
        for direction, left, right in (
            ("high_CC_low_IDC", "CC", "IDC"),
            ("low_CC_high_IDC", "CC", "IDC"),
            ("high_out_degree_low_IDC", "out_degree", "IDC"),
            ("low_out_degree_high_IDC", "out_degree", "IDC"),
        ):
            top = disagreement_rows(entity_rows, direction, left, right)
            disagreement_window.extend(top)
            s = summarize_disagreement(entity_rows, direction, left, right)
            summary_rows.append({"project": config.name, "scope": f"{window['window_id']}:{direction}", "metric": "disagreement_cochange", "spearman_rho": s["mean_cochange"], "ci_low": s["min_cochange"], "ci_high": s["max_cochange"], "n": s["n"]})
        write_csv(project_dir / f"disagreement_{config.name}_{wid}.csv", disagreement_window, entity_fields + ["disagreement_direction", "left_metric", "right_metric", "disagreement_score"])

        all_entity_rows.extend(entity_rows)
        sanity_lines.append(
            f"- {window['window_id']} {window['train_end_tag']}: nodes={len(train_end.entities)}, edges={len(train_end.edges)}, "
            f"evaluated_entities={len(entity_rows)}, changed_entering_test={len(changed_servers)}"
        )

    plot_rank(project_dir / "figures" / f"rank_plot_{config.name}_pooled_raw.png", all_entity_rows, f"{config.name} pooled raw")
    plot_hist(project_dir / "figures" / f"vhat_hist_{config.name}_pooled.png", [float(r["vhat_self"]) for r in all_entity_rows], f"{config.name} pooled vhat", "vhat")
    summary_rows.extend(metric_summary(config.name, "pooled_raw", all_entity_rows))
    ranked_rows = rows_within_window_ranks(all_entity_rows)
    summary_rows.extend(metric_summary(config.name, "pooled_within_window_ranks", ranked_rows))

    write_csv(project_dir / f"analysis_summary_{config.name}.csv", summary_rows, ["project", "scope", "metric", "spearman_rho", "ci_low", "ci_high", "n"])
    write_summary_md(project_dir / f"analysis_summary_{config.name}.md", f"{config.name} Analysis Summary", summary_rows)

    release_lines = [f"- {tag}: {snapshots[tag].sha} ({snapshots[tag].date}), entities={len(snapshots[tag].entities)}, edges={len(snapshots[tag].edges)}" for tag in releases]
    transition_lines: list[str] = []
    for a, b in zip(releases, releases[1:]):
        vals = [r for r in interface_rows if r["from_tag"] == a and r["to_tag"] == b]
        visible = sum(int(r["interface_visible_change"]) for r in vals)
        visible_existing = sum(int(r["interface_visible_existing_change"]) for r in vals)
        internal = sum(int(r["internal_only_changes"]) for r in change_rows if r["from_tag"] == a and r["to_tag"] == b)
        denom = len(vals) or 1
        transition_lines.append(f"- {a} -> {b}: interface_visible_any={visible}, interface_visible_existing={visible_existing}, internal_only={internal}, total_entities={len(vals)}, visible_any_fraction={visible/denom:.4f}")

    if all_entity_rows:
        vhat_values = [float(r["vhat_self"]) for r in all_entity_rows]
        metric_ind = spearman([float(r["CC"]) for r in all_entity_rows], [float(r["IDC"]) for r in all_entity_rows])
        vhat_line = f"- pooled_min={min(vhat_values):.6g}\n- pooled_median={statistics.median(vhat_values):.6g}\n- pooled_max={max(vhat_values):.6g}"
    else:
        metric_ind = float("nan")
        vhat_line = "- no evaluated entities"

    readme = f"""# {config.name} Results

Generated: {dt.datetime.now(dt.timezone.utc).isoformat()}

## Re-run

```bash
python3 ../_pooled/scripts/run_multiproject_study_v5.py --projects {config.name}
```

## Tool Versions

- Python: {sys.version.split()[0]}
- Platform: {platform.platform()}
- Git: {run(['git', '--version']).strip()}
- Matplotlib: {getattr(matplotlib, '__version__', 'unavailable') if plt else 'unavailable'}

## Repository

- {config.repo}

## Tags and SHAs

{chr(10).join(release_lines)}

## Rolling Windows

{chr(10).join(f"- {w['window_id']}: {w['train_start_tag']} -> {w['train_end_tag']}; test={w['test_tag']}" for w in windows)}

## Approximations and Fallbacks

- Entity extraction: tree-sitter AST top-level type declarations (compiler-grade parse; nested types attributed to no entity).
- Interface extraction: AST public members per declaration (methods, ctors, fields, record components, annotation elements; Scala defs/vals/vars and case-class parameters). Interface members implicitly public.
- vhat denominator: creation/removal transitions are excluded; vhat uses only transitions where the entity exists at both endpoints. Removals are still counted as changed servers entering test.
- Signature changed count: approximated as the paired minimum of member additions/removals for an entity transition.
- Dependency edge extraction: AST type references (type identifiers, scoped types, extends/implements, capitalized static/object accesses) plus explicit imports, resolved import-first, then same-package, then unique simple name. Ambiguous simple names are skipped.
- Co-change mining: raw git log between train-end and test tags; issue/PR grouping uses `{config.pr_regex.pattern}`; 30-day pairing is symmetric (|client date - server date| <= 30 days).
- Entities with no outgoing edges at train-end are excluded from prediction rows, matching the outcome definition.
- Empirical IDC corresponds to the model with relation strength κ=1 for every extracted edge.

## Sanity Checks

### Graph Sanity

{chr(10).join(sanity_lines)}

### Interface-Change Base Rate

{chr(10).join(transition_lines)}

### vhat Spread

{vhat_line}

### No-Look-Ahead Audit

- Asserted in code for every window: train_start release index < train_end release index < test release index.

### Metric Independence

- Raw pooled Spearman(CC, IDC)={metric_ind:.6g}
"""
    (project_dir / "README.md").write_text(readme, encoding="utf-8")
    provenance = "\n".join([f"## {config.name}", "", *release_lines, "", "### Sanity", *sanity_lines])
    return summary_rows, all_entity_rows, provenance


# ---------------------------------------------------------------------------
# Cross-project outputs
# ---------------------------------------------------------------------------


def plot_consistency(path: Path, rows: list[dict[str, object]], scope: str = "pooled_within_window_ranks") -> None:
    if plt is None:
        return
    pooled = [r for r in rows if r["scope"] == scope and r["metric"] in {"CC", "out_degree", "IDC"}]
    projects = sorted({str(r["project"]) for r in pooled if r["project"] != "grand"})
    if not projects:
        return
    metrics = ("CC", "out_degree", "IDC")
    fig, ax = plt.subplots(figsize=(10, 5))
    width = 0.24
    x = list(range(len(projects)))
    for mi, metric in enumerate(metrics):
        vals = []
        for project in projects:
            match = next((r for r in pooled if r["project"] == project and r["metric"] == metric), None)
            vals.append(float(match["spearman_rho"]) if match else float("nan"))
        ax.bar([v + (mi - 1) * width for v in x], vals, width=width, label=metric)
    ax.set_xticks(x)
    ax.set_xticklabels(projects)
    ax.set_ylabel("Spearman rho")
    ax.set_title(f"Cross-project coefficients ({scope})")
    ax.legend()
    fig.tight_layout()
    path.parent.mkdir(parents=True, exist_ok=True)
    fig.savefig(path, dpi=160)
    plt.close(fig)


def ordering_report(rows: list[dict[str, object]], scope: str) -> list[str]:
    lines = []
    projects = sorted({str(r["project"]) for r in rows if r["scope"] == scope and r["metric"] == "CC"})
    for project in projects:
        vals = {}
        for metric in ("CC", "out_degree", "IDC"):
            match = next((r for r in rows if r["project"] == project and r["scope"] == scope and r["metric"] == metric), None)
            vals[metric] = float(match["spearman_rho"]) if match else float("nan")
        holds = vals["CC"] < vals["out_degree"] <= vals["IDC"]
        lines.append(f"- {project} {scope}: CC={vals['CC']:.6g}, out_degree={vals['out_degree']:.6g}, IDC={vals['IDC']:.6g}; ordering_CC_lt_out_degree_le_IDC={'yes' if holds else 'no'}")
    return lines


def main() -> int:
    parser = argparse.ArgumentParser(description="Mine JVM projects for CC/IDC comparison")
    parser.add_argument("--work-dir", default="multiproject_study_work_v3", help="clone/cache workspace (reuses the v3 clones; snapshots are keyed by --cache-version)")
    parser.add_argument("--out-dir", default="multiproject_study_results_v5", help="deliverables directory")
    parser.add_argument("--projects", nargs="*", default=list(DEFAULT_PROJECTS), choices=list(PROJECT_BY_NAME), help="projects to run")
    parser.add_argument("--max-release-points", type=int, default=None, help="optional cap for all_matching/evenly_spaced release points")
    parser.add_argument("--cache-version", default="v5_treesitter", help="bump to invalidate snapshot cache")
    args = parser.parse_args()

    work_dir = Path(args.work_dir).resolve()
    out_root = Path(args.out_dir).resolve()
    pooled_dir = out_root / "_pooled"
    pooled_dir.mkdir(parents=True, exist_ok=True)

    selected = [PROJECT_BY_NAME[name] for name in args.projects]
    cross_rows: list[dict[str, object]] = []
    all_rows: list[dict[str, object]] = []
    provenance: list[str] = []

    for config in selected:
        project_summary, project_entities, project_provenance = analyze_project(config, work_dir, out_root, args.cache_version, args.max_release_points)
        cross_rows.extend([r for r in project_summary if str(r["scope"]).startswith("w") or r["scope"] in {"pooled_raw", "pooled_within_window_ranks"}])
        all_rows.extend(project_entities)
        provenance.append(project_provenance)

    if all_rows:
        cross_rows.extend(metric_summary("grand", "grand_pooled_raw", all_rows))
        cross_rows.extend(metric_summary("grand", "grand_pooled_within_window_ranks", rows_within_window_ranks(all_rows)))

    write_csv(pooled_dir / "cross_project_summary.csv", cross_rows, ["project", "scope", "metric", "spearman_rho", "ci_low", "ci_high", "n"])
    write_summary_md(pooled_dir / "cross_project_summary.md", "Cross Project Summary", cross_rows)
    plot_consistency(pooled_dir / "cross_project_consistency_within_window_ranks.png", cross_rows, "pooled_within_window_ranks")
    plot_consistency(pooled_dir / "cross_project_consistency_raw.png", cross_rows, "pooled_raw")

    scripts_dir = pooled_dir / "scripts"
    scripts_dir.mkdir(exist_ok=True)
    shutil.copy2(Path(__file__), scripts_dir / "run_multiproject_study_v5.py")

    ordering_lines = ordering_report(cross_rows, "pooled_within_window_ranks")
    readme = f"""# Multi-project Coupling-Metric Study v5

Generated: {dt.datetime.now(dt.timezone.utc).isoformat()}

## Re-run

```bash
python3 {scripts_dir / 'run_multiproject_study_v5.py'} --work-dir {work_dir} --out-dir {out_root}
```

## Tool Versions

- Python: {sys.version.split()[0]}
- Platform: {platform.platform()}
- Git: {run(['git', '--version']).strip()}
- Matplotlib: {getattr(matplotlib, '__version__', 'unavailable') if plt else 'unavailable'}

## Projects

{chr(10).join(f"- {p.name}: {p.repo}" for p in selected)}

## Major corrections versus v2 (kept from v3)

- Java interface members without explicit `public` are included.
- Members are extracted per top-level type body, not once per whole file.
- Ambiguous simple-name edges are skipped instead of connected to every same-name type.
- Server removals entering the test release are counted as interface-visible changed servers.
- vhat excludes creation/removal transitions and uses only transitions where the entity exists at both endpoints.
- Raw pooled and within-window-rank pooled summaries are both reported.

## Corrections versus v3 (kept from v4)

- Declaration headers are scanned for edges, so same-package `extends`/`implements` targets produce edges.
- The 30-day co-change window is symmetric (|client - server| <= 30 days), matching the brief literally.
- Scala braceless types no longer absorb the following declaration's body.
- Java generic methods (`public <T> T f(...)`) are extracted as interface members.
- At least three rolling windows per project are enforced.

## Corrections versus v4 (new in v5)

- Extraction is tree-sitter AST based (tree-sitter-java / tree-sitter-scala): true modifier sets, per-declaration members, no regex approximations.
- Nested types no longer contribute members to the enclosing entity; Scala companion object/class pairs merge into one entity.
- References include extends/implements clauses, generic bounds, scoped type names, and capitalized static/object accesses from the AST.

## Cross-project Consistency Check

{chr(10).join(ordering_lines)}

## Tags, SHAs, and Sanity Checks

{chr(10).join(provenance)}
"""
    (pooled_dir / "README.md").write_text(readme, encoding="utf-8")
    print(f"Wrote deliverables to {out_root}")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
