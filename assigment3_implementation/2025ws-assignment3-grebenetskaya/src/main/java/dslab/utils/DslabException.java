package dslab.utils;

/**
 * A custom runtime exception used to indicate errors within the DSLab components.
 */
public class DslabException extends RuntimeException{
  /**
   * Constructs a DslabException with the specified detail message.
   *
   * @param message the detail message.
   */
  public DslabException(String message) {
    super(message);
  }

  /**
   * Constructs a DslabException with the specified detail message and cause.
   *
   * @param message the detail message.
   * @param cause the cause of the exception.
   */
  public DslabException(String message, Throwable cause) {
    super(message, cause);
  }
}
