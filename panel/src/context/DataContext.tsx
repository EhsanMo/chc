import { createContext, useContext } from "react";
import type { Bundle } from "../types/bundle.js";

/** The loaded run, or null until a bundle is uploaded. */
export const DataContext = createContext<Bundle | null>(null);

export function useData(): Bundle | null {
  return useContext(DataContext);
}
