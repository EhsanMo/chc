import { render, screen } from "@testing-library/react";
import { MemoryRouter, Routes, Route } from "react-router-dom";
import "@testing-library/jest-dom";
import { DataContext } from "../../context/DataContext.js";
import { PackageDetail } from "../PackageDetail.js";
import { makeBundle, makeEdge } from "../../lib/__tests__/fixtures.js";

const bundle = makeBundle({
  graph: [
    makeEdge({ client: "com.example.pkgA.Foo", server: "com.example.pkgB.Bar", icp: 0.6 }),
    makeEdge({ client: "com.example.pkgA.Baz", server: "com.example.pkgC.Qux", uses: false, icp: 0.3 }),
  ],
});

function renderPage(path = "/packages/com.example.pkgA", b = bundle) {
  return render(
    <DataContext.Provider value={b}>
      <MemoryRouter initialEntries={[path]}>
        <Routes>
          <Route path="/packages/:packageName" element={<PackageDetail />} />
        </Routes>
      </MemoryRouter>
    </DataContext.Provider>,
  );
}

function kpiValue(label: string): HTMLElement {
  return screen.getByText(label, { selector: ".ov-kpi-l" }).nextElementSibling as HTMLElement;
}

test("renders package name", () => {
  renderPage();
  expect(screen.getByRole("heading", { name: "com.example.pkgA" })).toBeInTheDocument();
});

test("renders class rows for the given package", () => {
  renderPage();
  expect(screen.getByText("com.example.pkgA.Foo")).toBeInTheDocument();
  expect(screen.getByText("com.example.pkgA.Baz")).toBeInTheDocument();
});

test("shows the class count and package totals in the KPI band", () => {
  renderPage();
  expect(kpiValue("Classes")).toHaveTextContent("2");
  expect(kpiValue("Pairs")).toHaveTextContent("2");
  expect(kpiValue("Uses")).toHaveTextContent("1");
  expect(kpiValue("Avg ICP")).toHaveTextContent("0.45");
});

test("links each class to its class detail page", () => {
  renderPage();
  expect(screen.getByRole("link", { name: "com.example.pkgA.Foo" })).toHaveAttribute(
    "href",
    "/packages/com.example.pkgA/classes/com.example.pkgA.Foo",
  );
});

test("breadcrumbs link back to Packages", () => {
  renderPage();
  expect(screen.getByRole("navigation", { name: "Breadcrumb" })).toBeInTheDocument();
  expect(screen.getByRole("link", { name: "Packages" })).toHaveAttribute("href", "/packages");
});

test("an unknown package shows a not-found panel with a link back", () => {
  renderPage("/packages/com.example.nope");
  expect(screen.getByRole("heading", { name: "Package not found" })).toBeInTheDocument();
  expect(screen.getByRole("link", { name: "← Back to Packages" })).toHaveAttribute("href", "/packages");
});
