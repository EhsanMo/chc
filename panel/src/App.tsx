import { useState, type ReactNode } from "react";
import { BrowserRouter, Navigate, Route, Routes } from "react-router-dom";
import { PackagesPage } from "./pages/PackagesPage.js";
import { PackageDetail } from "./pages/PackageDetail.js";
import { ClassDetail } from "./pages/ClassDetail.js";
import { PairDetail } from "./pages/PairDetail.js";
import { Overview } from "./pages/Overview.js";
import ScorecardPage from "./pages/ScorecardPage.js";
import CoCCPage from "./pages/CoCCPage.js";
import ClassMetricsPage from "./pages/ClassMetricsPage.js";
import PatternsPage from "./pages/PatternsPage.js";
import { HotspotsPage } from "./pages/HotspotsPage.js";
import { GraphPage } from "./pages/GraphPage.js";
import { RankingPage } from "./pages/RankingPage.js";
import AdvicePage from "./pages/AdvicePage.js";
import { ClientProfilesPage } from "./pages/ClientProfilesPage.js";
import { HomePage } from "./pages/HomePage.js";
import { useData } from "./context/DataContext.js";
import { LocalLayout, RunLayout } from "./components/RunLayout.js";
import type { Bundle } from "./types/bundle.js";

/** Overview takes its bundle as a prop; the route gets it from the run or local layout. */
function OverviewPage() {
  const bundle = useData();
  return bundle === null ? null : <Overview bundle={bundle} />;
}

/** Pages shared by the run and local trees; paths are relative to the layout's route. */
function sectionRoutes(): ReactNode {
  return [
    <Route key="index" index element={<OverviewPage />} />,
    <Route key="hotspots" path="hotspots" element={<HotspotsPage />} />,
    <Route key="hotspots-patterns" path="hotspots/patterns" element={<PatternsPage />} />,
    <Route key="graph" path="graph" element={<GraphPage />} />,
    <Route key="ranking" path="ranking" element={<RankingPage />} />,
    <Route key="advice" path="advice" element={<AdvicePage />} />,
    <Route key="packages" path="packages" element={<PackagesPage />} />,
    <Route key="package" path="packages/:packageName" element={<PackageDetail />} />,
    <Route key="class" path="packages/:packageName/classes/:className" element={<ClassDetail />} />,
    <Route key="pair" path="packages/:packageName/classes/:className/pairs/:serverFqn" element={<PairDetail />} />,
    <Route key="class-metrics" path="class-metrics" element={<ClassMetricsPage />} />,
    <Route key="clients" path="clients" element={<ClientProfilesPage />} />,
    <Route key="cocc" path="cocc" element={<CoCCPage />} />,
    <Route key="scorecard" path="scorecard" element={<ScorecardPage />} />,
  ];
}

function App() {
  // Files loaded on the home page; /local shows them until the page is reloaded.
  const [localBundle, setLocalBundle] = useState<Bundle | null>(null);

  return (
    <BrowserRouter>
      <Routes>
        <Route path="/" element={<HomePage onLocalLoad={setLocalBundle} />} />
        <Route path="/runs/:jobId" element={<RunLayout />}>
          {sectionRoutes()}
        </Route>
        <Route path="/local" element={<LocalLayout bundle={localBundle} />}>
          {sectionRoutes()}
        </Route>
        <Route path="*" element={<Navigate to="/" replace />} />
      </Routes>
    </BrowserRouter>
  );
}

export default App;
