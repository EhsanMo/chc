import { render, screen } from "@testing-library/react";
import "@testing-library/jest-dom";
import userEvent from "@testing-library/user-event";
import { afterEach, expect, test, vi } from "vitest";
import { ColumnPicker } from "../ColumnPicker.js";
import type { ColumnChoice } from "../../lib/columnPicker.js";

const COLUMNS = [
  { key: "cbo", label: "CBO", group: "Coupling" },
  { key: "ca", label: "Ca", group: "Coupling" },
  { key: "rfc", label: "RFC", group: "Complexity" },
];

function choice(over: Partial<ColumnChoice> = {}): ColumnChoice {
  return {
    visible: ["cbo", "rfc"],
    isOn: (k) => ["cbo", "rfc"].includes(k),
    toggle: vi.fn(),
    reset: vi.fn(),
    isDefault: true,
    ...over,
  };
}

afterEach(() => vi.restoreAllMocks());

test("opens from the Columns button with its state and groups the checkboxes", async () => {
  const user = userEvent.setup();
  render(<ColumnPicker columns={COLUMNS} choice={choice()} />);
  const button = screen.getByRole("button", { name: "Columns" });
  expect(button).toHaveAttribute("aria-haspopup", "true");
  expect(button).toHaveAttribute("aria-expanded", "false");
  expect(screen.queryByRole("group", { name: "Coupling" })).not.toBeInTheDocument();

  await user.click(button);
  expect(button).toHaveAttribute("aria-expanded", "true");
  expect(screen.getByRole("group", { name: "Coupling" })).toBeInTheDocument();
  expect(screen.getByRole("group", { name: "Complexity" })).toBeInTheDocument();
  expect(screen.getByRole("group", { name: "Coupling" })).toContainElement(screen.getByRole("checkbox", { name: "Ca" }));
  expect(screen.getByRole("checkbox", { name: "CBO" })).toBeChecked();
  expect(screen.getByRole("checkbox", { name: "Ca" })).not.toBeChecked();
  expect(screen.getByText("Visible columns", { selector: "legend" })).toBeInTheDocument();
});

test("toggling a checkbox calls toggle with its key", async () => {
  const user = userEvent.setup();
  const c = choice();
  render(<ColumnPicker columns={COLUMNS} choice={c} />);
  await user.click(screen.getByRole("button", { name: "Columns" }));
  await user.click(screen.getByRole("checkbox", { name: "Ca" }));
  expect(c.toggle).toHaveBeenCalledWith("ca");
});

test("the last visible column cannot be unchecked", async () => {
  const user = userEvent.setup();
  render(<ColumnPicker columns={COLUMNS} choice={choice({ visible: ["cbo"], isOn: (k) => k === "cbo" })} />);
  await user.click(screen.getByRole("button", { name: "Columns" }));
  expect(screen.getByRole("checkbox", { name: "CBO" })).toBeDisabled();
  expect(screen.getByRole("checkbox", { name: "Ca" })).toBeEnabled();
});

test("Escape closes the popover and returns focus to the button", async () => {
  const user = userEvent.setup();
  render(<ColumnPicker columns={COLUMNS} choice={choice()} />);
  const button = screen.getByRole("button", { name: "Columns" });
  await user.click(button);
  await user.keyboard("{Escape}");
  expect(screen.queryByRole("checkbox", { name: "CBO" })).not.toBeInTheDocument();
  expect(button).toHaveAttribute("aria-expanded", "false");
  expect(button).toHaveFocus();
});

test("a click outside closes the popover", async () => {
  const user = userEvent.setup();
  render(
    <>
      <p>outside</p>
      <ColumnPicker columns={COLUMNS} choice={choice()} />
    </>,
  );
  await user.click(screen.getByRole("button", { name: "Columns" }));
  expect(screen.getByRole("checkbox", { name: "CBO" })).toBeInTheDocument();
  await user.click(screen.getByText("outside"));
  expect(screen.queryByRole("checkbox", { name: "CBO" })).not.toBeInTheDocument();
});

test("Reset to default is disabled at the default and calls reset otherwise", async () => {
  const user = userEvent.setup();
  const { unmount } = render(<ColumnPicker columns={COLUMNS} choice={choice({ isDefault: true })} />);
  await user.click(screen.getByRole("button", { name: "Columns" }));
  expect(screen.getByRole("button", { name: "Reset to default" })).toBeDisabled();
  unmount();

  const c = choice({ isDefault: false });
  render(<ColumnPicker columns={COLUMNS} choice={c} />);
  await user.click(screen.getByRole("button", { name: "Columns" }));
  await user.click(screen.getByRole("button", { name: "Reset to default" }));
  expect(c.reset).toHaveBeenCalledTimes(1);
});
