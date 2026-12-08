import { render, screen, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import "@testing-library/jest-dom";
import { afterEach, vi } from "vitest";
import { MemoryRouter } from "react-router-dom";
import { DataContext } from "../../context/DataContext.js";
import { RankingPage } from "../RankingPage.js";
import { makeAudit, makeBundle } from "../../lib/__tests__/fixtures.js";
import type { Bundle } from "../../types/bundle.js";
import type { RankingJson, RankingRow } from "../../types/contract.gen.js";

function renderPage(bundle: Bundle) {
  return render(
    <DataContext.Provider value={bundle}>
      <MemoryRouter>
        <RankingPage />
      </MemoryRouter>
    </DataContext.Provider>,
  );
}

/** Cell of a body row under the header with this text, so tests do not depend on column position. */
function cellUnder(row: HTMLElement, header: string) {
  const headers = within(screen.getByRole("table")).getAllByRole("columnheader");
  const idx = headers.findIndex((h) => h.textContent === header);
  return within(row).getAllByRole("cell")[idx]!;
}

function bodyRows() {
  return within(screen.getByRole("table")).getAllByRole("row").slice(1);
}

/** The class short names shown in the Client column, in display order. */
function clientNames() {
  return bodyRows().map((r) => within(r).getAllByRole("link")[0]!.textContent);
}

test("says so when ranking.json was not provided", () => {
  renderPage(makeBundle());
  expect(screen.getByText("ranking.json was not provided")).toBeInTheDocument();
  expect(screen.queryByRole("table")).not.toBeInTheDocument();
});

test("shows the refusal rule and only the candidates that have a reason", () => {
  const audit = makeAudit({
    calibrationCard: {
      ...makeAudit().calibrationCard,
      status: "REFUSED",
      rule: "No candidate beat the size control on the holdout.",
      candidates: [
        { name: "sloc", auc: 0.5, direction: 1, verdict: "SIZE_CONFOUNDED", n: 10, used: false, reason: "size confounded" },
        { name: "icp", auc: 0.7, direction: 1, verdict: "PREDICTIVE", n: 10, used: false, reason: null },
      ],
    },
  });
  renderPage(makeBundle({
    audit,
    ranking: { status: "REFUSED", usedMetrics: [], clientLevelMetrics: [], rankLabels: { pooledRank: "", withinClientRank: "" }, rows: [] },
  }));
  expect(screen.getByRole("heading", { name: "Ranking refused" })).toBeInTheDocument();
  expect(screen.getByText("Refused")).toBeInTheDocument();
  expect(screen.getByText("No candidate beat the size control on the holdout.")).toBeInTheDocument();
  expect(screen.getByText(/size confounded/)).toBeInTheDocument();
  expect(screen.getAllByRole("listitem")).toHaveLength(1);
  expect(screen.queryByRole("table")).not.toBeInTheDocument();
});

const ranking: RankingJson = {
  status: "RANKED",
  usedMetrics: ["icp", "cocc"],
  clientLevelMetrics: ["clientPairs"],
  rankLabels: {
    pooledRank: "Position among all (client, server) pairs, by score.",
    withinClientRank: "Position among one client's pairs, by score.",
  },
  rows: [
    { client: "com.example.pkgA.Foo", server: "com.example.pkgB.Bar", score: 0.42168, pooledRank: 2, withinClientRank: 1, clientPairs: 2, metrics: {} },
    { client: "com.example.pkgC.Baz", server: "com.example.pkgD.Qux", score: null, pooledRank: 1, withinClientRank: 1, clientPairs: 1, metrics: {} },
    { client: "com.example.pkgE.Zed", server: "com.example.pkgF.Yak", score: 0.1, pooledRank: 3, withinClientRank: 2, clientPairs: 2, metrics: {} },
  ],
};

/** n rows with distinct clients, scores descending, pooled ranks 1..n. */
function manyRows(n: number): RankingRow[] {
  return Array.from({ length: n }, (_, i) => ({
    client: `com.example.pkgX.Client${String(i).padStart(2, "0")}`,
    server: `com.example.pkgY.Server${i}`,
    score: (n - i) / 100,
    pooledRank: i + 1,
    withinClientRank: 1,
    clientPairs: 1,
    metrics: {},
  }));
}

test("shows the calibrated tag and rank labels, lists rows in rank order", () => {
  renderPage(makeBundle({ ranking }));
  expect(screen.getByText("Calibrated")).toBeInTheDocument();
  expect(screen.getByText(/Used metrics: icp, cocc/)).toBeInTheDocument();
  const rank = screen.getByRole("columnheader", { name: "Rank" });
  expect(rank).toHaveAttribute("title", "Position among all (client, server) pairs, by score.");
  expect(rank).toHaveAttribute("aria-sort", "ascending");
  const withinHeader = screen.getByRole("columnheader", { name: "Within-client rank" });
  expect(withinHeader).toHaveAttribute("title", "Position among one client's pairs, by score.");
  expect(screen.getByText("Position among all (client, server) pairs, by score.").tagName).toBe("DD");
  expect(screen.getByText("Pooled rank").tagName).toBe("DT");

  expect(clientNames()).toEqual(["Baz", "Foo", "Zed"]);
  expect(within(bodyRows()[0]!).getAllByRole("link")[0]).toHaveAttribute("title", "com.example.pkgC.Baz");
  expect(within(bodyRows()[0]!).getAllByRole("cell")[3]).toHaveTextContent("—");
  expect(within(bodyRows()[1]!).getAllByRole("cell")[3]).toHaveTextContent("0.422");
});

test("the text filter narrows rows by client or server", async () => {
  const user = userEvent.setup();
  renderPage(makeBundle({ ranking }));
  await user.type(screen.getByLabelText("Filter by client or server"), "pkgf");
  expect(bodyRows()).toHaveLength(1);
  expect(within(bodyRows()[0]!).getAllByRole("link")[0]).toHaveAttribute("title", "com.example.pkgE.Zed");
  expect(within(bodyRows()[0]!).getAllByRole("link")[0]).toHaveTextContent("Zed");
});

test("min score keeps rows at or above the value and counts a null score as 0", async () => {
  const user = userEvent.setup();
  renderPage(makeBundle({ ranking }));
  await user.type(screen.getByLabelText("Min score"), "0.2");
  expect(clientNames()).toEqual(["Foo"]);
  expect(screen.getByText("1 of 3 pairs")).toBeInTheDocument();
  await user.clear(screen.getByLabelText("Min score"));
  expect(clientNames()).toEqual(["Baz", "Foo", "Zed"]);
});

test("package filter keeps rows that touch the chosen package as client or server", async () => {
  const user = userEvent.setup();
  renderPage(makeBundle({ ranking }));
  const select = screen.getByLabelText("Package");
  expect(within(select).getAllByRole("option").map((o) => o.textContent)).toEqual([
    "All packages",
    "com.example.pkgA",
    "com.example.pkgB",
    "com.example.pkgC",
    "com.example.pkgD",
    "com.example.pkgE",
    "com.example.pkgF",
  ]);
  await user.selectOptions(select, "com.example.pkgD");
  expect(clientNames()).toEqual(["Baz"]);
});

test("clicking a sortable header sorts and sets aria-sort; a second click reverses", async () => {
  const user = userEvent.setup();
  renderPage(makeBundle({ ranking }));
  const score = screen.getByRole("columnheader", { name: "Score" });
  await user.click(within(score).getByRole("button"));
  expect(score).toHaveAttribute("aria-sort", "ascending");
  expect(screen.getByRole("columnheader", { name: "Rank" })).toHaveAttribute("aria-sort", "none");
  expect(clientNames()).toEqual(["Baz", "Zed", "Foo"]);

  await user.click(within(score).getByRole("button"));
  expect(score).toHaveAttribute("aria-sort", "descending");
  expect(clientNames()).toEqual(["Foo", "Zed", "Baz"]);

  await user.click(within(screen.getByRole("columnheader", { name: "Client" })).getByRole("button"));
  expect(clientNames()).toEqual(["Baz", "Foo", "Zed"]);
});

test("paginates 15 rows at a time and resets to page 1 when a filter changes", async () => {
  const user = userEvent.setup();
  renderPage(makeBundle({ ranking: { ...ranking, rows: manyRows(20) } }));
  expect(bodyRows()).toHaveLength(15);
  expect(screen.getByText("Showing 1-15 of 20")).toBeInTheDocument();
  const previous = screen.getByRole("button", { name: "Previous" });
  const next = screen.getByRole("button", { name: "Next" });
  expect(previous).toBeDisabled();

  await user.click(next);
  expect(bodyRows()).toHaveLength(5);
  expect(screen.getByText("Showing 16-20 of 20")).toBeInTheDocument();
  expect(next).toBeDisabled();

  await user.click(previous);
  expect(screen.getByText("Showing 1-15 of 20")).toBeInTheDocument();

  await user.click(next);
  await user.type(screen.getByLabelText("Filter by client or server"), "example");
  expect(screen.getByText("Showing 1-15 of 20")).toBeInTheDocument();
});

test("shows a no-match row when the filters hide every pair", async () => {
  const user = userEvent.setup();
  renderPage(makeBundle({ ranking }));
  await user.type(screen.getByLabelText("Filter by client or server"), "zzz");
  expect(screen.getByText("No pairs match these filters.")).toBeInTheDocument();
  expect(screen.getByText("Showing 0-0 of 0")).toBeInTheDocument();
  expect(screen.getByRole("button", { name: "Export CSV" })).toBeDisabled();
});

test("Export CSV downloads the filtered and sorted rows as a CSV blob", async () => {
  const user = userEvent.setup();
  // jsdom has no object URLs, so the export is observed through the blob it creates.
  const createObjectURL = vi.fn((_blob: Blob) => "blob:ranking");
  URL.createObjectURL = createObjectURL;
  URL.revokeObjectURL = vi.fn();
  const anchorClick = vi.spyOn(HTMLAnchorElement.prototype, "click").mockImplementation(() => {});
  try {
    renderPage(makeBundle({ ranking }));
    await user.type(screen.getByLabelText("Min score"), "0.05");
    await user.click(screen.getByRole("button", { name: "Export CSV" }));
    expect(createObjectURL).toHaveBeenCalledTimes(1);
    const blob = createObjectURL.mock.calls[0]![0];
    expect(blob.type).toBe("text/csv;charset=utf-8");
    // Only the filtered rows (Baz, null score, is dropped), in pooled-rank order.
    expect(await blob.text()).toBe(
      "client,server,score,pooledRank\r\n" +
        "com.example.pkgA.Foo,com.example.pkgB.Bar,0.42168,2\r\n" +
        "com.example.pkgE.Zed,com.example.pkgF.Yak,0.1,3\r\n",
    );
    expect(anchorClick).toHaveBeenCalledTimes(1);
    expect(anchorClick.mock.contexts[0]).toHaveProperty("download", "ranking.csv");
  } finally {
    anchorClick.mockRestore();
    Reflect.deleteProperty(URL, "createObjectURL");
    Reflect.deleteProperty(URL, "revokeObjectURL");
  }
});

afterEach(() => localStorage.clear());

test("metric columns are off by default, and the Columns picker shows them with formatted cells", async () => {
  const user = userEvent.setup();
  const withMetrics: RankingJson = {
    ...ranking,
    usedMetrics: ["cocc"],
    rows: [
      { ...ranking.rows[0]!, metrics: { cocc: { raw: 3, percentile: 0.25 } } },
      { ...ranking.rows[1]!, metrics: { cocc: { raw: 0.123456, percentile: null } } },
      ranking.rows[2]!,
    ],
  };
  renderPage(makeBundle({ ranking: withMetrics }));
  expect(screen.queryByRole("columnheader", { name: "cocc (raw)" })).not.toBeInTheDocument();

  await user.click(screen.getByRole("button", { name: "Columns" }));
  await user.click(screen.getByRole("checkbox", { name: "cocc (raw)" }));
  await user.click(screen.getByRole("checkbox", { name: "cocc (percentile)" }));

  const raw = screen.getByRole("columnheader", { name: "cocc (raw)" });
  expect(raw).not.toHaveAttribute("aria-sort");
  expect(raw).toHaveClass("num");
  expect(cellUnder(bodyRows()[1]!, "cocc (raw)")).toHaveTextContent(/^3$/);
  expect(cellUnder(bodyRows()[1]!, "cocc (percentile)")).toHaveTextContent(/^0\.250$/);
  expect(cellUnder(bodyRows()[0]!, "cocc (raw)")).toHaveTextContent(/^0\.1235$/);
  expect(cellUnder(bodyRows()[0]!, "cocc (percentile)")).toHaveTextContent(/^—$/);
  expect(JSON.parse(localStorage.getItem("chc.columns.ranking")!)).toEqual([
    "rank", "score", "withinClientRank", "clientPairs", "metric:cocc:raw", "metric:cocc:percentile",
  ]);
});

test("the empty-row message spans the visible column count, not a fixed one", async () => {
  const user = userEvent.setup();
  renderPage(makeBundle({ ranking }));
  await user.click(screen.getByRole("button", { name: "Columns" }));
  await user.click(screen.getByRole("checkbox", { name: "Client pairs" }));
  await user.type(screen.getByLabelText("Filter by client or server"), "nomatch");
  expect(screen.getByText("No pairs match these filters.")).toHaveAttribute("colspan", "5");
});

test("Client and Server are never offered in the picker and stay visible", async () => {
  const user = userEvent.setup();
  renderPage(makeBundle({ ranking }));
  await user.click(screen.getByRole("button", { name: "Columns" }));
  expect(screen.queryByRole("checkbox", { name: "Client" })).not.toBeInTheDocument();
  expect(screen.queryByRole("checkbox", { name: "Server" })).not.toBeInTheDocument();
  expect(screen.getByRole("columnheader", { name: "Client" })).toBeInTheDocument();
  expect(screen.getByRole("columnheader", { name: "Server" })).toBeInTheDocument();
});

test("sorting by a column that is then hidden falls back to rank order", async () => {
  const user = userEvent.setup();
  renderPage(makeBundle({ ranking }));
  await user.click(screen.getByRole("button", { name: "Score" }));
  expect(clientNames()).toEqual(["Baz", "Zed", "Foo"]);
  await user.click(screen.getByRole("button", { name: "Columns" }));
  await user.click(screen.getByRole("checkbox", { name: "Score" }));
  expect(screen.queryByRole("columnheader", { name: "Score" })).not.toBeInTheDocument();
  expect(clientNames()).toEqual(["Baz", "Foo", "Zed"]);
});
