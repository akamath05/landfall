import { useQuery } from "@tanstack/react-query";
import { useState } from "react";
import { api } from "../lib/api";
import { num } from "../lib/format";
import { INTENSITY_COLORS, intensity } from "../lib/geo";

interface Props {
  onPick: (stormId: string) => void;
}

/** US-landfalling storms since wind radii began (2004), newest first. */
export function StormList({ onPick }: Props) {
  const [q, setQ] = useState("");
  const storms = useQuery({
    queryKey: ["search", "storms"],
    queryFn: () =>
      api.search({
        types: ["Storm"],
        filters: ["usLandfall:true", "hasWindRadii:true"],
        sort: "season:desc",
        limit: 400,
      }),
  });
  const needle = q.trim().toLowerCase();
  const rows = (storms.data?.hits ?? []).filter((h) => !needle || h.title.toLowerCase().includes(needle));

  return (
    <section className="storms">
      <div className="section-head">
        <h2>US landfalls</h2>
        <span className="muted">{storms.data ? `${rows.length} storms` : ""}</span>
      </div>
      <input className="filter" placeholder="Filter by name or year" value={q} onChange={(e) => setQ(e.target.value)} />
      {storms.isError && <p className="error">Could not load storms.</p>}
      <div className="list-head muted small">
        <span>Peak</span>
        <span className="grow">Storm</span>
        <span>Counties, 64+ kt</span>
      </div>
      <ul className="list">
        {rows.map((h) => {
          const cat = h.properties.peakCategory as number;
          const level = intensity(cat > 0 ? "HU" : "TS", cat);
          return (
            <li key={h.id}>
              <button onClick={() => onPick(h.id)}>
                <span className="swatch" style={{ background: INTENSITY_COLORS[level] }}>
                  {cat > 0 ? cat : "TS"}
                </span>
                <span className="grow">{h.title}</span>
                <span className="muted small">{num(h.properties.countiesHurricaneForce)}</span>
              </button>
            </li>
          );
        })}
      </ul>
    </section>
  );
}
