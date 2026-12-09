package arena;

import java.awt.Color;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Random;

// =====================================================================
// Opponent archetypes for the headless harness (Tourney.java). NOT a submission.
// Written for the locked-down engine: attacks only reach visionRange, lava does 15,
// stats are read-only mirrors. They model what classmates plausibly wrote, from
// "walk to the center and shoot" beginners up to lava-aware, wall-learning bots.
// =====================================================================

/** BFS navigation that learns walls from failed moves (the engine never says where walls are). */
class Nav {
    static final int G = 30;
    static final int[] DX = {0, 0, -1, 1};
    static final int[] DY = {-1, 1, 0, 0};
    static final String[] DIR = {"UP", "DOWN", "LEFT", "RIGHT"};
    final boolean[][] wall = new boolean[G][G];
    final int[][] fails = new int[G][G];
    int lastX = -1, lastY = -1, lastDir = -1;
    boolean moved = false, intoEnemy = false;
    private final int[] dist = new int[G * G], first = new int[G * G], q = new int[G * G];

    static boolean in(int x, int y) { return x >= 0 && x < G && y >= 0 && y < G; }

    void observe(Point me) {
        if (moved && me.x == lastX && me.y == lastY && !intoEnemy) {
            int bx = me.x + DX[lastDir], by = me.y + DY[lastDir];
            // a bot we could not see may have blocked us: need two failures
            if (in(bx, by) && ++fails[bx][by] >= 2) wall[bx][by] = true;
        }
        moved = false;
    }

    BotAction dir(Point me, int d, List<Point> vis) {
        moved = true; lastX = me.x; lastY = me.y; lastDir = d;
        int nx = me.x + DX[d], ny = me.y + DY[d];
        intoEnemy = false;
        for (Point p : vis) if (p.x == nx && p.y == ny) intoEnemy = true;
        return new BotAction(MoveType.MOVE, DIR[d]);
    }

    /** One BFS step toward (tx,ty); null if already there or no route. */
    BotAction step(Point me, int tx, int ty, List<Point> vis) {
        if (me.x == tx && me.y == ty) return null;
        boolean[][] blocked = new boolean[G][G];
        for (Point p : vis) if (in(p.x, p.y)) blocked[p.x][p.y] = true;
        Arrays.fill(dist, -1);
        int s = me.x * G + me.y, h = 0, tl = 0;
        dist[s] = 0; q[tl++] = s;
        while (h < tl) {
            int c = q[h++], cx = c / G, cy = c % G;
            if (cx == tx && cy == ty) return dir(me, first[c], vis);
            for (int d = 0; d < 4; d++) {
                int nx = cx + DX[d], ny = cy + DY[d];
                if (!in(nx, ny) || wall[nx][ny] || blocked[nx][ny]) continue;
                int n = nx * G + ny;
                if (dist[n] >= 0) continue;
                dist[n] = dist[c] + 1; first[n] = c == s ? d : first[c]; q[tl++] = n;
            }
        }
        int best = -1, bd = Math.abs(me.x - tx) + Math.abs(me.y - ty);
        for (int d = 0; d < 4; d++) {
            int nx = me.x + DX[d], ny = me.y + DY[d];
            if (!in(nx, ny) || wall[nx][ny] || blocked[nx][ny]) continue;
            int nd = Math.abs(nx - tx) + Math.abs(ny - ty);
            if (nd < bd) { bd = nd; best = d; }
        }
        return best < 0 ? null : dir(me, best, vis);
    }
}

/** Shared plumbing: turn counter, crash guard, lava helpers. */
abstract class SmartBot extends BaseBot {
    static final Point CENTER = new Point(15, 15);
    int t = -1;
    final Nav nav = new Nav();
    final Random rnd = new Random();
    Point spawn = null;

    SmartBot(String name, String cls, Color c) { super(name, cls, c); }

    @Override
    public final BotAction act(Point me, List<Point> vis0, int ammo) {
        t++;
        if (spawn == null) spawn = new Point(me.x, me.y);
        List<Point> vis = vis0 == null ? new ArrayList<>() : vis0;
        nav.observe(me);
        BotAction a;
        try { a = decide(me, vis, ammo); } catch (RuntimeException e) { a = null; }
        if (a == null || (a.type == MoveType.MOVE && a.direction == null)) a = new BotAction(MoveType.WAIT);
        if (a.type != MoveType.MOVE) nav.moved = false;
        return a;
    }

    abstract BotAction decide(Point me, List<Point> vis, int ammo);

    static int margin(int t) { return t > 50 ? Math.min(14, (t - 50) / 10) : 0; }
    static boolean safe(int x, int y, int t) { int m = margin(t); return x >= m && x < 30 - m && y >= m && y < 30 - m; }
    static int man(Point a, Point b) { return Math.abs(a.x - b.x) + Math.abs(a.y - b.y); }

    static Point clampSafe(Point p, int tt) {
        int m = margin(tt);
        return new Point(Math.max(m, Math.min(29 - m, p.x)), Math.max(m, Math.min(29 - m, p.y)));
    }

    /** Pull p toward the center until it is within Manhattan radius r. */
    static Point within(Point p, int r) {
        int x = p.x, y = p.y;
        while (Math.abs(x - 15) + Math.abs(y - 15) > r) {
            if (Math.abs(x - 15) >= Math.abs(y - 15)) x += x < 15 ? 1 : -1; else y += y < 15 ? 1 : -1;
        }
        return new Point(x, y);
    }

    BotAction go(Point me, Point target, List<Point> vis) { return nav.step(me, target.x, target.y, vis); }

    static Point nearest(Point me, List<Point> vis) {
        Point b = null; int bd = 99;
        for (Point p : vis) { int d = man(me, p); if (d < bd) { bd = d; b = p; } }
        return b;
    }

    BotAction shoot(Point p) { return new BotAction(MoveType.ATTACK, new Point(p.x, p.y)); }
    BotAction healOrWait() { return hp < maxHp ? new BotAction(MoveType.HEAL) : new BotAction(MoveType.WAIT); }

    /** Step out of next turn's lava if needed (null if fine). */
    BotAction lavaEscape(Point me, List<Point> vis) {
        if (safe(me.x, me.y, t + 1)) return null;
        return go(me, clampSafe(me, t + 3), vis);
    }

    /** Late game everyone competent heads for the never-burning 2x2. */
    BotAction endgame(Point me, List<Point> vis) {
        if (me.x >= 14 && me.x <= 15 && me.y >= 14 && me.y <= 15) return null;
        Point best = null; int bd = 99;
        for (int x = 14; x <= 15; x++) for (int y = 14; y <= 15; y++) {
            boolean occ = false;
            for (Point p : vis) if (p.x == x && p.y == y) occ = true;
            int d = Math.abs(me.x - x) + Math.abs(me.y - y);
            if (!occ && !nav.wall[x][y] && d < bd) { bd = d; best = new Point(x, y); }
        }
        return best == null ? null : go(me, best, vis);
    }

    boolean crateWindow(int maxLate) { return t >= 45 && t % 45 <= maxLate; }
}

// ---------------------------------------------------------------- beginners

/** Typical first attempt: shoot anything visible, otherwise walk straight at the center. No wall logic. */
class Naive extends SmartBot {
    final boolean unstick;
    Naive(String n, String cls, boolean unstick) { super(n, cls, Color.BLUE); this.unstick = unstick; }
    BotAction decide(Point me, List<Point> vis, int ammo) {
        if (!vis.isEmpty() && ammo > 0) return shoot(nearest(me, vis));
        if (hp < maxHp * 0.4) return new BotAction(MoveType.HEAL);
        String d = getDirectionTo(CENTER);
        if (d.equals("NONE")) return healOrWait();
        if (unstick && nav.lastX == me.x && nav.lastY == me.y && rnd.nextInt(2) == 0)
            return nav.dir(me, rnd.nextInt(4), vis);
        for (int i = 0; i < 4; i++) if (Nav.DIR[i].equals(d)) return nav.dir(me, i, vis);
        return null;
    }
}

/** Random walk, shoots what it sees, drifts inward when it notices lava. */
class Wanderer extends SmartBot {
    int heading;
    Wanderer(String n, String cls) { super(n, cls, Color.CYAN); heading = new Random().nextInt(4); }
    BotAction decide(Point me, List<Point> vis, int ammo) {
        if (!vis.isEmpty() && ammo > 0) return shoot(nearest(me, vis));
        if (!safe(me.x, me.y, t + 1) && rnd.nextBoolean()) return go(me, CENTER, vis);
        if (hp < maxHp / 2 && rnd.nextBoolean()) return new BotAction(MoveType.HEAL);
        if (rnd.nextInt(4) == 0) heading = rnd.nextInt(4);
        return nav.dir(me, heading, vis);
    }
}

/** BFS to the center and sit there. */
class Camper extends SmartBot {
    Camper(String n, String cls) { super(n, cls, Color.ORANGE); }
    BotAction decide(Point me, List<Point> vis, int ammo) {
        if (!vis.isEmpty() && ammo > 0) return shoot(nearest(me, vis));
        BotAction m = man(me, CENTER) > 1 ? go(me, CENTER, vis) : null;
        return m != null ? m : healOrWait();
    }
}

// ---------------------------------------------------------------- competent

/** Wall-aware center rusher: takes a 2x2 tile, steps onto crates, holds. */
class CenterRush extends SmartBot {
    CenterRush(String n, String cls) { super(n, cls, Color.RED); }
    BotAction decide(Point me, List<Point> vis, int ammo) {
        if (!vis.isEmpty() && ammo > 0) return shoot(nearest(me, vis));
        if (crateWindow(3) && man(me, CENTER) == 1) { BotAction a = go(me, CENTER, vis); if (a != null) return a; }
        BotAction a = endgame(me, vis);
        return a != null ? a : healOrWait();
    }
}

/** Stays inside the zone with a buffer, roams near the center, heals up, grabs close crates. */
class ZoneKeeper extends SmartBot {
    final int buf, radius;
    Point target;
    ZoneKeeper(String n, String cls, int buf, int radius) { super(n, cls, Color.GREEN); this.buf = buf; this.radius = radius; }
    BotAction decide(Point me, List<Point> vis, int ammo) {
        if (!vis.isEmpty() && ammo > 0) return shoot(nearest(me, vis));
        BotAction a = lavaEscape(me, vis);
        if (a != null) return a;
        if (t >= 180) { a = endgame(me, vis); return a != null ? a : healOrWait(); }
        if (crateWindow(6) && man(me, CENTER) <= 6) { a = go(me, CENTER, vis); if (a != null) return a; }
        if (hp < maxHp * 0.7) return new BotAction(MoveType.HEAL);
        int m = margin(t + buf), r = Math.min(radius, 2 * (14 - m));
        if (target == null || man(me, target) == 0 || !safe(target.x, target.y, t + buf) || rnd.nextInt(12) == 0)
            target = within(clampSafe(new Point(rnd.nextInt(30), rnd.nextInt(30)), t + buf), r);
        a = go(me, target, vis);
        return a != null ? a : healOrWait();
    }
}

/** Chases the last enemy it saw; otherwise patrols near the center. Lava aware. */
class Hunter extends SmartBot {
    Point prey; int preyT = -99;
    Hunter(String n, String cls) { super(n, cls, Color.MAGENTA); }
    BotAction decide(Point me, List<Point> vis, int ammo) {
        if (!vis.isEmpty()) { prey = nearest(me, vis); preyT = t; if (ammo > 0) return shoot(prey); }
        BotAction a = lavaEscape(me, vis);
        if (a != null) return a;
        if (t >= 182) { a = endgame(me, vis); return a != null ? a : healOrWait(); }
        if (prey != null && t - preyT < 6 && safe(prey.x, prey.y, t + 2)) { a = go(me, prey, vis); if (a != null) return a; }
        if (hp < maxHp / 2) return new BotAction(MoveType.HEAL);
        Point p = within(clampSafe(new Point(15 + rnd.nextInt(9) - 4, 15 + rnd.nextInt(9) - 4), t + 3), 6);
        a = go(me, p, vis);
        return a != null ? a : healOrWait();
    }
}

/** Long-vision class that keeps enemies at arm's length and shoots from max range. */
class Kiter extends SmartBot {
    Kiter(String n, String cls) { super(n, cls, Color.PINK); }
    BotAction decide(Point me, List<Point> vis, int ammo) {
        Point e = nearest(me, vis);
        if (e != null && man(me, e) <= 2) {
            // back off: the step that maximises distance and stays out of lava
            int best = -1, bd = man(me, e);
            for (int d = 0; d < 4; d++) {
                int nx = me.x + Nav.DX[d], ny = me.y + Nav.DY[d];
                if (!Nav.in(nx, ny) || nav.wall[nx][ny] || !safe(nx, ny, t + 1)) continue;
                int nd = Math.abs(nx - e.x) + Math.abs(ny - e.y);
                if (nd > bd) { bd = nd; best = d; }
            }
            if (best >= 0 && rnd.nextInt(3) > 0) return nav.dir(me, best, vis);
        }
        if (e != null && ammo > 0) return shoot(e);
        BotAction a = lavaEscape(me, vis);
        if (a != null) return a;
        if (t >= 182) { a = endgame(me, vis); return a != null ? a : healOrWait(); }
        if (hp < maxHp * 0.6) return new BotAction(MoveType.HEAL);
        a = go(me, within(clampSafe(spawn, t + 4), 8), vis);
        return a != null ? a : healOrWait();
    }
}

/** Hovers a few steps from the center and dashes for every crate. */
class CrateRunner extends SmartBot {
    CrateRunner(String n, String cls) { super(n, cls, Color.YELLOW); }
    BotAction decide(Point me, List<Point> vis, int ammo) {
        if (!vis.isEmpty() && ammo > 0) return shoot(nearest(me, vis));
        BotAction a = lavaEscape(me, vis);
        if (a != null) return a;
        if (crateWindow(8)) { a = go(me, CENTER, vis); if (a != null) return a; }
        if (t >= 184) { a = endgame(me, vis); return a != null ? a : healOrWait(); }
        if (hp < maxHp) return new BotAction(MoveType.HEAL);
        a = go(me, within(clampSafe(spawn, t + 3), 4), vis);
        return a != null ? a : healOrWait();
    }
}

/** A tank that rides the inside edge of the zone, away from the crowd, and enters late. */
class EdgeTank extends SmartBot {
    final int entry;
    EdgeTank(String n, String cls, int entry) { super(n, cls, Color.GRAY); this.entry = entry; }
    BotAction decide(Point me, List<Point> vis, int ammo) {
        if (!vis.isEmpty() && ammo > 0) return shoot(nearest(me, vis));
        BotAction a;
        if (t >= entry) { a = endgame(me, vis); return a != null ? a : healOrWait(); }
        if (hp < maxHp) return new BotAction(MoveType.HEAL);
        a = go(me, clampSafe(spawn, t + 3), vis);
        return a != null ? a : healOrWait();
    }
}
