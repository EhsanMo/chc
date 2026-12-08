import { act, renderHook } from "@testing-library/react";
import { afterEach, beforeEach, expect, test, vi } from "vitest";
import { resolveColumns, useColumnChoice } from "../columnPicker.js";

const ALL = ["a", "b", "c", "d"];
const DEFAULTS = ["b", "d"];

beforeEach(() => localStorage.clear());
afterEach(() => vi.restoreAllMocks());

test("no saved choice gives the defaults, in the order of all", () => {
  expect(resolveColumns(ALL, DEFAULTS, null)).toEqual(["b", "d"]);
  expect(resolveColumns(ALL, ["d", "b"], undefined)).toEqual(["b", "d"]);
});

test("a saved choice gives the visible keys in the order of all, not the saved order", () => {
  expect(resolveColumns(ALL, DEFAULTS, ["d", "a", "c"])).toEqual(["a", "c", "d"]);
});

test("a saved value that is not an array of strings falls back to the defaults", () => {
  expect(resolveColumns(ALL, DEFAULTS, "a")).toEqual(["b", "d"]);
  expect(resolveColumns(ALL, DEFAULTS, { a: true })).toEqual(["b", "d"]);
  expect(resolveColumns(ALL, DEFAULTS, ["a", 3])).toEqual(["b", "d"]);
});

test("unknown saved keys are dropped", () => {
  expect(resolveColumns(ALL, DEFAULTS, ["zz", "a"])).toEqual(["a"]);
});

test("a saved list that keeps no known key falls back to the defaults", () => {
  expect(resolveColumns(ALL, DEFAULTS, ["zz"])).toEqual(["b", "d"]);
  expect(resolveColumns(ALL, DEFAULTS, [])).toEqual(["b", "d"]);
});

test("the hook starts from the defaults and reports isDefault", () => {
  const { result } = renderHook(() => useColumnChoice("t", ALL, DEFAULTS));
  expect(result.current.visible).toEqual(["b", "d"]);
  expect(result.current.isOn("b")).toBe(true);
  expect(result.current.isOn("a")).toBe(false);
  expect(result.current.isDefault).toBe(true);
});

test("toggle adds and removes a column, writes it under chc.columns.<key>, and survives a remount", () => {
  const first = renderHook(() => useColumnChoice("t", ALL, DEFAULTS));
  act(() => first.result.current.toggle("a"));
  expect(first.result.current.visible).toEqual(["a", "b", "d"]);
  expect(first.result.current.isDefault).toBe(false);
  expect(JSON.parse(localStorage.getItem("chc.columns.t")!)).toEqual(["a", "b", "d"]);
  first.unmount();

  const second = renderHook(() => useColumnChoice("t", ALL, DEFAULTS));
  expect(second.result.current.visible).toEqual(["a", "b", "d"]);

  act(() => second.result.current.toggle("b"));
  expect(second.result.current.visible).toEqual(["a", "d"]);
});

test("toggling the last visible column is ignored", () => {
  const { result } = renderHook(() => useColumnChoice("t", ALL, ["a"]));
  act(() => result.current.toggle("a"));
  expect(result.current.visible).toEqual(["a"]);
});

test("reset clears the saved choice and returns to the defaults", () => {
  const { result } = renderHook(() => useColumnChoice("t", ALL, DEFAULTS));
  act(() => result.current.toggle("c"));
  act(() => result.current.reset());
  expect(result.current.visible).toEqual(["b", "d"]);
  expect(result.current.isDefault).toBe(true);
  expect(localStorage.getItem("chc.columns.t")).toBeNull();
});

test("a stored value that is not JSON is ignored", () => {
  localStorage.setItem("chc.columns.t", "{not json");
  const { result } = renderHook(() => useColumnChoice("t", ALL, DEFAULTS));
  expect(result.current.visible).toEqual(["b", "d"]);
});

test("storage that throws neither crashes the hook nor blocks toggling", () => {
  vi.spyOn(Storage.prototype, "getItem").mockImplementation(() => {
    throw new Error("blocked");
  });
  vi.spyOn(Storage.prototype, "setItem").mockImplementation(() => {
    throw new Error("full");
  });
  vi.spyOn(Storage.prototype, "removeItem").mockImplementation(() => {
    throw new Error("blocked");
  });
  const { result } = renderHook(() => useColumnChoice("t", ALL, DEFAULTS));
  expect(result.current.visible).toEqual(["b", "d"]);
  act(() => result.current.toggle("a"));
  expect(result.current.visible).toEqual(["a", "b", "d"]);
  act(() => result.current.reset());
  expect(result.current.visible).toEqual(["b", "d"]);
});
