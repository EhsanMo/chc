import { render, screen, within } from "@testing-library/react";
import "@testing-library/jest-dom";
import userEvent from "@testing-library/user-event";
import { MemoryRouter } from "react-router-dom";
import { DataContext } from "../../context/DataContext.js";
import ClassMetricsPage from "../ClassMetricsPage.js";
import { makeAudit, makeBundle } from "../../lib/__tests__/fixtures.js";
import type { ClassMetricsRow } from "../../types/contract.gen.js";

beforeEach(() => localStorage.clear());
afterEach(() => localStorage.clear());

const row = (over: Partial<ClassMetricsRow> & { classFqn: string }): ClassMetricsRow => ({
  cbo: 0, cboPrime: 0, rfc: 0, lcom: 0, wmc: 0, wmc_cc: 0, noc: 0, dit: 0, ce: 0, ca: 0,
  instability: 0, dlre: 0, ds: 0, abstractness: "CONCRETE", publicApiSurface: 0, d: 0, ...over,
});

/** 45 classes in one package; CBO equals the index, so the default CBO-descending order is C45 .. C1. */
function manyRows(): ClassMetricsRow[] {
  return Array.from({ length: 45 }, (_, i) => {
    const n = i + 1;
    return row({ classFqn: `com.example.pkg.C${n}`, cbo: n, rfc: (n * 7) % 45, ca: n, ce: 45 - n, instability: 0.5 });
  });
}

function renderPage(classMetrics: ClassMetricsRow[]) {
  const bundle = makeBundle({ audit: makeAudit({ classMetrics }) });
  return render(
    <DataContext.Provider value={bundle}>
      <MemoryRouter>
        <ClassMetricsPage />
      </MemoryRouter>
    </DataContext.Provider>,
  );
}

/** Class names in table order (the table holds only class links). */
function names(): string[] {
  return within(screen.getByRole("table")).getAllByRole("link").map((a) => a.textContent ?? "");
}

test("sorts by CBO descending by default and shows the package under each class", () => {
  renderPage([row({ classFqn: "com.example.a.Low", cbo: 1 }), row({ classFqn: "com.example.b.High", cbo: 9 })]);
  expect(names()).toEqual(["High", "Low"]);
  expect(screen.getByRole("link", { name: "High" })).toHaveAttribute("href", "/packages/com.example.b/classes/com.example.b.High");
  expect(screen.getByText("com.example.b")).toBeInTheDocument();
  expect(screen.getByRole("columnheader", { name: "CBO" })).toHaveAttribute("aria-sort", "descending");
});

test("a column header flips direction on each click and moves aria-sort with it", async () => {
  const user = userEvent.setup();
  // Fifteen rows fit on one page, so both directions are visible in full.
  renderPage(manyRows().slice(0, 15));
  await user.click(screen.getByRole("button", { name: "RFC" }));
  expect(screen.getByRole("columnheader", { name: "RFC" })).toHaveAttribute("aria-sort", "descending");
  expect(screen.getByRole("columnheader", { name: "CBO" })).toHaveAttribute("aria-sort", "none");
  const desc = names();
  await user.click(screen.getByRole("button", { name: "RFC" }));
  expect(screen.getByRole("columnheader", { name: "RFC" })).toHaveAttribute("aria-sort", "ascending");
  // RFC values are unique in this fixture, so ascending is exactly the reverse of descending.
  expect(names()).toEqual([...desc].reverse());
});

test("missing instability (NaN) sorts last and still prints NaN", async () => {
  const user = userEvent.setup();
  renderPage([
    row({ classFqn: "com.example.p.A", instability: 0.2 }),
    row({ classFqn: "com.example.p.B", instability: "NaN" }),
    row({ classFqn: "com.example.p.C", instability: 0.9 }),
  ]);
  await user.click(screen.getByRole("button", { name: "Instability" }));
  expect(names()).toEqual(["C", "A", "B"]);
  const last = within(screen.getByRole("table")).getAllByRole("row").at(-1)!;
  expect(last).toHaveTextContent("NaN");
});

test("pages 20 rows at a time with Previous and Next, and disables the ends", async () => {
  const user = userEvent.setup();
  renderPage(manyRows());
  expect(screen.getByText("Showing 1-20 of 45")).toBeInTheDocument();
  expect(names()[0]).toBe("C45");
  expect(screen.getByRole("button", { name: "Previous" })).toBeDisabled();

  await user.click(screen.getByRole("button", { name: "Next" }));
  expect(screen.getByText("Showing 21-40 of 45")).toBeInTheDocument();
  expect(names()[0]).toBe("C25");

  await user.click(screen.getByRole("button", { name: "Next" }));
  expect(screen.getByText("Showing 41-45 of 45")).toBeInTheDocument();
  expect(names()).toHaveLength(5);
  expect(screen.getByRole("button", { name: "Next" })).toBeDisabled();

  await user.click(screen.getByRole("button", { name: "Previous" }));
  expect(screen.getByText("Showing 21-40 of 45")).toBeInTheDocument();
});

test("a new filter returns to the first page", async () => {
  const user = userEvent.setup();
  renderPage(manyRows());
  await user.click(screen.getByRole("button", { name: "Next" }));
  expect(screen.getByText("Showing 21-40 of 45")).toBeInTheDocument();

  await user.type(screen.getByRole("textbox", { name: "Filter by class" }), "c4");
  // Matches C4 and C40 to C45: seven rows, all on page 1.
  expect(screen.getByText("Showing 1-7 of 7")).toBeInTheDocument();
});

test("says when there are no class metrics, and when a filter matches nothing", async () => {
  const user = userEvent.setup();
  const { unmount } = renderPage([]);
  expect(screen.getByText("No class metrics in this audit.json.")).toBeInTheDocument();
  unmount();

  renderPage([row({ classFqn: "com.example.p.Only" })]);
  await user.type(screen.getByRole("textbox", { name: "Filter by class" }), "zzz");
  expect(screen.getByText("No classes match this filter.")).toBeInTheDocument();
});

/** Header labels without the sort glyph. */
function headers(): string[] {
  return within(screen.getByRole("table"))
    .getAllByRole("columnheader")
    .map((h) => (h.textContent ?? "").replace(/[↑↓↕]/g, "").trim());
}

async function pick(user: ReturnType<typeof userEvent.setup>, name: string) {
  await user.click(screen.getByRole("button", { name: "Columns" }));
  await user.click(screen.getByRole("checkbox", { name }));
}

const extra: ClassMetricsRow[] = [
  row({ classFqn: "com.example.p.Alpha", cbo: 1, cboPrime: 2.5, ds: 0.9, dlre: 0.25, d: 0.123456, abstractness: "ABSTRACT", publicApiSurface: 4 }),
  row({ classFqn: "com.example.p.Beta", cbo: 9, cboPrime: 1, ds: 0.1, dlre: "NaN", d: 0.5, abstractness: "CONCRETE", publicApiSurface: 1 }),
];

test("the default columns are the ones the table always showed", () => {
  renderPage(extra);
  expect(headers()).toEqual(["Class", "CBO", "RFC", "LCOM", "WMC", "Ca", "Ce", "Instability"]);
});

test("a metric added from the picker shows its header and its value, and prints NaN for a missing value", async () => {
  const user = userEvent.setup();
  renderPage(extra);
  await pick(user, "DLRE");
  expect(headers()).toContain("DLRE");
  expect(screen.getByRole("columnheader", { name: "DLRE" })).toHaveAttribute("aria-sort", "none");
  expect(screen.getByRole("cell", { name: "0.250" })).toBeInTheDocument();
  expect(screen.getByRole("cell", { name: "NaN" })).toBeInTheDocument();
});

test("a newly added column sorts like the others", async () => {
  const user = userEvent.setup();
  renderPage(extra);
  // Default CBO order puts Beta first; DS puts Alpha first.
  expect(names()).toEqual(["Beta", "Alpha"]);
  await pick(user, "DS");
  await user.click(screen.getByRole("button", { name: "DS" }));
  expect(screen.getByRole("columnheader", { name: "DS" })).toHaveAttribute("aria-sort", "descending");
  expect(names()).toEqual(["Alpha", "Beta"]);
  expect(screen.getByRole("cell", { name: "0.900" })).toBeInTheDocument();
  await user.click(screen.getByRole("button", { name: "DS" }));
  expect(names()).toEqual(["Beta", "Alpha"]);
});

test("a sort on a hidden column falls back to CBO", async () => {
  const user = userEvent.setup();
  renderPage(manyRows().slice(0, 15));
  await user.click(screen.getByRole("button", { name: "RFC" }));
  expect(screen.getByRole("columnheader", { name: "RFC" })).toHaveAttribute("aria-sort", "descending");
  await pick(user, "RFC");
  expect(screen.queryByRole("columnheader", { name: "RFC" })).not.toBeInTheDocument();
  expect(screen.getByRole("columnheader", { name: "CBO" })).toHaveAttribute("aria-sort", "descending");
});

test("the chosen columns survive a remount, and Reset returns to the defaults", async () => {
  const user = userEvent.setup();
  const { unmount } = renderPage(extra);
  await pick(user, "CBO'");
  expect(headers()).toContain("CBO'");
  unmount();

  renderPage(extra);
  expect(headers()).toContain("CBO'");
  await user.click(screen.getByRole("button", { name: "Columns" }));
  await user.click(screen.getByRole("button", { name: "Reset to default" }));
  expect(headers()).toEqual(["Class", "CBO", "RFC", "LCOM", "WMC", "Ca", "Ce", "Instability"]);
});
