package arena;

enum MoveType { MOVE, ATTACK, HEAL, SCAN, WAIT }

final class BotAction {
    public final MoveType type;
    public final String direction; // "UP", "DOWN", "LEFT", "RIGHT"
    public final Point target;     // For attacking

    public BotAction(MoveType type) {
        this(type, null, null);
    }

    public BotAction(MoveType type, String dir) {
        this(type, dir, null);
    }

    public BotAction(MoveType type, Point target) {
        this(type, null, target);
    }

    private BotAction(MoveType type, String dir, Point target) {
        this.type = type;
        this.direction = dir;
        this.target = (target == null) ? null : new Point(target.x, target.y);
    }
}