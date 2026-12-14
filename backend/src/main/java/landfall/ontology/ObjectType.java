package landfall.ontology;

import java.util.Map;

/** geometry: "point" (lat/lon properties), "line" or "shape" (GeoJSON), or null. */
public record ObjectType(
        String name,
        String displayName,
        String primaryKey,
        String titleProperty,
        String geometry,
        Map<String, PropertyDef> properties) {

    ObjectType named(String n) {
        return new ObjectType(n, displayName, primaryKey, titleProperty, geometry, properties);
    }

    public boolean hasPointGeometry() {
        return "point".equals(geometry);
    }

    public boolean hasShapeGeometry() {
        return "line".equals(geometry) || "shape".equals(geometry);
    }
}
