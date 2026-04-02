package dslab.dns;

import dslab.ComponentFactory;
import dslab.config.DNSServerConfig;
import dslab.util.DslabException;

import java.io.IOException;
import java.net.ServerSocket;
import java.net.Socket;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * class for implementing dns server
 */
public class DNSServer implements IDNSServer {

    private final DNSServerConfig config;       // String componentID, int port
    private final DRegistry registry;           //register, unregister, resolve functions
    private ServerSocket serverSocket;
    // ServerSocket — це серверна TCP-«точка входу», яка:
    //	1.	слухає певний порт на комп’ютері (наприклад 20000),
    //	2.	постійно чекає вхідних TCP-з’єднань від клієнтів,
    //	3.	коли клієнт підключається — створює новий Socket для цього клієнта.
    private ExecutorService clientHandlerExecutor;
    //ExecutorService is a JDK API that simplifies running tasks in asynchronous mode.
    // Generally speaking, ExecutorService automatically provides a pool of threads and an
    // API for assigning tasks to it
    // ExecutorService — це механізм у Java для керування потоками (threads) у більш розумний,
    // безпечний і ефективний спосіб, ніж створювати потоки вручну.

    public DNSServer(DNSServerConfig config) {
        this.config = config;
        this.registry = new DRegistry();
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

        System.out.println("DNS Server '" + config.componentId() + "' stopped.");
    }

    @Override
    public void run() {
        System.out.println("DNS Server '" + config.componentId() + "' running on port " + config.port());

        clientHandlerExecutor = Executors.newVirtualThreadPerTaskExecutor();
        //One of the convenient ways to work with virtual threads is through the
        // Executors.newVirtualThreadPerTaskExecutor() method. This method returns
        // an ExecutorService that creates a new virtual thread for each submitted task,
        // allowing for easy and efficient concurrent task execution.

        try {
            serverSocket = new ServerSocket(config.port());

            while (!serverSocket.isClosed()) {
                try {
                    Socket clientSocket = serverSocket.accept();    //accept client
                    clientHandlerExecutor.submit(new DNSCommandHandler(clientSocket, registry));
                    //передача роботи в ExecutorService, тобто запуск обробника клієнта в окремому потоці,
                    // але без ручного створення Thread.
                } catch (IOException e) {
                    if (serverSocket.isClosed()) {
                        break;
                    }
                    System.err.println("Error accepting client connection: " + e.getMessage());
                }
            }
        } catch (IOException e) {
            System.err.println("Could not start DNS Server: " + e.getMessage());
            throw new DslabException("Failed to start DNS Server", e);
        } finally {
            shutdown();
        }
    }

    public static void main(String[] args) {
        ComponentFactory.createDNSServer(args[0]).run();
    }
}
