import { fireEvent, render, screen, within } from "@testing-library/react";
import { MemoryRouter } from "react-router-dom";
import "@testing-library/jest-dom";
import { DataContext } from "../../context/DataContext.js";
import { PackagesPage } from "../PackagesPage.js";
import { makeBundle, makeEdge } from "../../lib/__tests__/fixtures.js";

const bundle = makeBundle({
  graph: [
    makeEdge({ client: "com.example.pkgA.Foo", server: "com.example.pkgB.Bar", icp: 0.6 }),
    makeEdge({ client: "com.example.pkgA.Baz", server: "com.example.pkgC.Qux", uses: false, icp: 0.3 }),
    makeEdge({ client: "com.example.pkgD.Solo", server: "com.example.pkgB.Bar", icp: 0.9 }),
  ],
});

function renderPage(b = bundle) {
  return render(
    <DataContext.Provider value={b}>
      <MemoryRouter initialEntries={["/packages"]}>
        <PackagesPage />
      </MemoryRouter>
    </DataContext.Provider>,
  );
}

function rowNames(): string[] {
  return screen
    .getAllByRole("row")
    .slice(1)
    .map((r) => within(r).getAllByRole("cell")[0].textContent ?? "");
}

test("renders the package row with pair and use counts", () => {
  renderPage();
  const row = screen.getByRole("link", { name: "com.example.pkgA" }).closest("tr") as HTMLElement;
  const cells = within(row).getAllByRole("cell");
  expect(cells[1]).toHaveTextContent(/^2$/);
  expect(cells[2]).toHaveTextContent(/^1$/);
});

test("renders heading", () => {
  renderPage();
  expect(screen.getByRole("heading", { level: 1, name: "Packages" })).toBeInTheDocument();
});

test("sorts by pairs descending first, then flips the direction on a second click", () => {
  renderPage();
  expect(rowNames()).toEqual(["com.example.pkgA", "com.example.pkgD"]);
  const pairsHeader = screen.getByRole("columnheader", { name: /Pairs/ });
  expect(pairsHeader).toHaveAttribute("aria-sort", "descending");
  expect(screen.getByRole("columnheader", { name: /Package/ })).toHaveAttribute("aria-sort", "none");

  fireEvent.click(within(pairsHeader).getByRole("button"));
  expect(pairsHeader).toHaveAttribute("aria-sort", "ascending");
  expect(rowNames()).toEqual(["com.example.pkgD", "com.example.pkgA"]);
});

test("sorting by package name is ascending on the first click", () => {
  renderPage();
  const nameHeader = screen.getByRole("columnheader", { name: /Package/ });
  fireEvent.click(within(nameHeader).getByRole("button"));
  expect(nameHeader).toHaveAttribute("aria-sort", "ascending");
  expect(rowNames()).toEqual(["com.example.pkgA", "com.example.pkgD"]);
});

test("links each package to its detail page", () => {
  renderPage();
  expect(screen.getByRole("link", { name: "com.example.pkgA" })).toHaveAttribute(
    "href",
    "/packages/com.example.pkgA",
  );
});

test("shows an empty row when the run has no pairs", () => {
  renderPage(makeBundle({ graph: [] }));
  expect(screen.getByText("No package has a coupling pair in this run.")).toBeInTheDocument();
});
