package dslab.broker;

import java.util.Queue;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;

/**
 * Черга повідомлень: зберігає pending messages, push-ить їх усім підписникам.
 */
final class BrokerQueue {

  private final String name;

  private final Queue<String> pending = new ConcurrentLinkedQueue<>();
  private final Set<SMQP> subscribers = ConcurrentHashMap.newKeySet();

  BrokerQueue(String name) {
    this.name = name;
  }

  String name() {
    return name;
  }

  void enqueue(String msg) {
    // якщо немає підписників – просто зберігаємо
    if (subscribers.isEmpty()) {
      pending.add(msg);
      return;
    }
    // інакше – push усім активним підписникам
    for (SMQP s : subscribers) {
      s.deliver(msg);
    }
  }

  void subscribe(SMQP session) {
    subscribers.add(session);

    // при підписці – спочатку висилаємо все накопичене
    String msg;
    while ((msg = pending.poll()) != null) {
      session.deliver(msg);
    }
  }

  void unsubscribe(SMQP session) {
    subscribers.remove(session);
  }
}
