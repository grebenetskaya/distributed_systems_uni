package dslab.dns;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.PrintWriter;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.Locale;

/**
 * Обробник однієї SDP-сесії.
 */
public class DNSCommandHandler implements Runnable {

  private final Socket clientSocket;
  private final DRegistry registry;
  private PrintWriter out;

  public DNSCommandHandler(Socket clientSocket, DRegistry registry) {
    this.clientSocket = clientSocket;
    this.registry = registry;
  }

  @Override
  public void run() {
    try (
        BufferedReader in = new BufferedReader(
            new InputStreamReader(clientSocket.getInputStream(), StandardCharsets.UTF_8));
        PrintWriter outStream = new PrintWriter(clientSocket.getOutputStream(), true, StandardCharsets.UTF_8)
    ) {
      this.out = outStream;
      out.println("ok SDP");
      String line;
      while (!Thread.currentThread().isInterrupted() && (line = in.readLine()) != null) {
        String response = handleCommand(line.trim());
        if (response != null) {
          out.println(response);
          if ("ok bye".equals(response)) {
            break;
          }
        }
      }
    } catch (IOException e) {
      // client closed / network error
    } finally {
      shutdown();
    }
  }

  private String handleCommand(String line) {
    if (line.isEmpty()) {
      return null;
    }
    String[] tokens = line.split("\\s+");
    String command = tokens[0].toLowerCase(Locale.ROOT);

    return switch (command) {
      case "register" -> handleRegister(tokens);
      case "unregister" -> handleUnregister(tokens);
      case "resolve" -> handleResolve(tokens);
      case "exit" -> "ok bye";
      default -> "error usage: <command> <args>";
    };
  }

  private String handleRegister(String[] tokens) {
    if (tokens.length != 3) {
      return "error usage: register <name> <ip:port>";
    }
    String domainName = tokens[1];
    String address = tokens[2];

    registry.register(domainName, address);
    return "ok";
  }

  private String handleUnregister(String[] tokens) {
    if (tokens.length != 2) {
      return "error usage: unregister <name>";
    }
    String domainName = tokens[1];
    registry.unregister(domainName);
    // завжди ok, навіть якщо домену не було
    return "ok";
  }

  private String handleResolve(String[] tokens) {
    if (tokens.length != 2) {
      return "error usage: resolve <name>";
    }
    String domainName = tokens[1];

    String address = registry.resolve(domainName);
    if (address != null) {
      return address;
    } else {
      return "error domain not found";
    }
  }

  public void shutdown() {
    try {
      if (clientSocket != null && !clientSocket.isClosed()) {
        clientSocket.close();
      }
    } catch (IOException ignored) {
    }
  }
}