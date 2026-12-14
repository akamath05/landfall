package landfall.actions;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;
import landfall.ontology.ActionType;
import landfall.ontology.ActionType.Parameter;
import landfall.ontology.PropertyType;
import org.junit.jupiter.api.Test;

class ParameterValidatorTest {
    static final ActionType ACTION = new ActionType("act", "Act", "Thing",
            Map.of(
                    "reason", new Parameter(PropertyType.STRING, true, 10, null, null),
                    "level", new Parameter(PropertyType.STRING, false, null, null, List.of("low", "high")),
                    "count", new Parameter(PropertyType.INTEGER, false, null, 0, null)),
            List.of(), Map.of());

    @Test
    void acceptsValidParameters() {
        assertThat(ParameterValidator.check(ACTION, Map.of("reason", "surge", "level", "high", "count", 3))).isEmpty();
    }

    @Test
    void requiredMeansNonBlank() {
        assertThat(ParameterValidator.check(ACTION, Map.of("reason", "   "))).containsEntry("reason", "required");
        assertThat(ParameterValidator.check(ACTION, Map.of())).containsEntry("reason", "required");
    }

    @Test
    void checksLengthEnumTypeAndMin() {
        var errors = ParameterValidator.check(ACTION,
                Map.of("reason", "x".repeat(11), "level", "extreme", "count", -1));
        assertThat(errors)
                .containsEntry("reason", "at most 10 characters")
                .containsEntry("level", "must be one of [low, high]")
                .containsEntry("count", "must be at least 0");
        assertThat(ParameterValidator.check(ACTION, Map.of("reason", "ok", "count", "3")))
                .containsEntry("count", "must be a whole number");
    }

    @Test
    void rejectsUnknownParameters() {
        assertThat(ParameterValidator.check(ACTION, Map.of("reason", "ok", "extra", 1)))
                .containsEntry("extra", "unknown parameter");
    }
}
