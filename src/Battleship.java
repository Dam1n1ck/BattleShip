import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Component;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.Font;
import java.awt.GraphicsEnvironment;
import java.awt.GridLayout;
import java.awt.Toolkit;
import java.awt.datatransfer.StringSelection;
import java.awt.event.ActionEvent;
import java.awt.event.KeyEvent;
import java.awt.event.WindowAdapter;
import java.awt.event.WindowEvent;
import java.io.IOException;
import java.net.ConnectException;
import java.net.UnknownHostException;
import java.util.Locale;
import javax.swing.AbstractAction;
import javax.swing.BorderFactory;
import javax.swing.Box;
import javax.swing.BoxLayout;
import javax.swing.JButton;
import javax.swing.JComponent;
import javax.swing.JFrame;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JTextField;
import javax.swing.KeyStroke;
import javax.swing.SwingConstants;
import javax.swing.SwingUtilities;
import javax.swing.UIManager;

public final class Battleship {
    private static final Color BG = new Color(0x0B1929);
    private static final Color PANEL = new Color(0x14283E);
    private static final Color EDGE = new Color(0x304960);
    private static final Color TEXT = new Color(0xEFF6FF);
    private static final Color ACCENT = new Color(0x6AD6F5);
    private static final Color ALERT = new Color(0xFFAD9F);
    static final Color MUTED = new Color(0xA9BED4);

    private final JPanel view = new JPanel(new BorderLayout());
    private Network.Attempt attempt;
    private Network.Link link;
    private JPanel screen;
    private String serverAddress = "localhost";
    private String serverPort = "8787";
    private String directPort = "0";

    public static void main(String[] args) {
        if (args.length > 0) {
            if (args[0].equals("server") && args.length <= 2) {
                try {
                    new LobbyServer().run(args.length == 2 ? Wire.port(args[1], true) : 8787);
                } catch (IOException | IllegalArgumentException error) {
                    System.err.println("Не удалось запустить сервер: " + error.getMessage());
                    System.exit(1);
                }
            } else {
                System.err.println("Запуск игры: java -jar build/battleship.jar");
                System.err.println("Запуск сервера: java -jar build/battleship.jar server [порт]");
                System.exit(1);
            }
            return;
        }
        if (GraphicsEnvironment.isHeadless()) {
            System.err.println("Для окна игры нужен графический сеанс. Сервер запускается аргументом server.");
            System.exit(1);
        }
        SwingUtilities.invokeLater(() -> new Battleship().open());
    }

    private void open() {
        UIManager.put("Button.select", new Color(0x345774));
        UIManager.put("Button.disabledText", new Color(0x7E96AB));
        UIManager.put("ToolTip.background", PANEL);
        UIManager.put("ToolTip.foreground", TEXT);
        JFrame window = new JFrame("Battleship");
        window.setContentPane(view);
        window.setDefaultCloseOperation(JFrame.DISPOSE_ON_CLOSE);
        window.addWindowListener(new WindowAdapter() {
            @Override
            public void windowClosed(WindowEvent event) {
                closeNetwork();
            }
        });
        window.setMinimumSize(new Dimension(826, 650));
        window.setSize(1050, 770);
        window.setLocationByPlatform(true);
        showMenu();
        window.setVisible(true);
    }

    private void openScreen(JPanel next) {
        screen = next;
        view.removeAll();
        view.add(next, BorderLayout.CENTER);
        view.revalidate();
        view.repaint();
    }

    private void closeNetwork() {
        Wire.closeQuietly(attempt);
        Wire.closeQuietly(link);
        attempt = null;
        link = null;
    }

    private void showMenu() {
        closeNetwork();
        JPanel menu = shell();
        JPanel intro = column();
        intro.setBorder(BorderFactory.createEmptyBorder(0, 32, 0, 32));
        intro.add(label("Battleship", 56, Font.BOLD, TEXT, true));
        intro.add(gap(14));
        intro.add(label("Расставьте флот и найдите корабли соперника", 19, Font.PLAIN, MUTED, true));
        intro.add(gap(38));
        JButton local = button("Локальная игра 1 на 1", true, () -> openScreen(new Battle(null)));
        JButton online = button("Игра по сети", false, this::showOnline);
        intro.add(centeredButton(local, 290));
        intro.add(gap(11));
        intro.add(centeredButton(online, 290));
        intro.add(gap(22));
        intro.add(label("На одном экране или с другом по коду комнаты", 14, Font.PLAIN, MUTED, true));
        JPanel centered = transparent(new java.awt.GridBagLayout());
        centered.add(intro);
        menu.add(centered, BorderLayout.CENTER);
        openScreen(menu);
        SwingUtilities.invokeLater(local::requestFocusInWindow);
    }

    private void showOnline() {
        closeNetwork();
        openScreen(new Online());
    }

    private final class Online extends JPanel {
        private final JTextField address = field(serverAddress, 24);
        private final JTextField port = field(serverPort, 6);
        private final JTextField incomingPort = field(directPort, 6);
        private final JTextField code = field("", 12);
        private final JLabel status = label(" ");
        private final JLabel invitation = label(" ", 26, Font.BOLD, ACCENT, false);
        private final JButton create = button("Создать комнату", true, () -> connect(true));
        private final JButton join = button("Войти по коду", false, () -> connect(false));
        private final JButton copy = button("Скопировать код", false, this::copyCode);
        private String roomCode = "";

        Online() {
            super(new BorderLayout(0, 14));
            setBackground(BG);
            setBorder(BorderFactory.createEmptyBorder(23, 28, 23, 28));
            add(header("Игра по сети", button("В меню", false, Battleship.this::showMenu)), BorderLayout.NORTH);
            JPanel center = transparent(new java.awt.GridBagLayout());
            JPanel form = column();
            form.setBackground(PANEL);
            form.setOpaque(true);
            form.setBorder(BorderFactory.createCompoundBorder(BorderFactory.createLineBorder(EDGE),
                    BorderFactory.createEmptyBorder(20, 24, 20, 24)));

            form.add(leftRow(input("Адрес сервера", address), input("TCP-порт сервера", port)));
            form.add(gap(8));
            form.add(leftRow(input("Порт прямого соединения", incomingPort),
                    label("0 — выбрать автоматически", 13, Font.PLAIN, MUTED, false)));
            form.add(gap(8));
            form.add(leftRow(create));
            form.add(gap(10));
            form.add(leftRow(input("Код комнаты", code)));
            form.add(leftRow(join));
            form.add(gap(8));
            form.add(leftRow(invitation, copy));
            form.add(leftRow(status));
            copy.setVisible(false);
            code.addActionListener(event -> connect(false));
            center.add(form);
            add(center, BorderLayout.CENTER);
        }

        private void connect(boolean host) {
            if (attempt != null) {
                return;
            }
            String enteredCode = host ? "" : code.getText().strip().toUpperCase(Locale.ROOT);
            int lobbyPort;
            int peerPort;
            try {
                lobbyPort = Wire.port(port.getText().strip(), false);
                peerPort = host ? Wire.port(incomingPort.getText().strip(), true) : 0;
            } catch (IllegalArgumentException invalid) {
                setStatus("Проверьте номера TCP-портов.", true);
                return;
            }
            String enteredAddress = address.getText().strip();
            if (enteredAddress.isEmpty()) {
                setStatus("Введите адрес сервера.", true);
                return;
            }
            if (!host && !enteredCode.matches("[2-9A-HJ-NP-Z]{8}")) {
                setStatus("Введите код комнаты из восьми символов.", true);
                return;
            }

            serverAddress = enteredAddress;
            serverPort = port.getText().strip();
            directPort = incomingPort.getText().strip();
            Network.Request request = new Network.Request(enteredAddress, lobbyPort, peerPort, enteredCode);
            Network.Attempt connection = new Network.Attempt();
            attempt = connection;
            setConnecting(true);
            setStatus("Подключаемся к серверу…", false);
            Thread.startVirtualThread(() -> {
                try {
                    Network.Link connected = connection.connect(request, issued ->
                            SwingUtilities.invokeLater(() -> showCode(connection, issued)));
                    SwingUtilities.invokeLater(() -> {
                        if (screen != this || attempt != connection) {
                            connected.close();
                            return;
                        }
                        attempt = null;
                        link = connected;
                        Battle battle = new Battle(connected);
                        openScreen(battle);
                        battle.startLink();
                    });
                } catch (IOException | IllegalArgumentException error) {
                    SwingUtilities.invokeLater(() -> connectFailed(connection, connectionError(error)));
                } catch (InterruptedException stopped) {
                    Thread.currentThread().interrupt();
                    SwingUtilities.invokeLater(() -> connectFailed(connection, "Подключение прервано."));
                }
            });
        }

        private void showCode(Network.Attempt connection, String issued) {
            if (screen == this && attempt == connection) {
                roomCode = issued;
                invitation.setText(issued);
                copy.setVisible(true);
                setStatus("Передайте код другу. Ожидаем второго игрока…", false);
            }
        }

        private void copyCode() {
            try {
                Toolkit.getDefaultToolkit().getSystemClipboard().setContents(new StringSelection(roomCode), null);
                setStatus("Код скопирован. Ожидаем второго игрока…", false);
            } catch (IllegalStateException unavailable) {
                setStatus("Буфер обмена занят. Код можно переписать вручную.", true);
            }
        }

        private void connectFailed(Network.Attempt connection, String message) {
            if (screen == this && attempt == connection) {
                attempt = null;
                invitation.setText(" ");
                copy.setVisible(false);
                setConnecting(false);
                setStatus(message, true);
            }
        }

        private void setConnecting(boolean active) {
            create.setEnabled(!active);
            join.setEnabled(!active);
            address.setEnabled(!active);
            port.setEnabled(!active);
            incomingPort.setEnabled(!active);
            code.setEnabled(!active);
        }

        private void setStatus(String message, boolean error) {
            status.setForeground(error ? ALERT : MUTED);
            status.setText(message);
        }
    }

    private final class Battle extends JPanel {
        private final Game game = new Game();
        private final Network.Link connection;
        private final int me;
        private final JLabel status = label(" ", 22, Font.BOLD, TEXT, false);
        private final JLabel activity = label(" ");
        private final JLabel ownTitle = label("Ваш флот", 17, Font.BOLD, TEXT, true);
        private final JLabel enemyTitle = label("Поле соперника", 17, Font.BOLD, TEXT, true);
        private final BoardView own;
        private final BoardView enemy;
        private final JButton rotate = button("Направление ↔", false, this::rotate);
        private final JButton random = button("Случайно", false, this::randomize);
        private final JButton undo = button("Отменить", false, this::undo);
        private final JButton clear = button("Очистить", false, this::clearFleet);
        private final JButton ready = button("Готово", true, this::ready);
        private final JPanel placement = leftRow(rotate, random, undo, clear, ready);
        private final JButton again;
        private boolean vertical;
        private boolean disconnected;
        private Game.Cell pending;

        Battle(Network.Link connection) {
            super(new BorderLayout(0, 11));
            this.connection = connection;
            me = connection == null ? 0 : connection.player();
            own = new BoardView(local() ? "Поле игрока 1" : "Ваш флот", cell -> selectCell(0, cell));
            enemy = new BoardView(local() ? "Поле игрока 2" : "Поле соперника", cell -> selectCell(1, cell));
            again = button("Новая игра", true, () -> {
                if (local()) {
                    openScreen(new Battle(null));
                } else {
                    showOnline();
                }
            });
            setBackground(BG);
            setBorder(BorderFactory.createEmptyBorder(18, 22, 16, 22));
            String mode = local() ? "Локальная игра 1 на 1"
                    : connection.direct() ? "Онлайн · прямое соединение" : "Онлайн · через сервер";
            JPanel top = transparent(new BorderLayout(12, 0));
            top.add(label(mode, 15, Font.BOLD, ACCENT, false), BorderLayout.WEST);
            top.add(button("В меню", false, Battleship.this::showMenu), BorderLayout.EAST);
            add(top, BorderLayout.NORTH);
            add(gameCard(), BorderLayout.CENTER);

            getInputMap(WHEN_IN_FOCUSED_WINDOW).put(KeyStroke.getKeyStroke(KeyEvent.VK_R, 0), "rotate");
            getActionMap().put("rotate", new AbstractAction() {
                @Override
                public void actionPerformed(ActionEvent event) {
                    rotate();
                }
            });
            refresh();
        }

        private JPanel gameCard() {
            JPanel card = transparent(new BorderLayout(0, 12));
            JPanel information = transparent(new BorderLayout(0, 5));
            information.add(status, BorderLayout.NORTH);
            information.add(activity, BorderLayout.SOUTH);
            card.add(information, BorderLayout.NORTH);

            JPanel boards = transparent(new GridLayout(1, 2, 14, 0));
            boards.add(boardCard(ownTitle, own));
            boards.add(boardCard(enemyTitle, enemy));
            card.add(boards, BorderLayout.CENTER);

            JPanel controls = column();
            JPanel row = transparent(new BorderLayout());
            row.setAlignmentX(Component.LEFT_ALIGNMENT);
            row.setPreferredSize(new Dimension(700, 47));
            row.add(placement, BorderLayout.WEST);
            row.add(leftRow(again), BorderLayout.EAST);
            controls.add(row);
            controls.add(leftRow(label("•  Промах", 13, Font.PLAIN, MUTED, false),
                    label("×  Попадание", 13, Font.PLAIN, new Color(0xF5B084), false),
                    label("×  Потоплен", 13, Font.PLAIN, ALERT, false)));
            card.add(controls, BorderLayout.SOUTH);
            return card;
        }

        private void startLink() {
            connection.start(
                    message -> SwingUtilities.invokeLater(() -> receive(message)),
                    error -> SwingUtilities.invokeLater(() -> disconnect(error)));
        }

        private boolean local() {
            return connection == null;
        }

        private int player() {
            if (!local()) {
                return me;
            }
            if (game.phase() == Game.Phase.PLACING && game.ready(0)) {
                return 1;
            }
            return game.turn();
        }

        private boolean placing() {
            return !disconnected && game.phase() == Game.Phase.PLACING && !game.ready(player());
        }

        private Game.Board fleet() {
            return game.boards[player()];
        }

        private void selectCell(int field, Game.Cell cell) {
            int ownField = local() ? player() : 0;
            if (field == ownField) {
                place(cell);
            } else {
                fire(cell);
            }
        }

        private void place(Game.Cell cell) {
            if (!placing() || fleet().full()) {
                return;
            }
            if (fleet().place(cell, vertical)) {
                activity.setText("Корабль установлен.");
            } else {
                activity.setText("Корабли должны помещаться на поле и не касаться друг друга.");
            }
            refresh();
        }

        private void rotate() {
            if (placing() && !fleet().full()) {
                vertical = !vertical;
                refresh();
            }
        }

        private void randomize() {
            if (placing()) {
                fleet().randomize();
                activity.setText("Флот расставлен случайно.");
                refresh();
            }
        }

        private void undo() {
            if (placing()) {
                fleet().undo();
                activity.setText("Последний корабль снят.");
                refresh();
            }
        }

        private void clearFleet() {
            if (placing()) {
                fleet().clear();
                activity.setText("Поле очищено.");
                refresh();
            }
        }

        private void ready() {
            if (!placing() || !fleet().full()) {
                return;
            }
            game.markReady(player());
            activity.setText(" ");
            if (local()) {
                vertical = false;
                refresh();
                focusLocalBoard(game.phase() == Game.Phase.PLACING ? player() : 1 - player());
            } else if (send(new Network.Ready())) {
                refresh();
            }
        }

        private boolean canFire(Game.Cell cell) {
            return !disconnected && pending == null && game.canShoot(player(), cell);
        }

        private void fire(Game.Cell cell) {
            if (!canFire(cell)) {
                return;
            }
            if (local()) {
                int shooter = player();
                Game.Shot shot = game.shootAtBoard(shooter, cell);
                showShot(shooter, cell, shot);
                refresh();
                if (game.phase() == Game.Phase.PLAYING && game.turn() != shooter) {
                    focusLocalBoard(1 - game.turn());
                }
            } else {
                pending = cell;
                activity.setText("Выстрел в " + cell.label() + " · ждём ответ…");
                if (send(new Network.Fire(cell))) {
                    refresh();
                }
            }
        }

        private void receive(Network.Message message) {
            if (screen != this || disconnected || game.phase() == Game.Phase.FINISHED) {
                return;
            }
            int other = 1 - me;
            try {
                switch (message) {
                    case Network.Ready ignored -> game.markReady(other);
                    case Network.Fire fire -> {
                        Game.Shot shot = game.shootAtBoard(other, fire.cell());
                        showShot(other, fire.cell(), shot);
                        if (!send(new Network.Result(fire.cell(), shot))) {
                            return;
                        }
                    }
                    case Network.Result result -> {
                        if (!result.cell().equals(pending)) {
                            throw new IllegalArgumentException("Ответ на неизвестный выстрел");
                        }
                        game.resolve(me, pending, result.shot());
                        showShot(me, pending, result.shot());
                        pending = null;
                    }
                }
                refresh();
            } catch (IllegalArgumentException invalid) {
                disconnect("Получено некорректное сообщение от соперника");
            }
        }

        private boolean send(Network.Message message) {
            if (connection.send(message)) {
                return true;
            }
            disconnect("Связь с соперником потеряна");
            return false;
        }

        private void disconnect(String message) {
            if (screen != this || disconnected || game.phase() == Game.Phase.FINISHED) {
                return;
            }
            disconnected = true;
            connection.close();
            activity.setText(message + ".");
            refresh();
        }

        private void showShot(int shooter, Game.Cell cell, Game.Shot shot) {
            String name = local() ? "Игрок " + (shooter + 1) : shooter == me ? "Вы" : "Соперник";
            String result = switch (shot.outcome()) {
                case MISS -> "промах";
                case HIT -> "попадание";
                case SUNK -> "корабль потоплен";
            };
            activity.setText(name + " · " + cell.label() + " · " + result);
        }

        private void focusLocalBoard(int owner) {
            own.clearCursor();
            enemy.clearCursor();
            (owner == 0 ? own : enemy).requestFocusInWindow();
        }

        private void showLocalField(BoardView view, JLabel title, int owner, boolean shooting) {
            Game.Radar radar = game.radars[1 - owner];
            String name = "Поле игрока " + (owner + 1);
            if (placing() && owner == player()) {
                view.showFleet(game.boards[owner], !game.boards[owner].full(), vertical);
                title.setForeground(ACCENT);
                title.setText(name + " · расстановка");
            } else {
                view.showRadar(radar, this::canFire, shooting);
                title.setForeground(shooting ? ACCENT : TEXT);
                title.setText(game.phase() == Game.Phase.PLACING
                        ? name + (game.ready(owner) ? " · флот скрыт" : "")
                        : name + " · кораблей: " + radar.shipsLeft());
            }
        }

        private void refresh() {
            boolean placing = placing();
            int player = player();
            boolean shooting = !disconnected && pending == null && game.phase() == Game.Phase.PLAYING
                    && game.turn() == player;
            if (local()) {
                showLocalField(own, ownTitle, 0, shooting && player == 1);
                showLocalField(enemy, enemyTitle, 1, shooting && player == 0);
            } else {
                own.showFleet(fleet(), placing && !fleet().full(), vertical);
                enemy.showRadar(game.radars[player], this::canFire, shooting);
                enemyTitle.setText(game.phase() == Game.Phase.PLACING ? "Поле соперника"
                        : "Поле соперника  ·  кораблей: " + game.radars[player].shipsLeft());
            }

            placement.setVisible(placing);
            rotate.setText(vertical ? "Направление ↕" : "Направление ↔");
            rotate.setToolTipText("Повернуть корабль (R)");
            rotate.setEnabled(!fleet().full());
            undo.setEnabled(!fleet().empty());
            clear.setEnabled(!fleet().empty());
            ready.setEnabled(fleet().full());
            again.setVisible(disconnected || game.phase() == Game.Phase.FINISHED);
            status.setForeground(disconnected ? ALERT : TEXT);
            status.setText(battleStatus());
        }

        private String battleStatus() {
            if (disconnected) {
                return "Партия прервана";
            }
            if (game.phase() == Game.Phase.FINISHED) {
                return local() ? "Игрок " + (game.winner() + 1) + " победил"
                        : game.winner() == me ? "Вы победили" : "Соперник победил";
            }
            if (game.phase() == Game.Phase.PLAYING) {
                return local() ? "Ход игрока " + (game.turn() + 1)
                        : game.turn() == me ? "Ваш ход" : "Ход соперника";
            }
            if (game.ready(player())) {
                return "Ожидаем готовности соперника";
            }
            String prefix = local() ? "Игрок " + (player() + 1) + " · " : "";
            return prefix + (fleet().full() ? "Флот готов к бою"
                    : "Расставьте флот · палуб у следующего корабля: " + fleet().nextLength());
        }
    }

    private static String connectionError(Exception error) {
        return switch (error) {
            case UnknownHostException ignored -> "Не найден адрес сервера.";
            case ConnectException ignored -> "Не удалось подключиться. Проверьте адрес и порт сервера.";
            case java.net.SocketTimeoutException ignored -> "Сервер недоступен. Проверьте адрес и порт.";
            default -> error.getMessage() == null ? "Не удалось установить соединение." : error.getMessage();
        };
    }

    private static JPanel shell() {
        JPanel panel = new JPanel(new BorderLayout());
        panel.setBackground(BG);
        panel.setBorder(BorderFactory.createEmptyBorder(14, 22, 14, 22));
        return panel;
    }

    private static JPanel header(String title, JButton back) {
        JPanel header = transparent(new BorderLayout(12, 0));
        header.add(label(title, 24, Font.BOLD, TEXT, false), BorderLayout.WEST);
        header.add(back, BorderLayout.EAST);
        return header;
    }

    private static JPanel boardCard(JLabel title, BoardView board) {
        JPanel card = new JPanel(new BorderLayout(0, 4));
        card.setBackground(PANEL);
        card.setBorder(BorderFactory.createCompoundBorder(BorderFactory.createLineBorder(EDGE),
                BorderFactory.createEmptyBorder(13, 12, 10, 12)));
        card.add(title, BorderLayout.NORTH);
        card.add(board, BorderLayout.CENTER);
        return card;
    }

    private static JPanel column() {
        JPanel panel = new JPanel();
        panel.setOpaque(false);
        panel.setLayout(new BoxLayout(panel, BoxLayout.Y_AXIS));
        return panel;
    }

    private static JPanel transparent(java.awt.LayoutManager layout) {
        JPanel panel = new JPanel(layout);
        panel.setOpaque(false);
        return panel;
    }

    private static JPanel leftRow(Component... components) {
        JPanel row = transparent(new FlowLayout(FlowLayout.LEFT, 8, 4));
        row.setAlignmentX(Component.LEFT_ALIGNMENT);
        for (Component component : components) {
            row.add(component);
        }
        return row;
    }

    private static Component gap(int height) {
        return Box.createVerticalStrut(height);
    }

    private static JLabel label(String value) {
        return label(value, 14, Font.PLAIN, MUTED, false);
    }

    private static JLabel label(String value, int size, int weight, Color color, boolean centered) {
        JLabel label = new JLabel(value, centered ? SwingConstants.CENTER : SwingConstants.LEFT);
        label.setFont(new Font(Font.SANS_SERIF, weight, size));
        label.setForeground(color);
        label.setAlignmentX(centered ? Component.CENTER_ALIGNMENT : Component.LEFT_ALIGNMENT);
        return label;
    }

    private static JButton button(String name, boolean primary, Runnable action) {
        JButton button = new JButton(name);
        button.setFont(new Font(Font.SANS_SERIF, Font.BOLD, 14));
        button.setBackground(primary ? ACCENT : PANEL);
        button.setForeground(primary ? BG : TEXT);
        button.setBorder(BorderFactory.createCompoundBorder(
                BorderFactory.createLineBorder(primary ? ACCENT : EDGE),
                BorderFactory.createEmptyBorder(8, 13, 8, 13)));
        if (primary) {
            button.addPropertyChangeListener("enabled", event ->
                    button.setBackground(button.isEnabled() ? ACCENT : PANEL));
        }
        button.setOpaque(true);
        button.setCursor(java.awt.Cursor.getPredefinedCursor(java.awt.Cursor.HAND_CURSOR));
        button.addActionListener(event -> action.run());
        return button;
    }

    private static JButton centeredButton(JButton button, int width) {
        Dimension size = new Dimension(width, 43);
        button.setPreferredSize(size);
        button.setMaximumSize(size);
        button.setAlignmentX(Component.CENTER_ALIGNMENT);
        return button;
    }

    private static JTextField field(String text, int columns) {
        JTextField field = new JTextField(text, columns);
        field.setFont(new Font(Font.SANS_SERIF, Font.PLAIN, 15));
        field.setForeground(TEXT);
        field.setDisabledTextColor(MUTED);
        field.setBackground(BG);
        field.setCaretColor(ACCENT);
        field.setBorder(BorderFactory.createCompoundBorder(BorderFactory.createLineBorder(EDGE),
                BorderFactory.createEmptyBorder(6, 9, 6, 9)));
        return field;
    }

    private static JPanel input(String title, JTextField field) {
        JPanel input = column();
        JLabel label = label(title);
        label.setLabelFor(field);
        field.setAlignmentX(Component.LEFT_ALIGNMENT);
        input.add(label);
        input.add(gap(4));
        input.add(field);
        return input;
    }
}
