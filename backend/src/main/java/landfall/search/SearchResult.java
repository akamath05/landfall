package landfall.search;

import java.util.List;
import java.util.Map;

public record SearchResult(long total, List<Hit> hits) {
    /** distanceMi is set for distance searches only. */
    public record Hit(String type, String id, String title, Map<String, Object> properties, Double distanceMi) {}
}
