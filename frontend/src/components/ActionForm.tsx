import { useMutation, useQueryClient } from "@tanstack/react-query";
import { useState } from "react";
import { ApiError, api, type OntologyObject } from "../lib/api";

export interface ActionDef {
  name: string;
  displayName: string;
  parameters: Record<string, { type: string; required?: boolean; maxLength?: number }>;
  // The API sends unset fields as null.
  preconditions: { property: string; equals?: string | null; notEquals?: string | null }[];
  edits: Record<string, { value?: string | null; param?: string | null }>;
}

interface Props {
  action: ActionDef;
  object: OntologyObject;
  user: string;
  onUser: (name: string) => void;
}

/** Why the action cannot run on this object right now, or null. */
export function blocked(action: ActionDef, o: OntologyObject): string | null {
  for (const c of action.preconditions) {
    const v = o.properties[c.property];
    if (c.notEquals != null && v === c.notEquals) return `Already ${c.notEquals}`;
    if (c.equals != null && v !== c.equals) return `Needs ${c.property} ${c.equals}`;
  }
  return null;
}

export function ActionForm({ action, object, user, onUser }: Props) {
  const qc = useQueryClient();
  const [open, setOpen] = useState(false);
  const [values, setValues] = useState<Record<string, string>>({});
  const run = useMutation({
    mutationFn: () => api.act(action.name, object.id, values, user),
    onSuccess: () => {
      setOpen(false);
      setValues({});
      qc.invalidateQueries({ queryKey: ["object", object.type, object.id] });
      qc.invalidateQueries({ queryKey: ["log"] });
      qc.invalidateQueries({ queryKey: ["within", object.type] });
      qc.invalidateQueries({ queryKey: ["search"] });
    },
  });
  const why = blocked(action, object);
  // Red for the action that puts a hospital into evacuation, the accent color otherwise.
  const tone = action.edits.status?.value === "evacuating" ? "action" : "action safe";
  const fields = run.error instanceof ApiError ? run.error.fields : {};

  if (!open) {
    return (
      <button className={tone} disabled={why !== null} title={why ?? undefined} onClick={() => setOpen(true)}>
        {why ?? action.displayName}
      </button>
    );
  }
  return (
    <form
      className="action-form"
      onSubmit={(e) => {
        e.preventDefault();
        run.mutate();
      }}
    >
      <label>
        Your name
        <input value={user} onChange={(e) => onUser(e.target.value)} maxLength={64} required />
        {fields.actor && <span className="field-error">{fields.actor}</span>}
      </label>
      {Object.entries(action.parameters).map(([name, def]) => (
        <label key={name}>
          {name.charAt(0).toUpperCase() + name.slice(1)}
          <textarea
            value={values[name] ?? ""}
            maxLength={def.maxLength}
            rows={3}
            onChange={(e) => setValues({ ...values, [name]: e.target.value })}
          />
          {fields[name] && <span className="field-error">{fields[name]}</span>}
        </label>
      ))}
      {run.error && Object.keys(fields).length === 0 && <p className="error">{run.error.message}</p>}
      <div className="row">
        <button type="submit" className={`${tone} solid`} disabled={run.isPending}>
          {run.isPending ? "Saving…" : action.displayName}
        </button>
        <button type="button" className="link" onClick={() => setOpen(false)}>
          Cancel
        </button>
      </div>
    </form>
  );
}
