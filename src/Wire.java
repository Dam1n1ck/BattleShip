import java.io.BufferedInputStream;
import java.io.EOFException;
import java.io.IOException;
import java.net.Socket;
import java.nio.charset.StandardCharsets;

final class Wire implements AutoCloseable {
    private static final int MAX_LINE = 512;

    final Socket socket;
    private final BufferedInputStream input;

    Wire(Socket socket) throws IOException {
        this.socket = socket;
        socket.setTcpNoDelay(true);
        input = new BufferedInputStream(socket.getInputStream());
    }

    String read() throws IOException {
        StringBuilder line = new StringBuilder();
        while (true) {
            int value = input.read();
            if (value == '\n') {
                return line.toString();
            }
            if (value == -1) {
                throw new EOFException("Соединение закрыто");
            }
            if (value < 32 || value > 126 || line.length() == MAX_LINE) {
                throw new IOException("Некорректное сетевое сообщение");
            }
            line.append((char) value);
        }
    }

    void send(String line) throws IOException {
        socket.getOutputStream().write((line + "\n").getBytes(StandardCharsets.US_ASCII));
    }

    static int port(String value, boolean allowZero) {
        int parsed = Integer.parseInt(value);
        if (parsed < (allowZero ? 0 : 1) || parsed > 65535) {
            throw new IllegalArgumentException("Порт вне допустимого диапазона");
        }
        return parsed;
    }

    static void closeQuietly(AutoCloseable resource) {
        if (resource != null) {
            try {
                resource.close();
            } catch (Exception ignored) {
                // A failed close requires no further cleanup.
            }
        }
    }

    @Override
    public void close() throws IOException {
        socket.close();
    }
}
