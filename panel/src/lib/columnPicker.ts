import { useState } from "react";

/** One table column. `value` is the sort key (and the raw value); `group` and `title` only feed the picker and the header. */
export interface ColumnDef<R> {
  key: string;
  label: string;
  group?: string;
  numeric?: boolean;
  title?: string;
  value: (row: R) => string | number | null;
}

/** The part of a column the picker needs. */
export type ColumnMeta = Pick<ColumnDef<never>, "key" | "label" | "group" | "title">;

/**
 * The visible keys, in the order of `all`. A saved value that is not an array of strings means no choice was saved,
 * so the defaults apply. Unknown saved keys are dropped, and an empty result falls back to the defaults.
 */
export function resolveColumns(all: readonly string[], defaults: readonly string[], saved: unknown): string[] {
  const valid = Array.isArray(saved) && saved.every((s) => typeof s === "string");
  const pick = (list: readonly string[]) => all.filter((k) => list.includes(k));
  const result = pick(valid ? (saved as string[]) : defaults);
  return result.length > 0 ? result : pick(defaults);
}

export interface ColumnChoice {
  visible: string[];
  isOn(key: string): boolean;
  /** Turns a column on or off. Turning off the last visible column is ignored. */
  toggle(key: string): void;
  /** Forgets the saved choice and shows the defaults. */
  reset(): void;
  isDefault: boolean;
}

const PREFIX = "chc.columns.";

// Storage can be missing, blocked or full; the table must render without it, so every access is guarded.
function readSaved(key: string): unknown {
  try {
    const raw = window.localStorage.getItem(key);
    return raw === null ? null : JSON.parse(raw);
  } catch {
    return null;
  }
}

function writeSaved(key: string, value: string[]): void {
  try {
    window.localStorage.setItem(key, JSON.stringify(value));
  } catch {
    // Not persisted; the choice still applies until the page reloads.
  }
}

function clearSaved(key: string): void {
  try {
    window.localStorage.removeItem(key);
  } catch {
    // Nothing to clear.
  }
}

/** Per-table column choice, saved under `chc.columns.<storageKey>`. */
export function useColumnChoice(storageKey: string, all: readonly string[], defaults: readonly string[]): ColumnChoice {
  const key = PREFIX + storageKey;
  const [saved, setSaved] = useState<unknown>(() => readSaved(key));
  const visible = resolveColumns(all, defaults, saved);
  const defaultVisible = resolveColumns(all, defaults, null);

  const toggle = (k: string) => {
    if (!all.includes(k)) return;
    const next = visible.includes(k) ? visible.filter((x) => x !== k) : [...visible, k];
    if (next.length === 0) return;
    const ordered = all.filter((x) => next.includes(x));
    writeSaved(key, ordered);
    setSaved(ordered);
  };

  const reset = () => {
    clearSaved(key);
    setSaved(null);
  };

  return {
    visible,
    isOn: (k) => visible.includes(k),
    toggle,
    reset,
    isDefault: visible.length === defaultVisible.length && visible.every((k, i) => k === defaultVisible[i]),
  };
}
