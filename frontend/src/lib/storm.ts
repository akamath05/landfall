import { useQuery } from "@tanstack/react-query";
import { api, type LinkedObject } from "./api";
import type { Fix } from "./geo";

export function toFix(l: LinkedObject): Fix {
  const p = l.object.properties;
  return {
    time: Date.parse(p.time as string),
    lat: p.lat as number,
    lon: p.lon as number,
    windKt: (p.windKt as number) ?? 0,
    pressureMb: (p.pressureMb as number) ?? null,
    status: p.status as string,
    category: (p.category as number) ?? 0,
    landfall: p.landfall === true,
    r34: (p.r34 as number[]) ?? null,
    r50: (p.r50 as number[]) ?? null,
    r64: (p.r64 as number[]) ?? null,
  };
}

/** Everything the map and storm panel need for one storm. */
export function useStorm(stormId: string | null, showShelters: boolean) {
  const on = stormId !== null;
  const id = stormId ?? "";

  const detail = useQuery({ queryKey: ["object", "Storm", id], queryFn: () => api.object("Storm", id), enabled: on });

  const fixes = useQuery({
    queryKey: ["linked", "Storm", id, "stormTrack"],
    queryFn: () => api.linked("Storm", id, "stormTrack", 2000),
    select: (rows) => rows.map(toFix).sort((a, b) => a.time - b.time),
    enabled: on,
  });

  const swaths = useQuery({
    queryKey: ["linked", "Storm", id, "stormSwath"],
    queryFn: () => api.linked("Storm", id, "stormSwath"),
    enabled: on,
  });

  const counties = useQuery({
    queryKey: ["linked", "Storm", id, "stormAffectsCounty"],
    queryFn: () => api.linked("Storm", id, "stormAffectsCounty", 5000),
    enabled: on,
  });

  const declarations = useQuery({
    queryKey: ["linked", "Storm", id, "declarationForStorm"],
    queryFn: () => api.linked("Storm", id, "declarationForStorm"),
    enabled: on,
  });

  const bands = new Set((swaths.data ?? []).map((s) => s.object.properties.windKt as number));

  const hospitals = useQuery({
    queryKey: ["within", "Hospital", `${id}-34`],
    queryFn: () => api.within("Hospital", "WindSwath", `${id}-34`),
    enabled: bands.has(34),
  });

  const hospitals64 = useQuery({
    queryKey: ["within", "Hospital", `${id}-64`],
    queryFn: () => api.within("Hospital", "WindSwath", `${id}-64`),
    select: (r) => new Set(r.hits.map((h) => h.id)),
    enabled: bands.has(64),
  });

  const shelters = useQuery({
    queryKey: ["within", "Shelter", `${id}-64`],
    queryFn: () => api.within("Shelter", "WindSwath", `${id}-64`),
    enabled: showShelters && bands.has(64),
  });

  return { detail, fixes, swaths, counties, declarations, hospitals, hospitals64, shelters };
}

export type StormData = ReturnType<typeof useStorm>;
