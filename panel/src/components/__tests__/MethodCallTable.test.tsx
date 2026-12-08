import { render, screen } from "@testing-library/react";
import "@testing-library/jest-dom";
import { MethodCallTable } from "../MethodCallTable.js";

test("lists each caller with its callees", () => {
  render(
    <MethodCallTable
      rows={[{ caller: "A.run()", label: "A.run()", callees: ["B.go()", "B.stop()"] }]}
    />,
  );
  expect(screen.getByRole("cell", { name: "A.run()" })).toBeInTheDocument();
  expect(screen.getByText("B.go()")).toBeInTheDocument();
  expect(screen.getByText("B.stop()")).toBeInTheDocument();
});

test("shows the readable label for call sites outside any method", () => {
  render(
    <MethodCallTable
      rows={[{ caller: "<no-enclosing-callable>", label: "(outside any method)", callees: ["B.go()"] }]}
    />,
  );
  expect(screen.getByText("(outside any method)")).toBeInTheDocument();
});
