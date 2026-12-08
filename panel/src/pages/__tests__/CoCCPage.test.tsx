import { render, screen, within } from "@testing-library/react";
import "@testing-library/jest-dom";
import userEvent from "@testing-library/user-event";
import { MemoryRouter } from "react-router-dom";
import { DataContext } from "../../context/DataContext.js";
import CoCCPage from "../CoCCPage.js";
import { makeAudit, makeBundle } from "../../lib/__tests__/fixtures.js";
import type { CoccPair } from "../../types/contract.gen.js";

const pairs: CoccPair[] = [
  { client: "com.example.a.Alpha", server: "com.example.b.Bravo", cocc: 0.2 },
  { client: "com.example.a.Charlie", server: "com.example.b.Delta", cocc: 0.9 },
  { client: "com.example.a.Echo", server: "com.example.b.Foxtrot", cocc: null },
];

function renderPage(coccPairs: CoccPair[]) {
  return render(
    <DataContext.Provider value={makeBundle({ audit: makeAudit({ coccPairs }) })}>
      <MemoryRouter>
        <CoCCPage />
      </MemoryRouter>
    </DataContext.Provider>,
  );
}

/** Client names in table order. */
function clients(): string[] {
  return within(screen.getByRole("table"))
    .getAllByRole("row")
    .slice(1)
    .map((r) => within(r).getAllByRole("cell")[0]!.textContent ?? "");
}

test("sorts by CoCC descending by default, with missing values last and shown as a dash", () => {
  renderPage(pairs);
  expect(clients()).toEqual(["com.example.a.Charlie", "com.example.a.Alpha", "com.example.a.Echo"]);
  expect(screen.getByText("0.9000")).toBeInTheDocument();
  expect(screen.getByText("—")).toBeInTheDocument();
  expect(screen.getByRole("columnheader", { name: "CoCC" })).toHaveAttribute("aria-sort", "descending");
});

test("a column header sorts and flips direction", async () => {
  const user = userEvent.setup();
  renderPage(pairs);
  await user.click(screen.getByRole("button", { name: "Client" }));
  expect(screen.getByRole("columnheader", { name: "Client" })).toHaveAttribute("aria-sort", "descending");
  expect(clients()).toEqual(["com.example.a.Echo", "com.example.a.Charlie", "com.example.a.Alpha"]);
  await user.click(screen.getByRole("button", { name: "Client" }));
  expect(clients()).toEqual(["com.example.a.Alpha", "com.example.a.Charlie", "com.example.a.Echo"]);
});

test("filters on client or server and returns to the first page", async () => {
  const user = userEvent.setup();
  renderPage(pairs);
  await user.type(screen.getByRole("textbox", { name: "Filter by class" }), "delta");
  expect(clients()).toEqual(["com.example.a.Charlie"]);
  expect(screen.getByText("Showing 1-1 of 1")).toBeInTheDocument();
});

test("says when there are no pairs, and when a filter matches nothing", async () => {
  const user = userEvent.setup();
  const { unmount } = renderPage([]);
  expect(screen.getByText("No CoCC pairs in this audit.json.")).toBeInTheDocument();
  unmount();

  renderPage(pairs);
  await user.type(screen.getByRole("textbox", { name: "Filter by class" }), "zzz");
  expect(screen.getByText("No pairs match this filter.")).toBeInTheDocument();
});
