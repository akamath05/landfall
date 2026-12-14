package landfall.actions;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.List;
import java.util.Map;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

/** Append-only: entries are inserted and read, never updated or deleted. */
@Repository
public class AuditLog {
    private static final TypeReference<Map<String, Object>> MAP = new TypeReference<>() {};
    private static final String COLUMNS =
            "id, action_type, object_type, object_id, actor, parameters, before, after, created_at";

    private final JdbcClient jdbc;
    private final JsonMapper json;

    public AuditLog(JdbcClient jdbc, JsonMapper json) {
        this.jdbc = jdbc;
        this.json = json;
    }

    AuditEntry record(String action, String objectType, String objectId, String actor,
                      Map<String, Object> params, Map<String, Object> before, Map<String, Object> after) {
        return jdbc.sql("insert into action_log (action_type, object_type, object_id, actor, parameters, before, after)"
                        + " values (?, ?, ?, ?, ?::jsonb, ?::jsonb, ?::jsonb) returning " + COLUMNS)
                .params(action, objectType, objectId, actor,
                        json.writeValueAsString(params), json.writeValueAsString(before), json.writeValueAsString(after))
                .query(this::entry)
                .single();
    }

    public List<AuditEntry> forObject(String objectType, String objectId, int limit) {
        return jdbc.sql("select " + COLUMNS + " from action_log where object_type = ? and object_id = ?"
                        + " order by created_at desc, id desc limit ?")
                .params(objectType, objectId, limit)
                .query(this::entry)
                .list();
    }

    public List<AuditEntry> recent(int limit) {
        return jdbc.sql("select " + COLUMNS + " from action_log order by created_at desc, id desc limit ?")
                .param(limit)
                .query(this::entry)
                .list();
    }

    private AuditEntry entry(ResultSet rs, int row) throws SQLException {
        return new AuditEntry(
                rs.getLong("id"),
                rs.getString("action_type"),
                rs.getString("object_type"),
                rs.getString("object_id"),
                rs.getString("actor"),
                json.readValue(rs.getString("parameters"), MAP),
                json.readValue(rs.getString("before"), MAP),
                json.readValue(rs.getString("after"), MAP),
                rs.getTimestamp("created_at").toInstant());
    }
}
