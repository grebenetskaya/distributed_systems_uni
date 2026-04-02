package dslab.monitoring;

import dslab.ComponentFactory;
import dslab.config.MonitoringServerConfig;

import java.io.IOException;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.SocketException;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

public class MonitoringServer implements IMonitoringServer {
    private final MonitoringServerConfig config;
    private DatagramSocket socket;
    private boolean running = true;

    // Зберігаємо статистику: <ServerAddress, <RoutingKey, Count>>
    // AtomicInteger використовується для безпечного інкременту в багатопотоковому середовищі
    private final ConcurrentHashMap<String, ConcurrentHashMap<String, AtomicInteger>> statistics = new ConcurrentHashMap<>();

    public MonitoringServer(MonitoringServerConfig config) {
        this.config = config;
    }

    @Override
    public void run() {
        System.out.println("Monitoring Server '" + config.componentId() + "' starting on UDP port " + config.monitoringPort());

        try {
            socket = new DatagramSocket(config.monitoringPort());

            byte[] buffer = new byte[1024]; // Буфер для прийому пакетів

            while (running && !socket.isClosed()) {
                DatagramPacket packet = new DatagramPacket(buffer, buffer.length);
                try {
                    socket.receive(packet);
                    processPacket(packet);
                } catch (IOException e) {
                    if (running) {
                        System.err.println("Error receiving UDP packet: " + e.getMessage());
                    }
                }
            }
        } catch (SocketException e) {
            throw new RuntimeException("Could not start UDP socket", e);
        } finally {
            shutdown();
        }
    }

    private void processPacket(DatagramPacket packet) {
        String data = new String(packet.getData(), 0, packet.getLength(), StandardCharsets.UTF_8).trim();
        // Формат: <ip>:<port> <routing-key>
        String[] parts = data.split("\\s+");

        if (parts.length != 2) {
            // Ігноруємо некоректні повідомлення
            return;
        }

        String serverIdentifier = parts[0];
        String routingKey = parts[1];

        statistics.computeIfAbsent(serverIdentifier, k -> new ConcurrentHashMap<>())
            .computeIfAbsent(routingKey, k -> new AtomicInteger(0))
            .incrementAndGet();
    }

    @Override
    public void shutdown() {
        running = false;
        if (socket != null && !socket.isClosed()) {
            socket.close();
        }
        System.out.println("Monitoring Server stopped.");
    }

    @Override
    public int receivedMessages() {
        int total = 0;
        for (var innerMap : statistics.values()) {
            for (var counter : innerMap.values()) {
                total += counter.get();
            }
        }
        return total;
    }

    @Override
    public String getStatistics() {
        StringBuilder sb = new StringBuilder();

        // Перебираємо сервери
        for (Map.Entry<String, ConcurrentHashMap<String, AtomicInteger>> serverEntry : statistics.entrySet()) {
            sb.append("Server ").append(serverEntry.getKey()).append("\n");

            // Перебираємо ключі для кожного сервера
            for (Map.Entry<String, AtomicInteger> msgEntry : serverEntry.getValue().entrySet()) {
                sb.append(" ").append(msgEntry.getKey()).append(" ").append(msgEntry.getValue().get()).append("\n");
            }
        }

        // Видаляємо останній зайвий перенос рядка, якщо він є
        if (!sb.isEmpty() && sb.charAt(sb.length() - 1) == '\n') {
            sb.setLength(sb.length() - 1);
        }

        return sb.toString();
    }

    public static void main(String[] args) {
        ComponentFactory.createMonitoringServer(args[0]).run();
    }
}
