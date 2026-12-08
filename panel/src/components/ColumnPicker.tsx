import { useEffect, useId, useRef, useState } from "react";
import type { ColumnChoice, ColumnMeta } from "../lib/columnPicker.js";
import "../pages/columnpicker.css";

/** "Columns" button and popover: one checkbox per column, grouped, with a reset. Closes on Escape or an outside click. */
export function ColumnPicker({ columns, choice }: { columns: readonly ColumnMeta[]; choice: ColumnChoice }) {
  const [open, setOpen] = useState(false);
  const wrap = useRef<HTMLDivElement>(null);
  const button = useRef<HTMLButtonElement>(null);
  const panelId = useId();

  useEffect(() => {
    if (!open) return;
    const onPointer = (e: MouseEvent) => {
      if (!wrap.current?.contains(e.target as Node)) setOpen(false);
    };
    const onKey = (e: KeyboardEvent) => {
      if (e.key !== "Escape") return;
      setOpen(false);
      button.current?.focus();
    };
    document.addEventListener("mousedown", onPointer);
    document.addEventListener("keydown", onKey);
    return () => {
      document.removeEventListener("mousedown", onPointer);
      document.removeEventListener("keydown", onKey);
    };
  }, [open]);

  // Groups in the order they first appear; ungrouped columns sit under no heading.
  const groups = new Map<string | undefined, ColumnMeta[]>();
  for (const c of columns) groups.set(c.group, [...(groups.get(c.group) ?? []), c]);

  return (
    <div className="colpick" ref={wrap}>
      <button
        type="button"
        ref={button}
        className="btn colpick-btn"
        aria-haspopup="true"
        aria-expanded={open}
        aria-controls={open ? panelId : undefined}
        onClick={() => setOpen((o) => !o)}
      >
        Columns
      </button>
      {open && (
        <div id={panelId} className="colpick-pop">
          <fieldset className="colpick-set">
            <legend className="sr-only">Visible columns</legend>
            {[...groups].map(([group, items]) => (
              <div key={group ?? ""} role={group ? "group" : undefined} aria-label={group}>
                {group && <p className="colpick-h">{group}</p>}
                {items.map((c) => {
                  const on = choice.isOn(c.key);
                  return (
                    <label key={c.key} className="colpick-item" title={c.title}>
                      <input
                        type="checkbox"
                        checked={on}
                        disabled={on && choice.visible.length === 1}
                        onChange={() => choice.toggle(c.key)}
                      />
                      <span>{c.label}</span>
                    </label>
                  );
                })}
              </div>
            ))}
          </fieldset>
          <div className="colpick-foot">
            <button type="button" className="btn" disabled={choice.isDefault} onClick={choice.reset}>
              Reset to default
            </button>
          </div>
        </div>
      )}
    </div>
  );
}
