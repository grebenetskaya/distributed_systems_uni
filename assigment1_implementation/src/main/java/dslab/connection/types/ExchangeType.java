package dslab.connection.types;

/**
 * Enum for the different exchange types.
 */
public enum ExchangeType {
  DEFAULT, DIRECT, FANOUT, TOPIC;

  public String proto() {
    return name().toLowerCase();
  }
}
