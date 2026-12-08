/** Dependency kind labels, as the side panels and legends show them. */
export const KIND_LABEL: Record<string, string> = {
  INHERITANCE: "Inheritance",
  INTERFACE_IMPL: "Implements",
  FIELD_TYPE: "Field type",
  PARAM_TYPE: "Parameter type",
  RETURN_TYPE: "Return type",
};

/** Query string that holds a level in the `at` search param; "" for the root. */
export function graphSearch(at: string): string {
  return at === "" ? "" : `?${new URLSearchParams({ at }).toString()}`;
}

/** A method signature trimmed to `name(SimpleTypes)` and cut to `max` characters, so long ones keep the canvas readable. */
export function shortMethod(signature: string, max = 44): string {
  const open = signature.indexOf("(");
  const head = open < 0 ? signature : signature.slice(0, open);
  const params = open < 0 ? "" : signature.slice(open).replace(/\b(?:[a-z_]\w*\.)+/g, "");
  const text = head.slice(head.lastIndexOf(".") + 1) + params;
  return text.length > max ? `${text.slice(0, max - 1)}…` : text;
}
