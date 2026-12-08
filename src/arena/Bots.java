package arena;

import java.awt.Color;
import java.util.ArrayList;
import java.util.List;

// ---- reactive movement helper (bots are NOT told where walls are) ----
class Mover {
    int lastX = -9, lastY = -9;
    boolean movedLast = false;
    int offset = 0;

    String toward(Point me, Point target) {
        boolean blocked = movedLast && me.x == lastX && me.y == lastY;
        if (blocked) offset++; else offset = 0;
        List<String> prefs = prefsToward(me, target);
        String dir = prefs.get(offset % prefs.size());
        lastX = me.x; lastY = me.y; movedLast = true;
        return dir;
    }

    void didNotMove() { movedLast = false; }

    static List<String> prefsToward(Point me, Point target) {
        int dx = target.x - me.x, dy = target.y - me.y;
        List<String> p = new ArrayList<>();
        String xd = dx > 0 ? "RIGHT" : (dx < 0 ? "LEFT" : null);
        String yd = dy > 0 ? "DOWN" : (dy < 0 ? "UP" : null);
        if (Math.abs(dx) >= Math.abs(dy)) { if (xd != null) p.add(xd); if (yd != null) p.add(yd); }
        else { if (yd != null) p.add(yd); if (xd != null) p.add(xd); }
        for (String d : new String[]{"RIGHT", "LEFT", "DOWN", "UP"}) if (!p.contains(d)) p.add(d);
        return p;
    }
}

class BotUtil {
    static int manhattan(Point a, Point b) { return Math.abs(a.x - b.x) + Math.abs(a.y - b.y); }

    static Point nearest(Point me, List<Point> pts) {
        Point best = null; int bd = Integer.MAX_VALUE;
        for (Point p : pts) {
            int d = manhattan(me, p);
            if (d < bd) { bd = d; best = p; }
        }
        return best;
    }

    static String randomDir() {
        double r = Math.random();
        if (r < 0.25) return "UP";
        if (r < 0.50) return "DOWN";
        if (r < 0.75) return "LEFT";
        return "RIGHT";
    }
}

// =====================================================================
// CANDIDATE STRATEGY: run to center, camp the permanently-safe core,
// shoot anything you can see, heal when safe. Class is a constructor arg
// so we can A/B test TANK vs SOLDIER vs SNIPER vs SCOUT with identical logic.
// =====================================================================
class Camper extends BaseBot {
    private final Mover mover = new Mover();
    private static final Point CENTER = new Point(15, 15);

    Camper(String name, String cls, Color color) { super(name, cls, color); }

    @Override
    public BotAction act(Point myPos, List<Point> visibleEnemies, int myAmmo) {
        // 1. Shoot anyone in sight (attack has unlimited range; this never moves us)
        if (visibleEnemies != null && !visibleEnemies.isEmpty() && myAmmo > 0) {
            mover.didNotMove();
            return new BotAction(MoveType.ATTACK, BotUtil.nearest(myPos, visibleEnemies));
        }
        // 2. Not yet on center -> head there (also grabs the crate when we step on)
        if (BotUtil.manhattan(myPos, CENTER) >= 1) {
            return new BotAction(MoveType.MOVE, mover.toward(myPos, CENTER));
        }
        // 3. On center and safe: heal up, else hold still
        mover.didNotMove();
        if (this.hp < this.maxHp) return new BotAction(MoveType.HEAL);
        return new BotAction(MoveType.WAIT);
    }
}

// =====================================================================
// OPPONENT ARCHETYPE 1: Wanderer (mirrors the handout's example bot)
// heal if low, shoot first visible, otherwise move randomly -> drifts into lava
// =====================================================================
class Wanderer extends BaseBot {
    Wanderer(String name, String cls, Color color) { super(name, cls, color); }

    @Override
    public BotAction act(Point myPos, List<Point> visibleEnemies, int myAmmo) {
        if (this.hp < 30) return new BotAction(MoveType.HEAL);
        if (visibleEnemies != null && !visibleEnemies.isEmpty() && myAmmo > 0) {
            return new BotAction(MoveType.ATTACK, visibleEnemies.get(0));
        }
        return new BotAction(MoveType.MOVE, BotUtil.randomDir());
    }
}

// =====================================================================
// OPPONENT ARCHETYPE 2: Hunter (aggressive chaser)
// shoot nearest visible, chase if seen but out of ammo, else roam; heal only when desperate and safe
// =====================================================================
class Hunter extends BaseBot {
    private final Mover mover = new Mover();
    Hunter(String name, String cls, Color color) { super(name, cls, color); }

    @Override
    public BotAction act(Point myPos, List<Point> visibleEnemies, int myAmmo) {
        boolean see = visibleEnemies != null && !visibleEnemies.isEmpty();
        if (see && myAmmo > 0) {
            mover.didNotMove();
            return new BotAction(MoveType.ATTACK, BotUtil.nearest(myPos, visibleEnemies));
        }
        if (this.hp < 25 && !see) { mover.didNotMove(); return new BotAction(MoveType.HEAL); }
        if (see) return new BotAction(MoveType.MOVE, mover.toward(myPos, BotUtil.nearest(myPos, visibleEnemies)));
        mover.didNotMove();
        return new BotAction(MoveType.MOVE, BotUtil.randomDir());
    }
}
