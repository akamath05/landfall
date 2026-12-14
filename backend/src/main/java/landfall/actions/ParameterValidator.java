package landfall.actions;

import java.util.LinkedHashMap;
import java.util.Map;
import landfall.ontology.ActionType;
import landfall.ontology.ActionType.Parameter;

/** Checks action parameters against their declarations in the ontology. */
final class ParameterValidator {
    private ParameterValidator() {}

    static Map<String, String> check(ActionType action, Map<String, Object> params) {
        var errors = new LinkedHashMap<String, String>();
        for (String name : params.keySet()) {
            if (!action.parameters().containsKey(name)) {
                errors.put(name, "unknown parameter");
            }
        }
        action.parameters().forEach((name, def) -> {
            Object v = params.get(name);
            if (v == null || (v instanceof String s && s.isBlank())) {
                if (def.isRequired()) {
                    errors.put(name, "required");
                }
                return;
            }
            String problem = problem(def, v);
            if (problem != null) {
                errors.put(name, problem);
            }
        });
        return errors;
    }

    private static String problem(Parameter def, Object v) {
        switch (def.type()) {
            case STRING, TEXT -> {
                if (!(v instanceof String s)) {
                    return "must be a string";
                }
                if (def.maxLength() != null && s.length() > def.maxLength()) {
                    return "at most " + def.maxLength() + " characters";
                }
                if (def.allowed() != null && !def.allowed().contains(s)) {
                    return "must be one of " + def.allowed();
                }
            }
            case INTEGER -> {
                if (!(v instanceof Integer || v instanceof Long)) {
                    return "must be a whole number";
                }
                if (def.min() != null && ((Number) v).longValue() < def.min()) {
                    return "must be at least " + def.min();
                }
            }
            case DOUBLE -> {
                if (!(v instanceof Number)) {
                    return "must be a number";
                }
            }
            case BOOLEAN -> {
                if (!(v instanceof Boolean)) {
                    return "must be true or false";
                }
            }
            default -> {
                return "unsupported parameter type " + def.type();
            }
        }
        return null;
    }
}
