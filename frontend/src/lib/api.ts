export type Props = Record<string, unknown>;

export interface OntologyObject {
  type: string;
  id: string;
  title: string;
  properties: Props;
  geometry: GeoJSON.Geometry | null;
}

export interface LinkSummary {
  linkType: string;
  displayName: string;
  otherType: string;
  forward: boolean;
  count: number;
}

export interface ObjectDetail {
  object: OntologyObject;
  links: LinkSummary[];
}

export interface LinkedObject {
  object: OntologyObject;
  linkProperties: Props;
}

export interface Hit {
  type: string;
  id: string;
  title: string;
  properties: Props;
  distanceMi: number | null;
}

export interface SearchResult {
  total: number;
  hits: Hit[];
}

export interface AuditEntry {
  id: number;
  actionType: string;
  objectType: string;
  objectId: string;
  actor: string;
  parameters: Props;
  before: Props;
  after: Props;
  createdAt: string;
}

export interface ActionResult {
  object: OntologyObject;
  audit: AuditEntry;
}

export interface PropertyDef {
  type: string;
  editable?: boolean;
}

export interface Ontology {
  objectTypes: Record<string, { displayName: string; properties: Record<string, PropertyDef> }>;
  actionTypes: Record<string, { displayName: string; objectType: string }>;
}

/** An API error; fields holds per-parameter messages for 400s. */
export class ApiError extends Error {
  constructor(
    readonly status: number,
    message: string,
    readonly fields: Record<string, string> = {},
  ) {
    super(message);
  }
}

type Params = Record<string, string | number | string[] | undefined>;

export function url(path: string, params: Params = {}): string {
  const q = new URLSearchParams();
  for (const [k, v] of Object.entries(params)) {
    if (v === undefined || v === "") continue;
    for (const item of Array.isArray(v) ? v : [v]) q.append(k, String(item));
  }
  const s = q.toString();
  return s ? `${path}?${s}` : path;
}

async function request<T>(input: string, init?: RequestInit): Promise<T> {
  const res = await fetch(input, init);
  const body = await res.json().catch(() => ({}));
  if (!res.ok) {
    throw new ApiError(res.status, body.detail ?? res.statusText, body.fields ?? {});
  }
  return body as T;
}

const enc = encodeURIComponent;

export const api = {
  ontology: () => request<Ontology>("/api/ontology"),

  object: (type: string, id: string) => request<ObjectDetail>(`/api/objects/${type}/${enc(id)}`),

  objects: (type: string, ids: string[]) =>
    request<OntologyObject[]>(url(`/api/objects/${type}`, { ids: ids.join(",") })),

  linked: (type: string, id: string, linkType: string, limit = 500) =>
    request<LinkedObject[]>(url(`/api/objects/${type}/${enc(id)}/links/${linkType}`, { limit })),

  search: (p: { q?: string; types?: string[]; filters?: string[]; sort?: string; limit?: number }) =>
    request<SearchResult>(
      url("/api/search", { q: p.q, type: p.types, filter: p.filters, sort: p.sort, limit: p.limit }),
    ),

  within: (type: string, shapeType: string, shapeId: string, limit = 5000) =>
    request<SearchResult>(url("/api/within", { type, shapeType, shapeId, limit })),

  log: (objectType: string, objectId: string) =>
    request<AuditEntry[]>(url("/api/actions/log", { objectType, objectId })),

  recent: (limit = 10) => request<AuditEntry[]>(url("/api/actions/log", { limit })),

  act: (action: string, objectId: string, parameters: Props, user: string) =>
    request<ActionResult>(`/api/actions/${action}`, {
      method: "POST",
      headers: { "Content-Type": "application/json", "X-Landfall-User": user },
      body: JSON.stringify({ objectId, parameters }),
    }),
};
