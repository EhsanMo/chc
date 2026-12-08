import type { RankingRow } from "../../types/contract.gen.js";
import {
  csvCell,
  filterRows,
  maxScore,
  packagesOf,
  pageWindow,
  parseMinScore,
  formatMetricPercentile,
  formatMetricRaw,
  metricCellText,
  metricKey,
  metricNamesOf,
  parseMetricKey,
  rankingColumns,
  RANKING_DEFAULT_KEYS,
  scoreBarPct,
  sortRows,
  toCsv,
} from "../rankingView.js";

function row(client: string, server: string, score: number | null, pooledRank: number): RankingRow {
  return { client, server, score, pooledRank, withinClientRank: 1, clientPairs: 1, metrics: {} };
}

const rows = [
  row("com.a.Foo", "com.b.Bar", 0.5, 2),
  row("com.c.Baz", "com.d.Qux", null, 3),
  row("com.e.Zed", "com.a.Yak", 0.1, 1),
];

test("parseMinScore treats blank and non-numeric input as no minimum", () => {
  expect(parseMinScore("")).toBeNull();
  expect(parseMinScore("   ")).toBeNull();
  expect(parseMinScore("abc")).toBeNull();
  expect(parseMinScore("0.25")).toBe(0.25);
  expect(parseMinScore("0")).toBe(0);
});

test("packagesOf collects distinct non-empty packages of clients and servers, sorted", () => {
  expect(packagesOf(rows)).toEqual(["com.a", "com.b", "com.c", "com.d", "com.e"]);
  expect(packagesOf([row("Lonely", "Alone", 1, 1)])).toEqual([]);
});

test("filterRows applies text, min score (null counts as 0) and package together", () => {
  const all = { text: "", minScore: null, pkg: "" };
  expect(filterRows(rows, all)).toHaveLength(3);
  expect(filterRows(rows, { ...all, text: "  QUX " }).map((r) => r.server)).toEqual(["com.d.Qux"]);
  expect(filterRows(rows, { ...all, minScore: 0.2 }).map((r) => r.client)).toEqual(["com.a.Foo"]);
  expect(filterRows(rows, { ...all, minScore: 0 }).map((r) => r.client)).toEqual(["com.a.Foo", "com.c.Baz", "com.e.Zed"]);
  expect(filterRows(rows, { ...all, pkg: "com.a" }).map((r) => r.client)).toEqual(["com.a.Foo", "com.e.Zed"]);
  expect(filterRows(rows, { text: "zed", minScore: 0.5, pkg: "" })).toEqual([]);
});

test("sortRows orders by each key in both directions without mutating the input", () => {
  const byRank = sortRows(rows, "rank", "asc");
  expect(byRank.map((r) => r.pooledRank)).toEqual([1, 2, 3]);
  expect(sortRows(rows, "rank", "desc").map((r) => r.pooledRank)).toEqual([3, 2, 1]);
  expect(sortRows(rows, "score", "asc").map((r) => r.client)).toEqual(["com.c.Baz", "com.e.Zed", "com.a.Foo"]);
  expect(sortRows(rows, "score", "desc").map((r) => r.client)).toEqual(["com.a.Foo", "com.e.Zed", "com.c.Baz"]);
  expect(sortRows(rows, "client", "asc").map((r) => r.client)).toEqual(["com.c.Baz", "com.a.Foo", "com.e.Zed"]);
  expect(sortRows(rows, "server", "desc").map((r) => r.server)).toEqual(["com.a.Yak", "com.d.Qux", "com.b.Bar"]);
  expect(rows[0]!.client).toBe("com.a.Foo");
});

test("pageWindow clamps the page and reports 1-based bounds", () => {
  expect(pageWindow(20, 1, 15)).toEqual({ page: 1, pageCount: 2, start: 1, end: 15, total: 20 });
  expect(pageWindow(20, 2, 15)).toEqual({ page: 2, pageCount: 2, start: 16, end: 20, total: 20 });
  expect(pageWindow(20, 9, 15)).toEqual({ page: 2, pageCount: 2, start: 16, end: 20, total: 20 });
  expect(pageWindow(0, 1, 15)).toEqual({ page: 1, pageCount: 1, start: 0, end: 0, total: 0 });
});

test("maxScore and scoreBarPct scale bars against the largest score", () => {
  expect(maxScore(rows)).toBe(0.5);
  expect(maxScore([])).toBe(0);
  expect(scoreBarPct(0.25, 0.5)).toBe(50);
  expect(scoreBarPct(null, 0.5)).toBe(0);
  expect(scoreBarPct(0.3, 0)).toBe(0);
});

test("csvCell quotes fields with commas, quotes or line breaks", () => {
  expect(csvCell("com.a.Foo")).toBe("com.a.Foo");
  expect(csvCell("a,b")).toBe('"a,b"');
  expect(csvCell('say "hi"')).toBe('"say ""hi"""');
  expect(csvCell("line\nbreak")).toBe('"line\nbreak"');
  expect(csvCell(null)).toBe("");
  expect(csvCell(3)).toBe("3");
});

test("csvCell neutralises formula-leading cells with a single quote", () => {
  expect(csvCell("=HYPERLINK(\"http://x\")")).toBe("\"'=HYPERLINK(\"\"http://x\"\")\"");
  expect(csvCell("+1+1")).toBe("'+1+1");
  expect(csvCell("@SUM(A1)")).toBe("'@SUM(A1)");
  expect(csvCell("\tcmd")).toBe("'\tcmd");
  expect(csvCell("-2")).toBe("'-2");
  expect(csvCell("=1+1")).toBe("'=1+1");
});

test("csvCell leaves numbers alone, so a negative score is not mangled", () => {
  expect(csvCell(-0.5)).toBe("-0.5");
  expect(csvCell(0)).toBe("0");
});

test("toCsv writes the header and one line per row with the four columns", () => {
  const csv = toCsv([row("com.a.Foo", "com.b.Bar", 0.42168, 2), row("com.c.Baz", "com.d.Qux", null, 1)]);
  expect(csv).toBe("client,server,score,pooledRank\r\ncom.a.Foo,com.b.Bar,0.42168,2\r\ncom.c.Baz,com.d.Qux,,1\r\n");
});

test("toCsv guards an injected formula in a class name", () => {
  const csv = toCsv([row("=cmd|' /C calc'!A0", "com.b.Bar", 1, 1)]);
  expect(csv.split("\r\n")[1]).toBe("'=cmd|' /C calc'!A0,com.b.Bar,1,1");
});

const withMetrics = (metrics: RankingRow["metrics"]): RankingRow => ({ ...row("com.a.Foo", "com.b.Bar", 1, 1), metrics });

test("rankingColumns lists the six fixed columns, then raw and percentile per metric name, sorted", () => {
  const cols = rankingColumns([
    withMetrics({ cocc: { raw: 3, percentile: 0.5 }, usedApiSurfaceSize: { raw: 1, percentile: null } }),
    withMetrics({ clientMethodCount: { raw: 2, percentile: 0.1 }, cocc: { raw: null, percentile: 0.2 } }),
  ]);
  expect(cols.map((c) => c.key)).toEqual([
    "rank",
    "client",
    "server",
    "score",
    "withinClientRank",
    "clientPairs",
    "metric:clientMethodCount:raw",
    "metric:clientMethodCount:percentile",
    "metric:cocc:raw",
    "metric:cocc:percentile",
    "metric:usedApiSurfaceSize:raw",
    "metric:usedApiSurfaceSize:percentile",
  ]);
  expect(cols.slice(0, 6).every((c) => c.group === "Ranking")).toBe(true);
  expect(cols[6]).toMatchObject({ label: "clientMethodCount (raw)", group: "Metrics", numeric: true });
  expect(cols[7]).toMatchObject({ label: "clientMethodCount (percentile)", group: "Metrics", numeric: true });
  expect(new Set(cols.map((c) => c.key)).size).toBe(cols.length);
});

test("rankingColumns with no metrics is just the fixed columns, and the defaults are all of them", () => {
  const cols = rankingColumns([row("com.a.Foo", "com.b.Bar", 1, 1)]);
  expect(cols.map((c) => c.key)).toEqual([...RANKING_DEFAULT_KEYS]);
  expect(rankingColumns([])).toHaveLength(6);
});

test("metricNamesOf unions names across rows, sorted and without duplicates", () => {
  expect(metricNamesOf([withMetrics({ b: { raw: 1, percentile: 1 } }), withMetrics({ a: { raw: 1, percentile: 1 }, b: { raw: 2, percentile: 2 } })])).toEqual(["a", "b"]);
  expect(metricNamesOf([row("x", "y", 1, 1)])).toEqual([]);
});

test("metric keys round-trip through parseMetricKey, and fixed keys do not parse", () => {
  expect(metricKey("cocc", "raw")).toBe("metric:cocc:raw");
  expect(parseMetricKey("metric:cocc:percentile")).toEqual({ name: "cocc", field: "percentile" });
  expect(parseMetricKey("metric:a:b:raw")).toEqual({ name: "a:b", field: "raw" });
  expect(parseMetricKey("score")).toBeNull();
  expect(parseMetricKey("metric:cocc:other")).toBeNull();
});

test("formatMetricRaw shows integers as is and other numbers to four significant digits", () => {
  expect(formatMetricRaw(12)).toBe("12");
  expect(formatMetricRaw(0)).toBe("0");
  expect(formatMetricRaw(0.123456)).toBe("0.1235");
  expect(formatMetricRaw(1234.56)).toBe("1235");
  expect(formatMetricRaw(null)).toBe("—");
});

test("formatMetricPercentile shows three decimals and a dash for null", () => {
  expect(formatMetricPercentile(0.5)).toBe("0.500");
  expect(formatMetricPercentile(1)).toBe("1.000");
  expect(formatMetricPercentile(null)).toBe("—");
});

test("metricCellText formats a row's metric, or a dash when the row lacks it", () => {
  const r = withMetrics({ cocc: { raw: 3, percentile: 0.25 } });
  expect(metricCellText(r, "metric:cocc:raw")).toBe("3");
  expect(metricCellText(r, "metric:cocc:percentile")).toBe("0.250");
  expect(metricCellText(r, "metric:missing:raw")).toBe("—");
  expect(metricCellText(r, "score")).toBe("");
});
