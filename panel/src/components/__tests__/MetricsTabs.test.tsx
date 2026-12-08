import { render, screen, within } from "@testing-library/react";
import "@testing-library/jest-dom";
import { MemoryRouter } from "react-router-dom";
import { RunContext } from "../../context/RunContext.js";
import { MetricsTabs } from "../MetricsTabs.js";

function renderAt(path: string, base = "") {
  return render(
    <RunContext.Provider value={{ base, jobId: null, job: null, runs: [] }}>
      <MemoryRouter initialEntries={[path]}>
        <MetricsTabs />
      </MemoryRouter>
    </RunContext.Provider>,
  );
}

test("renders the Metrics head and four tabs", () => {
  renderAt("/class-metrics");
  expect(screen.getByRole("heading", { level: 1, name: "Metrics" })).toBeInTheDocument();
  const nav = screen.getByRole("navigation", { name: "Metrics views" });
  expect(within(nav).getAllByRole("link").map((a) => a.textContent)).toEqual(["Classes", "Clients", "CoCC", "Scorecard"]);
});

test("marks only the current tab with aria-current", () => {
  renderAt("/cocc");
  expect(screen.getByRole("link", { name: "CoCC" })).toHaveAttribute("aria-current", "page");
  expect(screen.getByRole("link", { name: "Classes" })).not.toHaveAttribute("aria-current");
  expect(screen.getByRole("link", { name: "Scorecard" })).not.toHaveAttribute("aria-current");
});

test("prefixes every tab with the run base", () => {
  renderAt("/runs/abc/scorecard", "/runs/abc");
  expect(screen.getByRole("link", { name: "Classes" })).toHaveAttribute("href", "/runs/abc/class-metrics");
  expect(screen.getByRole("link", { name: "Clients" })).toHaveAttribute("href", "/runs/abc/clients");
  expect(screen.getByRole("link", { name: "CoCC" })).toHaveAttribute("href", "/runs/abc/cocc");
  expect(screen.getByRole("link", { name: "Scorecard" })).toHaveAttribute("aria-current", "page");
});
