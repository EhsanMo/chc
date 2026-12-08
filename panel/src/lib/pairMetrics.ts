import type { GraphEdge } from "../types/contract.gen.js";

/** Four significant digits, so a long float reads as a number rather than noise. */
export const sig = (v: number | null | undefined): string => (v === null || v === undefined ? "—" : String(Number(v.toPrecision(4))));

/** The Briand roll-up fields on a graph edge, each checked against the contract type. */
export type BriandField = Extract<
  keyof GraphEdge,
  | "acaic" | "ifcaic" | "ocaic" | "dcaec" | "fcaec" | "ocaec"
  | "acmic" | "ifcmic" | "ocmic" | "dcmec" | "fcmec" | "ocmec"
  | "ammic" | "ifmmic" | "ommic" | "dmmec" | "fmmec" | "ommec"
>;

export interface BriandRow {
  label: string;
  /** Client-side (import) fields in column order: Ancestors, Inverse friends, Others. */
  import: readonly [BriandField, BriandField, BriandField];
  /** Server-side (export) fields in column order: Descendants, Friends, Others. */
  export: readonly [BriandField, BriandField, BriandField];
}

export const IMPORT_COLUMNS = ["Ancestors", "Inverse friends", "Others"] as const;
export const EXPORT_COLUMNS = ["Descendants", "Friends", "Others"] as const;

/** Row order is interaction type; the cells are the 3 x 6 Briand matrix. */
export const BRIAND_ROWS: readonly BriandRow[] = [
  { label: "Class–attribute", import: ["acaic", "ifcaic", "ocaic"], export: ["dcaec", "fcaec", "ocaec"] },
  { label: "Class–method", import: ["acmic", "ifcmic", "ocmic"], export: ["dcmec", "fcmec", "ocmec"] },
  { label: "Method–method", import: ["ammic", "ifmmic", "ommic"], export: ["dmmec", "fmmec", "ommec"] },
];
