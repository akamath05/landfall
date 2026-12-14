import { useQuery } from "@tanstack/react-query";
import { useEffect, useState } from "react";
import { api, type Hit } from "../lib/api";

interface Props {
  onPick: (hit: Hit) => void;
}

const TYPES = ["Storm", "Hospital", "County", "Declaration", "Shelter"];

function subtitle(h: Hit): string {
  const p = h.properties;
  if (h.type === "Hospital" || h.type === "Shelter") return [p.city, p.state].filter(Boolean).join(", ");
  if (h.type === "Storm") return `Category ${p.peakCategory ?? 0}, ${p.maxWindKt} kt`;
  if (h.type === "Declaration") return String(p.state ?? "");
  return "";
}

export function SearchBox({ onPick }: Props) {
  const [text, setText] = useState("");
  const [q, setQ] = useState("");
  const [open, setOpen] = useState(false);

  useEffect(() => {
    const t = setTimeout(() => setQ(text.trim()), 200);
    return () => clearTimeout(t);
  }, [text]);

  const results = useQuery({
    queryKey: ["search", "box", q],
    queryFn: () => api.search({ q, types: TYPES, limit: 12 }),
    enabled: q.length >= 2,
  });

  return (
    <div className="search">
      <input
        type="search"
        placeholder="Search storms, hospitals, counties"
        value={text}
        onChange={(e) => {
          setText(e.target.value);
          setOpen(true);
        }}
        onFocus={() => setOpen(true)}
        onBlur={() => setTimeout(() => setOpen(false), 150)}
        aria-label="Search"
      />
      {open && q.length >= 2 && results.data && (
        <ul className="results" role="listbox">
          {results.data.hits.length === 0 && <li className="muted pad">No matches</li>}
          {results.data.hits.map((h) => (
            <li key={`${h.type}/${h.id}`} role="option" aria-selected={false}>
              <button
                onMouseDown={(e) => e.preventDefault()}
                onClick={() => {
                  onPick(h);
                  setOpen(false);
                }}
              >
                <span className="tag">{h.type}</span>
                <span className="grow">{h.title}</span>
                <span className="muted small">{subtitle(h)}</span>
              </button>
            </li>
          ))}
        </ul>
      )}
    </div>
  );
}
