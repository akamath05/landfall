package landfall.store;

import com.fasterxml.jackson.annotation.JsonRawValue;
import java.util.Map;

/** One object of any type. geometry is GeoJSON text for line/shape types, else null. */
public record OntologyObject(
        String type,
        String id,
        String title,
        Map<String, Object> properties,
        @JsonRawValue String geometry) {

    public OntologyObject withProperties(String newTitle, Map<String, Object> newProperties) {
        return new OntologyObject(type, id, newTitle, newProperties, geometry);
    }
}
