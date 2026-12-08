import { render, screen, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import "@testing-library/jest-dom";
import { MemoryRouter } from "react-router-dom";
import { DataContext } from "../../context/DataContext.js";
import { HotspotsPage } from "../HotspotsPage.js";
import { makeAudit, makeBundle } from "../../lib/__tests__/fixtures.js";
import type { ClassMetricsRow, Hotspot, HotspotDigestEntry } from "../../types/contract.gen.js";

const FOO = "com.example.pkgA.Foo";
const BAR = "com.example.pkgB.Bar";
const PKG = "com.example.pkgB";

const classRow: ClassMetricsRow = {
  classFqn: FOO, cbo: 1, cboPrime: 1, rfc: 1, lcom: 0, wmc: 1, wmc_cc: 1, noc: 0, dit: 0, ce: 1, ca: 0,
  instability: 1, dlre: 0, ds: 0, abstractness: "CONCRETE", publicApiSurface: 1, d: 0,
};

// Two flags on BAR (Medium), one on FOO and PKG (Low). Digest order is the given order.
const DIGEST: HotspotDigestEntry[] = [
  { entity: BAR, flags: ["CLIQUE", "CROSSING"], findingCount: 3, coChangeSupport: 4, structuralDependents: null },
  { entity: FOO, flags: ["PACKAGE_CYCLE"], findingCount: 1, coChangeSupport: null, structuralDependents: 7 },
  { entity: PKG, flags: ["UNSTABLE_INTERFACE"], findingCount: 2, coChangeSupport: 0, structuralDependents: 0 },
];

const HOTSPOTS: Hotspot[] = [
  { type: "CLIQUE", members: [FOO, BAR] },
  { type: "CROSSING", members: [BAR] },
  { type: "CLIQUE", members: [PKG] },
];

function renderPage(digest: HotspotDigestEntry[] = DIGEST, hotspots: Hotspot[] = HOTSPOTS) {
  const bundle = makeBundle({
    audit: makeAudit({ classMetrics: [classRow], hotspotDigest: digest, hotspots }),
  });
  return render(
    <DataContext.Provider value={bundle}>
      <MemoryRouter initialEntries={["/hotspots"]}>
        <HotspotsPage />
      </MemoryRouter>
    </DataContext.Provider>,
  );
}

/** Body rows (without the header) of the ranked digest table, which is the first table on the page. */
function digestRows(): HTMLElement[] {
  const table = screen.getAllByRole("table")[0]!;
  return within(table).getAllByRole("row").slice(1);
}

function detailPanel(): HTMLElement {
  return screen.getByRole("complementary", { name: "Hotspot detail" });
}

test("renders the digest in its given order with the rank as index plus one", () => {
  renderPage();
  const rows = digestRows();
  expect(rows.map((r) => within(r).getAllByRole("cell")[0]!.textContent)).toEqual(["1", "2", "3"]);
  expect(within(rows[0]!).getByText("Clique, Crossing")).toBeInTheDocument();
  expect(within(rows[0]!).getByRole("button", { name: /Bar/ })).toHaveAttribute("title", BAR);
});

test("severity counts distinct flags: 1 Low, 2 Medium, 3 or more High", () => {
  renderPage([
    { entity: BAR, flags: ["CLIQUE", "CROSSING", "PACKAGE_CYCLE"], findingCount: 1, coChangeSupport: null, structuralDependents: null },
    { entity: FOO, flags: ["CLIQUE", "CLIQUE"], findingCount: 1, coChangeSupport: null, structuralDependents: null },
    { entity: PKG, flags: ["CROSSING"], findingCount: 1, coChangeSupport: null, structuralDependents: null },
  ]);
  const rows = digestRows();
  expect(within(rows[0]!).getByText("High")).toBeInTheDocument()
  expect(within(rows[1]!).getByText("Low")).toBeInTheDocument()
  expect(within(rows[2]!).getByText("Low")).toBeInTheDocument()
});

test("two distinct flags are Medium", () => {
  renderPage();
  expect(within(digestRows()[0]!).getByText("Medium")).toBeInTheDocument();
  expect(within(digestRows()[1]!).getByText("Low")).toBeInTheDocument();
});

test("shows the class name in mono with its package muted, and dashes for null support", () => {
  renderPage();
  const rows = digestRows();
  expect(within(rows[1]!).getByText("Foo")).toHaveClass("mono");
  expect(within(rows[1]!).getByText("com.example.pkgA")).toHaveClass("pk");
  expect(within(rows[1]!).getAllByRole("cell")[4]).toHaveTextContent("1");
  expect(within(rows[1]!).getAllByRole("cell")[5]).toHaveTextContent("—");
  expect(within(rows[0]!).getAllByRole("cell")[5]).toHaveTextContent("4");
});

test("the text filter matches the entity name or a flag, case-insensitively", async () => {
  const user = userEvent.setup();
  renderPage();
  const filter = screen.getByLabelText("Filter by class or type");

  await user.type(filter, "PKGA");
  expect(digestRows()).toHaveLength(1);
  expect(within(digestRows()[0]!).getByText("Foo")).toBeInTheDocument();

  await user.clear(filter);
  await user.type(filter, "crossing");
  expect(digestRows()).toHaveLength(1);
  expect(within(digestRows()[0]!).getByText("Bar")).toBeInTheDocument();
});

test("a filter with no match shows the empty state, and clearing restores the rows", async () => {
  const user = userEvent.setup();
  renderPage();
  await user.type(screen.getByLabelText("Filter by class or type"), "zzz");
  expect(screen.getByText("No hotspots match the filter.")).toBeInTheDocument();
  expect(screen.queryByText(/^Showing /)).not.toBeInTheDocument();

  await user.click(screen.getByRole("button", { name: "Clear filters" }));
  expect(digestRows()).toHaveLength(3);
});

test("type chips show counts for the types present and filter the digest", async () => {
  const user = userEvent.setup();
  renderPage();
  expect(screen.getByRole("button", { name: "All 3" })).toHaveAttribute("aria-pressed", "true");
  expect(screen.getByRole("button", { name: "Clique 1" })).toBeInTheDocument();
  expect(screen.getByRole("button", { name: "Crossing 1" })).toBeInTheDocument();
  expect(screen.queryByRole("button", { name: /Modularity/ })).not.toBeInTheDocument();

  await user.click(screen.getByRole("button", { name: "Crossing 1" }));
  expect(screen.getByRole("button", { name: "Crossing 1" })).toHaveAttribute("aria-pressed", "true");
  expect(screen.getByRole("button", { name: "All 3" })).toHaveAttribute("aria-pressed", "false");
  expect(digestRows()).toHaveLength(1);
});

test("pages ten rows at a time with Previous and Next", async () => {
  const user = userEvent.setup();
  const many: HotspotDigestEntry[] = Array.from({ length: 12 }, (_, i) => ({
    entity: `com.example.p.C${i}`, flags: ["CLIQUE"], findingCount: 1, coChangeSupport: 0, structuralDependents: 0,
  }));
  renderPage(many, []);
  expect(screen.getByText("Showing 1–10 of 12")).toBeInTheDocument();
  expect(digestRows()).toHaveLength(10);
  expect(screen.getByRole("button", { name: "Previous" })).toBeDisabled();

  await user.click(screen.getByRole("button", { name: "Next" }));
  expect(screen.getByText("Showing 11–12 of 12")).toBeInTheDocument();
  expect(digestRows()).toHaveLength(2);
  expect(within(digestRows()[0]!).getAllByRole("cell")[0]).toHaveTextContent("11");
  expect(screen.getByRole("button", { name: "Next" })).toBeDisabled();

  await user.click(screen.getByRole("button", { name: "Previous" }));
  expect(screen.getByText("Showing 1–10 of 12")).toBeInTheDocument();
});

test("Show in graph on a package entity opens that package's level", async () => {
  const user = userEvent.setup();
  renderPage();
  await user.click(within(digestRows()[2]!).getByRole("button", { name: /pkgB/ }));
  expect(within(detailPanel()).getByRole("link", { name: "Show in graph" })).toHaveAttribute("href", `/graph?at=p:${PKG}`);
});

test("selecting a row fills the detail panel with the entity, flags, dependents and actions", async () => {
  const user = userEvent.setup();
  renderPage();
  const fooButton = within(digestRows()[1]!).getByRole("button", { name: /Foo/ });
  expect(fooButton).toHaveAttribute("aria-pressed", "false");

  await user.click(fooButton);
  expect(fooButton).toHaveAttribute("aria-pressed", "true");

  const detail = detailPanel()
  expect(within(detail).getByRole("heading", { name: FOO })).toBeInTheDocument();
  expect(within(detail).getByText("Flags: Package cycle")).toBeInTheDocument();
  expect(within(detail).getByText("Structural dependents")).toBeInTheDocument();
  expect(within(detail).getByText("7")).toBeInTheDocument();
  expect(within(detail).getByRole("link", { name: "Show in graph" })).toHaveAttribute(
    "href",
    `/graph?at=c:${FOO}`,
  );
  expect(within(detail).getByRole("link", { name: "Open class" })).toHaveAttribute(
    "href",
    `/packages/com.example.pkgA/classes/${encodeURIComponent(FOO)}`,
  );
});

test("the detail lists the other classes that share a hotspot with the selected entity", async () => {
  const user = userEvent.setup();
  renderPage();
  await user.click(within(digestRows()[0]!).getByRole("button", { name: /Bar/ }));

  const detail = detailPanel();
  expect(within(detail).getByRole("heading", { name: "Classes in its hotspots" })).toBeInTheDocument();
  expect(within(detail).getByText("Foo")).toBeInTheDocument();
  expect(within(detail).queryByText("Bar")).not.toBeInTheDocument();
});

test("a package entity has no Open class action", async () => {
  const user = userEvent.setup();
  renderPage();
  await user.click(within(digestRows()[2]!).getByRole("button", { name: /pkgB/ }));

  expect(within(detailPanel()).getByRole("link", { name: "Show in graph" })).toBeInTheDocument();
  expect(within(detailPanel()).queryByRole("link", { name: "Open class" })).not.toBeInTheDocument();
});

test("the first digest entry is selected by default", () => {
  renderPage();
  expect(within(digestRows()[0]!).getByRole("button", { name: /Bar/ })).toHaveAttribute("aria-pressed", "true");
});

test("shows the ordering note and groups hotspots by type with counts", () => {
  renderPage();
  expect(
    screen.getByText(
      "Ordered by number of distinct hotspot types, then co-change support, then finding count. This is an ordering, not a score.",
    ),
  ).toBeInTheDocument();
  expect(screen.getByRole("heading", { name: "CLIQUE (2)" })).toBeInTheDocument();
  expect(screen.getByRole("heading", { name: "CROSSING (1)" })).toBeInTheDocument();
  expect(screen.queryByRole("heading", { name: /MODULARITY_VIOLATION/ })).not.toBeInTheDocument();
});

test("the tab bar marks Hotspots current and links to the Patterns tab", () => {
  renderPage();
  const tabs = screen.getByRole("navigation", { name: "Hotspots views" });
  expect(within(tabs).getByRole("link", { name: "Hotspots" })).toHaveAttribute("aria-current", "page");
  expect(within(tabs).getByRole("link", { name: "Patterns" })).toHaveAttribute("href", "/hotspots/patterns");
  expect(within(tabs).getByRole("link", { name: "Patterns" })).not.toHaveAttribute("aria-current");
});

test("without a digest it says so", () => {
  renderPage([], []);
  expect(screen.getByText("No hotspot digest in this audit.json.")).toBeInTheDocument();
});
