import { render, screen, within } from "@testing-library/react";
import { MemoryRouter, Routes, Route } from "react-router-dom";
import "@testing-library/jest-dom";
import userEvent from "@testing-library/user-event";
import { DataContext } from "../../context/DataContext.js";
import { ClassDetail } from "../ClassDetail.js";
import type { Bundle } from "../../types/bundle.js";
import { makeAudit, makeBundle, makeEdge } from "../../lib/__tests__/fixtures.js";

beforeEach(() => localStorage.clear());
afterEach(() => localStorage.clear());

const classRow = (classFqn: string, cbo: number) => ({
  classFqn, cbo, cboPrime: 0, rfc: 12, lcom: 2, wmc: 8, wmc_cc: 3, noc: 0, dit: 0, ce: 0, ca: 0,
  instability: 0.5, dlre: 0, ds: 0, abstractness: "CONCRETE" as const, publicApiSurface: 0, d: 0,
});

const bundle: Bundle = makeBundle({
  audit: makeAudit({
    classMetrics: [
      { ...classRow("com.example.pkgA.Foo", 5), rfc: 12, lcom: 2, wmc: 8 },
      classRow("com.example.pkgA.Baz", 2),
    ],
    coccPairs: [{ client: "com.example.pkgA.Foo", server: "com.example.pkgB.Bar", cocc: 0.4 }],
  }),
  graph: [
    makeEdge({ client: "com.example.pkgA.Foo", server: "com.example.pkgB.Bar", relationshipKind: "OTHER", icp: 0.6, cm: 2, ca: 1 }),
    makeEdge({ client: "com.example.pkgA.Baz", server: "com.example.pkgC.Qux", uses: false, relationshipKind: "ANCESTOR" }),
  ],
});

function renderPage(b: Bundle = bundle, path = "/packages/com.example.pkgA/classes/com.example.pkgA.Foo") {
  return render(
    <DataContext.Provider value={b}>
      <MemoryRouter initialEntries={[path]}>
        <Routes>
          <Route path="/packages/:packageName/classes/:className" element={<ClassDetail />} />
        </Routes>
      </MemoryRouter>
    </DataContext.Provider>,
  );
}

function kpiValue(label: string): HTMLElement {
  return screen.getByText(label, { selector: ".ov-kpi-l" }).nextElementSibling as HTMLElement;
}

test("renders class metrics in the KPI band", () => {
  renderPage();
  expect(kpiValue("CBO")).toHaveTextContent(/^5$/);
  expect(kpiValue("RFC")).toHaveTextContent(/^12$/);
  expect(kpiValue("LCOM")).toHaveTextContent(/^2$/);
  expect(kpiValue("WMC")).toHaveTextContent(/^8$/);
  expect(kpiValue("Instability")).toHaveTextContent("0.50");
  expect(kpiValue("Abstractness")).toHaveTextContent("concrete");
});

test("renders only the edges where this class is the client", () => {
  renderPage();
  expect(screen.getByText("com.example.pkgB.Bar")).toBeInTheDocument();
  expect(screen.getByText("OTHER")).toBeInTheDocument();
  expect(screen.queryByText("com.example.pkgC.Qux")).not.toBeInTheDocument();
});

test("links each coupled pair to the pair detail page", () => {
  renderPage();
  expect(screen.getByRole("link", { name: "com.example.pkgB.Bar" })).toHaveAttribute(
    "href",
    "/packages/com.example.pkgA/classes/com.example.pkgA.Foo/pairs/com.example.pkgB.Bar",
  );
});

test("an unknown class with no pairs shows a not-found panel with a link back", () => {
  renderPage(bundle, "/packages/com.example.pkgA/classes/com.example.pkgA.Nope");
  expect(screen.getByRole("heading", { name: "Class not found" })).toBeInTheDocument();
  expect(screen.getByRole("link", { name: "← Back to the package" })).toHaveAttribute(
    "href",
    "/packages/com.example.pkgA",
  );
});

test("a class with pairs but no metrics row still lists its pairs", () => {
  renderPage(makeBundle({
    graph: [makeEdge({ client: "com.example.pkgA.Foo", server: "com.example.pkgB.Bar" })],
  }));
  expect(screen.getByText("No metrics row for this class in audit.json.")).toBeInTheDocument();
  expect(screen.getByRole("link", { name: "com.example.pkgB.Bar" })).toBeInTheDocument();
});

const profiled: Bundle = makeBundle({
  audit: makeAudit({
    classMetrics: [classRow("com.example.pkgA.Foo", 5)],
    idcPrior: { p0: 0.1, alpha: 0.9, alphaSource: "fitted" },
    idc: [{
      clientFqn: "com.example.pkgA.Foo", outDegree: 3, idc: 0.5, idcUnweighted: 0.75, idcShield: 0.125,
      idcCounterfactual: 0.625, idcDecoupling: 0.2, idcAbsorbed: null, idcUsage: 0.4, idcNet: 0.333,
    }],
    sgc: [{
      clientFqn: "com.example.pkgA.Foo", outDegree: 3, counts: [1, 0, 2, 0, 0], meanGrade: 2.5,
      unstableShare: 0.5, severeShare: null, maxGrade: 3, maxGradeLetter: "C",
    }],
    volatility: [{ fqn: "com.example.pkgA.Foo", interfaceChanging: 4, touching: 7, vHat: 0.4 }],
  }),
});

const region = (name: string) => screen.getByRole("region", { name });

test("the IDC panel shows every IDC field and the run-wide prior", () => {
  renderPage(profiled);
  const idcPanel = within(region("IDC"));
  expect(idcPanel.getByText("Out-degree").nextElementSibling).toHaveTextContent("3");
  expect(idcPanel.getByText("idc").nextElementSibling).toHaveTextContent("0.500");
  expect(idcPanel.getByText("idcUnweighted").nextElementSibling).toHaveTextContent("0.750");
  expect(idcPanel.getByText("idcShield").nextElementSibling).toHaveTextContent("0.125");
  expect(idcPanel.getByText("idcCounterfactual").nextElementSibling).toHaveTextContent("0.625");
  expect(idcPanel.getByText("idcDecoupling").nextElementSibling).toHaveTextContent("0.200");
  expect(idcPanel.getByText("idcAbsorbed (as server)").nextElementSibling).toHaveTextContent("—");
  expect(idcPanel.getByText("idcUsage").nextElementSibling).toHaveTextContent("0.400");
  expect(idcPanel.getByText("idcNet").nextElementSibling).toHaveTextContent("0.333");
  expect(idcPanel.getByText("Prior p0 0.100, alpha 0.900 (fitted)")).toBeInTheDocument();
});

test("the SGC panel shows the grade counts, the means, and the max grade letter", () => {
  renderPage(profiled);
  const sgcPanel = within(region("SGC stability grades"));
  expect(sgcPanel.getByText("Edges per grade (n1/n2/n3/n4/n5)").nextElementSibling).toHaveTextContent("1/0/2/0/0");
  expect(sgcPanel.getByText("Mean grade").nextElementSibling).toHaveTextContent("2.500");
  expect(sgcPanel.getByText("Unstable share").nextElementSibling).toHaveTextContent("0.500");
  expect(sgcPanel.getByText("Severe share").nextElementSibling).toHaveTextContent("—");
  expect(sgcPanel.getByText("Max grade").nextElementSibling).toHaveTextContent("C");
});

test("the volatility panel shows the interface counts and vHat", () => {
  renderPage(profiled);
  const vol = within(region("Interface volatility (as server)"));
  expect(vol.getByText("Interface changing").nextElementSibling).toHaveTextContent("4");
  expect(vol.getByText("Touching").nextElementSibling).toHaveTextContent("7");
  expect(vol.getByText("vHat").nextElementSibling).toHaveTextContent("0.400");
});

test("a class with no IDC, SGC or volatility row keeps each panel and says why it is empty", () => {
  renderPage();
  expect(within(region("IDC")).getByText(
    "No IDC row: this class appears in no dependency edge.",
  )).toBeInTheDocument();
  expect(within(region("SGC stability grades")).getByText(
    "No SGC row: this class appears in no dependency edge.",
  )).toBeInTheDocument();
  expect(within(region("Interface volatility (as server)")).getByText(
    "No volatility row: this class is not a server, or it has no change history.",
  )).toBeInTheDocument();
  expect(within(region("IDC")).getByText("Prior p0 —, alpha — (default)")).toBeInTheDocument();
});

test("Show in graph links to the graph focused on this class", () => {
  renderPage();
  expect(screen.getByRole("link", { name: "Show in graph" })).toHaveAttribute(
    "href",
    "/graph?at=c:com.example.pkgA.Foo",
  );
});

function pairHeaders(): string[] {
  return within(screen.getByRole("table", { name: "Coupled pairs" }))
    .getAllByRole("columnheader")
    .map((h) => (h.textContent ?? "").trim());
}

test("the coupled-pairs table shows the default columns, in today's order", () => {
  renderPage();
  expect(pairHeaders()).toEqual(["Server", "Score", "ICP", "CoCC", "CM", "CA", "Relationship"]);
});

test("a column added from the picker shows its value, and the choice survives a remount", async () => {
  const user = userEvent.setup();
  const b = makeBundle({
    audit: makeAudit({ classMetrics: [classRow("com.example.pkgA.Foo", 5)] }),
    graph: [makeEdge({ client: "com.example.pkgA.Foo", server: "com.example.pkgB.Bar", dacPrime: true, implAccessRatio: 0.25 })],
  });
  const { unmount } = renderPage(b);
  await user.click(screen.getByRole("button", { name: "Columns" }));
  await user.click(screen.getByRole("checkbox", { name: "DAC'" }));
  expect(screen.getByRole("columnheader", { name: "DAC'" })).toBeInTheDocument();
  expect(screen.getByRole("cell", { name: "yes" })).toBeInTheDocument();
  unmount();

  renderPage(b);
  expect(pairHeaders()).toContain("DAC'");
  expect(screen.getByRole("cell", { name: "yes" })).toBeInTheDocument();
});

test("Reset to default removes the added columns", async () => {
  const user = userEvent.setup();
  renderPage();
  await user.click(screen.getByRole("button", { name: "Columns" }));
  await user.click(screen.getByRole("checkbox", { name: "Lift" }));
  expect(pairHeaders()).toContain("Lift");
  await user.click(screen.getByRole("button", { name: "Reset to default" }));
  expect(pairHeaders()).toEqual(["Server", "Score", "ICP", "CoCC", "CM", "CA", "Relationship"]);
});
