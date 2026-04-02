package dslab.broker;

import dslab.ComponentFactory;
import dslab.config.BrokerConfig;
import dslab.util.DslabException;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.PrintWriter;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class Broker implements IBroker {

    private final BrokerConfig config;
    private ServerSocket serverSocket;
    private ExecutorService clientHandlerExecutor;

    // спільний стан брокера для всіх клієнтів
    private final BrokerState state = new BrokerState();

    public Broker(BrokerConfig config) {
        this.config = config;
    }

    @Override
    public void run() {
        System.out.println("Broker '" + config.componentId() + "' starting on port " + config.port() + "...");

        // Спробувати зареєструватися в DNS, але НЕ припиняти роботу, якщо не вийшло
        if (!registerWithDNS()) {
            System.err.println(
                "Warning: could not register broker '" + config.componentId() +
                    "' at DNS " + config.dnsHost() + ":" + config.dnsPort() +
                    ". Continuing without DNS registration."
            );
        }

        clientHandlerExecutor = Executors.newVirtualThreadPerTaskExecutor();

        try {
            serverSocket = new ServerSocket(config.port());
            System.out.println("Broker '" + config.componentId() + "' is now listening on port " + config.port());

            while (!serverSocket.isClosed()) {
                try {
                    Socket clientSocket = serverSocket.accept();
                    // Передаємо і socket, і спільний BrokerState
                    clientHandlerExecutor.submit(new SMQP(clientSocket, state));
                } catch (IOException e) {
                    if (serverSocket.isClosed()) {
                        // Нормальне завершення через shutdown()
                        break;
                    }
                    System.err.println("Error accepting client connection: " + e.getMessage());
                }
            }
        } catch (IOException e) {
            System.err.println("Could not start Message Broker: " + e.getMessage());
            throw new DslabException("Failed to start Message Broker", e);
        } finally {
            shutdown();
        }
    }

    @Override
    public void shutdown() {
        try {
            if (serverSocket != null) {
                serverSocket.close();
            }
        } catch (IOException e) {
            System.err.println("Error closing ServerSocket: " + e.getMessage());
        }

        if (clientHandlerExecutor != null) {
            clientHandlerExecutor.shutdownNow();
        }

        System.out.println("Broker '" + config.componentId() + "' stopped.");
    }

    /**
     * Реєстрація брокера на DNS-сервері (SDP протокол).
     */
    private boolean registerWithDNS() {
        System.out.println("Attempting to register with DNS at " + config.dnsHost() + ":" + config.dnsPort());
        try (
            Socket dnsSocket = new Socket(config.dnsHost(), config.dnsPort());
            BufferedReader in = new BufferedReader(
                new InputStreamReader(dnsSocket.getInputStream(), StandardCharsets.UTF_8));
            PrintWriter out = new PrintWriter(dnsSocket.getOutputStream(), true, StandardCharsets.UTF_8)
        ) {
            String greeting = in.readLine();
            if (greeting == null || !greeting.equals("ok SDP")) {
                System.err.println("Failed to get 'ok SDP' greeting from DNS. Got: " + greeting);
                return false;
            }
            String address = config.host() + ":" + config.port();
            String registerCommand = String.format("register %s %s", config.domain(), address);
            out.println(registerCommand);

            String response = in.readLine();
            if (response == null || !response.equals("ok")) {
                System.err.println("DNS registration failed. Response: " + response);
                return false;
            }
            out.println("exit");
            in.readLine(); // "ok bye"

            System.out.println("Successfully registered domain '" + config.domain() + "' with address " + address + ".");
            return true;
        } catch (IOException e) {
            System.err.println("Could not connect to DNS server: " + e.getMessage());
            return false;
        }
    }

    public static void main(String[] args) {
        ComponentFactory.createBroker(args[0]).run();
    }
}