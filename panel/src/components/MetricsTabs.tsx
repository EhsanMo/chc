import { NavLink } from "react-router-dom";
import { useRunLink } from "../context/RunContext.js";
import "../pages/hotspots.css";
import "../pages/metrics.css";

/** Page head and view tabs shared by the four Metrics screens. Tabs are run-scoped links; NavLink sets aria-current. */
export function MetricsTabs() {
  const link = useRunLink();
  const tab = ({ isActive }: { isActive: boolean }) => (isActive ? "on" : undefined);
  return (
    <div className="mt-head">
      <header className="pagehead">
        <div>
          <h1>Metrics</h1>
          <p>Raw measures behind the ranking.</p>
        </div>
      </header>
      <nav className="tabs" aria-label="Metrics views">
        <NavLink to={link("/class-metrics")} end className={tab}>
          Classes
        </NavLink>
        <NavLink to={link("/clients")} end className={tab}>
          Clients
        </NavLink>
        <NavLink to={link("/cocc")} end className={tab}>
          CoCC
        </NavLink>
        <NavLink to={link("/scorecard")} end className={tab}>
          Scorecard
        </NavLink>
      </nav>
    </div>
  );
}
