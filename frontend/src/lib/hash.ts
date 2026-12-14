export interface Selection {
  type: string;
  id: string;
}

export interface Route {
  storm: string | null;
  object: Selection | null;
}

/** "#storm=AL092022&object=Hospital/100244" <-> Route, so views can be linked to. */
export function parseHash(hash: string): Route {
  const p = new URLSearchParams(hash.replace(/^#/, ""));
  const obj = p.get("object");
  const slash = obj ? obj.indexOf("/") : -1;
  return {
    storm: p.get("storm"),
    object: obj && slash > 0 ? { type: obj.slice(0, slash), id: obj.slice(slash + 1) } : null,
  };
}

export function formatHash(r: Route): string {
  const p = new URLSearchParams();
  if (r.storm) p.set("storm", r.storm);
  if (r.object) p.set("object", `${r.object.type}/${r.object.id}`);
  const s = p.toString().replaceAll("%2F", "/");
  return s ? `#${s}` : "";
}
