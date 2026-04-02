package dslab.client;

import dslab.ComponentFactory;
import dslab.cli.ClientCLI;
import dslab.config.Config;

import java.io.InputStream;
import java.io.OutputStream;

public class Client implements IClient {


    private final String componentId;
    private final Config config;
    private final ClientCLI cli;

    public Client(String componentId, InputStream in, OutputStream out) {
        this.componentId = componentId;
        this.config = new Config(componentId); // loads client-*.properties
        this.cli = new ClientCLI(this, config, in, out);
    }

    @Override
    public void run() {
        cli.run();
    }

    @Override
    public String getComponentId() {
        return componentId;
    }

    @Override
    public void shutdown() {
        // nothing heavy to release here (System.in/out are managed by the runtime/tests)
    }

    /**
     * Creates a new {@link Client} and runs it.
     * Standard input, output and error streams are passed to the client which are then used by the {@link ClientCLI}.
     *
     * @param args the client config filename found in classpath resources without the file extension
     */
    public static void main(String[] args) {
        ComponentFactory.createClient(args[0], System.in, System.out).run();
    }
}
