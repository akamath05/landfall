package landfall.ontology;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonValue;
import java.util.Locale;

public enum PropertyType {
    STRING, TEXT, INTEGER, DOUBLE, BOOLEAN, TIMESTAMP, STRING_ARRAY, INTEGER_ARRAY;

    @JsonCreator
    public static PropertyType parse(String s) {
        return valueOf(s.toUpperCase(Locale.ROOT));
    }

    @JsonValue
    public String json() {
        return name().toLowerCase(Locale.ROOT);
    }
}
