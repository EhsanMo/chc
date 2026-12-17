import type { MockInstance } from "vitest";
import { fireEvent, render, screen, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import "@testing-library/jest-dom";
import { MemoryRouter, useLocation } from "react-router-dom";
import { DataContext } from "../../context/DataContext.js";
import { GraphPage } from "../GraphPage.js";
import { makeAudit, makeBundle, makeEdge, readFixture } from "../../lib/__tests__/fixtures.js";
import { parseAuditJson, parseJsonl, parseReportJson } from "../../lib/parseReport.js";
import type { Bundle } from "../../types/bundle.js";
import type { GraphEdge, MethodEdge } from "../../types/contract.gen.js";

const FOO = "com.example.pkgA.Foo";
const BAR = "com.example.pkgB.Bar";

function Location() {
  const loc = useLocation();
  return <output data-testid="loc">{loc.search}</output>;
}

function renderPage(bundle: Bundle, at?: string) {
  const url = at === undefined ? "/graph" : `/graph?at=${encodeURIComponent(at)}`;
  return render(
    <DataContext.Provider value={bundle}>
      <MemoryRouter initialEntries={[url]}>
        <GraphPage />
        <Location />
      </MemoryRouter>
    </DataContext.Provider>,
  );
}

const bundle = makeBundle({
  audit: makeAudit({
    hotspotDigest: [{ entity: BAR, flags: ["CLIQUE"], findingCount: 1, coChangeSupport: null, structuralDependents: null }],
  }),
  graph: [makeEdge({ client: FOO, server: BAR, uses: true, icp: 2, ca: 1, cm: 2 })],
  methods: [{ client: FOO, server: BAR, caller: "com.example.pkgA.Foo.run()", callee: "com.example.pkgB.Bar.go()" }],
});

// React reports a given warning once per run, so watch every test (not one) for a missing list key.
let errorSpy: MockInstance<typeof console.error>;
beforeEach(() => {
  errorSpy = vi.spyOn(console, "error");
});
afterEach(() => {
  const keyWarnings = errorSpy.mock.calls.filter((c: unknown[]) => String(c[0]).includes('unique "key"'));
  errorSpy.mockRestore();
  expect(keyWarnings).toHaveLength(0);
});

const location = () => screen.getByTestId("loc").textContent ?? "";

test("the root view draws the top-level packages as named buttons", () => {
  renderPage(bundle);
  expect(screen.getByRole("button", { name: /^Drill into package pkgA, 1 class/ })).toBeInTheDocument();
  expect(screen.getByRole("button", { name: /^Drill into package pkgB, 1 class/ })).toBeInTheDocument();
  expect(screen.getByRole("button", { name: /^pkgA uses pkgB: 1 class pair/ })).toBeInTheDocument();
});

test("clicking a package drills in: the at param changes and the package view replaces the root", async () => {
  const user = userEvent.setup();
  renderPage(bundle);
  await user.click(screen.getByRole("button", { name: /^Drill into package pkgA/ }));
  expect(location()).toContain("at=p%3ApkgA");
  expect(screen.getByRole("button", { name: /^Class Foo/ })).toBeInTheDocument();
  expect(screen.getByRole("navigation", { name: "Graph level" }).textContent).toMatch(/com\.example\s*›\s*pkgA/);
});

test("Enter on a focused package drills in the same way", async () => {
  const user = userEvent.setup();
  renderPage(bundle);
  const node = screen.getByRole("button", { name: /^Drill into package pkgB/ });
  node.focus();
  await user.keyboard("{Enter}");
  expect(location()).toContain("at=p%3ApkgB");
});

test("Space on a focused package node drills in too", async () => {
  const user = userEvent.setup();
  renderPage(bundle);
  screen.getByRole("button", { name: /^Drill into package pkgA/ }).focus();
  await user.keyboard(" ");
  expect(location()).toContain("at=p%3ApkgA");
});

test("Space on a focused link selects it, and a second Space clears it", async () => {
  const user = userEvent.setup();
  renderPage(bundle);
  const link = screen.getByRole("button", { name: /^pkgA uses pkgB/ });
  link.focus();
  await user.keyboard(" ");
  expect(link).toHaveAttribute("aria-pressed", "true");
  await user.keyboard(" ");
  expect(link).toHaveAttribute("aria-pressed", "false");
});

test("Highlight cycles marks a package cycle, and unchecking the box removes the mark", async () => {
  const user = userEvent.setup();
  const cyclic = makeBundle({
    audit: makeAudit({ hotspots: [{ type: "PACKAGE_CYCLE", members: [FOO, BAR] }] }),
    graph: [
      makeEdge({ client: FOO, server: BAR, uses: true, icp: 0.5, ca: 1, cm: 2 }),
      makeEdge({ client: BAR, server: FOO, uses: true, icp: 0.5, ca: 1, cm: 2 }),
    ],
  });
  const { container } = renderPage(cyclic);
  const cycleMarks = () => container.querySelectorAll(".gcanvas path[stroke-dasharray='7 4']").length;
  expect(cycleMarks()).toBeGreaterThan(0);
  await user.click(screen.getByRole("checkbox", { name: "Highlight cycles" }));
  expect(cycleMarks()).toBe(0);
});

test("drilling in starts the zoom-in animation class on the stage", async () => {
  const user = userEvent.setup();
  const { container } = renderPage(bundle);
  await user.click(screen.getByRole("button", { name: /^Drill into package pkgA/ }));
  expect(container.querySelector("svg .stage")).toHaveClass("z-in");
});

test("a drill step moves keyboard focus to the new canvas", async () => {
  const user = userEvent.setup();
  renderPage(bundle);
  screen.getByRole("button", { name: /^Drill into package pkgA/ }).focus();
  await user.keyboard("{Enter}");
  expect(document.activeElement).toBe(document.querySelector("svg[aria-label^='Coupling inside']"));
});

test("breadcrumbs go up to a parent level", async () => {
  const user = userEvent.setup();
  renderPage(bundle, "p:pkgA");
  await user.click(screen.getByRole("link", { name: "com.example" }));
  expect(location()).not.toContain("at=");
  expect(screen.getByRole("button", { name: /^Drill into package pkgA/ })).toBeInTheDocument();
});

test("Escape goes up one level and does nothing at the root", async () => {
  const user = userEvent.setup();
  renderPage(bundle, `c:${FOO}`);
  await user.keyboard("{Escape}");
  expect(location()).toContain("at=p%3ApkgA");
  await user.keyboard("{Escape}");
  expect(location()).not.toContain("at=");
  await user.keyboard("{Escape}");
  expect(location()).not.toContain("at=");
});

test("class view shows the classes it uses on the right and the flags in words", () => {
  renderPage(bundle, `c:${FOO}`);
  expect(screen.getByText("Uses 1")).toBeInTheDocument();
  expect(screen.getByText("Used by 0")).toBeInTheDocument();
  expect(screen.getByRole("button", { name: /^Class Bar, hotspot/ })).toBeInTheDocument();
  expect(screen.getByRole("link", { name: "Open class detail" })).toHaveAttribute(
    "href",
    "/packages/com.example.pkgA/classes/com.example.pkgA.Foo",
  );
});

test("the class side panel shows the class's IDC, IDC net, SGC max grade and V-hat", () => {
  const withProfile = makeBundle({
    audit: makeAudit({
      idc: [{
        clientFqn: FOO, outDegree: 1, idc: 0.5, idcUnweighted: null, idcShield: null, idcCounterfactual: null,
        idcDecoupling: null, idcAbsorbed: null, idcUsage: null, idcNet: 0.25,
      }],
      sgc: [{
        clientFqn: FOO, outDegree: 1, counts: [0, 0, 1, 0, 0], meanGrade: 3, unstableShare: 1, severeShare: 0,
        maxGrade: 3, maxGradeLetter: "C",
      }],
      volatility: [{ fqn: FOO, interfaceChanging: 2, touching: 3, vHat: 0.75 }],
    }),
    graph: bundle.graph,
  });
  renderPage(withProfile, `c:${FOO}`);
  const side = within(document.querySelector(".gside") as HTMLElement);
  expect(side.getByText("IDC", { selector: "dt" }).nextElementSibling).toHaveTextContent("0.500");
  expect(side.getByText("IDC net").nextElementSibling).toHaveTextContent("0.250");
  expect(side.getByText("SGC max grade").nextElementSibling).toHaveTextContent("C");
  expect(side.getByText("V-hat").nextElementSibling).toHaveTextContent("0.750");
});

test("the class side panel prints dashes when the audit has no profile rows for the class", () => {
  renderPage(bundle, `c:${FOO}`);
  const side = within(document.querySelector(".gside") as HTMLElement);
  expect(side.getByText("IDC", { selector: "dt" }).nextElementSibling).toHaveTextContent("—");
  expect(side.getByText("SGC max grade").nextElementSibling).toHaveTextContent("—");
});

test("the class view opens a pair from its strongest-pair link", async () => {
  const user = userEvent.setup();
  renderPage(bundle, `c:${FOO}`);
  await user.click(screen.getByRole("link", { name: "Show strongest pair" }));
  expect(location()).toContain("e%3ApkgA.Foo%3EpkgB.Bar");
  expect(screen.getByRole("link", { name: "Open pair detail" })).toBeInTheDocument();
});

test("pair view lists the call sites and links to the pair detail", () => {
  renderPage(bundle, `e:pkgA.Foo>pkgB.Bar`);
  expect(screen.getAllByText("com.example.pkgA.Foo.run()").length).toBeGreaterThan(0);
  expect(screen.getAllByText("com.example.pkgB.Bar.go()").length).toBeGreaterThan(0);
  expect(screen.getByRole("link", { name: "Open pair detail" })).toHaveAttribute(
    "href",
    `/packages/com.example.pkgA/classes/${encodeURIComponent(FOO)}/pairs/${encodeURIComponent(BAR)}`,
  );
});

test("pair view says when methods.jsonl was not provided", () => {
  renderPage(makeBundle({ graph: bundle.graph, methods: null }), "e:pkgA.Foo>pkgB.Bar");
  expect(
    screen.getByText("Method-level data was not loaded in this bundle (methods.jsonl was not provided)."),
  ).toBeInTheDocument();
});

test("pair view says no call sites were recorded when methods.jsonl was loaded but empty", () => {
  renderPage(makeBundle({ graph: bundle.graph, methods: [] }), "e:pkgA.Foo>pkgB.Bar");
  expect(screen.getByText("No method call sites were recorded for this pair.")).toBeInTheDocument();
});

test("the minimum ICP slider counts whole numbers up to the largest ICP and hides links below it", () => {
  const withBaz = makeBundle({
    graph: [
      makeEdge({ client: FOO, server: BAR, uses: true, icp: 2, ca: 1, cm: 2 }),
      makeEdge({ client: FOO, server: "com.example.pkgC.Baz", uses: true, icp: 5, ca: 1, cm: 2 }),
    ],
  });
  renderPage(withBaz, "");
  const slider = screen.getByRole("slider", { name: "Minimum ICP" });
  expect(slider).toHaveAttribute("max", "5");
  expect(screen.getByText("2 links")).toBeInTheDocument();
  fireEvent.change(slider, { target: { value: "3" } });
  expect(screen.getByText("3", { selector: "output" })).toBeInTheDocument();
  expect(screen.getByText("1 link")).toBeInTheDocument();
  expect(screen.queryByRole("button", { name: /^pkgA uses pkgB/ })).not.toBeInTheDocument();
});

test("Find on the root's package name goes to the root level", async () => {
  const user = userEvent.setup();
  renderPage(bundle, "p:pkgA");
  await user.type(screen.getByLabelText("Find"), "com.example");
  await user.click(screen.getByRole("button", { name: "Go" }));
  expect(location()).not.toContain("at=");
  expect(screen.getByRole("button", { name: /^Drill into package pkgA/ })).toBeInTheDocument();
});

test("Find on a package name goes to that package's level", async () => {
  const user = userEvent.setup();
  renderPage(bundle);
  await user.type(screen.getByLabelText("Find"), "com.example.pkgB");
  await user.click(screen.getByRole("button", { name: "Go" }));
  expect(location()).toContain("at=p%3ApkgB");
});

test("selecting a package link lists its class pairs in the side panel", async () => {
  const user = userEvent.setup();
  renderPage(bundle);
  await user.click(screen.getByRole("button", { name: /^pkgA uses pkgB/ }));
  expect(screen.getByRole("heading", { name: /pkgA\s+pkgB/ })).toBeInTheDocument();
  expect(screen.getByText(/make up this link/)).toBeInTheDocument();
  expect(screen.getByRole("link", { name: /Foo\s+Bar/ })).toHaveAttribute("href", expect.stringContaining("at=e%3A"));
});

test("find navigates to the class it names", async () => {
  const user = userEvent.setup();
  renderPage(bundle);
  await user.type(screen.getByLabelText("Find"), FOO);
  await user.click(screen.getByRole("button", { name: "Go" }));
  expect(location()).toContain("at=c%3ApkgA.Foo");
  expect(screen.getByRole("link", { name: "Open class detail" })).toBeInTheDocument();
});

test("an invalid at falls back to the root", () => {
  renderPage(bundle, "p:does.not.exist");
  expect(screen.getByRole("button", { name: /^Drill into package pkgA/ })).toBeInTheDocument();
  expect(screen.getByText("com.example", { selector: "span.here" })).toBeInTheDocument();
});

test("an absolute class name in at, as other pages link, resolves to the pair", () => {
  renderPage(bundle, `e:${FOO}>${BAR}`);
  expect(screen.getByRole("link", { name: "Open pair detail" })).toBeInTheDocument();
  expect(screen.getAllByText("com.example.pkgA.Foo.run()").length).toBeGreaterThan(0);
});

test("shows an empty state when there are no graph edges", () => {
  renderPage(makeBundle());
  expect(screen.getByText("No graph edges in this bundle.")).toBeInTheDocument();
});

describe("real HikariCP fixture", () => {
  const real: Bundle = {
    audit: parseAuditJson(JSON.parse(readFixture("audit.json"))),
    report: parseReportJson(JSON.parse(readFixture("report.json"))),
    ranking: null,
    advice: null,
    graph: parseJsonl<GraphEdge>(readFixture("graph.jsonl")),
    methods: parseJsonl<MethodEdge>(readFixture("methods.jsonl")),
  };

  test("the root view draws the packages and reports the hidden links behind the cap", async () => {
    renderPage(real);
    expect(screen.getByRole("navigation", { name: "Graph level" })).toHaveTextContent("com.zaxxer.hikari");
    expect(screen.getAllByRole("button", { name: /^Drill into package/ }).length).toBeGreaterThan(0);
    expect(screen.getByText(/40 of 45 links shown\. 5 more links not shown, raise the minimum/)).toBeInTheDocument();
    const svg = document.querySelector("svg[aria-label^='Coupling inside']");
    expect(svg).not.toBeNull();
    expect(within(svg as HTMLElement).getAllByRole("button").length).toBeGreaterThan(0);
  });
});
