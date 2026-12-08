import { render, screen, waitFor, within } from "@testing-library/react";
import "@testing-library/jest-dom";
import { MemoryRouter } from "react-router-dom";
import { beforeEach, expect, test, vi } from "vitest";
import { RunContext, type RunState } from "../../context/RunContext.js";
import { loadRunSummary, type Job } from "../../services/api.js";
import { makeAudit, makeBundle, makeEdge, makeReport } from "../../lib/__tests__/fixtures.js";
import type { Bundle } from "../../types/bundle.js";
import type { ClassMetricsRow, HotspotDigestEntry, RankingJson } from "../../types/contract.gen.js";
import { Overview } from "../Overview.js";

vi.mock("../../services/api.js", () => ({ loadRunSummary: vi.fn() }));

beforeEach(() => {
  vi.clearAllMocks();
});

function digest(entity: string, flags: HotspotDigestEntry["flags"]): HotspotDigestEntry {
  return { entity, flags, findingCount: 1, coChangeSupport: null, structuralDependents: null };
}

const hotspots: HotspotDigestEntry[] = [
  digest("com.example.owner.OwnerController", ["CROSSING"]),
  digest("com.example.pet.PetRepository", ["CROSSING", "CLIQUE"]),
  digest("com.example.vet.Vets", ["CROSSING", "CLIQUE", "PACKAGE_CYCLE"]),
];

const bundle = makeBundle({
  audit: makeAudit({
    couplingFactor: 0.5,
    classMetrics: [
      { classFqn: "com.example.owner.Owner" } as ClassMetricsRow,
      { classFqn: "com.example.pet.Pet" } as ClassMetricsRow,
      { classFqn: "com.example.pet.Visit" } as ClassMetricsRow,
      { classFqn: "com.example.vet.Vet" } as ClassMetricsRow,
    ],
    hotspotDigest: hotspots,
    calibrationCard: { candidates: [], controls: [], status: "RANKED", rule: "r", label: "coChangeTruth() > 0", holdout: { cut: 0.7, cutTime: null, trainTransactions: 1, testTransactions: 1 } },
  }),
  report: makeReport({ history: { inputCount: 50, survivingTransactions: 40, innerClassEntitiesExcluded: 0, dropCounts: {} } }),
});

function renderOverview(b: Bundle, run?: RunState) {
  const page = <Overview bundle={b} />;
  return render(
    <MemoryRouter>
      {run ? <RunContext.Provider value={run}>{page}</RunContext.Provider> : page}
    </MemoryRouter>,
  );
}

function job(id: string, date: string): Job {
  return { id, source: "repo", status: "DONE", error: null, createdAt: date, finishedAt: date };
}

test("shows the input commits, the classes with their package count, and the hotspot count", () => {
  renderOverview(bundle);
  expect(screen.getByText("Input commits")).toBeInTheDocument();
  expect(screen.getByText("50")).toBeInTheDocument();
  expect(screen.getByText("40 survive filtering")).toBeInTheDocument();
  expect(screen.getByText("Classes analyzed")).toBeInTheDocument();
  expect(screen.getByText("4")).toBeInTheDocument();
  expect(screen.getByText("3 packages")).toBeInTheDocument();
  expect(screen.getByText("Hotspots")).toBeInTheDocument();
  expect(screen.getByText("1 high")).toBeInTheDocument();
  expect(screen.getByText("1 medium")).toBeInTheDocument();
  expect(screen.getByText("1 low")).toBeInTheDocument();
});

test("renders the coupling factor and calibration status with its label", () => {
  renderOverview(bundle);
  expect(screen.getByText("0.50")).toBeInTheDocument();
  expect(screen.getByText("RANKED")).toBeInTheDocument();
  expect(screen.getByText("coChangeTruth() > 0")).toBeInTheDocument();
});

test("the needs-attention list labels severity by distinct flags and names the flags in words", () => {
  renderOverview(bundle);
  const list = within(screen.getByRole("region", { name: "Needs attention" }));
  expect(list.getByText("Low")).toBeInTheDocument();
  expect(list.getByText("Medium")).toBeInTheDocument();
  expect(list.getByText("High")).toBeInTheDocument();
  expect(list.getByText("Crossing")).toBeInTheDocument();
  expect(list.getByText("Crossing, Clique, Package cycle")).toBeInTheDocument();
  expect(screen.getByRole("link", { name: "All 3 hotspots" })).toHaveAttribute("href", "/hotspots");
});

test("the needs-attention list shows the top five entries only", () => {
  const many = Array.from({ length: 7 }, (_, i) => digest(`com.example.p.C${i}`, ["CROSSING"]));
  renderOverview(makeBundle({ audit: makeAudit({ hotspotDigest: many }) }));
  expect(screen.getByText("C4")).toBeInTheDocument();
  expect(screen.queryByText("C5")).not.toBeInTheDocument();
  expect(screen.getByRole("link", { name: "All 7 hotspots" })).toBeInTheDocument();
});

test("the most coupled pairs section is absent when ranking.json was not loaded", () => {
  renderOverview(bundle);
  expect(screen.queryByRole("heading", { name: "Most coupled pairs" })).not.toBeInTheDocument();
});

test("when the ranking is refused it shows the calibration rule instead of pairs", () => {
  const audit = makeAudit({
    calibrationCard: { ...makeAudit().calibrationCard, status: "REFUSED", rule: "No candidate beat the size control on the holdout." },
  });
  renderOverview(
    makeBundle({
      audit,
      ranking: { status: "REFUSED", usedMetrics: [], clientLevelMetrics: [], rankLabels: { pooledRank: "", withinClientRank: "" }, rows: [] },
    }),
  );
  expect(screen.getByText("No candidate beat the size control on the holdout.")).toBeInTheDocument();
  expect(screen.getByRole("heading", { name: "Most coupled pairs" })).toBeInTheDocument();
  expect(screen.queryByRole("table")).not.toBeInTheDocument();
});

const ranking: RankingJson = {
  status: "RANKED",
  usedMetrics: [],
  clientLevelMetrics: [],
  rankLabels: { pooledRank: "", withinClientRank: "" },
  rows: Array.from({ length: 12 }, (_, i) => ({
    client: `C${i}`, server: `S${i}`, score: 0.5, pooledRank: i + 1, withinClientRank: 1, clientPairs: 1, metrics: {},
  })),
};

test("shows the top five ranked pairs when the ranking is loaded", () => {
  renderOverview({ ...bundle, ranking });
  expect(screen.getByRole("heading", { name: "Most coupled pairs" })).toBeInTheDocument();
  expect(screen.getByText("C4")).toBeInTheDocument();
  expect(screen.queryByText("C5")).not.toBeInTheDocument();
  expect(screen.getByRole("link", { name: "All 12 pairs" })).toHaveAttribute("href", "/ranking");
});

test("the score distribution reports the pairs at or above 0.7", () => {
  renderOverview({ ...bundle, ranking });
  expect(screen.getByText("12 scored pairs. 0 at 0.7 or above.")).toBeInTheDocument();
  expect(screen.getByRole("img", { name: /Distribution of pair scores/ })).toBeInTheDocument();
});

test("the package matrix counts class pairs between top-level packages and links the counts to the ranking", () => {
  const graph = [
    makeEdge({ client: "com.example.owner.A", server: "com.example.pet.B" }),
    makeEdge({ client: "com.example.owner.C", server: "com.example.pet.D" }),
    makeEdge({ client: "com.example.pet.E", server: "com.example.owner.F" }),
    makeEdge({ client: "com.example.owner.G", server: "com.example.owner.H" }),
  ];
  renderOverview({ ...bundle, graph });
  const table = screen.getByRole("table", { name: "Package coupling matrix" });
  expect(within(table).getByRole("columnheader", { name: "owner" })).toBeInTheDocument();
  expect(within(table).getByRole("rowheader", { name: "owner" })).toBeInTheDocument();
  const link = within(table).getByRole("link", { name: "owner depends on pet: 2 class pairs" });
  expect(link).toHaveAttribute("href", "/ranking");
  expect(link).toHaveTextContent("2");
  expect(within(table).getByRole("link", { name: "pet depends on owner: 1 class pairs" })).toBeInTheDocument();
});

test("says so when no class pair crosses a package boundary", () => {
  renderOverview({ ...bundle, graph: [makeEdge({ client: "com.example.owner.A", server: "com.example.owner.B" })] });
  expect(screen.getByText("No class pairs cross package boundaries in this run.")).toBeInTheDocument();
});

test("without runs (files loaded from disk) the factor has no delta or sparkline and no summaries are requested", () => {
  renderOverview(bundle);
  expect(screen.queryByRole("img", { name: /Coupling factor over/ })).not.toBeInTheDocument();
  expect(screen.queryByRole("img", { name: /Coupling factor by run/ })).not.toBeInTheDocument();
  expect(screen.queryByText(/vs /)).not.toBeInTheDocument();
  expect(loadRunSummary).not.toHaveBeenCalled();
});

const siblings = [job("c", "2026-11-11T12:00:00Z"), job("b", "2026-11-08T12:00:00Z"), job("a", "2026-09-30T12:00:00Z")];
const runState: RunState = { base: "/runs/c", jobId: "c", job: siblings[0]!, runs: siblings };
const factors: Record<string, number> = { a: 0.51, b: 0.44, c: 0.42 };

test("the factor delta is taken against the previous run, and the sparkline and line chart use every loaded run oldest first", async () => {
  vi.mocked(loadRunSummary).mockImplementation(async (id) => ({ couplingFactor: factors[id]!, inputCommits: 1 }));
  // The bundle's own factor is the current run's factor; here it matches the stored 0.42 for run c.
  renderOverview({ ...bundle, audit: { ...bundle.audit, couplingFactor: 0.42 } }, runState);
  expect(await screen.findByText(/vs Nov 8/)).toBeInTheDocument();
  expect(screen.getByText("−0.02")).toBeInTheDocument();
  expect(screen.getByRole("img", { name: "Coupling factor over 3 runs: 0.51, 0.44, 0.42" })).toBeInTheDocument();
  expect(screen.getByRole("img", { name: "Coupling factor by run: Sep 30 0.51, Nov 8 0.44, Nov 11 0.42" })).toBeInTheDocument();
  expect(loadRunSummary).toHaveBeenCalledTimes(3);
});

test("a run whose summary fails is left out and the page still renders", async () => {
  vi.mocked(loadRunSummary).mockImplementation(async (id) => {
    if (id === "a") throw new Error("boom");
    return { couplingFactor: factors[id]!, inputCommits: 1 };
  });
  renderOverview(bundle, runState);
  expect(await screen.findByText(/vs Nov 8/)).toBeInTheDocument();
  expect(screen.getByRole("img", { name: "Coupling factor by run: Nov 8 0.44, Nov 11 0.42" })).toBeInTheDocument();
  expect(screen.getByText("0.50")).toBeInTheDocument();
});

test("a single loaded run gives no line chart and no delta", async () => {
  vi.mocked(loadRunSummary).mockImplementation(async (id) => {
    if (id !== "c") throw new Error("boom");
    return { couplingFactor: factors.c!, inputCommits: 1 };
  });
  renderOverview(bundle, { ...runState, runs: [siblings[0]!] });
  await waitFor(() => expect(loadRunSummary).toHaveBeenCalled());
  await waitFor(() => expect(screen.queryByText("—")).not.toBeInTheDocument());
  expect(screen.queryByRole("img", { name: /Coupling factor by run/ })).not.toBeInTheDocument();
  expect(screen.queryByText(/vs /)).not.toBeInTheDocument();
});

test("shows a dash for the factor trend while the sibling summaries are still loading", () => {
  vi.mocked(loadRunSummary).mockReturnValue(new Promise(() => {}));
  renderOverview(bundle, runState);
  expect(screen.getByText("—")).toBeInTheDocument();
});
