package dslab.broker;

import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;

final class BrokerState {

  private final ConcurrentMap<String, BrokerExchange> exchanges = new ConcurrentHashMap<>();
  private final ConcurrentMap<String, BrokerQueue> queues = new ConcurrentHashMap<>();

  BrokerState() {
    // default exchange існує завжди
    BrokerExchange def = new BrokerExchange("default", ExchangeType.DEFAULT);
    exchanges.put(def.name(), def);
  }

  /**
   * Оголошення / повторне використання exchange.
   * Якщо існує з іншим типом – кидати протокольну помилку.
   */
  synchronized BrokerExchange declareExchange(ExchangeType type, String name) throws BrokerProtocolException {
    Objects.requireNonNull(type);
    Objects.requireNonNull(name);

    BrokerExchange existing = exchanges.get(name);
    if (existing == null) {
      BrokerExchange ex = new BrokerExchange(name, type);
      exchanges.put(name, ex);
      return ex;
    }
    if (existing.type() != type) {
      throw new BrokerProtocolException("exchange already exists with different type");
    }
    return existing;
  }

  /**
   * Оголошення / повторне використання черги.
   * Черга автоматично біндиться до default exchange з ключем = її імʼя.
   */
  synchronized BrokerQueue declareQueue(String name) {
    Objects.requireNonNull(name);

    BrokerQueue queue = queues.get(name);
    if (queue == null) {
      queue = new BrokerQueue(name);
      queues.put(name, queue);
    }

    BrokerExchange def = exchanges.get("default");
    if (def != null) {
      def.bind(name, name); // binding key = queue name
    }
    return queue;
  }

  void bind(BrokerExchange exchange, BrokerQueue queue, String bindingKey) {
    exchange.bind(queue.name(), bindingKey);
  }

  void publish(BrokerExchange exchange, String routingKey, String message) {
    exchange.route(routingKey, message, this);
  }

  BrokerQueue queueByName(String name) {
    return queues.get(name);
  }
}

/**
 * Checked-виняток для помилок протоколу SMQP.
 */
class BrokerProtocolException extends Exception {
  BrokerProtocolException(String msg) {
    super(msg);
  }
}