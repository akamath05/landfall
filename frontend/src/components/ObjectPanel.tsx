import { useQuery } from "@tanstack/react-query";
import { useState } from "react";
import { api, type LinkSummary, type Ontology } from "../lib/api";
import { label, num, value } from "../lib/format";
import type { Selection } from "../lib/hash";
import { ActionForm, blocked, type ActionDef } from "./ActionForm";

interface Props {
  selection: Selection;
  ontology: Ontology | undefined;
  user: string;
  onUser: (name: string) => void;
  onSelect: (s: Selection) => void;
  onClose: () => void;
}

const HIDDEN = new Set(["lat", "lon", "label", "name"]);

function LinkGroup({ from, link, onSelect }: { from: Selection; link: LinkSummary; onSelect: (s: Selection) => void }) {
  const [open, setOpen] = useState(false);
  const rows = useQuery({
    queryKey: ["linked", from.type, from.id, link.linkType],
    queryFn: () => api.linked(from.type, from.id, link.linkType, 200),
    enabled: open,
  });
  return (
    <li className="link-group">
      <button className="link-head" onClick={() => setOpen(!open)} disabled={link.count === 0} aria-expanded={open}>
        <span className="grow">{link.displayName}</span>
        <span className="muted">{num(link.count)}</span>
      </button>
      {open && (
        <ul className="list compact">
          {rows.data?.map((r) => (
            <li key={r.object.id}>
              <button onClick={() => onSelect({ type: r.object.type, id: r.object.id })}>
                <span className="grow">{r.object.title}</span>
                {typeof r.linkProperties.windKt === "number" && <span className="muted small">{r.linkProperties.windKt} kt</span>}
              </button>
            </li>
          ))}
          {link.count > 200 && <li className="muted small pad">First 200 of {num(link.count)}</li>}
        </ul>
      )}
    </li>
  );
}

export function ObjectPanel({ selection, ontology, user, onUser, onSelect, onClose }: Props) {
  const detail = useQuery({
    queryKey: ["object", selection.type, selection.id],
    queryFn: () => api.object(selection.type, selection.id),
  });
  const history = useQuery({
    queryKey: ["log", selection.type, selection.id],
    queryFn: () => api.log(selection.type, selection.id),
  });
  const o = detail.data?.object;
  const type = ontology?.objectTypes[selection.type];
  const actions = Object.entries(ontology?.actionTypes ?? {})
    .filter(([, a]) => a.objectType === selection.type)
    .map(([name, a]) => ({ name, ...a }) as unknown as ActionDef);

  return (
    <aside className="object" aria-label="Object">
      <header>
        <div>
          <div className="tag">{type?.displayName ?? selection.type}</div>
          <h2>{o?.title ?? selection.id}</h2>
        </div>
        <button className="close" onClick={onClose} aria-label="Close">
          ×
        </button>
      </header>
      {detail.isError && <p className="error">{detail.error.message}</p>}
      {o && (
        <>
          {typeof o.properties.status === "string" && selection.type === "Hospital" && (
            <div className={`status ${o.properties.status}`}>
              {o.properties.status}
              {typeof o.properties.statusNote === "string" && <span> · {o.properties.statusNote}</span>}
            </div>
          )}
          {actions
            .filter((a) => blocked(a, o) === null)
            .map((a) => (
              <ActionForm key={a.name} action={a} object={o} user={user} onUser={onUser} />
            ))}
          <dl className="props">
            {Object.keys(type?.properties ?? o.properties)
              .filter((k) => !HIDDEN.has(k) && o.properties[k] !== undefined)
              .map((k) => (
                <div key={k} className="prop">
                  <dt>{label(k)}</dt>
                  <dd>{value(o.properties[k])}</dd>
                </div>
              ))}
          </dl>
          <h3>Links</h3>
          <ul className="links">
            {detail.data!.links.map((l) => (
              <LinkGroup key={`${l.linkType}-${l.forward}`} from={selection} link={l} onSelect={onSelect} />
            ))}
          </ul>
          {(history.data?.length ?? 0) > 0 && (
            <>
              <h3>History</h3>
              <ol className="history">
                {history.data!.map((h) => (
                  <li key={h.id}>
                    <div>
                      <strong>{h.actor}</strong> {ontology?.actionTypes[h.actionType]?.displayName ?? h.actionType}
                    </div>
                    <div className="muted small">{new Date(h.createdAt).toLocaleString()}</div>
                    {Object.entries(h.parameters).map(([k, v]) => (
                      <div key={k} className="small">
                        {String(v)}
                      </div>
                    ))}
                  </li>
                ))}
              </ol>
            </>
          )}
        </>
      )}
    </aside>
  );
}
