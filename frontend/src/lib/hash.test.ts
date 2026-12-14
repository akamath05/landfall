import { formatHash, parseHash } from "./hash";
import { url } from "./api";

describe("hash routes", () => {
  it("round-trips a storm and an object", () => {
    const r = { storm: "AL092022", object: { type: "Hospital", id: "100244" } };
    expect(formatHash(r)).toBe("#storm=AL092022&object=Hospital/100244");
    expect(parseHash(formatHash(r))).toEqual(r);
  });

  it("ignores a malformed object", () => {
    expect(parseHash("#object=Hospital")).toEqual({ storm: null, object: null });
    expect(formatHash({ storm: null, object: null })).toBe("");
  });
});

describe("url", () => {
  it("repeats array params and drops empty ones", () => {
    expect(url("/api/search", { q: "ian", type: ["Storm", "County"], sort: undefined, filter: "" })).toBe(
      "/api/search?q=ian&type=Storm&type=County",
    );
    expect(url("/api/stats")).toBe("/api/stats");
  });
});
