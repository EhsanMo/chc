import type { GraphEdge, MethodEdge } from "../../types/contract.gen.js";
import { NO_ENCLOSING_CALLABLE, methodsFor } from "../graphModel.js";
import { parseJsonl } from "../parseReport.js";
import { readFixture } from "./fixtures.js";

const A_FOO = "com.example.pkgA.Foo";
const B_BAR = "com.example.pkgB.Bar";
const B_QUX = "com.example.pkgB.Qux";

test("methodsFor groups call sites by caller, sorts them, and labels the no-enclosing marker", () => {
  const methods: MethodEdge[] = [
    { client: A_FOO, server: B_BAR, caller: "com.example.pkgA.Foo.run()", callee: "com.example.pkgB.Bar.b()" },
    { client: A_FOO, server: B_BAR, caller: "com.example.pkgA.Foo.run()", callee: "com.example.pkgB.Bar.a()" },
    { client: A_FOO, server: B_BAR, caller: "com.example.pkgA.Foo.run()", callee: "com.example.pkgB.Bar.a()" },
    { client: A_FOO, server: B_BAR, caller: NO_ENCLOSING_CALLABLE, callee: "com.example.pkgB.Bar.c()" },
    { client: A_FOO, server: B_QUX, caller: "com.example.pkgA.Foo.other()", callee: "com.example.pkgB.Qux.x()" },
  ];
  const groups = methodsFor(methods, A_FOO, B_BAR);
  expect(groups).toEqual([
    { caller: NO_ENCLOSING_CALLABLE, label: "(outside any method)", callees: ["com.example.pkgB.Bar.c()"] },
    { caller: "com.example.pkgA.Foo.run()", label: "com.example.pkgA.Foo.run()", callees: ["com.example.pkgB.Bar.a()", "com.example.pkgB.Bar.b()"] },
  ]);
});

test("the HikariCP fixture yields method call sites for a graph edge", () => {
  const edges = parseJsonl<GraphEdge>(readFixture("graph.jsonl"));
  const methods = parseJsonl<MethodEdge>(readFixture("methods.jsonl"));
  const withMethods = edges.find((e) => methods.some((m) => m.client === e.client && m.server === e.server));
  expect(withMethods).toBeDefined();
  expect(methodsFor(methods, withMethods!.client, withMethods!.server).length).toBeGreaterThanOrEqual(1);
});
