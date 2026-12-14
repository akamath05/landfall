package landfall.actions;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import landfall.ontology.ActionType;
import landfall.ontology.ObjectType;
import landfall.ontology.Ontology;
import landfall.search.SearchOutbox;
import landfall.store.ObjectStore;
import landfall.store.OntologyObject;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Runs actions, the only way objects change. Steps: check parameters, lock the
 * object, check preconditions, apply edits, write the audit entry, all in one
 * transaction; then update the search index.
 */
@Service
public class ActionService {
    public record Result(OntologyObject object, AuditEntry audit) {}

    private final Ontology ontology;
    private final ObjectStore store;
    private final AuditLog auditLog;
    private final SearchOutbox outbox;
    private final TransactionTemplate tx;

    public ActionService(Ontology ontology, ObjectStore store, AuditLog auditLog, SearchOutbox outbox,
                         TransactionTemplate tx) {
        this.ontology = ontology;
        this.store = store;
        this.auditLog = auditLog;
        this.outbox = outbox;
        this.tx = tx;
    }

    public Result apply(String actionName, String objectId, Map<String, Object> params, String actor) {
        ActionType action = ontology.actionType(actionName);
        Map<String, String> errors = new LinkedHashMap<>(ParameterValidator.check(action, params));
        if (actor == null || actor.isBlank() || actor.length() > 64) {
            errors.put("actor", "a user name of 1-64 characters is required");
        }
        if (!errors.isEmpty()) {
            throw new ValidationException(errors);
        }
        ObjectType type = ontology.objectType(action.objectType());

        Result result = tx.execute(status -> {
            OntologyObject current = store.lockForUpdate(type.name(), objectId);
            checkPreconditions(action, current);

            var props = new LinkedHashMap<>(current.properties());
            var before = new LinkedHashMap<String, Object>();
            var after = new LinkedHashMap<String, Object>();
            action.edits().forEach((prop, edit) -> {
                Object value = edit.param() != null ? params.get(edit.param()) : edit.value();
                before.put(prop, current.properties().get(prop));
                after.put(prop, value);
                props.put(prop, value);
            });
            String title = Objects.toString(props.get(type.titleProperty()), current.title());
            OntologyObject updated = current.withProperties(title, props);
            store.update(updated);
            outbox.enqueue(type.name(), objectId);
            AuditEntry entry = auditLog.record(action.name(), type.name(), objectId, actor.strip(), params, before, after);
            return new Result(updated, entry);
        });

        outbox.flush(type.name(), objectId);
        return result;
    }

    private static void checkPreconditions(ActionType action, OntologyObject o) {
        for (ActionType.Precondition c : action.preconditions()) {
            String value = Objects.toString(o.properties().get(c.property()), null);
            if (c.notEquals() != null && c.notEquals().equals(value)) {
                throw new ConflictException(o.title() + " is already " + c.property() + " = " + value);
            }
            if (c.equals() != null && !c.equals().equals(value)) {
                throw new ConflictException(o.title() + " must have " + c.property() + " = " + c.equals());
            }
        }
    }
}
