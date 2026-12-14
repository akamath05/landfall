/** One best-track fix, as the TrackPoint objects store it. */
export interface Fix {
  time: number; // epoch ms
  lat: number;
  lon: number;
  windKt: number;
  pressureMb: number | null;
  status: string;
  category: number;
  landfall: boolean;
  r34: number[] | null;
  r50: number[] | null;
  r64: number[] | null;
}

/** Index to open a storm at: its strongest landfall, or its peak if it never made one. */
export function startFix(fixes: Fix[]): number {
  const anyLandfall = fixes.some((f) => f.landfall);
  let best = -1;
  fixes.forEach((f, i) => {
    if (anyLandfall && !f.landfall) return;
    if (best < 0 || f.windKt > fixes[best].windKt) best = i;
  });
  return Math.max(best, 0);
}

export const WIND_BANDS = [34, 50, 64] as const;
export type WindBand = (typeof WIND_BANDS)[number];

export const BAND_COLORS: Record<WindBand, string> = {
  34: "#e9b949",
  50: "#e8843a",
  64: "#c8333a",
};

/** Intensity classes used for track colors. */
export type Intensity = "TD" | "TS" | "C1" | "C2" | "C3" | "C4" | "C5";

export const INTENSITY_COLORS: Record<Intensity, string> = {
  TD: "#8a96a3",
  TS: "#3d84c6",
  C1: "#e9b949",
  C2: "#e8963a",
  C3: "#e0663a",
  C4: "#c8333a",
  C5: "#8e1f5c",
};

export function intensity(status: string, category: number): Intensity {
  if (status === "HU" && category >= 1) return `C${Math.min(category, 5)}` as Intensity;
  if (status === "TS" || status === "SS") return "TS";
  return "TD";
}

const NM_PER_DEG = 60;

/**
 * Area with winds of at least one band around a fix. HURDAT2 gives a radius per
 * quadrant (NE, SE, SW, NW), so the outline is four quarter circles.
 */
export function windField(lat: number, lon: number, radii: number[] | null, stepDeg = 5): GeoJSON.Polygon | null {
  if (!radii || Math.max(...radii) <= 0) return null;
  const cosLat = Math.max(Math.cos((lat * Math.PI) / 180), 0.1);
  const ring: [number, number][] = [];
  radii.forEach((r, q) => {
    for (let b = 90 * q; b <= 90 * q + 90; b += stepDeg) {
      const rad = (b * Math.PI) / 180;
      ring.push([lon + (r * Math.sin(rad)) / (NM_PER_DEG * cosLat), lat + (r * Math.cos(rad)) / NM_PER_DEG]);
    }
  });
  ring.push(ring[0]);
  return { type: "Polygon", coordinates: [ring] };
}

function lerp(a: number, b: number, f: number): number {
  return a + (b - a) * f;
}

function lerpRadii(a: number[] | null, b: number[] | null, f: number): number[] | null {
  if (!a || !b) return f < 0.5 ? a : b;
  return a.map((v, i) => lerp(v, b[i], f));
}

/** The storm's state at a fractional index into its fixes, for smooth playback. */
export function fixAt(fixes: Fix[], t: number): Fix {
  const i = Math.max(0, Math.min(Math.floor(t), fixes.length - 1));
  const a = fixes[i];
  const b = fixes[Math.min(i + 1, fixes.length - 1)];
  const f = Math.min(Math.max(t - i, 0), 1);
  if (a === b || f === 0) return a;
  return {
    ...(f < 0.5 ? a : b),
    time: lerp(a.time, b.time, f),
    lat: lerp(a.lat, b.lat, f),
    lon: lerp(a.lon, b.lon, f),
    windKt: Math.round(lerp(a.windKt, b.windKt, f)),
    r34: lerpRadii(a.r34, b.r34, f),
    r50: lerpRadii(a.r50, b.r50, f),
    r64: lerpRadii(a.r64, b.r64, f),
    landfall: false,
  };
}

/** Track as line segments, each colored by the intensity at its start. */
export function trackSegments(fixes: Fix[]): GeoJSON.FeatureCollection {
  const features: GeoJSON.Feature[] = [];
  for (let i = 0; i + 1 < fixes.length; i++) {
    const a = fixes[i];
    const b = fixes[i + 1];
    features.push({
      type: "Feature",
      properties: { intensity: intensity(a.status, a.category) },
      geometry: { type: "LineString", coordinates: [[a.lon, a.lat], [b.lon, b.lat]] },
    });
  }
  return { type: "FeatureCollection", features };
}

/** Bounding box of a set of coordinates: [west, south, east, north]. */
export function bounds(coords: [number, number][]): [number, number, number, number] | null {
  if (coords.length === 0) return null;
  let w = Infinity, s = Infinity, e = -Infinity, n = -Infinity;
  for (const [x, y] of coords) {
    w = Math.min(w, x);
    s = Math.min(s, y);
    e = Math.max(e, x);
    n = Math.max(n, y);
  }
  return [w, s, e, n];
}
