package landfall.store;

import java.util.Map;

/** An object reached by following a link, with the link's own properties. */
public record LinkedObject(OntologyObject object, Map<String, Object> linkProperties) {}
