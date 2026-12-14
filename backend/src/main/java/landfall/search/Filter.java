package landfall.search;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** A search filter from the query string: "usLandfall:true", "season>=2004", "season<=2010". */
public record Filter(String field, String op, String value) {
    private static final Pattern FORMAT = Pattern.compile("(\\w+)(:|>=|<=)(.+)");

    public static Filter parse(String s) {
        Matcher m = FORMAT.matcher(s);
        if (!m.matches()) {
            throw new IllegalArgumentException("bad filter '" + s + "', expected field:value, field>=value or field<=value");
        }
        return new Filter(m.group(1), m.group(2), m.group(3));
    }
}
