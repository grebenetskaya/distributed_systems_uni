package dslab.broker;

import dslab.ComponentFactory;
import dslab.config.BrokerConfig;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.PrintWriter;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import dslab.utils.DslabException;

public class Broker implements IBroker {

    private final BrokerConfig config;
    private ServerSocket serverSocket;
    private ExecutorService clientHandlerExecutor;

    private final BrokerState state = new BrokerState();
    private Manager manager;

    public Broker(BrokerConfig config) {
        this.config = config;
    }

    @Override
    public void run() {
        System.out.println("Broker '" + config.componentId() + "' starting...");

        //Запускаємо Election Manager (він керує виборами і DNS реєстрацією)
        manager = new Manager(config, this);
        Thread electionThread = Thread.startVirtualThread(manager);

        clientHandlerExecutor = Executors.newVirtualThreadPerTaskExecutor();

        try {
            serverSocket = new ServerSocket(config.port());
            System.out.println("Broker listening on TCP port " + config.port());

            while (!serverSocket.isClosed()) {
                try {
                    Socket clientSocket = serverSocket.accept();
                    // Передаємо також посилання на метод відправки UDP
                    clientHandlerExecutor.submit(new SMQP(clientSocket, state, this::sendMonitoringPacket));
                } catch (IOException e) {
                    if (serverSocket.isClosed()) break;
                    System.err.println("Accept error: " + e.getMessage());
                }
            }
        } catch (IOException e) {
            throw new DslabException("Failed to start Broker", e);
        } finally {
            shutdown();
        }
    }

    /**
     * Відправляє UDP пакет на Monitoring Server.
     * Викликається з SMQP при команді publish.
     */
    public void sendMonitoringPacket(String routingKey) {
        if (config.monitoringPort() <= 0) return;

        try (DatagramSocket udpSocket = new DatagramSocket()) {
            String msg = config.host() + ":" + config.port() + " " + routingKey;
            byte[] data = msg.getBytes(StandardCharsets.UTF_8);
            InetAddress address = InetAddress.getByName(config.monitoringHost());

            DatagramPacket packet = new DatagramPacket(data, data.length, address, config.monitoringPort());
            udpSocket.send(packet);
        } catch (IOException e) {
            System.err.println("Failed to send monitoring packet: " + e.getMessage());
        }
    }

    /**
     * Метод для реєстрації в DNS. Викликається ТІЛЬКИ з ElectionManager, коли стаємо Лідером.
     */
    public void registerWithDNS() {
        System.out.println("Attempting to register leader with DNS...");
        try (
            Socket dnsSocket = new Socket(config.dnsHost(), config.dnsPort());
            BufferedReader in = new BufferedReader(new InputStreamReader(dnsSocket.getInputStream(), StandardCharsets.UTF_8));
            PrintWriter out = new PrintWriter(dnsSocket.getOutputStream(), true, StandardCharsets.UTF_8)
        ) {
            String greeting = in.readLine();
            if (greeting == null || !greeting.equals("ok SDP")) return;

            String address = config.host() + ":" + config.port();
            // Важливо: використовуємо config.domain(), який однаковий для всіх брокерів у пулі
            String registerCommand = String.format("register %s %s", config.electionDomain(), address);
            out.println(registerCommand);

            String response = in.readLine();
            if ("ok".equals(response)) {
                System.out.println("Successfully registered as LEADER for domain " + config.domain());
            } else {
                System.err.println("DNS registration failed: " + response);
            }
            out.println("exit"); // чемно завершуємо
        } catch (IOException e) {
            System.err.println("Could not connect to DNS server: " + e.getMessage());
        }
    }
    @Override
    public int getId() {
        return config.electionId();
    }

    @Override
    public void initiateElection() {
        if (manager != null) {
            manager.initiateElection();
        }
    }

    @Override
    public int getLeader() {
        return manager != null ? manager.getLeaderId() : -1;
    }

    @Override
    public void shutdown() {
        try {
            if (serverSocket != null) serverSocket.close();
        } catch (IOException ignored) {}

        if (clientHandlerExecutor != null) clientHandlerExecutor.shutdownNow();
        if (manager != null) manager.shutdown();

        System.out.println("Broker stopped.");
    }

    public static void main(String[] args) {
        ComponentFactory.createBroker(args[0]).run();
    }
}
