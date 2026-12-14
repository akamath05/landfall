import { bounds, fixAt, intensity, startFix, trackSegments, windField, type Fix } from "./geo";

function fix(over: Partial<Fix>): Fix {
  return {
    time: 0, lat: 26, lon: -82, windKt: 50, pressureMb: null, status: "TS", category: 0,
    landfall: false, r34: null, r50: null, r64: null, ...over,
  };
}

describe("windField", () => {
  it("returns null without radii", () => {
    expect(windField(26, -82, null)).toBeNull();
    expect(windField(26, -82, [0, 0, 0, 0])).toBeNull();
  });

  it("puts each quadrant's radius on its own side", () => {
    // 60 nm is one degree of latitude.
    const poly = windField(0, 0, [60, 0, 0, 120])!;
    const ring = poly.coordinates[0];
    expect(ring[0]).toEqual(ring[ring.length - 1]);
    const north = Math.max(...ring.map(([, y]) => y));
    const west = Math.min(...ring.map(([x]) => x));
    const east = Math.max(...ring.map(([x]) => x));
    expect(north).toBeCloseTo(2, 5); // the NW radius is the larger one at due north
    expect(west).toBeCloseTo(-2, 5);
    expect(east).toBeCloseTo(1, 5);
  });
});

describe("fixAt", () => {
  const a = fix({ time: 0, lat: 20, lon: -80, windKt: 60, r34: [100, 100, 100, 100] });
  const b = fix({ time: 6 * 3600e3, lat: 22, lon: -82, windKt: 80, r34: [200, 200, 200, 200] });

  it("returns fixes as-is at whole indexes", () => {
    expect(fixAt([a, b], 0)).toBe(a);
    expect(fixAt([a, b], 1)).toBe(b);
    expect(fixAt([a, b], 7)).toBe(b);
  });

  it("interpolates position, wind and radii between fixes", () => {
    const m = fixAt([a, b], 0.5);
    expect(m.lat).toBeCloseTo(21);
    expect(m.lon).toBeCloseTo(-81);
    expect(m.windKt).toBe(70);
    expect(m.r34).toEqual([150, 150, 150, 150]);
    expect(m.time).toBe(3 * 3600e3);
  });
});

describe("startFix", () => {
  it("opens at the strongest landfall", () => {
    const fixes = [
      fix({ windKt: 140 }),
      fix({ windKt: 110, landfall: true }),
      fix({ windKt: 130, landfall: true }),
      fix({ windKt: 70, landfall: true }),
    ];
    expect(startFix(fixes)).toBe(2);
  });

  it("falls back to the peak, then to the start", () => {
    expect(startFix([fix({ windKt: 40 }), fix({ windKt: 90 }), fix({ windKt: 60 })])).toBe(1);
    expect(startFix([])).toBe(0);
  });
});

describe("track helpers", () => {
  it("colors each segment by the intensity at its start", () => {
    const fc = trackSegments([fix({ status: "HU", category: 4 }), fix({}), fix({ status: "TD" })]);
    expect(fc.features.map((f) => f.properties!.intensity)).toEqual(["C4", "TS"]);
  });

  it("classifies intensity", () => {
    expect(intensity("HU", 7)).toBe("C5");
    expect(intensity("SS", 0)).toBe("TS");
    expect(intensity("EX", 0)).toBe("TD");
  });

  it("computes bounds", () => {
    expect(bounds([])).toBeNull();
    expect(bounds([[-82, 26], [-80, 30], [-90, 20]])).toEqual([-90, 20, -80, 30]);
  });
});
