package dslab.dns;

import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;

public class DRegistry {
  private final ConcurrentMap<String, String> mappings = new ConcurrentHashMap<>();

  /**
   * Registers a domain name with an IP:Port address.
   *
   * @param name The domain name (e.g., "broker.com").
   * @param address The IP:Port address (e.g., "192.168.1.10:8080").
   */
  public void register(String name, String address) {
    mappings.put(name, address);
  }
  /**
   * Resolves a domain name to its IP:Port address.
   *
   * @param name The domain name.
   * @return The IP:Port address, or null if not found.
   */
  public String resolve(String name) {
    return mappings.get(name);
  }

  /**
   * Unregisters (removes) a domain name mapping.
   *
   * @param name The domain name to remove.
   */
  public void unregister(String name) {
    mappings.remove(name);
    // the spec says unregister always returns "ok", so we don't need to check for existence.
  }
}
