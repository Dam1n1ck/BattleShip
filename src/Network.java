import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;

final class Network {
    private static final int CONNECT_MS = 4_000;
    private static final int MATCH_MS = 15_000;
    private static final int WAIT_ROOM_MS = 610_000;

    record Request(String server, int serverPort, int directPort, String room) {
        boolean hosting() {
            return room.isEmpty();
        }
    }

    static final class Attempt implements AutoCloseable {
        private final Set<AutoCloseable> open = new HashSet<>();
        private boolean closed;

        private synchronized <T extends AutoCloseable> T track(T socket) throws IOException {
            if (closed) {
                Wire.closeQuietly(socket);
                throw new IOException("Подключение отменено");
            }
            open.add(socket);
            return socket;
        }

        private synchronized void release(Socket socket) throws IOException {
            if (!open.remove(socket)) {
                throw new IOException("Подключение отменено");
            }
        }

        private synchronized void discard(AutoCloseable socket) {
            open.remove(socket);
            Wire.closeQuietly(socket);
        }

        Link connect(Request request, Consumer<String> roomCode) throws IOException, InterruptedException {
            try (this) {
                ServerSocket listener = request.hosting() ? listen(request.directPort()) : null;
                Socket server = track(new Socket());
                server.connect(new InetSocketAddress(request.server(), request.serverPort()), CONNECT_MS);
                Wire signal = new Wire(server);
                server.setSoTimeout(MATCH_MS);
                if (request.hosting()) {
                    String address = server.getLocalAddress().getHostAddress().split("%")[0];
                    int port = listener == null ? 0 : listener.getLocalPort();
                    signal.send("SB1 HOST " + port + " " + address);
                    String response = readSignal(signal);
                    if (!response.matches("ROOM [2-9A-HJ-NP-Z]{8}")) {
                        throw new IOException("Сервер не выдал код комнаты");
                    }
                    roomCode.accept(response.substring(5));
                    server.setSoTimeout(WAIT_ROOM_MS);
                } else {
                    signal.send("SB1 JOIN " + request.room());
                }

                String[] match = readSignal(signal).split(" ");
                if (match.length != 4 || !match[0].equals("MATCH") || !match[1].matches("[0-9a-f]{48}")) {
                    throw new IOException("Сервер прислал неизвестный ответ");
                }
                server.setSoTimeout(MATCH_MS);
                int port = Wire.port(match[2], true);
                Wire direct = null;
                CompletableFuture<Wire> incoming = new CompletableFuture<>();
                if (request.hosting() && listener != null) {
                    Thread.startVirtualThread(() -> acceptDirect(listener, match[1], incoming));
                }
                if (!request.hosting()) {
                    if (port != 0) {
                        direct = dialDirect(match[3], port, match[1]);
                    }
                    signal.send(direct == null ? "RELAY" : "DIRECT");
                }

                String route = readSignal(signal);
                if (route.equals("RELAY")) {
                    server.setSoTimeout(0);
                    release(server);
                    return new Link(signal, request.hosting() ? 0 : 1, false);
                }
                if (!route.equals("DIRECT")) {
                    throw new IOException("Неизвестный режим подключения");
                }
                if (request.hosting()) {
                    try {
                        direct = incoming.get(2, TimeUnit.SECONDS);
                    } catch (ExecutionException | TimeoutException error) {
                        throw new IOException("Прямое соединение не подтвердилось", error);
                    }
                }
                if (direct == null) {
                    throw new IOException("Прямое соединение не подтвердилось");
                }
                direct.socket.setSoTimeout(0);
                release(direct.socket);
                return new Link(direct, request.hosting() ? 0 : 1, true);
            }
        }

        private ServerSocket listen(int port) throws IOException {
            ServerSocket listener = track(new ServerSocket());
            try {
                listener.bind(new InetSocketAddress(port));
                return listener;
            } catch (IOException unavailable) {
                discard(listener);
                return null;
            }
        }

        private void acceptDirect(ServerSocket listener, String nonce, CompletableFuture<Wire> incoming) {
            try {
                while (!listener.isClosed()) {
                    Socket socket = track(listener.accept());
                    try {
                        socket.setSoTimeout(650);
                        Wire candidate = new Wire(socket);
                        if (candidate.read().equals("P2P " + nonce)) {
                            candidate.send("OK " + nonce);
                            incoming.complete(candidate);
                            return;
                        }
                    } catch (IOException ignored) {
                        // This candidate did not complete the handshake.
                    }
                    discard(socket);
                }
            } catch (IOException ended) {
                incoming.completeExceptionally(ended);
            }
        }

        private Wire dialDirect(String addresses, int port, String nonce) {
            for (String address : addresses.split(",", 3)) {
                if (!address.matches("[0-9a-fA-F.:]{1,45}")) {
                    continue;
                }
                Socket socket = null;
                try {
                    socket = track(new Socket());
                    socket.connect(new InetSocketAddress(address, port), 1_100);
                    socket.setSoTimeout(650);
                    Wire candidate = new Wire(socket);
                    candidate.send("P2P " + nonce);
                    if (candidate.read().equals("OK " + nonce)) {
                        return candidate;
                    }
                } catch (IOException ignored) {
                    // Try the next address or let the lobby relay the game.
                }
                discard(socket);
            }
            return null;
        }

        private static String readSignal(Wire signal) throws IOException {
            String response;
            try {
                response = signal.read();
            } catch (SocketTimeoutException timeout) {
                throw new IOException("Сервер слишком долго не отвечает", timeout);
            }
            if (response.startsWith("ERR ")) {
                throw new IOException(switch (response) {
                    case "ERR ROOM" -> "Комната отсутствует или уже занята. Проверьте код.";
                    case "ERR EXPIRED" -> "Время ожидания истекло. Создайте новую комнату.";
                    default -> "Сервер отклонил запрос.";
                });
            }
            return response;
        }

        @Override
        public synchronized void close() {
            closed = true;
            open.forEach(Wire::closeQuietly);
            open.clear();
        }
    }

    sealed interface Message permits Ready, Fire, Result { }
    record Ready() implements Message { }
    record Fire(Game.Cell cell) implements Message { }
    record Result(Game.Cell cell, Game.Shot shot) implements Message { }

    private static String encode(Message message) {
        return switch (message) {
            case Ready ignored -> "READY";
            case Fire fire -> "FIRE " + fire.cell().index();
            case Result result -> {
                StringBuilder line = new StringBuilder("RESULT ")
                        .append(result.cell().index()).append(' ').append(result.shot().outcome());
                for (Game.Cell cell : result.shot().sunk()) {
                    line.append(' ').append(cell.index());
                }
                yield line.toString();
            }
        };
    }

    private static Message decode(String line) {
        String[] parts = line.split(" ", -1);
        if (parts.length == 1 && parts[0].equals("READY")) {
            return new Ready();
        }
        if (parts.length == 2 && parts[0].equals("FIRE")) {
            return new Fire(parseCell(parts[1]));
        }
        if (parts.length >= 3 && parts.length <= 7 && parts[0].equals("RESULT")) {
            List<Game.Cell> sunk = new ArrayList<>();
            for (int i = 3; i < parts.length; i++) {
                sunk.add(parseCell(parts[i]));
            }
            return new Result(parseCell(parts[1]), new Game.Shot(Game.Outcome.valueOf(parts[2]), sunk));
        }
        throw new IllegalArgumentException("Неизвестная команда");
    }

    private static Game.Cell parseCell(String value) {
        return Game.Cell.fromIndex(Integer.parseInt(value));
    }

    static final class Link implements AutoCloseable {
        private final Wire wire;
        private final int player;
        private final boolean direct;
        private final AtomicBoolean closed = new AtomicBoolean();
        private final BlockingQueue<String> outbound = new ArrayBlockingQueue<>(64);
        private Thread writer;

        Link(Wire wire, int player, boolean direct) {
            this.wire = wire;
            this.player = player;
            this.direct = direct;
        }

        int player() {
            return player;
        }

        boolean direct() {
            return direct;
        }

        void start(Consumer<Message> onMessage, Consumer<String> onError) {
            writer = Thread.startVirtualThread(() -> {
                try {
                    while (true) {
                        wire.send(outbound.take());
                    }
                } catch (InterruptedException stopped) {
                    Thread.currentThread().interrupt();
                } catch (IOException failure) {
                    fail(onError, "Связь с соперником потеряна");
                }
            });
            Thread.startVirtualThread(() -> {
                try {
                    while (true) {
                        onMessage.accept(decode(wire.read()));
                    }
                } catch (IOException failure) {
                    fail(onError, "Связь с соперником потеряна");
                } catch (IllegalArgumentException invalid) {
                    fail(onError, "Получено некорректное сообщение от соперника");
                }
            });
        }

        boolean send(Message message) {
            return !closed.get() && outbound.offer(encode(message));
        }

        private void fail(Consumer<String> onError, String error) {
            if (stop()) {
                onError.accept(error);
            }
        }

        private boolean stop() {
            if (!closed.compareAndSet(false, true)) {
                return false;
            }
            Wire.closeQuietly(wire);
            if (writer != null) {
                writer.interrupt();
            }
            return true;
        }

        @Override
        public void close() {
            stop();
        }
    }
}
