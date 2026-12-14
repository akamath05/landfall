import { useQuery } from "@tanstack/react-query";
import { useCallback, useEffect, useState } from "react";
import { ActionsLog } from "./components/ActionsLog";
import { MapView, type Layers } from "./components/MapView";
import { ObjectPanel } from "./components/ObjectPanel";
import { SearchBox } from "./components/SearchBox";
import { StormList } from "./components/StormList";
import { StormPanel } from "./components/StormPanel";
import { api, type Hit } from "./lib/api";
import { fixAt, startFix } from "./lib/geo";
import { formatHash, parseHash, type Selection } from "./lib/hash";
import { useStorm } from "./lib/storm";

const FIXES_PER_SECOND = 4;

function useStoredName(): [string, (v: string) => void] {
  const [name, setName] = useState(() => localStorage.getItem("landfall.user") ?? "");
  const set = useCallback((v: string) => {
    setName(v);
    localStorage.setItem("landfall.user", v);
  }, []);
  return [name, set];
}

export default function App() {
  const [initial] = useState(() => parseHash(window.location.hash));
  const [stormId, setStormId] = useState<string | null>(initial.storm);
  const [selected, setSelected] = useState<Selection | null>(initial.object);
  const [t, setT] = useState(0);
  const [playing, setPlaying] = useState(false);
  const [layers, setLayers] = useState<Layers>({ swaths: true, counties: true, hospitals: true, shelters: false });
  const [focus, setFocus] = useState<[number, number] | null>(null);
  const [user, setUser] = useStoredName();

  const ontology = useQuery({ queryKey: ["ontology"], queryFn: api.ontology, staleTime: Infinity });
  const storm = useStorm(stormId, layers.shelters);
  const fixes = storm.fixes.data ?? [];

  // A link that names an object opens with the map on that object.
  const linked = useQuery({
    queryKey: ["object", initial.object?.type, initial.object?.id],
    queryFn: () => api.object(initial.object!.type, initial.object!.id),
    enabled: initial.object !== null,
  });
  useEffect(() => {
    const p = linked.data?.object.properties;
    if (typeof p?.lat === "number" && typeof p.lon === "number") setFocus([p.lon, p.lat]);
  }, [linked.data]);
  const current = fixes.length ? fixAt(fixes, t) : null;

  useEffect(() => {
    const h = formatHash({ storm: stormId, object: selected });
    if (h !== window.location.hash) history.replaceState(null, "", h || window.location.pathname);
  }, [stormId, selected]);

  useEffect(() => {
    setPlaying(false);
    setT(startFix(fixes));
  }, [stormId, fixes.length]);

  useEffect(() => {
    if (!playing) return;
    let last = performance.now();
    let frame = requestAnimationFrame(function step(now) {
      const dt = (now - last) / 1000;
      last = now;
      setT((prev) => {
        const next = prev + dt * FIXES_PER_SECOND;
        if (next >= fixes.length - 1) {
          setPlaying(false);
          return fixes.length - 1;
        }
        return next;
      });
      frame = requestAnimationFrame(step);
    });
    return () => cancelAnimationFrame(frame);
  }, [playing, fixes.length]);

  const pickStorm = (id: string) => {
    setStormId(id);
    setSelected(null);
    setFocus(null);
  };

  const pickHit = (h: Hit) => {
    if (h.type === "Storm") {
      pickStorm(h.id);
      return;
    }
    setSelected({ type: h.type, id: h.id });
    if (typeof h.properties.lat === "number") setFocus([h.properties.lon as number, h.properties.lat]);
  };

  const select = (s: Selection) => {
    if (s.type === "Storm") pickStorm(s.id);
    else setSelected(s);
  };

  return (
    <div className="app">
      <aside className="sidebar">
        <header className="brand">
          <h1>Landfall</h1>
        </header>
        <SearchBox onPick={pickHit} />
        {stormId ? (
          <StormPanel
            data={storm}
            current={current}
            t={t}
            playing={playing}
            layers={layers}
            onBack={() => {
              setStormId(null);
              setSelected(null);
            }}
            onSeek={(v) => {
              setPlaying(false);
              setT(v);
            }}
            onPlay={(v) => {
              if (v && t >= fixes.length - 1) setT(0);
              setPlaying(v);
            }}
            onLayers={setLayers}
            onSelect={select}
          />
        ) : (
          <>
            <StormList onPick={pickStorm} />
            <ActionsLog onSelect={select} />
          </>
        )}
      </aside>
      <main className="main">
        <MapView
          stormId={stormId}
          fixes={fixes}
          current={current}
          swaths={storm.swaths.data ?? []}
          counties={storm.counties.data ?? []}
          hospitals={storm.hospitals.data?.hits ?? []}
          hospitals64={storm.hospitals64.data ?? new Set()}
          shelters={storm.shelters.data?.hits ?? []}
          layers={layers}
          selected={selected}
          focus={focus}
          onSelect={select}
        />
        {selected && (
          <ObjectPanel
            key={`${selected.type}/${selected.id}`}
            selection={selected}
            ontology={ontology.data}
            user={user}
            onUser={setUser}
            onSelect={select}
            onClose={() => setSelected(null)}
          />
        )}
      </main>
    </div>
  );
}
