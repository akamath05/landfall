package landfall.search;

import java.util.List;
import landfall.store.ObjectStore;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Keeps Elasticsearch in step with writes to Postgres. A write queues the object in
 * the same transaction; after commit we index it and clear the row. If Elasticsearch
 * is down, the row stays and the scheduled retry picks it up.
 */
@Component
public class SearchOutbox {
    private static final Logger log = LoggerFactory.getLogger(SearchOutbox.class);

    private final JdbcClient jdbc;
    private final ObjectStore store;
    private final SearchIndex index;

    public SearchOutbox(JdbcClient jdbc, ObjectStore store, SearchIndex index) {
        this.jdbc = jdbc;
        this.store = store;
        this.index = index;
    }

    /** Call inside the transaction that changed the object. */
    public void enqueue(String type, String id) {
        jdbc.sql("insert into search_outbox (type, id) values (?, ?) on conflict (type, id) do update set queued_at = now()")
                .params(type, id)
                .update();
    }

    /** Indexes one queued object; returns false and leaves it queued if that fails. */
    public boolean flush(String type, String id) {
        try {
            index.index(store.get(type, id));
            jdbc.sql("delete from search_outbox where type = ? and id = ?").params(type, id).update();
            return true;
        } catch (RuntimeException e) {
            log.warn("search update for {} {} failed, will retry: {}", type, id, e.getMessage());
            return false;
        }
    }

    @Scheduled(fixedDelayString = "${landfall.outbox-retry-ms:30000}")
    public int flushAll() {
        List<String[]> pending = jdbc.sql("select type, id from search_outbox order by queued_at limit 500")
                .query((rs, i) -> new String[] {rs.getString(1), rs.getString(2)})
                .list();
        int done = 0;
        for (String[] p : pending) {
            if (flush(p[0], p[1])) {
                done++;
            }
        }
        return done;
    }
}
