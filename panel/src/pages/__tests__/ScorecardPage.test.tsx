import { render, screen, within } from "@testing-library/react";
import "@testing-library/jest-dom";
import { MemoryRouter } from "react-router-dom";
import { DataContext } from "../../context/DataContext.js";
import ScorecardPage from "../ScorecardPage.js";
import { makeAudit, makeBundle } from "../../lib/__tests__/fixtures.js";
import type { CalibrationCard, ScorecardEntry } from "../../types/contract.gen.js";

const entry = (over: Partial<ScorecardEntry> & Pick<ScorecardEntry, "name" | "verdict">): ScorecardEntry => ({
  rho: 0.41, auc: 0.74, direction: 1, aucGivenSloc: 0.69, precisionAtThreshold: null, recallAtThreshold: null,
  deltaStability: null, n: 412, ...over,
});

const scorecard = [
  entry({ name: "Uses", verdict: "PREDICTIVE" }),
  entry({ name: "CoCC", verdict: "NO_SIGNAL", auc: 0.55, direction: -1, rho: null }),
];
const holdout = [entry({ name: "Uses", verdict: "SIZE_CONFOUNDED", auc: 0.6 })];

function renderPage(overrides: Parameters<typeof makeAudit>[0] = {}) {
  return render(
    <DataContext.Provider value={makeBundle({ audit: makeAudit(overrides) })}>
      <MemoryRouter>
        <ScorecardPage />
      </MemoryRouter>
    </DataContext.Provider>,
  );
}

test("shows the in-sample scorecard with verdict tags, word and colour", () => {
  renderPage({ scorecard, scorecardHoldout: holdout });
  const section = screen.getByRole("region", { name: "Predictor scorecard" });
  const predictive = within(section).getByText("PREDICTIVE");
  expect(predictive).toHaveClass("tag", "ok");
  expect(within(section).getByText("NO_SIGNAL")).toHaveClass("tag", "low");
  expect(within(section).getByText("0.740")).toBeInTheDocument();
  expect(within(section).getByText("—")).toBeInTheDocument(); // CoCC rho is null
  expect(within(section).getByText("↓ lower")).toBeInTheDocument();
  expect(within(section).getByText("The AUC bar starts at 0.50, which is chance.")).toBeInTheDocument();
});

test("shows the temporal holdout as its own table", () => {
  renderPage({ scorecard, scorecardHoldout: holdout });
  const section = screen.getByRole("region", { name: "Temporal holdout" });
  expect(within(section).getByText("SIZE_CONFOUNDED")).toHaveClass("tag", "med");
  expect(within(section).getByText("0.600")).toBeInTheDocument();
  expect(within(section).queryByText("NO_SIGNAL")).not.toBeInTheDocument();
});

test("renders the calibration card as a bordered notice", () => {
  const card: CalibrationCard = {
    candidates: [{ name: "cocc", auc: 0.761, direction: 1, verdict: "PREDICTIVE", n: 161, used: true, reason: null }],
    controls: [],
    status: "RANKED",
    rule: "rule",
    label: "label",
    holdout: { cut: 0.7, cutTime: null, trainTransactions: 700, testTransactions: 300 },
  };
  renderPage({ calibrationCard: card, scorecard });
  const notice = screen.getByRole("region", { name: "Calibration card" });
  expect(notice).toHaveClass("mt-notice");
  expect(within(notice).getByText("RANKED")).toHaveClass("tag", "ok");
});

test("says when a scorecard, a holdout or a calibration card is missing", () => {
  renderPage({ scorecard: [], scorecardHoldout: [], calibrationCard: undefined as unknown as CalibrationCard });
  expect(screen.getByText(/has no calibration card/)).toBeInTheDocument();
  expect(screen.getByText("No predictor scorecard in this audit.json.")).toBeInTheDocument();
  expect(screen.getByText("No temporal-holdout scorecard in this audit.json.")).toBeInTheDocument();
});
