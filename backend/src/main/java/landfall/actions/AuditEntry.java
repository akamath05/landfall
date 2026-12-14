package landfall.actions;

import java.time.Instant;
import java.util.Map;

/** One row of the action log: who ran which action on which object, when, and what changed. */
public record AuditEntry(
        long id,
        String actionType,
        String objectType,
        String objectId,
        String actor,
        Map<String, Object> parameters,
        Map<String, Object> before,
        Map<String, Object> after,
        Instant createdAt) {}
