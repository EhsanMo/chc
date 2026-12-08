import { render, screen, within } from "@testing-library/react";
import { MemoryRouter, Routes, Route } from "react-router-dom";
import "@testing-library/jest-dom";
import userEvent from "@testing-library/user-event";
import { DataContext } from "../../context/DataContext.js";
import { PairDetail } from "../PairDetail.js";
import { makeAudit, makeBundle, makeEdge, makeReport } from "../../lib/__tests__/fixtures.js";

const CLIENT = "com.example.pkgA.Foo";
const SERVER = "com.example.pkgB.Bar";
const PAIR_PATH = `/packages/com.example.pkgA/classes/${CLIENT}/pairs/${SERVER}`;

const edge = makeEdge({
  client: CLIENT,
  server: SERVER,
  relationshipKind: "OTHER",
  usedApiSurfaceSize: 3,
  implAccessRatio: 0.5,
  icp: 0.6,
  cm: 2,
  ca: 1,
  mpc: 5,
  dac: 2,
  dependencyKinds: ["INHERITANCE", "FIELD_TYPE"],
  instabilityFactor: 0.4,
});

const reportPair = {
  client: CLIENT, server: SERVER, headlineWindow: "14d", clientMethodCount: 10, sumImplAlpha: 1, sumIfaceAlpha: 2,
  usedApiSurfaceSize: 3, implAccessRatio: 0.5, freqClient: 4, freqServer: 2, support: 7,
  confClientToServer: 0.25, p0: 0.1, expectedFp: 0.2, lift: 1.5, pValue: "NaN" as const, windows: {},
};

function renderPage(bundle = makeBundle({
  audit: makeAudit({ coccPairs: [{ client: CLIENT, server: SERVER, cocc: 0.65 }] }),
  report: makeReport({ pairs: [reportPair] }),
  graph: [edge],
}), path = PAIR_PATH) {
  return render(
    <DataContext.Provider value={bundle}>
      <MemoryRouter initialEntries={[path]}>
        <Routes>
          <Route path="/packages/:packageName/classes/:className/pairs/:serverFqn" element={<PairDetail />} />
        </Routes>
      </MemoryRouter>
    </DataContext.Provider>,
  );
}

function kpiValue(label: string): HTMLElement {
  return screen.getByText(label, { selector: ".ov-kpi-l" }).nextElementSibling as HTMLElement;
}

test("renders the graph metrics and the joined co-change score", () => {
  renderPage();
  const heading = screen.getByRole("heading", { level: 1 });
  expect(heading).toHaveTextContent(CLIENT);
  expect(heading).toHaveTextContent(SERVER);
  expect(screen.getByText("Relationship: OTHER")).toBeInTheDocument();
  expect(screen.getByText("INHERITANCE, FIELD_TYPE")).toBeInTheDocument();
  expect(screen.getByText("0.65")).toBeInTheDocument();
});

test("renders the report and ranking rows when present", () => {
  renderPage(makeBundle({
    graph: [edge],
    report: makeReport({ pairs: [reportPair] }),
    ranking: {
      status: "RANKED", usedMetrics: [], clientLevelMetrics: [], rankLabels: { pooledRank: "", withinClientRank: "" },
      rows: [{ client: CLIENT, server: SERVER, score: 0.42, pooledRank: 9, withinClientRank: 2, clientPairs: 4, metrics: {} }],
    },
  }));
  const reportPanel = screen.getByRole("heading", { name: "Co-change history (report.json)" }).closest("section") as HTMLElement;
  expect(within(reportPanel).getByText("14d")).toBeInTheDocument();
  expect(within(reportPanel).getByText("0.25")).toBeInTheDocument();
  expect(within(reportPanel).getByText("NaN")).toBeInTheDocument();

  const rankingPanel = screen.getByRole("heading", { name: "Ranking (ranking.json)" }).closest("section") as HTMLElement;
  expect(within(rankingPanel).getByText("0.42")).toBeInTheDocument();
  expect(within(rankingPanel).getByText("9")).toBeInTheDocument();

  expect(kpiValue("Score")).toHaveTextContent("0.420");
  expect(screen.getByText("of 1 pairs")).toBeInTheDocument();
  expect(kpiValue("Pooled rank")).toHaveTextContent("9");
  expect(kpiValue("Within client")).toHaveTextContent("2");
  expect(kpiValue("Support")).toHaveTextContent("7");
});

test("omits the report and ranking sections when those rows are absent", () => {
  renderPage(makeBundle({ graph: [edge] }));
  expect(screen.queryByText("Co-change history (report.json)")).not.toBeInTheDocument();
  expect(screen.queryByText("Ranking (ranking.json)")).not.toBeInTheDocument();
  expect(kpiValue("Score")).toHaveTextContent("—");
});

test("lists method-level call sites for the pair", () => {
  renderPage(makeBundle({
    graph: [edge],
    methods: [{ client: CLIENT, server: SERVER, caller: `${CLIENT}.run()`, callee: `${SERVER}.go()` }],
  }));
  expect(screen.getByRole("heading", { name: "Method-level call sites" })).toBeInTheDocument();
  expect(screen.getByText(`${CLIENT}.run()`)).toBeInTheDocument();
  expect(screen.getByText(`${SERVER}.go()`)).toBeInTheDocument();
});

test("says call sites were not loaded when methods.jsonl was absent", () => {
  renderPage(makeBundle({ graph: [edge], methods: null }));
  expect(screen.getByText("Call sites not loaded: methods.jsonl was not provided.")).toBeInTheDocument();
  expect(screen.queryByRole("heading", { name: "Method-level call sites" })).not.toBeInTheDocument();
});

test("hides the call-site section when the methods file has no rows for the pair", () => {
  renderPage(makeBundle({ graph: [edge], methods: [] }));
  expect(screen.queryByRole("heading", { name: "Method-level call sites" })).not.toBeInTheDocument();
  expect(screen.queryByText("Call sites not loaded: methods.jsonl was not provided.")).not.toBeInTheDocument();
});

test("links to the graph focused on this edge", () => {
  renderPage(makeBundle({ graph: [edge] }));
  expect(screen.getByRole("link", { name: "Show in graph" })).toHaveAttribute(
    "href",
    `/graph?at=e:${CLIENT}>${SERVER}`,
  );
});

test("an unknown pair shows a not-found panel with a link back to the class", () => {
  renderPage(makeBundle({ graph: [edge] }), `/packages/com.example.pkgA/classes/${CLIENT}/pairs/com.example.pkgZ.Nope`);
  expect(screen.getByRole("heading", { name: "Pair not found" })).toBeInTheDocument();
  expect(screen.getByRole("link", { name: "← Back to the class" })).toHaveAttribute(
    "href",
    `/packages/com.example.pkgA/classes/${CLIENT}`,
  );
});

const metricsEdge = makeEdge({
  client: CLIENT,
  server: SERVER,
  acaic: 3,
  ocmic: 7,
  dmmec: 4,
  ommec: 9,
  dacPrime: true,
  clientMethodCount: 12,
  nihIcp: 6,
  sumImplAlpha: 0.123456,
});

function metricsBundle() {
  return makeBundle({ graph: [metricsEdge] });
}

test("defaults to the Overview tab with no Briand table", () => {
  renderPage(metricsBundle());
  expect(screen.getByRole("link", { name: "Overview" })).toHaveAttribute("aria-current", "page");
  expect(screen.getByRole("link", { name: "Metrics" })).not.toHaveAttribute("aria-current");
  expect(screen.getByRole("heading", { name: "Measures" })).toBeInTheDocument();
  expect(screen.queryByRole("heading", { name: "Briand coupling roll-ups" })).not.toBeInTheDocument();
});

test("?tab=metrics shows the Briand table with the edge's integers and the CDBC note", () => {
  renderPage(metricsBundle(), `${PAIR_PATH}?tab=metrics`);
  expect(screen.getByRole("link", { name: "Metrics" })).toHaveAttribute("aria-current", "page");
  expect(screen.getByRole("link", { name: "Overview" })).not.toHaveAttribute("aria-current");
  expect(screen.queryByRole("heading", { name: "Measures" })).not.toBeInTheDocument();

  expect(within(screen.getByTitle("acaic")).getByText("3")).toBeInTheDocument();
  expect(within(screen.getByTitle("ocmic")).getByText("7")).toBeInTheDocument();
  expect(within(screen.getByTitle("dmmec")).getByText("4")).toBeInTheDocument();
  expect(within(screen.getByTitle("ommec")).getByText("9")).toBeInTheDocument();

  expect(screen.getByText("Import (client side)")).toBeInTheDocument();
  expect(screen.getByText("Export (server side)")).toBeInTheDocument();
  expect(screen.getByText("Briand, Daly and Wüst coupling framework. Field names are shown on hover.")).toBeInTheDocument();
  expect(screen.getByText("CDBC is computed by the analyzer but not written to graph.jsonl, so it is not shown here.")).toBeInTheDocument();
});

test("the Metrics panel shows the pair structure values", () => {
  renderPage(metricsBundle(), `${PAIR_PATH}?tab=metrics`);
  const structure = screen.getByRole("heading", { name: "Pair structure" }).closest("section") as HTMLElement;
  expect(within(structure).getByText("DAC'").nextElementSibling).toHaveTextContent("yes");
  expect(within(structure).getByText("NIH-ICP").nextElementSibling).toHaveTextContent("6");
  expect(within(structure).getByText("clientMethodCount").nextElementSibling).toHaveTextContent("12");

  const hm = screen.getByRole("heading", { name: "Hitz–Montazeri quantities" }).closest("section") as HTMLElement;
  expect(within(hm).getByText("sumImplAlpha").nextElementSibling).toHaveTextContent("0.1235");
});

test("clicking the Metrics tab switches to it and Overview switches back", async () => {
  const user = userEvent.setup();
  renderPage(metricsBundle());
  await user.click(screen.getByRole("link", { name: "Metrics" }));
  expect(screen.getByRole("link", { name: "Metrics" })).toHaveAttribute("aria-current", "page");
  expect(screen.getByRole("heading", { name: "Briand coupling roll-ups" })).toBeInTheDocument();
  await user.click(screen.getByRole("link", { name: "Overview" }));
  expect(screen.getByRole("heading", { name: "Measures" })).toBeInTheDocument();
  expect(screen.queryByRole("heading", { name: "Briand coupling roll-ups" })).not.toBeInTheDocument();
});

test("an unknown tab value falls back to Overview", () => {
  renderPage(metricsBundle(), `${PAIR_PATH}?tab=bogus`);
  expect(screen.getByRole("link", { name: "Overview" })).toHaveAttribute("aria-current", "page");
});
