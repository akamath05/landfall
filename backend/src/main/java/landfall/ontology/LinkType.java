package landfall.ontology;

import java.util.Map;

public record LinkType(
        String name,
        String displayName,
        String reverseDisplayName,
        String from,
        String to,
        String cardinality,
        Map<String, PropertyDef> properties) {

    LinkType named(String n) {
        return new LinkType(n, displayName, reverseDisplayName, from, to, cardinality,
                properties == null ? Map.of() : properties);
    }
}
