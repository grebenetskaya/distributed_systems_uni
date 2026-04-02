package dslab.connection;

import dslab.connection.types.ExchangeType;

import java.io.*;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.function.Consumer;

public class Channel implements IChannel {

    private final String host;
    private final int port;

    private Socket socket;
    private BufferedReader in;
    private PrintWriter out;

    private String currentExchangeName;
    private ExchangeType currentExchangeType;

    public Channel(String host, int port) {
        this.host = host;
        this.port = port;
    }


    @Override
    public boolean connect() throws IOException {
        disconnect(); // safety if re-used
        socket = new Socket(host, port);
        in = new BufferedReader(new InputStreamReader(socket.getInputStream(), StandardCharsets.UTF_8));
        out = new PrintWriter(new OutputStreamWriter(socket.getOutputStream(), StandardCharsets.UTF_8), true);

        // Expect "ok SMQP" greeting
        String hello = in.readLine();
        return hello != null && hello.equalsIgnoreCase("ok SMQP");        /////////////////
    }

    @Override
    public void disconnect() {
        try {
            if (out != null) {
                out.println("exit");
                out.flush();
            }
            if (in != null) {
                try { in.readLine(); } catch (IOException ignored) { }
            }
        } catch (Exception ignored) {
        } finally {
            try { if (socket != null) socket.close(); } catch (IOException ignored) { }
            socket = null;
            in = null;
            out = null;
            currentExchangeName = null;
            currentExchangeType = null;
        }
    }

    @Override
    public boolean exchangeDeclare(ExchangeType exchangeType, String exchangeName) {
        ensureConnected();
        this.currentExchangeType = exchangeType;
        this.currentExchangeName = exchangeName;

        out.printf("exchange %s %s%n", exchangeType.proto(), exchangeName);
        out.flush();
        return expectOk();
    }

    @Override
    public boolean queueBind(String queueName, String bindingKey) {
        ensureConnected();
        out.printf("queue %s%n", queueName);
        out.flush();
        if (!expectOk()) return false;

        out.printf("bind %s%n", bindingKey);
        out.flush();
        return expectOk();
    }

    @Override
    public Thread subscribe(Consumer<String> callback) {
        ensureConnected();
        out.println("subscribe");
        out.flush();
        if (!expectOk()) return null;

        Thread t = new Subscription(this, callback);
        t.setDaemon(true);
        t.start();
        return t;
    }

    @Override
    public String getFromSubscription() {
        ensureConnected();
        int prev = 0;
        try {
            // short timeout so interrupts are observed quickly
            prev = socket.getSoTimeout();
            socket.setSoTimeout(100);

            while (true) {
                try {
                    String line = in.readLine();   // blocks until data OR timeout
                    return line;                   // may be null if broker closed
                } catch (java.net.SocketTimeoutException ignored) {
                    // no data: check for interrupt and loop
                    if (Thread.currentThread().isInterrupted()) {
                        return null;              // signal end to Subscription loop
                    }
                }
            }
        } catch (IOException ignored) {
            return null;
        } finally {
            try { socket.setSoTimeout(prev); } catch (Exception ignored) {}
        }
    }

    @Override
    public boolean publish(String routingKey, String message) {
        ensureConnected();
        out.printf("publish %s %s%n", routingKey, message);
        out.flush();
        return expectOk();
    }

    private boolean expectOk() {
        try {
            String resp = in.readLine();
            return resp != null && resp.equals("ok");
        } catch (IOException e) {
            return false;
        }
    }

    private void ensureConnected() {
        if (socket == null || socket.isClosed()) {
            throw new IllegalStateException("Channel not connected");
        }
    }

    //новий метод
    public boolean sendStop() {
        ensureConnected();        // якщо є така функція – або перевірка на null сокета
        out.println("stop");
        out.flush();
        return expectOk();        // якщо в тебе вже є такий метод для читання "ok"
    }
}
