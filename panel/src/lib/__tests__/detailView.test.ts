import { graphClassHref, graphEdgeHref, sortBy } from "../detailView.js";

test("sortBy sorts numbers ascending and descending without mutating the input", () => {
  const rows = [{ n: 2 }, { n: 10 }, { n: 1 }];
  expect(sortBy(rows, (r) => r.n, "asc").map((r) => r.n)).toEqual([1, 2, 10]);
  expect(sortBy(rows, (r) => r.n, "desc").map((r) => r.n)).toEqual([10, 2, 1]);
  expect(rows.map((r) => r.n)).toEqual([2, 10, 1]);
});

test("sortBy sorts text by code unit and keeps input order for ties", () => {
  const rows = [
    { k: "b", id: 1 },
    { k: "a", id: 2 },
    { k: "b", id: 3 },
  ];
  expect(sortBy(rows, (r) => r.k, "asc").map((r) => r.id)).toEqual([2, 1, 3]);
});

test("graphEdgeHref encodes both ends and leaves the separator bare", () => {
  expect(graphEdgeHref("/runs/j1/graph", "com.a.Foo", "com.b.Bar")).toBe(
    "/runs/j1/graph?at=e:com.a.Foo>com.b.Bar",
  );
  expect(graphEdgeHref("/graph", "a b/C", "d?e")).toBe("/graph?at=e:a%20b%2FC>d%3Fe");
});

test("graphClassHref encodes the class name in the c: form", () => {
  expect(graphClassHref("/runs/j1/graph", "com.a.Foo")).toBe("/runs/j1/graph?at=c:com.a.Foo");
  expect(graphClassHref("/graph", "a b/C")).toBe("/graph?at=c:a%20b%2FC");
});
