import { useEffect, useRef, useState } from "react";
import { loadRunSummary, type RunSummary } from "../services/api.js";

/** Summaries of the DONE runs in `ids`, loaded once each. A failed load is recorded as null. */
export function useSummaries(ids: string[]): ReadonlyMap<string, RunSummary | null> {
  const [loaded, setLoaded] = useState<ReadonlyMap<string, RunSummary | null>>(() => new Map());
  const requested = useRef(new Set<string>());
  const mounted = useRef(false);

  useEffect(() => {
    mounted.current = true;
    return () => {
      mounted.current = false;
    };
  }, []);

  useEffect(() => {
    for (const id of ids) {
      if (requested.current.has(id)) continue;
      requested.current.add(id);
      loadRunSummary(id).then(
        (summary) => {
          if (mounted.current) setLoaded((prev) => new Map(prev).set(id, summary));
        },
        () => {
          if (mounted.current) setLoaded((prev) => new Map(prev).set(id, null));
        },
      );
    }
  }, [ids]);

  return loaded;
}
