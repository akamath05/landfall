package landfall.api;

import java.util.List;
import java.util.Map;
import landfall.actions.ActionService;
import landfall.actions.AuditEntry;
import landfall.actions.AuditLog;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/actions")
class ActionController {
    /** The caller's name; a real deployment would take it from the login session instead. */
    static final String USER_HEADER = "X-Landfall-User";

    record ActionRequest(String objectId, Map<String, Object> parameters) {}

    private final ActionService actions;
    private final AuditLog auditLog;

    ActionController(ActionService actions, AuditLog auditLog) {
        this.actions = actions;
        this.auditLog = auditLog;
    }

    @PostMapping("/{action}")
    ActionService.Result apply(@PathVariable String action, @RequestBody ActionRequest body,
                               @RequestHeader(name = USER_HEADER, required = false) String user) {
        if (body.objectId() == null || body.objectId().isBlank()) {
            throw new IllegalArgumentException("objectId is required");
        }
        return actions.apply(action, body.objectId(), body.parameters() == null ? Map.of() : body.parameters(), user);
    }

    @GetMapping("/log")
    List<AuditEntry> log(@RequestParam(required = false) String objectType,
                         @RequestParam(required = false) String objectId,
                         @RequestParam(defaultValue = "50") int limit) {
        int n = Math.max(1, Math.min(limit, 500));
        if (objectType != null && objectId != null) {
            return auditLog.forObject(objectType, objectId, n);
        }
        return auditLog.recent(n);
    }
}
