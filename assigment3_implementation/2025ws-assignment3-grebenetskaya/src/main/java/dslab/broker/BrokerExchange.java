package dslab.broker;

import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;

/**
 * Представляє один exchange, з власним типом та набором binding'ів.
 */
final class BrokerExchange {

  private final String name;
  private final ExchangeType type;

  // bindingKey -> множина черг, що прив'язані під цим ключем
  private final ConcurrentMap<String, Set<String>> bindings = new ConcurrentHashMap<>();

  BrokerExchange(String name, ExchangeType type) {
    this.name = Objects.requireNonNull(name);
    this.type = Objects.requireNonNull(type);
  }

  String name() {
    return name;
  }

  ExchangeType type() {
    return type;
  }

  /**
   * Додає привʼязку queueName до bindingKey.
   */
  void bind(String queueName, String bindingKey) {
    bindings.compute(bindingKey, (k, set) -> {
      if (set == null) {
        set = Collections.newSetFromMap(new ConcurrentHashMap<>());
      }
      set.add(queueName);
      return set;
    });
  }

  /**
   * Маршрутизує повідомлення згідно типу exchange'у.
   */
  void route(String routingKey, String message, BrokerState state) {
    switch (type) {
      case DIRECT, DEFAULT -> routeDirect(routingKey, message, state);
      case FANOUT -> routeFanout(message, state);
      case TOPIC -> routeTopic(routingKey, message, state);
    }
  }

  // ---------------- DIRECT / DEFAULT ----------------

  private void routeDirect(String routingKey, String message, BrokerState state) {
    Set<String> qNames = bindings.get(routingKey);
    if (qNames == null || qNames.isEmpty()) {
      // за умовою: якщо немає жодної черги під цим ключем – просто дропаємо
      return;
    }
    for (String qName : qNames) {
      BrokerQueue q = state.queueByName(qName);
      if (q != null) {
        q.enqueue(message);
      }
    }
  }

  // ---------------- FANOUT ----------------

  private void routeFanout(String message, BrokerState state) {
    // зібрати УСІ черги, що коли-небудь були забінджені до цього fanout'а
    Set<String> allQueueNames = new HashSet<>();
    for (Set<String> qs : bindings.values()) {
      allQueueNames.addAll(qs);
    }
    if (allQueueNames.isEmpty()) {
      return;
    }
    for (String qName : allQueueNames) {
      BrokerQueue q = state.queueByName(qName);
      if (q != null) {
        q.enqueue(message);
      }
    }
  }

  // ---------------- TOPIC ----------------

  /**
   * Topic-routing з підтримкою "*" та "#".
   * Реалізовано БЕЗ рекурсії через динамічне програмування,
   * щоб уникнути StackOverflow при довгих/дивних патернах.
   */
  private void routeTopic(String routingKey, String message, BrokerState state) {
    String[] keyParts = routingKey.split("\\.");

    for (Map.Entry<String, Set<String>> entry : bindings.entrySet()) {
      String pattern = entry.getKey();
      String[] patternParts = pattern.split("\\.");

      if (matchesTopic(patternParts, keyParts)) {
        for (String qName : entry.getValue()) {
          BrokerQueue q = state.queueByName(qName);
          if (q != null) {
            q.enqueue(message);
          }
        }
      }
    }
  }

  /**
   * Ітеративний матчинг topic-патерну до routing key.
   *
   * pattern: може містити звичайні слова, "*" (рівно одне слово) та "#"
   * (нуль або більше слів).
   *
   * Використовуємо DP-таблицю dp[i][j]:
   *  - i: скільки частин патерну використано
   *  - j: скільки частин routing key використано
   * dp[i][j] == true → перші i частин патерну покривають перші j частин ключа.
   */
  private boolean matchesTopic(String[] pattern, String[] key) {
    int m = pattern.length;
    int n = key.length;

    boolean[][] dp = new boolean[m + 1][n + 1];
    dp[0][0] = true;

    for (int i = 1; i <= m; i++) {
      String p = pattern[i - 1];

      if ("#".equals(p)) {
        // "#" може зʼїсти 0 або більше слів
        for (int j = 0; j <= n; j++) {
          boolean zeroWords = dp[i - 1][j];              // "#" відповідає порожньому
          boolean moreWords = j > 0 && dp[i][j - 1];     // "#" поглинає ще одне слово
          dp[i][j] = zeroWords || moreWords;
        }
      } else if ("*".equals(p)) {
        // "*" – рівно одне слово
        for (int j = 1; j <= n; j++) {
          if (dp[i - 1][j - 1]) {
            dp[i][j] = true;
          }
        }
      } else {
        // Звичайний токен – повинен співпасти один в один
        for (int j = 1; j <= n; j++) {
          if (dp[i - 1][j - 1] && p.equals(key[j - 1])) {
            dp[i][j] = true;
          }
        }
      }
    }

    return dp[m][n];
  }
}