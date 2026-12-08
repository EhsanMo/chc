import { describe, it, expect } from "vitest";
import { buildHome } from "../homeModel.js";
import { groupRepos } from "../repos.js";
import type { Job, JobStatus, RunSummary } from "../../services/api.js";

function job(id: string, source: string, status: JobStatus, finishedAt: string | null, error: string | null = null): Job {
  return { id, source, status, error, createdAt: "2026-11-01T09:00:00Z", finishedAt };
}

const sum = (couplingFactor: number): RunSummary => ({ couplingFactor, inputCommits: 100 });

/** Summaries from a plain object. A key that is absent stays undefined (not loaded yet). */
function summaries(entries: Record<string, RunSummary | null>): ReadonlyMap<string, RunSummary | null> {
  return new Map(Object.entries(entries));
}

function home(jobs: Job[], entries: Record<string, RunSummary | null>) {
  return buildHome(groupRepos(jobs), summaries(entries));
}

describe("buildHome stats", () => {
  it("counts repositories, all runs, running runs and repositories whose latest run failed", () => {
    const jobs = [
      job("a1", "/repos/alpha", "DONE", "2026-11-01T10:00:00Z"),
      job("a2", "/repos/alpha", "FAILED", "2026-11-02T10:00:00Z", "timeout"),
      job("a3", "/repos/alpha", "DONE", "2026-11-03T10:00:00Z"),
      job("b1", "/repos/beta", "FAILED", "2026-11-04T10:00:00Z", "clone"),
      job("g1", "/repos/gamma", "ANALYZING", null),
    ];
    const { stats } = home(jobs, { a1: sum(0.4), a3: sum(0.42) });
    expect(stats).toEqual({ repositories: 3, runs: 5, running: 1, failed: 1 });
  });

  it("counts a repository as failed only when its newest run failed", () => {
    const jobs = [
      job("c1", "/repos/can", "FAILED", "2026-11-01T10:00:00Z", "x"),
      job("c2", "/repos/can", "DONE", "2026-11-02T10:00:00Z"),
    ];
    expect(home(jobs, { c2: sum(0.2) }).stats.failed).toBe(0);
  });
});

describe("buildHome rows", () => {
  it("has one row per repository with a DONE run, sorted by latest factor descending, unknown factors last", () => {
    const jobs = [
      job("a1", "/repos/alpha", "DONE", "2026-11-01T10:00:00Z"),
      job("b1", "/repos/beta", "DONE", "2026-11-02T10:00:00Z"),
      job("c1", "/repos/gamma", "DONE", "2026-11-03T10:00:00Z"),
      job("d1", "/repos/delta", "DONE", "2026-11-04T10:00:00Z"),
      job("e1", "/repos/epsilon", "FAILED", "2026-11-05T10:00:00Z", "x"),
    ];
    const { rows } = home(jobs, { a1: sum(0.2), b1: sum(0.6), c1: null, d1: sum(0.1) });
    // Unknown factors go last, in the repositories' own order, newest activity first.
    expect(rows.map((r) => r.name)).toEqual(["beta", "alpha", "delta", "gamma"]);
    expect(rows[0]!.latest).toBe(0.6);
    expect(rows[1]!.latest).toBe(0.2);
    expect(rows[2]!.latest).toBe(0.1);
    expect(rows[3]!.latest).toBeNull();
  });

  it("lists points oldest to newest, keeps only finite known factors and links to the newest DONE run", () => {
    const jobs = [
      job("a1", "/repos/alpha", "DONE", "2026-11-01T10:00:00Z"),
      job("a2", "/repos/alpha", "FAILED", "2026-11-02T10:00:00Z", "timeout"),
      job("a3", "/repos/alpha", "DONE", "2026-11-03T10:00:00Z"),
      job("a4", "/repos/alpha", "DONE", "2026-11-04T10:00:00Z"),
    ];
    const [row] = home(jobs, { a1: sum(0.5), a3: null, a4: sum(0.42) }).rows;
    expect(row!.points.map((p) => p.runId)).toEqual(["a1", "a4"]);
    expect(row!.points.map((p) => p.factor)).toEqual([0.5, 0.42]);
    expect(row!.points[0]!.label).toEqual(expect.any(String));
    expect(row!.linkRunId).toBe("a4");
    expect(row!.source).toBe("/repos/alpha");
  });

  it("gives a repository with one known factor no delta", () => {
    const [row] = home([job("s1", "/repos/solo", "DONE", "2026-11-01T10:00:00Z")], { s1: sum(0.3) }).rows;
    expect(row!.latest).toBe(0.3);
    expect(row!.delta).toBeNull();
  });

  it("takes latest and delta from the two newest DONE runs, and gives a null latest when the newest factor is unknown", () => {
    const jobs = [
      job("a1", "/repos/alpha", "DONE", "2026-11-01T10:00:00Z"),
      job("a2", "/repos/alpha", "DONE", "2026-11-02T10:00:00Z"),
      job("a3", "/repos/alpha", "DONE", "2026-11-03T10:00:00Z"),
    ];
    const [row] = home(jobs, { a1: sum(0.5), a2: sum(0.4), a3: null }).rows;
    expect(row!.latest).toBeNull();
    expect(row!.latestIsNewest).toBe(false);
    expect(row!.delta).toBeNull();
    expect(row!.points.map((p) => p.runId)).toEqual(["a1", "a2"]);
    expect(row!.linkRunId).toBe("a3");
  });

  it("gives no delta when the previous DONE run has no known factor", () => {
    const jobs = [
      job("a1", "/repos/alpha", "DONE", "2026-11-01T10:00:00Z"),
      job("a2", "/repos/alpha", "DONE", "2026-11-02T10:00:00Z"),
    ];
    const [row] = home(jobs, { a1: null, a2: sum(0.4) }).rows;
    expect(row!.latest).toBe(0.4);
    expect(row!.latestIsNewest).toBe(true);
    expect(row!.delta).toBeNull();
  });

  it("gives the change from the previous DONE run as the delta", () => {
    const jobs = [
      job("a1", "/repos/alpha", "DONE", "2026-11-01T10:00:00Z"),
      job("a2", "/repos/alpha", "DONE", "2026-11-02T10:00:00Z"),
    ];
    const [row] = home(jobs, { a1: sum(0.44), a2: sum(0.42) }).rows;
    expect(row!.delta).toBeCloseTo(-0.02, 10);
  });

  it("marks a row pending while one of its DONE summaries is not loaded yet", () => {
    const jobs = [
      job("a1", "/repos/alpha", "DONE", "2026-11-01T10:00:00Z"),
      job("a2", "/repos/alpha", "DONE", "2026-11-02T10:00:00Z"),
      job("b1", "/repos/beta", "DONE", "2026-11-03T10:00:00Z"),
    ];
    const { rows } = home(jobs, { a1: sum(0.4), b1: sum(0.1) });
    expect(rows.find((r) => r.name === "alpha")!.pending).toBe(true);
    expect(rows.find((r) => r.name === "beta")!.pending).toBe(false);
  });

  it("keeps the activity order while any summary is pending, and sorts by factor once none is", () => {
    const jobs = [
      job("a1", "/repos/alpha", "DONE", "2026-11-01T10:00:00Z"),
      job("b1", "/repos/beta", "DONE", "2026-11-02T10:00:00Z"),
      job("g1", "/repos/gamma", "DONE", "2026-11-03T10:00:00Z"),
    ];
    const pending = home(jobs, { a1: sum(0.2), b1: sum(0.6) }).rows;
    expect(pending.map((r) => r.name)).toEqual(["gamma", "beta", "alpha"]);

    const loaded = home(jobs, { a1: sum(0.2), b1: sum(0.6), g1: sum(0.1) }).rows;
    expect(loaded.map((r) => r.name)).toEqual(["beta", "alpha", "gamma"]);
  });

  it("treats a failed summary (null) as not pending", () => {
    const [row] = home([job("a1", "/repos/alpha", "DONE", "2026-11-01T10:00:00Z")], { a1: null }).rows;
    expect(row!.pending).toBe(false);
    expect(row!.latest).toBeNull();
  });
});

describe("buildHome axisMax", () => {
  function axisFor(factor: number | null): number {
    const jobs = [job("x1", "/repos/x", "DONE", "2026-11-01T10:00:00Z")];
    return home(jobs, { x1: factor === null ? null : sum(factor) }).axisMax;
  }

  it("picks the smallest step at or above the largest factor", () => {
    expect(axisFor(0.01)).toBe(0.02);
    expect(axisFor(0.3)).toBe(0.5);
    expect(axisFor(0.1)).toBe(0.1);
    expect(axisFor(1)).toBe(1);
  });

  it("rounds up to the next integer above 1", () => {
    expect(axisFor(1.4)).toBe(2);
  });

  it("is 1 when there are no points", () => {
    expect(axisFor(null)).toBe(1);
  });
});

describe("buildHome recent runs", () => {
  it("returns the six newest runs across repositories, newest first", () => {
    const jobs: Job[] = [];
    for (let i = 1; i <= 7; i++) {
      jobs.push(job(`r${i}`, i % 2 ? "/repos/odd" : "/repos/even", "DONE", `2026-11-0${i}T10:00:00Z`));
    }
    const { recent } = home(jobs, {});
    expect(recent).toHaveLength(6);
    expect(recent.map((r) => r.id)).toEqual(["r7", "r6", "r5", "r4", "r3", "r2"]);
    expect(recent[0]).toMatchObject({ name: "odd", done: true, error: null, when: "2026-11-07T10:00:00Z" });
  });

  it("carries the error of a failed run and marks it not done", () => {
    const jobs = [job("f1", "https://example.com/acme/beta.git", "FAILED", "2026-11-04T10:00:00Z", "Clone timed out after 300 s")];
    const [run] = home(jobs, {}).recent;
    expect(run).toMatchObject({ id: "f1", name: "beta", status: "Failed", done: false, error: "Clone timed out after 300 s" });
  });
});
