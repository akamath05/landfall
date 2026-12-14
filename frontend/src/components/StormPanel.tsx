import type { Layers } from "./MapView";
import { day, num, utc } from "../lib/format";
import { INTENSITY_COLORS, intensity, type Fix } from "../lib/geo";
import type { Selection } from "../lib/hash";
import type { StormData } from "../lib/storm";

interface Props {
  data: StormData;
  current: Fix | null;
  t: number;
  playing: boolean;
  layers: Layers;
  onBack: () => void;
  onSeek: (t: number) => void;
  onPlay: (playing: boolean) => void;
  onLayers: (l: Layers) => void;
  onSelect: (s: Selection) => void;
}

const LAYER_NAMES: [keyof Layers, string][] = [
  ["swaths", "Wind swaths"],
  ["counties", "Counties"],
  ["hospitals", "Hospitals"],
  ["shelters", "Shelters (64 kt)"],
];

export function StormPanel(p: Props) {
  const storm = p.data.detail.data?.object;
  const fixes = p.data.fixes.data ?? [];
  const s = storm?.properties ?? {};
  const cat = (s.peakCategory as number) ?? 0;
  const c = p.current;
  const hospitals = p.data.hospitals.data;
  const in64 = p.data.hospitals64.data;
  const evacuating = hospitals?.hits.filter((h) => h.properties.status === "evacuating").length ?? 0;

  return (
    <section className="storm">
      <button className="link back" onClick={p.onBack}>
        All storms
      </button>
      <div className="storm-title">
        <span className="swatch big" style={{ background: INTENSITY_COLORS[intensity(cat > 0 ? "HU" : "TS", cat)] }}>
          {cat > 0 ? cat : "TS"}
        </span>
        <div>
          <h2>{storm?.title ?? "…"}</h2>
          <div className="muted small">
            {day(s.startTime)} – {day(s.endTime)}
          </div>
        </div>
      </div>

      <dl className="facts">
        <dt>Peak wind</dt>
        <dd>{num(s.maxWindKt)} kt</dd>
        <dt>Min pressure</dt>
        <dd>{s.minPressureMb ? `${num(s.minPressureMb)} mb` : "—"}</dd>
        <dt>Counties, 34+ kt</dt>
        <dd>{num(s.countiesAffected)}</dd>
        <dt>Counties, 64+ kt</dt>
        <dd>{num(s.countiesHurricaneForce)}</dd>
        <dt>Population, 64+ kt</dt>
        <dd>{num(s.populationHurricaneForce)}</dd>
        <dt>Hospitals, 34+ kt</dt>
        <dd>{hospitals ? num(hospitals.total) : "—"}</dd>
        <dt>Hospitals, 64+ kt</dt>
        <dd>{in64 ? num(in64.size) : "—"}</dd>
        <dt>Evacuating</dt>
        <dd className={evacuating ? "alert" : ""}>{num(evacuating)}</dd>
      </dl>

      {fixes.length > 1 && (
        <div className="playback">
          <div className="row">
            <button className="play" onClick={() => p.onPlay(!p.playing)} aria-label={p.playing ? "Pause" : "Play"}>
              {p.playing ? "❚❚" : "▶"}
            </button>
            <input
              type="range"
              min={0}
              max={fixes.length - 1}
              step={0.01}
              value={p.t}
              onChange={(e) => p.onSeek(Number(e.target.value))}
              aria-label="Track time"
            />
          </div>
          {c && (
            <div className="now small">
              <span>{utc(c.time)}</span>
              <span>
                {c.status} · {c.windKt} kt{c.pressureMb ? ` · ${c.pressureMb} mb` : ""}
                {c.landfall ? " · landfall" : ""}
              </span>
            </div>
          )}
        </div>
      )}

      <fieldset className="layers">
        {LAYER_NAMES.map(([key, name]) => (
          <label key={key}>
            <input
              type="checkbox"
              checked={p.layers[key]}
              onChange={(e) => p.onLayers({ ...p.layers, [key]: e.target.checked })}
            />
            {name}
          </label>
        ))}
      </fieldset>

      <div className="section-head">
        <h3>FEMA declarations</h3>
        <span className="muted">{p.data.declarations.data?.length ?? ""}</span>
      </div>
      <ul className="list compact">
        {(p.data.declarations.data ?? []).map((d) => (
          <li key={d.object.id}>
            <button onClick={() => p.onSelect({ type: "Declaration", id: d.object.id })}>
              <span className="grow">{d.object.id}</span>
              <span className="muted small">
                {d.object.properties.tribal ? "Tribal" : `${num(d.object.properties.countyCount)} counties`}
              </span>
            </button>
          </li>
        ))}
      </ul>
    </section>
  );
}
