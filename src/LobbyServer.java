import java.io.EOFException;
import java.io.IOException;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.security.SecureRandom;
import java.util.HexFormat;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;

final class LobbyServer {
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final String ALPHABET = "23456789ABCDEFGHJKLMNPQRSTUVWXYZ";
    private static final int ROOM_MINUTES = 10;
    private static final int NEGOTIATION_MS = 15_000;

    private final Map<String, Room> rooms = new ConcurrentHashMap<>();
    private final Semaphore slots = new Semaphore(32);

    private record Room(int port, String addresses, CompletableFuture<Wire> guest, CountDownLatch done) {
        Room(int port, String addresses) {
            this(port, addresses, new CompletableFuture<>(), new CountDownLatch(1));
        }
    }

    void run(int port) throws IOException {
        try (ServerSocket listener = new ServerSocket(port)) {
            System.out.println("Сервер Battleship слушает TCP-порт " + listener.getLocalPort());
            while (true) {
                Socket socket = listener.accept();
                if (slots.tryAcquire()) {
                    Thread.startVirtualThread(() -> handle(socket));
                } else {
                    Wire.closeQuietly(socket);
                }
            }
        }
    }

    private void handle(Socket socket) {
        try (socket; Wire wire = new Wire(socket)) {
            socket.setSoTimeout(5_000);
            String[] request = wire.read().split(" ");
            if (request.length == 4 && request[0].equals("SB1") && request[1].equals("HOST")) {
                int port = Wire.port(request[2], true);
                if (!request[3].matches("[0-9a-fA-F.:]{1,45}")) {
                    wire.send("ERR REQUEST");
                    return;
                }
                String observed = socket.getInetAddress().getHostAddress().split("%")[0];
                String addresses = observed.equals(request[3]) ? observed : observed + "," + request[3];
                host(wire, new Room(port, addresses));
            } else if (request.length == 3 && request[0].equals("SB1") && request[1].equals("JOIN")) {
                join(wire, request[2]);
            } else {
                wire.send("ERR REQUEST");
            }
        } catch (IOException | IllegalArgumentException ignored) {
            // A malformed request or a disconnected player only affects this connection.
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
        } finally {
            slots.release();
        }
    }

    private void host(Wire host, Room room) throws IOException {
        String code;
        do {
            code = roomCode();
        } while (rooms.putIfAbsent(code, room) != null);
        try {
            host.send("ROOM " + code);
            Wire guest = awaitGuest(host, room);
            if (guest != null) {
                pair(host, guest, room);
            }
        } finally {
            rooms.remove(code, room);
            room.guest().complete(null);
            room.done().countDown();
        }
    }

    private Wire awaitGuest(Wire host, Room room) throws IOException {
        host.socket.setSoTimeout(250);
        long deadline = System.nanoTime() + TimeUnit.MINUTES.toNanos(ROOM_MINUTES);
        while (System.nanoTime() < deadline) {
            Wire guest = room.guest().getNow(null);
            if (guest != null) {
                return guest;
            }
            try {
                host.read();
                throw new IOException("Неожиданное сообщение от владельца комнаты");
            } catch (SocketTimeoutException ignored) {
                // Polling the socket also removes rooms abandoned before a guest joins.
            }
        }
        host.send("ERR EXPIRED");
        return null;
    }

    private void join(Wire guest, String code) throws IOException, InterruptedException {
        Room room = rooms.remove(code);
        if (room == null || !room.guest().complete(guest)) {
            guest.send("ERR ROOM");
            return;
        }
        room.done().await();
    }

    private void pair(Wire host, Wire guest, Room room) throws IOException {
        byte[] nonce = new byte[24];
        RANDOM.nextBytes(nonce);
        String match = HexFormat.of().formatHex(nonce) + " " + room.port() + " " + room.addresses();

        host.socket.setSoTimeout(NEGOTIATION_MS);
        guest.socket.setSoTimeout(NEGOTIATION_MS);
        host.send("MATCH " + match);
        guest.send("MATCH " + match);

        String route = guest.read();
        if (route.equals("DIRECT") && room.port() != 0) {
            guest.send("DIRECT");
            host.send("DIRECT");
            return;
        }
        if (!route.equals("RELAY")) {
            throw new IOException("Неизвестный режим подключения");
        }

        host.socket.setSoTimeout(0);
        guest.socket.setSoTimeout(0);
        host.send("RELAY");
        guest.send("RELAY");
        Thread.startVirtualThread(() -> relay(guest, host));
        relay(host, guest);
    }

    private void relay(Wire from, Wire to) {
        try {
            while (true) {
                to.send(from.read());
            }
        } catch (EOFException ignored) {
            // A player left.
        } catch (IOException ignored) {
            // Closing both ends below also stops the opposite relay direction.
        } finally {
            Wire.closeQuietly(from);
            Wire.closeQuietly(to);
        }
    }

    private static String roomCode() {
        StringBuilder code = new StringBuilder();
        for (int i = 0; i < 8; i++) {
            code.append(ALPHABET.charAt(RANDOM.nextInt(ALPHABET.length())));
        }
        return code.toString();
    }
}
