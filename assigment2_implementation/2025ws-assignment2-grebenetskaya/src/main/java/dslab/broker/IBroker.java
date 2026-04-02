package dslab.broker;

import dslab.IServer;

public interface IBroker extends IServer {

    /**
     * Implement the logic of the Message Broker server starting from this method.
     * It is recommended to create separate classes for the broker logic to keep the code clean and structured.
     */
    @Override
    void run();

    /**
     * Implement a graceful shutdown of the Message Broker server.
     */
    @Override
    void shutdown();
}
