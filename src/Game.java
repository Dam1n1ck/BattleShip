import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

final class Game {
    static final int SIZE = 10;
    static final int[] FLEET = {4, 3, 3, 2, 2, 2, 1, 1, 1, 1};
    static final String COLUMNS = "АБВГДЕЖЗИК";

    enum Mark { WATER, SHIP, MISS, HIT, SUNK }
    enum Outcome { MISS, HIT, SUNK }
    enum Phase { PLACING, PLAYING, FINISHED }

    record Cell(int row, int column) {
        Cell {
            if (row < 0 || row >= SIZE || column < 0 || column >= SIZE) {
                throw new IllegalArgumentException("Клетка вне поля");
            }
        }

        static Cell fromIndex(int index) {
            return new Cell(index / SIZE, index % SIZE);
        }

        int index() {
            return row * SIZE + column;
        }

        String label() {
            return COLUMNS.substring(column, column + 1) + (row + 1);
        }

        boolean touches(Cell other) {
            return Math.abs(row - other.row) <= 1 && Math.abs(column - other.column) <= 1;
        }
    }

    record Shot(Outcome outcome, List<Cell> sunk) {
        Shot {
            sunk = List.copyOf(sunk);
        }
    }

    private static Set<Cell> surroundingWater(List<Cell> ship) {
        Set<Cell> neighbors = new HashSet<>();
        for (Cell deck : ship) {
            for (int row = Math.max(0, deck.row() - 1); row <= Math.min(SIZE - 1, deck.row() + 1); row++) {
                for (int column = Math.max(0, deck.column() - 1);
                        column <= Math.min(SIZE - 1, deck.column() + 1); column++) {
                    neighbors.add(new Cell(row, column));
                }
            }
        }
        neighbors.removeAll(ship);
        return neighbors;
    }

    static final class Board {
        private final List<List<Cell>> ships = new ArrayList<>();
        private final boolean[] fired = new boolean[SIZE * SIZE];
        private final boolean[] cleared = new boolean[SIZE * SIZE];

        int nextLength() {
            return full() ? 0 : FLEET[ships.size()];
        }

        boolean full() {
            return ships.size() == FLEET.length;
        }

        boolean empty() {
            return ships.isEmpty();
        }

        List<Cell> footprint(Cell start, boolean vertical) {
            List<Cell> cells = new ArrayList<>();
            for (int offset = 0; offset < nextLength(); offset++) {
                int row = start.row() + (vertical ? offset : 0);
                int column = start.column() + (vertical ? 0 : offset);
                if (row >= SIZE || column >= SIZE) {
                    break;
                }
                cells.add(new Cell(row, column));
            }
            return cells;
        }

        boolean canPlace(List<Cell> cells) {
            if (full() || cells.size() != nextLength()) {
                return false;
            }
            for (List<Cell> ship : ships) {
                for (Cell placed : ship) {
                    if (cells.stream().anyMatch(placed::touches)) {
                        return false;
                    }
                }
            }
            return true;
        }

        boolean place(Cell start, boolean vertical) {
            List<Cell> cells = footprint(start, vertical);
            if (!canPlace(cells)) {
                return false;
            }
            ships.add(cells);
            return true;
        }

        void undo() {
            if (!empty()) {
                ships.removeLast();
            }
        }

        void clear() {
            ships.clear();
        }

        void randomize() {
            clear();
            List<Integer> positions = new ArrayList<>();
            for (int index = 0; index < SIZE * SIZE * 2; index++) {
                positions.add(index);
            }
            fillRandomly(positions);
        }

        private boolean fillRandomly(List<Integer> positions) {
            if (full()) {
                return true;
            }
            List<Integer> choices = new ArrayList<>(positions);
            Collections.shuffle(choices);
            for (int choice : choices) {
                if (place(Cell.fromIndex(choice / 2), choice % 2 == 1)) {
                    if (fillRandomly(positions)) {
                        return true;
                    }
                    undo();
                }
            }
            return false;
        }

        Mark mark(Cell cell) {
            List<Cell> ship = shipAt(cell);
            if (ship.isEmpty()) {
                return fired[cell.index()] || cleared[cell.index()] ? Mark.MISS : Mark.WATER;
            }
            if (!fired[cell.index()]) {
                return Mark.SHIP;
            }
            return isSunk(ship) ? Mark.SUNK : Mark.HIT;
        }

        Shot receive(Cell cell) {
            if (!full() || fired[cell.index()]) {
                throw new IllegalArgumentException("Недопустимый выстрел");
            }
            fired[cell.index()] = true;
            List<Cell> ship = shipAt(cell);
            if (ship.isEmpty()) {
                return new Shot(Outcome.MISS, List.of());
            }
            if (!isSunk(ship)) {
                return new Shot(Outcome.HIT, List.of());
            }
            for (Cell neighbor : surroundingWater(ship)) {
                cleared[neighbor.index()] = true;
            }
            return new Shot(Outcome.SUNK, ship);
        }

        private List<Cell> shipAt(Cell cell) {
            for (List<Cell> ship : ships) {
                if (ship.contains(cell)) {
                    return ship;
                }
            }
            return List.of();
        }

        private boolean isSunk(List<Cell> ship) {
            return ship.stream().allMatch(cell -> fired[cell.index()]);
        }
    }

    static final class Radar {
        private final Mark[] marks = new Mark[SIZE * SIZE];
        private final boolean[] cleared = new boolean[SIZE * SIZE];
        private final int[] remaining = {0, 4, 3, 2, 1};
        private int shipsLeft = FLEET.length;

        Radar() {
            Arrays.fill(marks, Mark.WATER);
        }

        Mark mark(Cell cell) {
            Mark mark = marks[cell.index()];
            return mark == Mark.WATER && cleared[cell.index()] ? Mark.MISS : mark;
        }

        boolean hasShot(Cell cell) {
            return marks[cell.index()] != Mark.WATER;
        }

        int shipsLeft() {
            return shipsLeft;
        }

        void record(Cell target, Shot shot) {
            if (hasShot(target)) {
                throw new IllegalArgumentException("Повторный выстрел");
            }
            if (shot.outcome() != Outcome.SUNK) {
                if (!shot.sunk().isEmpty()) {
                    throw new IllegalArgumentException("Лишние данные о корабле");
                }
                marks[target.index()] = shot.outcome() == Outcome.MISS ? Mark.MISS : Mark.HIT;
                return;
            }

            List<Cell> cells = shot.sunk();
            int length = cells.size();
            if (length == 0 || length >= remaining.length || remaining[length] == 0
                    || !cells.contains(target) || !straightShip(cells)
                    || cells.stream().anyMatch(cell -> !cell.equals(target) && mark(cell) != Mark.HIT)) {
                throw new IllegalArgumentException("Недопустимый результат выстрела");
            }
            for (Cell cell : cells) {
                marks[cell.index()] = Mark.SUNK;
            }
            for (Cell neighbor : surroundingWater(cells)) {
                cleared[neighbor.index()] = true;
            }
            remaining[length]--;
            shipsLeft--;
        }

        private boolean straightShip(List<Cell> ship) {
            List<Integer> positions = ship.stream().map(Cell::index).sorted().toList();
            int start = positions.getFirst();
            int end = positions.getLast();
            int step = start / SIZE == end / SIZE ? 1 : SIZE;
            for (int i = 1; i < positions.size(); i++) {
                if (positions.get(i) != start + i * step) {
                    return false;
                }
            }
            return true;
        }
    }

    final Board[] boards = {new Board(), new Board()};
    final Radar[] radars = {new Radar(), new Radar()};
    private final boolean[] ready = new boolean[2];
    private Phase phase = Phase.PLACING;
    private int turn;
    private int winner = -1;

    boolean ready(int player) {
        return ready[player];
    }

    void markReady(int player) {
        if (phase != Phase.PLACING || ready[player]) {
            throw new IllegalArgumentException("Неожиданная готовность");
        }
        ready[player] = true;
        if (ready[0] && ready[1]) {
            phase = Phase.PLAYING;
        }
    }

    Phase phase() {
        return phase;
    }

    int turn() {
        return turn;
    }

    int winner() {
        return winner;
    }

    boolean canShoot(int player, Cell target) {
        return isTurn(player) && radars[player].mark(target) == Mark.WATER;
    }

    private boolean isTurn(int player) {
        return phase == Phase.PLAYING && turn == player;
    }

    Shot shootAtBoard(int player, Cell target) {
        // Older clients can still fire into water that newer clients mark automatically.
        if (!isTurn(player) || radars[player].hasShot(target)) {
            throw new IllegalArgumentException("Сейчас нельзя стрелять в эту клетку");
        }
        Shot shot = boards[1 - player].receive(target);
        resolve(player, target, shot);
        return shot;
    }

    void resolve(int player, Cell target, Shot shot) {
        if (!isTurn(player)) {
            throw new IllegalArgumentException("Ход вне очереди");
        }
        Radar radar = radars[player];
        radar.record(target, shot);
        if (radar.shipsLeft() == 0) {
            phase = Phase.FINISHED;
            winner = player;
        } else if (shot.outcome() == Outcome.MISS) {
            turn = 1 - player;
        }
    }
}
