package landfall.ontology;

import com.fasterxml.jackson.annotation.JsonProperty;
import java.util.List;
import java.util.Map;

public record ActionType(
        String name,
        String displayName,
        String objectType,
        Map<String, Parameter> parameters,
        List<Precondition> preconditions,
        Map<String, Edit> edits) {

    public record Parameter(
            PropertyType type,
            Boolean required,
            Integer maxLength,
            Integer min,
            @JsonProperty("enum") List<String> allowed) {

        public boolean isRequired() {
            return Boolean.TRUE.equals(required);
        }
    }

    /** The object's property must (not) equal a value before the action can run. */
    public record Precondition(String property, String equals, String notEquals) {}

    /** Set a property to a constant value or to one of the action's parameters. */
    public record Edit(String value, String param) {}

    ActionType named(String n) {
        return new ActionType(n, displayName, objectType, parameters,
                preconditions == null ? List.of() : preconditions, edits);
    }
}
