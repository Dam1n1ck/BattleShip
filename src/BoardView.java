import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Dimension;
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.event.KeyEvent;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.util.List;
import java.util.function.Consumer;
import java.util.function.Predicate;
import javax.swing.BorderFactory;
import javax.swing.JPanel;
import javax.swing.ToolTipManager;

final class BoardView extends JPanel {
    private static final Color WATER = new Color(0x102B43);
    private static final Color GRID = new Color(0x294962);
    private static final Color SHIP = new Color(0x397AC2);
    private static final Color HIT = new Color(0xA95939);
    private static final Color SUNK = new Color(0x7C333B);
    private static final Color MISS = new Color(0x9CC5DF);
    private static final Color CURSOR = new Color(0x98E6FF);

    private final Consumer<Game.Cell> action;
    private Game.Cell cursor;
    private Game.Board board;
    private Game.Radar radar;
    private boolean placing;
    private boolean vertical;
    private Predicate<Game.Cell> actionable = cell -> false;

    BoardView(String description, Consumer<Game.Cell> action) {
        this.action = action;
        setOpaque(false);
        setFocusable(true);
        setPreferredSize(new Dimension(415, 402));
        setBorder(BorderFactory.createEmptyBorder());
        getAccessibleContext().setAccessibleName(description);
        getAccessibleContext().setAccessibleDescription("Выбор клетки стрелками. Действие клавишей Enter.");
        ToolTipManager.sharedInstance().registerComponent(this);

        MouseAdapter mouse = new MouseAdapter() {
            @Override
            public void mouseMoved(MouseEvent event) {
                cursor = cellAt(event.getX(), event.getY());
                repaint();
            }

            @Override
            public void mouseExited(MouseEvent event) {
                cursor = null;
                repaint();
            }

            @Override
            public void mousePressed(MouseEvent event) {
                if (event.getButton() == MouseEvent.BUTTON1) {
                    requestFocusInWindow();
                    cursor = cellAt(event.getX(), event.getY());
                    activate();
                    repaint();
                }
            }
        };
        addMouseListener(mouse);
        addMouseMotionListener(mouse);
        addFocusListener(new java.awt.event.FocusAdapter() {
            @Override
            public void focusGained(java.awt.event.FocusEvent event) { repaint(); }

            @Override
            public void focusLost(java.awt.event.FocusEvent event) { repaint(); }
        });
    }

    void showFleet(Game.Board board, boolean placing, boolean vertical) {
        this.board = board;
        this.radar = null;
        this.placing = placing;
        this.vertical = vertical;
        actionable = cell -> placing;
        setFocusable(placing);
        repaint();
    }

    void showRadar(Game.Radar radar, Predicate<Game.Cell> actionable, boolean shooting) {
        this.board = null;
        this.radar = radar;
        this.placing = false;
        this.actionable = cell -> shooting && actionable.test(cell);
        setFocusable(shooting);
        repaint();
    }

    void clearCursor() {
        cursor = null;
    }

    @Override
    public String getToolTipText(MouseEvent event) {
        Game.Cell cell = cellAt(event.getX(), event.getY());
        if (cell == null) {
            return null;
        }
        String state = switch (mark(cell)) {
            case WATER -> "";
            case MISS -> "  ·  промах";
            case SHIP -> "  ·  свой корабль";
            case HIT -> "  ·  попадание";
            case SUNK -> "  ·  потоплен";
        };
        return cell.label() + state;
    }

    @Override
    protected void processKeyEvent(KeyEvent event) {
        if (event.getID() == KeyEvent.KEY_PRESSED) {
            int row = cursor == null ? 0 : cursor.row();
            int col = cursor == null ? 0 : cursor.column();
            switch (event.getKeyCode()) {
                case KeyEvent.VK_LEFT -> col--;
                case KeyEvent.VK_RIGHT -> col++;
                case KeyEvent.VK_UP -> row--;
                case KeyEvent.VK_DOWN -> row++;
                case KeyEvent.VK_ENTER, KeyEvent.VK_SPACE -> {
                    cursor = new Game.Cell(row, col);
                    activate();
                }
                default -> {
                    super.processKeyEvent(event);
                    return;
                }
            }
            cursor = new Game.Cell(Math.clamp(row, 0, Game.SIZE - 1), Math.clamp(col, 0, Game.SIZE - 1));
            repaint();
            event.consume();
            return;
        }
        super.processKeyEvent(event);
    }

    private void activate() {
        if (cursor != null && actionable.test(cursor)) {
            action.accept(cursor);
        }
    }

    private record Layout(int left, int top, int step) { }

    private Layout boardLayout() {
        int step = Math.max(1, Math.min(getWidth() - 3, getHeight() - 3) / (Game.SIZE + 1));
        int left = (getWidth() - step * (Game.SIZE + 1)) / 2 + step;
        int top = (getHeight() - step * (Game.SIZE + 1)) / 2 + step;
        return new Layout(left, top, step);
    }

    private Game.Cell cellAt(int x, int y) {
        Layout layout = boardLayout();
        int column = Math.floorDiv(x - layout.left(), layout.step());
        int row = Math.floorDiv(y - layout.top(), layout.step());
        return row < 0 || column < 0 || row >= Game.SIZE || column >= Game.SIZE
                ? null : new Game.Cell(row, column);
    }

    private Game.Mark mark(Game.Cell cell) {
        if (board != null) {
            return board.mark(cell);
        }
        return radar == null ? Game.Mark.WATER : radar.mark(cell);
    }

    @Override
    protected void paintComponent(Graphics graphics) {
        super.paintComponent(graphics);
        Graphics2D g = (Graphics2D) graphics.create();
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        Layout layout = boardLayout();
        int step = layout.step();
        int left = layout.left();
        int top = layout.top();
        g.setFont(getFont().deriveFont(Font.BOLD, Math.clamp(step / 2f, 10f, 15f)));
        g.setColor(Battleship.MUTED);
        for (int i = 0; i < Game.SIZE; i++) {
            drawCentered(g, Game.COLUMNS.substring(i, i + 1), left + i * step + step / 2, top - step / 2);
            drawCentered(g, Integer.toString(i + 1), left - step / 2, top + i * step + step / 2);
        }

        Game.Cell focus = cursor;
        if (focus == null && isFocusOwner()) {
            focus = new Game.Cell(0, 0);
        }
        boolean highlight = focus != null && actionable.test(focus);
        List<Game.Cell> preview = highlight && placing ? board.footprint(focus, vertical) : List.of();
        boolean fits = !preview.isEmpty() && board.canPlace(preview);
        for (int row = 0; row < Game.SIZE; row++) {
            for (int column = 0; column < Game.SIZE; column++) {
                Game.Cell cell = new Game.Cell(row, column);
                int x = left + column * step;
                int y = top + row * step;
                Game.Mark mark = mark(cell);
                g.setColor(switch (mark) {
                    case WATER, MISS -> WATER;
                    case SHIP -> SHIP;
                    case HIT -> HIT;
                    case SUNK -> SUNK;
                });
                g.fillRect(x, y, step, step);
                g.setColor(GRID);
                g.setStroke(new BasicStroke(1f));
                g.drawRect(x, y, step, step);

                if (preview.contains(cell)) {
                    g.setColor(fits ? new Color(90, 215, 255, 115) : new Color(239, 100, 100, 115));
                    g.fillRect(x + 1, y + 1, step - 1, step - 1);
                }
                paintMark(g, mark, x, y, step);
                if (highlight && cell.equals(focus)) {
                    g.setColor(CURSOR);
                    g.setStroke(new BasicStroke(2f));
                    g.drawRect(x + 2, y + 2, step - 4, step - 4);
                }
            }
        }
        g.dispose();
    }

    private static void paintMark(Graphics2D g, Game.Mark mark, int x, int y, int step) {
        if (mark == Game.Mark.MISS) {
            int diameter = Math.max(4, step / 7);
            g.setColor(MISS);
            g.fillOval(x + (step - diameter) / 2, y + (step - diameter) / 2, diameter, diameter);
        } else if (mark == Game.Mark.HIT || mark == Game.Mark.SUNK) {
            int inset = step / 3;
            g.setColor(Color.WHITE);
            g.setStroke(new BasicStroke(2f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
            g.drawLine(x + inset, y + inset, x + step - inset, y + step - inset);
            g.drawLine(x + inset, y + step - inset, x + step - inset, y + inset);
        }
    }

    private static void drawCentered(Graphics2D g, String text, int x, int y) {
        FontMetrics metrics = g.getFontMetrics();
        g.drawString(text, x - metrics.stringWidth(text) / 2, y + (metrics.getAscent() - metrics.getDescent()) / 2);
    }
}
