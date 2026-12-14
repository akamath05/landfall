import {
  Map as MapLibre,
  NavigationControl,
  Popup,
  type ExpressionSpecification,
  type GeoJSONSource,
  type MapLayerMouseEvent,
  setWorkerUrl,
} from "maplibre-gl";
import "maplibre-gl/dist/maplibre-gl.css";
import workerUrl from "maplibre-gl/dist/maplibre-gl-worker.mjs?url";
import { useEffect, useRef, useState } from "react";
import type { Hit, LinkedObject } from "../lib/api";
import {
  BAND_COLORS,
  INTENSITY_COLORS,
  WIND_BANDS,
  bounds,
  intensity,
  trackSegments,
  windField,
  type Fix,
} from "../lib/geo";
import type { Selection } from "../lib/hash";

// The bundle moves maplibre out of node_modules, so tell it where its worker went.
setWorkerUrl(workerUrl);

const STYLE = "https://tiles.openfreemap.org/styles/positron";
const EMPTY: GeoJSON.FeatureCollection = { type: "FeatureCollection", features: [] };

export interface Layers {
  swaths: boolean;
  counties: boolean;
  hospitals: boolean;
  shelters: boolean;
}

interface Props {
  stormId: string | null;
  fixes: Fix[];
  current: Fix | null;
  swaths: LinkedObject[];
  counties: LinkedObject[];
  hospitals: Hit[];
  hospitals64: Set<string>;
  shelters: Hit[];
  layers: Layers;
  selected: Selection | null;
  focus: [number, number] | null;
  onSelect: (s: Selection) => void;
}

function match(prop: string, colors: Record<string | number, string>, fallback: string) {
  const pairs = Object.entries(colors).flatMap(([k, v]) => [isNaN(Number(k)) ? k : Number(k), v]);
  return ["match", ["get", prop], ...pairs, fallback] as unknown as ExpressionSpecification;
}

function points(hits: Hit[], extra: (h: Hit) => Record<string, unknown> = () => ({})): GeoJSON.FeatureCollection {
  return {
    type: "FeatureCollection",
    features: hits
      .filter((h) => typeof h.properties.lat === "number")
      .map((h) => ({
        type: "Feature",
        properties: { id: h.id, type: h.type, title: h.title, status: h.properties.status, ...extra(h) },
        geometry: { type: "Point", coordinates: [h.properties.lon as number, h.properties.lat as number] },
      })),
  };
}

function shapes(rows: LinkedObject[], props: (r: LinkedObject) => Record<string, unknown>): GeoJSON.FeatureCollection {
  return {
    type: "FeatureCollection",
    features: rows
      .filter((r) => r.object.geometry)
      .map((r) => ({ type: "Feature", properties: props(r), geometry: r.object.geometry! })),
  };
}

// Area fills fade out as the map zooms in, so streets and labels stay readable.
const fade = (o: number) =>
  ["interpolate", ["linear"], ["zoom"], 5, o, 9, o / 5] as unknown as ExpressionSpecification;

function addLayers(map: MapLibre) {
  for (const id of ["counties", "swaths", "track", "fixes", "wind", "eye", "shelters", "hospitals", "selected"]) {
    map.addSource(id, { type: "geojson", data: EMPTY });
  }
  const band = match("windKt", BAND_COLORS, "#999");
  map.addLayer({ id: "counties-fill", type: "fill", source: "counties", paint: { "fill-color": band, "fill-opacity": fade(0.14) } });
  map.addLayer({ id: "counties-line", type: "line", source: "counties", paint: { "line-color": band, "line-width": 0.6, "line-opacity": 0.6 } });
  map.addLayer({ id: "swaths-fill", type: "fill", source: "swaths", paint: { "fill-color": band, "fill-opacity": fade(0.08) } });
  map.addLayer({ id: "swaths-line", type: "line", source: "swaths", paint: { "line-color": band, "line-width": 1.2, "line-dasharray": [2, 2] } });
  map.addLayer({ id: "wind-fill", type: "fill", source: "wind", paint: { "fill-color": band, "fill-opacity": fade(0.3) } });
  map.addLayer({ id: "wind-line", type: "line", source: "wind", paint: { "line-color": band, "line-width": 1 } });
  const level = match("intensity", INTENSITY_COLORS, "#888");
  map.addLayer({ id: "track", type: "line", source: "track", layout: { "line-cap": "round" }, paint: { "line-color": level, "line-width": 3 } });
  map.addLayer({
    id: "fixes",
    type: "circle",
    source: "fixes",
    paint: {
      "circle-color": level,
      "circle-radius": ["case", ["get", "landfall"], 5, 2.5],
      "circle-stroke-color": "#1f2a37",
      "circle-stroke-width": ["case", ["get", "landfall"], 1.5, 0],
    },
  });
  map.addLayer({
    id: "shelters",
    type: "circle",
    source: "shelters",
    paint: { "circle-color": "#2f7d5b", "circle-radius": ["interpolate", ["linear"], ["zoom"], 5, 1.5, 10, 4], "circle-opacity": 0.8 },
  });
  map.addLayer({
    id: "hospitals",
    type: "circle",
    source: "hospitals",
    paint: {
      "circle-color": ["match", ["get", "status"], "evacuating", "#c8333a", "#1f4e79"],
      "circle-radius": [
        "interpolate", ["linear"], ["zoom"],
        4, ["case", ["get", "in64"], 3, 2],
        9, ["case", ["get", "in64"], 7, 5],
      ],
      "circle-stroke-color": "#fff",
      "circle-stroke-width": ["interpolate", ["linear"], ["zoom"], 4, 0.5, 9, 1],
    },
  });
  map.addLayer({
    id: "eye",
    type: "circle",
    source: "eye",
    paint: { "circle-color": "#1f2a37", "circle-radius": 5, "circle-stroke-color": "#fff", "circle-stroke-width": 2 },
  });
  map.addLayer({
    id: "selected",
    type: "circle",
    source: "selected",
    paint: { "circle-color": "rgba(0,0,0,0)", "circle-radius": 10, "circle-stroke-color": "#111", "circle-stroke-width": 2 },
  });
}

export function MapView(p: Props) {
  const el = useRef<HTMLDivElement>(null);
  const mapRef = useRef<MapLibre | null>(null);
  const [ready, setReady] = useState(false);
  const onSelect = useRef(p.onSelect);
  onSelect.current = p.onSelect;

  useEffect(() => {
    const map = new MapLibre({
      container: el.current!,
      style: STYLE,
      center: [-84, 29],
      zoom: 4.2,
      attributionControl: { compact: true },
    });
    map.addControl(new NavigationControl({ showCompass: false }), "bottom-right");
    map.on("load", () => {
      addLayers(map);
      setReady(true);
    });
    const popup = new Popup({ closeButton: false, closeOnClick: false, offset: 8 });
    for (const layer of ["hospitals", "shelters", "counties-fill"]) {
      map.on("click", layer, (e: MapLayerMouseEvent) => {
        const f = e.features?.[0];
        if (!f) return;
        const props = f.properties as Record<string, string>;
        onSelect.current(layer === "counties-fill" ? { type: "County", id: props.fips } : { type: props.type, id: props.id });
      });
      if (layer !== "counties-fill") {
        map.on("mouseenter", layer, (e: MapLayerMouseEvent) => {
          map.getCanvas().style.cursor = "pointer";
          const f = e.features?.[0];
          if (f) popup.setLngLat(e.lngLat).setText(String(f.properties.title)).addTo(map);
        });
        map.on("mouseleave", layer, () => {
          map.getCanvas().style.cursor = "";
          popup.remove();
        });
      }
    }
    mapRef.current = map;
    return () => map.remove();
  }, []);

  const set = (id: string, data: GeoJSON.FeatureCollection) => {
    (mapRef.current?.getSource(id) as GeoJSONSource | undefined)?.setData(data);
  };

  useEffect(() => {
    if (!ready) return;
    set("track", trackSegments(p.fixes));
    set("fixes", {
      type: "FeatureCollection",
      features: p.fixes.map((f) => ({
        type: "Feature",
        properties: { intensity: intensity(f.status, f.category), landfall: f.landfall },
        geometry: { type: "Point", coordinates: [f.lon, f.lat] },
      })),
    });
  }, [ready, p.fixes]);

  // Fit the map to a newly selected storm's track, unless it is following an object.
  useEffect(() => {
    if (!ready || p.fixes.length === 0 || p.focus) return;
    const b = bounds(p.fixes.map((f) => [f.lon, f.lat]));
    if (b) mapRef.current!.fitBounds(b, { padding: 48, duration: 600 });
  }, [ready, p.stormId, p.fixes.length > 0]);

  useEffect(() => {
    if (!ready) return;
    const c = p.current;
    const features: GeoJSON.Feature[] = [];
    if (c) {
      for (const band of WIND_BANDS) {
        const poly = windField(c.lat, c.lon, c[`r${band}`]);
        if (poly) features.push({ type: "Feature", properties: { windKt: band }, geometry: poly });
      }
    }
    set("wind", { type: "FeatureCollection", features });
    set("eye", c ? { type: "FeatureCollection", features: [{ type: "Feature", properties: {}, geometry: { type: "Point", coordinates: [c.lon, c.lat] } }] } : EMPTY);
  }, [ready, p.current]);

  useEffect(() => {
    if (!ready) return;
    set("swaths", p.layers.swaths ? shapes(p.swaths, (r) => ({ windKt: r.object.properties.windKt })) : EMPTY);
    set(
      "counties",
      p.layers.counties
        ? shapes(p.counties, (r) => ({ fips: r.object.id, windKt: r.linkProperties.windKt }))
        : EMPTY,
    );
  }, [ready, p.swaths, p.counties, p.layers.swaths, p.layers.counties]);

  useEffect(() => {
    if (!ready) return;
    set("hospitals", p.layers.hospitals ? points(p.hospitals, (h) => ({ in64: p.hospitals64.has(h.id) })) : EMPTY);
  }, [ready, p.hospitals, p.hospitals64, p.layers.hospitals]);

  useEffect(() => {
    if (!ready) return;
    set("shelters", p.layers.shelters ? points(p.shelters) : EMPTY);
  }, [ready, p.shelters, p.layers.shelters]);

  useEffect(() => {
    if (!ready) return;
    const hit = [...p.hospitals, ...p.shelters].find((h) => p.selected && h.type === p.selected.type && h.id === p.selected.id);
    set("selected", hit ? points([hit]) : EMPTY);
  }, [ready, p.selected, p.hospitals, p.shelters]);

  useEffect(() => {
    if (ready && p.focus) mapRef.current!.flyTo({ center: p.focus, zoom: Math.max(mapRef.current!.getZoom(), 9) });
  }, [ready, p.focus]);

  return <div ref={el} className="map" data-testid="map" />;
}
