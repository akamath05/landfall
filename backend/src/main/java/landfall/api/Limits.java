package landfall.api;

final class Limits {
    static final int MAX = 5000;

    private Limits() {}

    static int clamp(int limit) {
        return Math.max(1, Math.min(limit, MAX));
    }
}
