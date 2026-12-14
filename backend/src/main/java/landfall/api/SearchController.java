package landfall.api;

import java.util.List;
import landfall.search.Filter;
import landfall.search.SearchIndex;
import landfall.search.SearchResult;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api")
class SearchController {
    private final SearchIndex search;

    SearchController(SearchIndex search) {
        this.search = search;
    }

    /** GET /api/search?q=ian&type=Storm&filter=usLandfall:true&filter=season>=2004&sort=season:desc */
    @GetMapping("/search")
    SearchResult search(@RequestParam(defaultValue = "") String q,
                        @RequestParam(name = "type", defaultValue = "") List<String> types,
                        @RequestParam(name = "filter", defaultValue = "") List<String> filters,
                        @RequestParam(required = false) String sort,
                        @RequestParam(defaultValue = "20") int limit) {
        return search.search(q, types, parse(filters), sort, Limits.clamp(limit));
    }

    /** GET /api/near?type=Hospital&lat=26.6&lon=-81.9&radiusMi=50 */
    @GetMapping("/near")
    SearchResult near(@RequestParam String type, @RequestParam double lat, @RequestParam double lon,
                      @RequestParam double radiusMi, @RequestParam(defaultValue = "500") int limit) {
        if (radiusMi <= 0 || radiusMi > 500) {
            throw new IllegalArgumentException("radiusMi must be between 0 and 500");
        }
        return search.near(type, lat, lon, radiusMi, Limits.clamp(limit));
    }

    /** GET /api/within?type=Hospital&shapeType=WindSwath&shapeId=AL092022-64 */
    @GetMapping("/within")
    SearchResult within(@RequestParam String type, @RequestParam String shapeType, @RequestParam String shapeId,
                        @RequestParam(name = "filter", defaultValue = "") List<String> filters,
                        @RequestParam(defaultValue = "2000") int limit) {
        return search.within(type, shapeType, shapeId, parse(filters), Limits.clamp(limit));
    }

    private static List<Filter> parse(List<String> filters) {
        return filters.stream().filter(f -> !f.isBlank()).map(Filter::parse).toList();
    }
}
