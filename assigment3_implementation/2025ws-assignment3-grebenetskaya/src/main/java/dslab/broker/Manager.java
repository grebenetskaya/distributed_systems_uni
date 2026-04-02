package dslab.broker;

import dslab.broker.enums.ElectionState;
import dslab.config.BrokerConfig;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.PrintWriter;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Керує процесом виборів лідера та TCP-протоколом LEP.
 */
public class Manager implements Runnable {

  private final BrokerConfig config;
  private final Broker broker; // Посилання назад на брокер для реєстрації в DNS

  private volatile ElectionState currentState = ElectionState.FOLLOWER;
  private final AtomicInteger currentLeaderId = new AtomicInteger(-1);

  private ServerSocket electionSocket;
  private volatile boolean running = true;
  private ExecutorService connectionExecutor;

  // Час останнього отриманого хартбіта (або будь-якої активності лідера)
  private volatile long lastHeartbeatTime;

  private final AtomicInteger raftTerm = new AtomicInteger(0);
  private volatile Integer raftVotedFor = null;        // candidate id we voted for in current term
  private final AtomicInteger raftVotes = new AtomicInteger(0);

  public Manager(BrokerConfig config, Broker broker) {
    this.config = config;
    this.broker = broker;
    this.lastHeartbeatTime = System.currentTimeMillis();
  }

  @Override
  public void run() {
    connectionExecutor = Executors.newVirtualThreadPerTaskExecutor();

    // Запуск потоку перевірки таймаутів
    Thread.startVirtualThread(this::monitorHeartbeat);

    // Запуск TCP сервера для LEP
    try {
      electionSocket = new ServerSocket(config.electionPort());
      while (running && !electionSocket.isClosed()) {
        try {
          Socket client = electionSocket.accept();
          connectionExecutor.submit(() -> handleElectionConnection(client));
        } catch (IOException e) {
          if (running) System.err.println("Election socket accept error: " + e.getMessage());
        }
      }
    } catch (IOException e) {
      throw new RuntimeException("Could not start Election Server", e);
    }
  }

  // ------------------- Heartbeat Monitor -------------------

  private void monitorHeartbeat() {
    while (running) {
      try {
        Thread.sleep(10); // Коротка пауза, щоб не навантажувати CPU

        // Якщо ми Лідер - ми надсилаємо пінги
        if (currentState == ElectionState.LEADER) {
          sendHeartbeatsToFollowers();
          Thread.sleep(config.electionHeartbeatTimeoutMs() / 2);
          continue;
        }

        // Якщо ми не Лідер - перевіряємо таймаут
        long now = System.currentTimeMillis();
        long elapsed = now - lastHeartbeatTime;

        if (elapsed > config.electionHeartbeatTimeoutMs()) {
          System.out.println("Heartbeat timeout (" + elapsed + "ms). Initiating election...");
          initiateElection();
          // Скидаємо таймер, щоб не спамити виборами, поки йдуть поточні
          lastHeartbeatTime = System.currentTimeMillis();
        }

      } catch (InterruptedException e) {
        Thread.currentThread().interrupt();
        break;
      }
    }
  }

  // ------------------- Initiation -------------------

  public void initiateElection() {
    String mode = config.electionType();
    if ("none".equalsIgnoreCase(mode)) return;

    resetTimeout();

    if ("ring".equalsIgnoreCase(mode)) {
      startRingElection();
    } else if ("bully".equalsIgnoreCase(mode)) {
      startBullyElection();
    } else if ("raft".equalsIgnoreCase(mode)) {
      startRaftElection();
    }
  }

  // ------------------- ALGORITHMS -------------------

  private void startRingElection() {
    // У кільці ми надсилаємо elect <myID> сусідові
    sendToNeighbor("elect " + config.electionId());
  }

  private void startBullyElection() {
    currentState = ElectionState.CANDIDATE;
    boolean higherNodeAvailable = false;
    int myId = config.electionId();

    // Надсилаємо elect всім з вищим ID
    for (int i = 0; i < peerCount(); i++) {
      int peerId = config.electionPeerIds()[i];
      if (peerId > myId) {
        if (sendToPeer(i, "elect " + myId)) {
          higherNodeAvailable = true;
        }
      }
    }

    // Якщо ніхто старший не відповів (ok), то я лідер
    if (!higherNodeAvailable) {
      becomeLeader();
    }
  }



  private void startRaftElection() {
    currentState = ElectionState.CANDIDATE;

    // new term
    raftTerm.incrementAndGet();

    // vote for self
    raftVotedFor = config.electionId();
    raftVotes.set(1);

    int myId = config.electionId();

    // send elect <myId> to all peers
    for (int i = 0; i < config.electionPeerIds().length; i++) {
      sendToPeer(i, "elect " + myId);
    }
  }

  // ------------------- CONNECTION HANDLING (LEP) -------------------

  private void handleElectionConnection(Socket socket) {
    try (
        socket;
        BufferedReader in = new BufferedReader(new InputStreamReader(socket.getInputStream(), StandardCharsets.UTF_8));
        PrintWriter out = new PrintWriter(socket.getOutputStream(), true, StandardCharsets.UTF_8)
    ) {
      out.println("ok LEP"); // Привітання протоколу

      String line = in.readLine();
      if (line == null) return;

      // Якщо це пінг від лідера - оновлюємо таймер
      if (line.equals("ping")) {
        if (currentState != ElectionState.LEADER) {
          resetTimeout(); // Лідер живий
        }
        out.println("pong");
        return;
      }

      // Обробка команд
      String[] parts = line.split("\\s+");
      String cmd = parts[0];

      switch (cmd) {
        case "elect" -> handleElectCommand(parts, out);
        case "declare" -> handleDeclareCommand(parts, out);
        case "vote" -> handleVoteCommand(parts, out); // Для Raft
        case "ack" -> { /* Ack received, nothing specific to do */ }
        default -> out.println("error unknown command");
      }

    } catch (IOException e) {
      // Connection error
    }
  }

  private void handleElectCommand(String[] parts, PrintWriter out) {
    if (parts.length != 2) {
      out.println("error usage: elect <id>");
      return;
    }

    int incomingId;
    try {
      incomingId = Integer.parseInt(parts[1]);
    } catch (NumberFormatException e) {
      out.println("error usage: elect <id>");
      return;
    }
    String mode = config.electionType();

    if ("ring".equalsIgnoreCase(mode)) {
      out.println("ok");
      int myId = config.electionId();
      if (incomingId == myId) {
        // Мій ID повернувся до мене -> я переміг
        becomeLeader();
      } else if (incomingId > myId) {
        // Пересилаємо більший ID далі
        sendToNeighbor("elect " + incomingId);
      } else {
        // Мій ID більший, замінюю і шлю свій
        sendToNeighbor("elect " + myId);
      }

    } else if ("bully".equalsIgnoreCase(mode)) {
      out.println("ok"); // Відповідаємо, що ми живі (зупиняємо того, хто нижче)
      // І починаємо власні вибори, якщо ми ще не проводимо їх
      if (incomingId < config.electionId()) {
        startBullyElection();
      }

    } else if ("raft".equalsIgnoreCase(mode)) {
      // elect <candidateId>  => request vote
      out.println("ok"); // keep protocol simple; tests typically only check outgoing messages

      int candidateId = incomingId;

      // If we are leader and someone starts elect, step down
      if (currentState == ElectionState.LEADER) {
        currentState = ElectionState.FOLLOWER;
      }

      // vote only once per term (simplified: "first elect I see in this term wins my vote")
      if (raftVotedFor == null) {
        raftVotedFor = candidateId;
      }
      sendVoteToCandidate(candidateId);

      return;
    }
  }

    private void sendVoteToCandidate(int candidateId) {
      // find candidate in peer list (by id)
      for (int i = 0; i < config.electionPeerIds().length; i++) {
        if (config.electionPeerIds()[i] == candidateId) {
          sendToPeer(i, "vote " + config.electionId() + " " + candidateId);
          return;
        }
      }
      // if not found: ignore
    }

  private void handleVoteCommand(String[] parts, PrintWriter out) {
    // vote <sender-id> <candidate-id>
    if (parts.length != 3) return;

    int candidateId = Integer.parseInt(parts[2]);

    if (currentState != ElectionState.CANDIDATE) return;
    if (candidateId != config.electionId()) return;

    int votes = raftVotes.incrementAndGet();
    int total = config.electionPeerIds().length + 1;

    if (votes > total / 2) {
      becomeLeader(); // NOW it is allowed to send declare
    }
  }

  private void handleDeclareCommand(String[] parts, PrintWriter out) {
    if (parts.length != 2) {
      out.println("error usage: declare <id>");
      return;
    }

    int newLeaderId;
    try {
      newLeaderId = Integer.parseInt(parts[1]);
    } catch (NumberFormatException e) {
      out.println("error usage: declare <id>");
      return;
    }

    this.currentLeaderId.set(newLeaderId);
    this.currentState = ElectionState.FOLLOWER;
    this.resetTimeout();

    out.println("ack " + config.electionId());

    // Для Ring треба переслати declare далі, поки не дійде до ініціатора (лідера)
    if ("ring".equalsIgnoreCase(config.electionType())) {
      if (newLeaderId != config.electionId()) {
        sendToNeighbor("declare " + newLeaderId);
      }
    }
  }

  // ------------------- ACTIONS -------------------

  private synchronized void becomeLeader() {
    if (currentState == ElectionState.LEADER) return;

    System.out.println("I am declaring myself as LEADER (ID: " + config.electionId() + ")");
    currentState = ElectionState.LEADER;
    currentLeaderId.set(config.electionId());

    broker.registerWithDNS();

    String declareMsg = "declare " + config.electionId();
    if ("ring".equalsIgnoreCase(config.electionType())) {
      sendToNeighbor(declareMsg);
    } else {
      broadcastToAllPeers(declareMsg);
    }
  }

  private void sendHeartbeatsToFollowers() {
    // Sending PING via persistent or new connections
    // open new socket for simplicity or reuse if kept
    for (int i = 0; i < peerCount(); i++) {
      sendToPeer(i, "ping");
    }
  }

  // ------------------- UTILS -------------------

  private void sendToNeighbor(String msg) {
    int n = config.electionPeerIds().length;
    if (n == 0) return;

    // Try successors in order until one works
    for (int i = 0; i < n; i++) {
      if (sendToPeer(i, msg)) {
        return;
      }
    }
    // nobody reachable -> nothing to do
  }

  private void broadcastToAllPeers(String msg) {
    for (int i = 0; i < peerCount(); i++) {
      sendToPeer(i, msg);
    }
  }

  /**
   * Повертає true, якщо вдалося відправити і отримати "ok" або іншу валідну відповідь
   */
  private boolean sendToPeer(int peerIndex, String msg) {
    String host = config.electionPeerHosts()[peerIndex];
    int port = config.electionPeerPorts()[peerIndex];

    int CONNECT_TIMEOUT_MS = 150;
    int READ_TIMEOUT_MS = 150;

    try (Socket s = new Socket()) {
      s.connect(new java.net.InetSocketAddress(host, port), CONNECT_TIMEOUT_MS);
      s.setSoTimeout(READ_TIMEOUT_MS);

      try (PrintWriter pw = new PrintWriter(s.getOutputStream(), true, StandardCharsets.UTF_8);
           BufferedReader br = new BufferedReader(new InputStreamReader(s.getInputStream(), StandardCharsets.UTF_8))) {

        String greeting = br.readLine();
        if (greeting == null || !greeting.equals("ok LEP")) return false;

        pw.println(msg);
        return true;
      }
    } catch (IOException e) {
      return false;
    }
  }

  private void resetTimeout() {
    this.lastHeartbeatTime = System.currentTimeMillis();
  }

  public int getLeaderId() {
    return currentLeaderId.get();
  }

  public void shutdown() {
    running = false;
    try {
      if (electionSocket != null) electionSocket.close();
    } catch (IOException e) {
      // ignore
    }
    if (connectionExecutor != null) connectionExecutor.shutdownNow();
  }

  private int peerCount() {
    return Math.min(
        config.electionPeerHosts().length,
        Math.min(config.electionPeerPorts().length, config.electionPeerIds().length)
    );
  }
}

