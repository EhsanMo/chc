import { describe, expect, test } from "vitest";
import {
  METRICS_PAGE_SIZE,
  barPct,
  chanceBarPct,
  maxOf,
  nextSort,
  numOrNull,
  pageRows,
  shareTone,
  sortBy,
  verdictTone,
} from "../metricsView.js";
import { pageWindow } from "../rankingView.js";

describe("sortBy", () => {
  const rows = [{ n: 2, s: "b" }, { n: null, s: "a" }, { n: 10, s: "c" }, { n: NaN, s: "d" }, { n: 1, s: "e" }];

  test("sorts numbers ascending and descending, with missing values last in both", () => {
    expect(sortBy(rows, (r) => r.n, "asc").map((r) => r.s)).toEqual(["e", "b", "c", "a", "d"]);
    expect(sortBy(rows, (r) => r.n, "desc").map((r) => r.s)).toEqual(["c", "b", "e", "a", "d"]);
  });

  test("sorts strings by code unit and does not mutate the input", () => {
    const before = rows.map((r) => r.s);
    expect(sortBy(rows, (r) => r.s, "asc").map((r) => r.s)).toEqual(["a", "b", "c", "d", "e"]);
    expect(rows.map((r) => r.s)).toEqual(before);
  });
});

describe("nextSort", () => {
  test("flips the active column and starts a new column descending", () => {
    const start = { key: "cbo" as const, dir: "desc" as const };
    expect(nextSort(start, "cbo")).toEqual({ key: "cbo", dir: "asc" });
    expect(nextSort({ key: "cbo", dir: "asc" }, "cbo")).toEqual({ key: "cbo", dir: "desc" });
    expect(nextSort(start, "rfc")).toEqual({ key: "rfc", dir: "desc" });
  });
});

describe("pageWindow and pageRows", () => {
  test("uses 20 rows per page and reports the shown range", () => {
    expect(METRICS_PAGE_SIZE).toBe(20);
    expect(pageWindow(45, 1, METRICS_PAGE_SIZE)).toEqual({ page: 1, pageCount: 3, start: 1, end: 20, total: 45 });
    expect(pageWindow(45, 3, METRICS_PAGE_SIZE)).toEqual({ page: 3, pageCount: 3, start: 41, end: 45, total: 45 });
  });

  test("clamps an out-of-range page and reports 0-0 when empty", () => {
    expect(pageWindow(45, 9, METRICS_PAGE_SIZE).page).toBe(3);
    expect(pageWindow(45, 0, METRICS_PAGE_SIZE).page).toBe(1);
    expect(pageWindow(0, 1, METRICS_PAGE_SIZE)).toEqual({ page: 1, pageCount: 1, start: 0, end: 0, total: 0 });
  });

  test("slices exactly one page", () => {
    const rows = Array.from({ length: 45 }, (_, i) => i);
    expect(pageRows(rows, pageWindow(45, 2, METRICS_PAGE_SIZE))).toEqual(rows.slice(20, 40));
    expect(pageRows(rows, pageWindow(45, 3, METRICS_PAGE_SIZE))).toEqual(rows.slice(40));
  });
});

describe("numeric helpers", () => {
  test("numOrNull turns non-finite string forms into null", () => {
    expect(numOrNull(0.5)).toBe(0.5);
    expect(numOrNull("NaN")).toBeNull();
    expect(numOrNull("Infinity")).toBeNull();
    expect(numOrNull(null)).toBeNull();
  });

  test("maxOf ignores missing values and is 0 when none", () => {
    expect(maxOf([3, null, 7, 2])).toBe(7);
    expect(maxOf([null])).toBe(0);
  });

  test("barPct clamps and is 0 for a missing value or non-positive max", () => {
    expect(barPct(5, 10)).toBe(50);
    expect(barPct(20, 10)).toBe(100);
    expect(barPct(null, 10)).toBe(0);
    expect(barPct(5, 0)).toBe(0);
    expect(barPct(NaN, 10)).toBe(0);
  });

  test("chanceBarPct starts at AUC 0.5 and is 0 at chance or below", () => {
    expect(chanceBarPct(0.5)).toBe(0);
    expect(chanceBarPct(0.75)).toBe(50);
    expect(chanceBarPct(0.4)).toBe(0);
    expect(chanceBarPct(null)).toBe(0);
  });
});

describe("tones", () => {
  test("shareTone is high above 80%, med above 50%, otherwise ok", () => {
    expect(shareTone(9, 10)).toBe("high");
    expect(shareTone(6, 10)).toBe("med");
    expect(shareTone(5, 10)).toBe("ok");
    expect(shareTone(null, 10)).toBe("ok");
  });

  test("verdictTone maps predictive to ok, size-confounded to med, the rest to low", () => {
    expect(verdictTone("PREDICTIVE")).toBe("ok");
    expect(verdictTone("SIZE_CONFOUNDED")).toBe("med");
    expect(verdictTone("NO_SIGNAL")).toBe("low");
    expect(verdictTone("INSUFFICIENT_EVIDENCE")).toBe("low");
  });
});
