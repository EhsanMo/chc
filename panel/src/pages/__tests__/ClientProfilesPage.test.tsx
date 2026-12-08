import { render, screen, within } from "@testing-library/react";
import "@testing-library/jest-dom";
import userEvent from "@testing-library/user-event";
import { MemoryRouter } from "react-router-dom";
import { DataContext } from "../../context/DataContext.js";
import { ClientProfilesPage } from "../ClientProfilesPage.js";
import { makeAudit, makeBundle } from "../../lib/__tests__/fixtures.js";
import type { IdcRow, SgcProfile } from "../../types/contract.gen.js";

beforeEach(() => localStorage.clear());
afterEach(() => localStorage.clear());

const A = "com.example.pkgA.Alpha";
const B = "com.example.pkgA.Beta";
const C = "com.example.pkgB.Gamma";

const idcRow = (clientFqn: string, outDegree: number, idc: number | null, idcNet: number | null): IdcRow => ({
  clientFqn, outDegree, idc, idcUnweighted: null, idcShield: null, idcCounterfactual: null,
  idcDecoupling: null, idcAbsorbed: null, idcUsage: null, idcNet,
});

const sgcRow = (clientFqn: string, outDegree: number, counts: SgcProfile["counts"], maxGradeLetter: string): SgcProfile => ({
  clientFqn, outDegree, counts, meanGrade: 2.5, unstableShare: 0.5, severeShare: 0, maxGrade: 3, maxGradeLetter,
});

function renderPage() {
  const bundle = makeBundle({
    audit: makeAudit({
      // Deliberately out of order: the page must sort by clientFqn.
      idc: [idcRow(B, 2, 0.9, null), idcRow(A, 3, 0.5, 0.25)],
      sgc: [sgcRow(C, 1, [0, 0, 0, 0, 1], "E"), sgcRow(A, 3, [1, 0, 2, 0, 0], "C")],
    }),
  });
  return render(
    <DataContext.Provider value={bundle}>
      <MemoryRouter>
        <ClientProfilesPage />
      </MemoryRouter>
    </DataContext.Provider>,
  );
}

test("joins idc and sgc on client, alphabetically, and shows a dash for a missing side", () => {
  renderPage();
  const rows = within(screen.getByRole("table")).getAllByRole("row").slice(1);
  expect(rows.map((r) => within(r).getAllByRole("cell")[0]!.textContent)).toEqual([A, B, C]);

  const alpha = within(rows[0]!).getAllByRole("cell");
  expect(alpha[1]).toHaveTextContent("3");
  expect(alpha[2]).toHaveTextContent("0.500");
  expect(alpha[9]).toHaveTextContent("0.250");
  expect(alpha[10]).toHaveTextContent("1/0/2/0/0");
  expect(alpha[14]).toHaveTextContent("C");

  const beta = within(rows[1]!).getAllByRole("cell");
  expect(beta[2]).toHaveTextContent("0.900");
  expect(beta[9]).toHaveTextContent("—");
  expect(beta[10]).toHaveTextContent("—");
  expect(beta[14]).toHaveTextContent("—");

  const gamma = within(rows[2]!).getAllByRole("cell");
  expect(gamma[1]).toHaveTextContent("1");
  expect(gamma[2]).toHaveTextContent("—");
  expect(gamma[10]).toHaveTextContent("0/0/0/0/1");
});

test("shows every IDC field in its own column, in the order of the audit fields", () => {
  const full: IdcRow = {
    clientFqn: A, outDegree: 4, idc: 0.1, idcUnweighted: 0.2, idcShield: 0.3, idcCounterfactual: 0.4,
    idcDecoupling: 0.5, idcAbsorbed: 0.6, idcUsage: 0.7, idcNet: 0.8,
  };
  render(
    <DataContext.Provider value={makeBundle({ audit: makeAudit({ idc: [full] }) })}>
      <MemoryRouter>
        <ClientProfilesPage />
      </MemoryRouter>
    </DataContext.Provider>,
  );
  const headers = within(screen.getByRole("table")).getAllByRole("columnheader").map((h) => h.textContent);
  expect(headers.slice(0, 10)).toEqual([
    "Client", "Out-degree", "idc", "idcUnweighted", "idcShield", "idcCounterfactual",
    "idcDecoupling", "idcAbsorbed", "idcUsage", "idcNet",
  ]);
  const cells = within(within(screen.getByRole("table")).getAllByRole("row")[1]!).getAllByRole("cell").map((c) => c.textContent);
  expect(cells.slice(1, 10)).toEqual(["4", "0.100", "0.200", "0.300", "0.400", "0.500", "0.600", "0.700", "0.800"]);
  expect(screen.getByRole("columnheader", { name: "idcShield" })).toHaveAttribute("title", "Extra exposure if abstractions were replaced by concrete subtypes");
});

test("shows the not-ranked note and has no rank column", () => {
  renderPage();
  expect(screen.getByText("Profiles describe a client's coupling; they are not ranked and not a score.")).toBeInTheDocument();
  expect(screen.queryByRole("columnheader", { name: /rank/i })).not.toBeInTheDocument();
});

test("pages 20 clients at a time and filters back to page one", async () => {
  const user = userEvent.setup();
  const many = Array.from({ length: 21 }, (_, i) => idcRow(`com.example.pkg.Client${String(i).padStart(2, "0")}`, 1, 0.1, null));
  render(
    <DataContext.Provider value={makeBundle({ audit: makeAudit({ idc: many }) })}>
      <MemoryRouter>
        <ClientProfilesPage />
      </MemoryRouter>
    </DataContext.Provider>,
  );
  expect(screen.getByText("Showing 1-20 of 21")).toBeInTheDocument();
  await user.click(screen.getByRole("button", { name: "Next" }));
  expect(screen.getByText("Showing 21-21 of 21")).toBeInTheDocument();
  expect(within(screen.getByRole("table")).getAllByRole("row")).toHaveLength(2);

  await user.click(screen.getByRole("button", { name: "Previous" }));
  await user.type(screen.getByRole("textbox", { name: "Filter by client" }), "Client1");
  expect(screen.getByText("Showing 1-10 of 10")).toBeInTheDocument();
});

test("a column hidden from the picker stays hidden after a remount, and Reset brings it back", async () => {
  const user = userEvent.setup();
  const { unmount } = renderPage();
  await user.click(screen.getByRole("button", { name: "Columns" }));
  expect(screen.getByRole("button", { name: "Reset to default" })).toBeDisabled();
  await user.click(screen.getByRole("checkbox", { name: "idcNet" }));
  expect(screen.queryByRole("columnheader", { name: "idcNet" })).not.toBeInTheDocument();
  unmount();

  renderPage();
  expect(screen.queryByRole("columnheader", { name: "idcNet" })).not.toBeInTheDocument();
  await user.click(screen.getByRole("button", { name: "Columns" }));
  await user.click(screen.getByRole("checkbox", { name: "idcNet" }));
  expect(screen.getByRole("columnheader", { name: "idcNet" })).toBeInTheDocument();
  expect(screen.getByRole("cell", { name: "0.250" })).toBeInTheDocument();
  await user.click(screen.getByRole("button", { name: "Reset to default" }));
  expect(screen.getByRole("button", { name: "Reset to default" })).toBeDisabled();
});
