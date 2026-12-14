package landfall.actions;

import java.util.Map;

/** Bad action parameters: field name -> problem. */
public class ValidationException extends RuntimeException {
    private final Map<String, String> fields;

    public ValidationException(Map<String, String> fields) {
        super("invalid parameters: " + fields);
        this.fields = fields;
    }

    public Map<String, String> fields() {
        return fields;
    }
}
