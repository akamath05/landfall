import { useQuery } from "@tanstack/react-query";
import { api } from "../lib/api";
import type { Selection } from "../lib/hash";

interface Props {
  onSelect: (s: Selection) => void;
}

/** The most recent actions across all objects. */
export function ActionsLog({ onSelect }: Props) {
  const log = useQuery({ queryKey: ["log", "recent"], queryFn: () => api.recent() });
  // The log stores ids only; look up current names, one request per object type.
  const titles = useQuery({
    queryKey: ["log", "titles", log.data?.map((e) => e.id)],
    enabled: !!log.data?.length,
    queryFn: async () => {
      const byType = new Map<string, Set<string>>();
      for (const e of log.data!) byType.set(e.objectType, (byType.get(e.objectType) ?? new Set()).add(e.objectId));
      const rows = await Promise.all([...byType].map(([type, ids]) => api.objects(type, [...ids])));
      return new Map(rows.flat().map((o) => [`${o.type}/${o.id}`, o.title]));
    },
  });
  if (!log.data?.length) return null;
  return (
    <section className="recent">
      <div className="section-head">
        <h2>Recent actions</h2>
      </div>
      <ul className="list compact">
        {log.data.map((e) => (
          <li key={e.id}>
            <button onClick={() => onSelect({ type: e.objectType, id: e.objectId })}>
              <span className="grow">
                {titles.data?.get(`${e.objectType}/${e.objectId}`) ?? e.objectId}: {String(e.after.status ?? e.actionType)}
              </span>
              <span className="muted small">{e.actor}</span>
            </button>
          </li>
        ))}
      </ul>
    </section>
  );
}
