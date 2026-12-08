import { describe, expect, test } from "vitest";
import { BRIAND_ROWS, EXPORT_COLUMNS, IMPORT_COLUMNS, sig } from "../pairMetrics.js";
import { makeEdge } from "./fixtures.js";

const BRIAND_FIELDS = [
  "acaic", "ifcaic", "ocaic", "dcaec", "fcaec", "ocaec",
  "acmic", "ifcmic", "ocmic", "dcmec", "fcmec", "ocmec",
  "ammic", "ifmmic", "ommic", "dmmec", "fmmec", "ommec",
];

describe("BRIAND_ROWS", () => {
  test("has three interaction rows in order", () => {
    expect(BRIAND_ROWS.map((r) => r.label)).toEqual(["Class–attribute", "Class–method", "Method–method"]);
  });

  test("every one of the 18 Briand fields appears exactly once", () => {
    const used = BRIAND_ROWS.flatMap((r) => [...r.import, ...r.export]);
    expect(used).toHaveLength(18);
    expect([...used].sort()).toEqual([...BRIAND_FIELDS].sort());
  });

  test("every field is a real GraphEdge field in the fixture", () => {
    const edge = makeEdge();
    for (const f of BRIAND_FIELDS) expect(typeof edge[f as keyof typeof edge]).toBe("number");
  });

  test("import cells are ancestors, inverse friends, others; export cells are descendants, friends, others", () => {
    expect(IMPORT_COLUMNS).toEqual(["Ancestors", "Inverse friends", "Others"]);
    expect(EXPORT_COLUMNS).toEqual(["Descendants", "Friends", "Others"]);
    expect(BRIAND_ROWS.map((r) => r.import)).toEqual([
      ["acaic", "ifcaic", "ocaic"],
      ["acmic", "ifcmic", "ocmic"],
      ["ammic", "ifmmic", "ommic"],
    ]);
    expect(BRIAND_ROWS.map((r) => r.export)).toEqual([
      ["dcaec", "fcaec", "ocaec"],
      ["dcmec", "fcmec", "ocmec"],
      ["dmmec", "fmmec", "ommec"],
    ]);
  });
});

describe("sig", () => {
  test("keeps four significant digits", () => {
    expect(sig(0.123456)).toBe("0.1235");
    expect(sig(12)).toBe("12");
  });

  test("shows an em dash for missing values", () => {
    expect(sig(null)).toBe("—");
    expect(sig(undefined)).toBe("—");
  });
});
