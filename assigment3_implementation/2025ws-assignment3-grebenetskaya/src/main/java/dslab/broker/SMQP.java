package dslab.broker;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.PrintWriter;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.function.Consumer;

public class SMQP implements Runnable{
  private final Socket socket;
  private final BrokerState state;
  private final Consumer<String> monitoringCallback; // Callback для відправки UDP

  private PrintWriter out;
  private BufferedReader in;

  private BrokerExchange currentExchange;
  private BrokerQueue currentQueue;
  private BrokerQueue subscribedQueue;

  public SMQP(Socket socket, BrokerState state, Consumer<String> monitoringCallback) {
    this.socket = socket;
    this.state = state;
    this.monitoringCallback = monitoringCallback;
  }

  @Override
  public void run() {
    try (
        BufferedReader inReader = new BufferedReader(
            new InputStreamReader(socket.getInputStream(), StandardCharsets.UTF_8));
        PrintWriter outWriter = new PrintWriter(socket.getOutputStream(), true, StandardCharsets.UTF_8)
    ) {
      this.in = inReader;
      this.out = outWriter;

      sendLine("ok SMQP");

      String line;
      while (!Thread.currentThread().isInterrupted() && (line = in.readLine()) != null) {
        line = line.trim();
        if (line.isEmpty()) continue;

        String response = handleCommand(line);
        if (response != null) {
          sendLine(response);
          if ("ok bye".equals(response)) break;
        }
      }
    } catch (IOException e) {
    } finally {
      if (subscribedQueue != null) subscribedQueue.unsubscribe(this);
      try { socket.close(); } catch (IOException ignored) {}
    }
  }
  private void sendLine(String msg) {
    synchronized (this) {
      if (out != null) {
        out.println(msg);
      }
    }
  }

  /**
   * Цей метод викликають черги, коли треба доставити повідомлення клієнту.
   */
  public void deliver(String message) {
    sendLine(message);
  }


  private String handleCommand(String line) {
    String[] parts = line.split("\\s+");
    String cmd = parts[0].toLowerCase(Locale.ROOT);

    try {
      return switch (cmd) {
        case "exchange" -> handleExchange(parts);
        case "queue" -> handleQueue(parts);
        case "bind" -> handleBind(parts);
        case "subscribe" -> handleSubscribe(parts);
        case "stop" -> handleStop(parts);
        case "publish" -> handlePublish(parts);
        case "exit" -> handleExit(parts);
        default -> "error unknown command";
      };
    } catch (BrokerProtocolException e) {
      return "error " + e.getMessage();
    }
  }

  private String handleExchange(String[] parts) throws BrokerProtocolException {
    if (parts.length != 3) {
      return "error usage: exchange <type> <name>";
    }
    String typeStr = parts[1].toLowerCase(Locale.ROOT);
    String name = parts[2];

    ExchangeType type;
    switch (typeStr) {
      case "direct" -> type = ExchangeType.DIRECT;
      case "fanout" -> type = ExchangeType.FANOUT;
      case "topic" -> type = ExchangeType.TOPIC;
      case "default" -> type = ExchangeType.DEFAULT;
      default -> throw new BrokerProtocolException("invalid exchange type");
    }

    currentExchange = state.declareExchange(type, name);
    return "ok";
  }

  private String handleQueue(String[] parts) {
    if (parts.length != 2) {
      return "error usage: queue <name>";
    }
    String name = parts[1];
    currentQueue = state.declareQueue(name);
    return "ok";
  }

  private String handleBind(String[] parts) throws BrokerProtocolException {
    if (parts.length != 2) {
      return "error usage: bind <binding-key>";
    }
    if (currentExchange == null) {
      throw new BrokerProtocolException("no exchange declared");
    }
    if (currentQueue == null) {
      throw new BrokerProtocolException("no queue declared");
    }

    String bindingKey = parts[1];
    state.bind(currentExchange, currentQueue, bindingKey);
    return "ok";
  }

  private String handleSubscribe(String[] parts) throws BrokerProtocolException {
    if (parts.length != 1) {
      return "error usage: subscribe";
    }
    if (currentQueue == null) {
      throw new BrokerProtocolException("no queue declared");
    }

    subscribedQueue = currentQueue;

    sendLine("ok");

    subscribedQueue.subscribe(this);
    return null;
  }

  private String handleStop(String[] parts) {
    if (parts.length != 1) {
      return "error usage: stop";
    }
    if (subscribedQueue != null) {
      subscribedQueue.unsubscribe(this);
      subscribedQueue = null;
    }
    return "ok";
  }

  private String handlePublish(String[] parts) throws BrokerProtocolException {
    if (parts.length != 3) {
      return "error usage: publish <routing-key> <message>";
    }
    if (currentExchange == null) {
      throw new BrokerProtocolException("no exchange declared");
    }

    String routingKey = parts[1];
    String message = parts[2];

    state.publish(currentExchange, routingKey, message);

    // ВІДПРАВКА UDP ПАКЕТА НА МОНІТОРИНГ
    if (monitoringCallback != null) {
      monitoringCallback.accept(routingKey);
    }

    return "ok";
  }

  private String handleExit(String[] parts) {
    if (parts.length != 1) {
      return "error usage: exit";
    }

    if (subscribedQueue != null) {
      subscribedQueue.unsubscribe(this);
      subscribedQueue = null;
    }

    return "ok bye";
  }
}
