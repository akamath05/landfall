package landfall.actions;

/** The object is not in a state where the action can run. */
public class ConflictException extends RuntimeException {
    public ConflictException(String message) {
        super(message);
    }
}
