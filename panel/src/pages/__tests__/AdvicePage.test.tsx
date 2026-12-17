import { render, screen, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import "@testing-library/jest-dom";
import { MemoryRouter } from "react-router-dom";
import { DataContext } from "../../context/DataContext.js";
import AdvicePage from "../AdvicePage.js";
import { makeAdvice, makeAdviceCard, makeBundle } from "../../lib/__tests__/fixtures.js";

function renderPage(advice: ReturnType<typeof makeAdvice> | null) {
  return render(
    <DataContext.Provider value={makeBundle({ advice })}>
      <MemoryRouter>
        <AdvicePage />
      </MemoryRouter>
    </DataContext.Provider>,
  );
}

const cardItems = () => screen.queryAllByRole("listitem").filter((li) => li.classList.contains("adv-card"));

test("says there is no advice when the run has none", () => {
  renderPage(null);
  expect(screen.getByRole("status")).toHaveTextContent("No advice for this run.");
  expect(screen.getByText(/This run has no advice\.json\. For local files, add the advice\.json written by/)).toBeInTheDocument();
  expect(screen.queryByRole("button", { name: /show all/i })).not.toBeInTheDocument();
});

test("renders cards in order with the move text, evidence and a link to the class detail", () => {
  const first = makeAdviceCard({
    entity: "com.example.pkgA.Foo",
    diagnoses: [
      { code: "GOD_CLASS", move: "Split the class along its responsibilities" },
      { code: "WIDE_API", move: "Interface segregation" },
    ],
    hotspotFlags: ["CLIQUE"],
  });
  const second = makeAdviceCard({
    entity: "com.example.pkgB.Bar",
    diagnoses: [{ code: "WIDE_API", move: "Interface segregation" }],
    confidence: "low",
    evidence: {
      cbo: null, rfc: null, lcom: null, wmc: null, ca: null, ce: null, publicApiSurface: null,
      vHat: null, idcNet: null, outDegree: null, percentiles: {},
    },
  });
  renderPage(makeAdvice({ cards: [first, second] }));

  const items = cardItems();
  expect(items).toHaveLength(2);
  expect(within(items[0]!).getByText("1")).toHaveClass("adv-rank");
  expect(within(items[1]!).getByText("2")).toHaveClass("adv-rank");
  expect(within(items[0]!).getByRole("link", { name: "Foo" })).toHaveAttribute(
    "href",
    "/packages/com.example.pkgA/classes/com.example.pkgA.Foo",
  );
  expect(within(items[0]!).getByText("com.example.pkgA")).toBeInTheDocument();
  expect(within(items[0]!).getByText("GOD_CLASS")).toHaveClass("tag", "run");
  expect(within(items[0]!).getByText("Split the class along its responsibilities")).toBeInTheDocument();
  expect(within(items[0]!).getByText("CLIQUE")).toHaveClass("tag", "low");
  expect(within(items[0]!).getByText("high")).toHaveClass("tag", "ok");
  expect(within(items[0]!).getByText("strength 0.97 × volatility 0.25 × distance 1.00 = 0.249")).toBeInTheDocument();
  // Only non-null evidence, integers without decimals, vHat with two decimals, percentile x100.
  const evidence = within(items[0]!).getByRole("list", { name: "Evidence" });
  expect(within(evidence).getByText("lcom 970 (p100)")).toBeInTheDocument();
  expect(within(evidence).getByText("cbo 12 (p80)")).toBeInTheDocument();
  expect(within(evidence).getByText("vHat 0.51")).toBeInTheDocument();
  expect(within(evidence).getByText("idcNet 0.25")).toBeInTheDocument();
  expect(within(items[1]!).queryByRole("list", { name: "Evidence" })).not.toBeInTheDocument();
  expect(within(items[1]!).getByText("low")).toHaveClass("tag", "low");
});

test("diagnosis filter hides cards without that code and shows the count per code", async () => {
  const user = userEvent.setup();
  renderPage(
    makeAdvice({
      cards: [
        makeAdviceCard({ entity: "com.example.pkgA.Foo", diagnoses: [{ code: "GOD_CLASS", move: "Split Foo" }] }),
        makeAdviceCard({ entity: "com.example.pkgA.Bar", diagnoses: [{ code: "WIDE_API", move: "Narrow Bar" }] }),
      ],
    }),
  );
  const godButton = screen.getByRole("button", { name: /GOD_CLASS/ });
  expect(godButton).toHaveAttribute("aria-pressed", "false");
  expect(screen.getByRole("button", { name: /WIDE_API/ })).toHaveTextContent("1");

  await user.click(godButton);
  expect(godButton).toHaveAttribute("aria-pressed", "true");
  expect(screen.getByText("Split Foo")).toBeInTheDocument();
  expect(screen.queryByText("Narrow Bar")).not.toBeInTheDocument();
  expect(cardItems()).toHaveLength(1);

  await user.click(godButton);
  expect(cardItems()).toHaveLength(2);
});

test("confidence filter keeps only the chosen levels", async () => {
  const user = userEvent.setup();
  renderPage(
    makeAdvice({
      cards: [
        makeAdviceCard({ entity: "com.example.pkgA.High", confidence: "high" }),
        makeAdviceCard({ entity: "com.example.pkgA.Medium", confidence: "medium" }),
        makeAdviceCard({ entity: "com.example.pkgA.Low", confidence: "low" }),
      ],
    }),
  );
  const select = screen.getByRole("combobox", { name: "Confidence" });
  await user.selectOptions(select, "high");
  expect(screen.getAllByRole("link").map((a) => a.textContent)).toEqual(["High"]);

  await user.selectOptions(select, "medium+");
  expect(screen.getAllByRole("link").map((a) => a.textContent)).toEqual(["High", "Medium"]);

  await user.selectOptions(select, "all");
  expect(cardItems()).toHaveLength(3);
});

test("shows the first 25 cards and a Show all button when there are more", async () => {
  const user = userEvent.setup();
  const cards = Array.from({ length: 30 }, (_, i) => makeAdviceCard({ entity: `com.example.pkgA.C${i}` }));
  renderPage(makeAdvice({ cards }));
  expect(cardItems()).toHaveLength(25);
  expect(screen.getByText("Showing 25 of 30")).toBeInTheDocument();

  await user.click(screen.getByRole("button", { name: "Show all 30" }));
  expect(cardItems()).toHaveLength(30);
  expect(screen.queryByRole("button", { name: /show all/i })).not.toBeInTheDocument();
});

test("a package card links to the package page and shows the full package name", () => {
  renderPage(
    makeAdvice({
      cards: [
        makeAdviceCard({
          entity: "com.example.util",
          kind: "package",
          diagnoses: [{ code: "PACKAGE_CYCLE", move: "Break the cycle" }],
          confidence: "low",
          evidence: {
            cbo: null, rfc: null, lcom: null, wmc: null, ca: null, ce: null, publicApiSurface: null,
            vHat: null, idcNet: null, outDegree: null, percentiles: {},
          },
        }),
      ],
    }),
  );
  const link = screen.getByRole("link", { name: "com.example.util" });
  expect(link).toHaveAttribute("href", "/packages/com.example.util");
  expect(cardItems()[0]!.querySelector(".adv-pkg")).toBeNull();
});

test("says there is no advice, not a filter miss, when the run has zero cards", () => {
  renderPage(makeAdvice({ cards: [] }));
  expect(screen.getByText("No refactoring advice for this run.")).toBeInTheDocument();
  expect(screen.queryByText(/No cards match/)).not.toBeInTheDocument();
});

test("the page header counts cards and predicted metrics", () => {
  renderPage(makeAdvice({ predictiveMetrics: ["cbo", "lcom", "wmc"], cards: [makeAdviceCard()] }));
  expect(screen.getByRole("heading", { level: 1, name: "Advice" })).toBeInTheDocument();
  expect(screen.getByText("1 card")).toBeInTheDocument();
  expect(screen.getByText("3 metrics predicted change in the temporal holdout")).toBeInTheDocument();
});
