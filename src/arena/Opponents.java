package arena;

import java.awt.Color;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;

// =====================================================================
// Tougher opponent archetypes for the test harness (NOT part of the submission).
// They model tactics a competent classmate might write: wall-aware movement,
// lava awareness, crate grabbing, kiting, memory/blind fire.
// =====================================================================

/** BFS navigation that learns walls from failed moves (the engine never says where walls are). */
class Nav {
    static final int G = 30;
    static final int[] DX = {0, 0, -1, 1};
    static final int[] DY = {-1, 1, 0, 0};
    static final String[] DIR = {"UP", "DOWN", "LEFT", "RIGHT"};
    final boolean[][] wall = new boolean[G][G];
    int lastX = -1, lastY = -1, lastDir = -1;
    boolean moved = false, intoEnemy = false;
    private final int[] dist = new int[G * G], first = new int[G * G], q = new int[G * G];

    static boolean in(int x, int y) { return x >= 0 && x < G && y >= 0 && y < G; }

    void observe(Point me) {
        if (moved && me.x == lastX && me.y == lastY && !intoEnemy) {
            int bx = me.x + DX[lastDir], by = me.y + DY[lastDir];
            if (in(bx, by)) wall[bx][by] = true;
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
        java.util.Arrays.fill(dist, -1);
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
        // unreachable: greedy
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
    static int man(int ax, int ay, int bx, int by) { return Math.abs(ax - bx) + Math.abs(ay - by); }

    /** Clamp a point into the square that is still safe on turn tt. */
    static Point clampSafe(Point p, int tt) {
        int m = margin(tt);
        return new Point(Math.max(m, Math.min(29 - m, p.x)), Math.max(m, Math.min(29 - m, p.y)));
    }

    /** Clamp toward center until within radius r (Manhattan). */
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

    /** Escape lava next turn if needed (returns null if fine). */
    BotAction lavaEscape(Point me, List<Point> vis) {
        if (safe(me.x, me.y, t + 1)) return null;
        return go(me, clampSafe(me, t + 3), vis);
    }
}

/** Rides the shrinking safe edge near its spawn, enters center at entryTurn. */
class EdgeRider extends SmartBot {
    final int look, entryTurn, holdR;
    EdgeRider(String n, String cls, int look, int entryTurn, int holdR) {
        super(n, cls, Color.ORANGE); this.look = look; this.entryTurn = entryTurn; this.holdR = holdR;
    }
    BotAction decide(Point me, List<Point> vis, int ammo) {
        BotAction esc = lavaEscape(me, vis);
        if (esc != null) return esc;
        if (!vis.isEmpty() && ammo > 0) return shoot(nearest(me, vis));
        Point tgt = t < entryTurn ? clampSafe(spawn, t + look) : clampSafe(within(me, holdR), t + look);
        BotAction mv = go(me, tgt, vis);
        if (mv != null) return mv;
        return healOrWait();
    }
}

/** Walks to a fixed tile near center (wall-aware) and camps there. */
class Rusher extends SmartBot {
    final int holdR; Point spot;
    Rusher(String n, String cls, int holdR) { super(n, cls, Color.MAGENTA); this.holdR = holdR; }
    BotAction decide(Point me, List<Point> vis, int ammo) {
        if (spot == null) spot = within(me, holdR);
        BotAction esc = lavaEscape(me, vis);
        if (esc != null) return esc;
        if (!vis.isEmpty() && ammo > 0) return shoot(nearest(me, vis));
        Point tgt = clampSafe(spot, t + 2);
        if (!nav.wall[tgt.x][tgt.y]) { BotAction mv = go(me, tgt, vis); if (mv != null) return mv; }
        else spot = within(new Point(spot.x + rnd.nextInt(3) - 1, spot.y + rnd.nextInt(3) - 1), holdR);
        return healOrWait();
    }
}

/** Camps 2-3 from center and runs onto (15,15) whenever a crate drops. */
class CrateGrabber extends SmartBot {
    Point spot; boolean steppedOff = false;
    CrateGrabber(String n, String cls) { super(n, cls, Color.YELLOW); }
    BotAction decide(Point me, List<Point> vis, int ammo) {
        if (spot == null) spot = within(me, 2 + rnd.nextInt(2));
        BotAction esc = lavaEscape(me, vis);
        if (esc != null) return esc;
        boolean crateTime = t >= 45 && t % 45 <= 10;
        if (crateTime && man(me, CENTER) <= 6) {
            if (me.equals(CENTER)) {
                if (!steppedOff) { steppedOff = true; BotAction mv = go(me, new Point(14, 15), vis); if (mv != null) return mv; }
            } else {
                BotAction mv = go(me, CENTER, vis);
                if (mv != null) return mv;
            }
        } else steppedOff = false;
        if (!vis.isEmpty() && ammo > 0) return shoot(nearest(me, vis));
        BotAction mv = go(me, clampSafe(spot, t + 2), vis);
        if (mv != null) return mv;
        return healOrWait();
    }
}

/** Lava-aware hunter: chases what it sees, remembers last sightings, patrols otherwise. */
class Stalker extends SmartBot {
    Point lastSeen = null; int lastSeenT = -99; Point way = null;
    Stalker(String n, String cls) { super(n, cls, Color.RED); }
    BotAction decide(Point me, List<Point> vis, int ammo) {
        BotAction esc = lavaEscape(me, vis);
        if (esc != null) return esc;
        if (!vis.isEmpty()) {
            Point e = nearest(me, vis);
            lastSeen = new Point(e.x, e.y); lastSeenT = t;
            if (ammo > 0) return shoot(e);
            if (hp < maxHp / 2) return healOrWait();
            BotAction mv = go(me, e, vis); if (mv != null) return mv;
        }
        if (hp < maxHp * 0.4) return healOrWait();
        if (lastSeen != null && t - lastSeenT < 10 && !me.equals(lastSeen) && safe(lastSeen.x, lastSeen.y, t + 3)) {
            BotAction mv = go(me, lastSeen, vis); if (mv != null) return mv;
        }
        int m = margin(t + 6);
        if (way == null || me.equals(way) || !safe(way.x, way.y, t + 6) || t % 20 == 0)
            way = new Point(m + rnd.nextInt(30 - 2 * m), m + rnd.nextInt(30 - 2 * m));
        BotAction mv = go(me, way, vis);
        if (mv != null) return mv;
        return healOrWait();
    }
}

/** Scout that keeps its distance: backs off when something gets close, shoots from range. */
class Kiter extends SmartBot {
    final int keep; Point spot;
    Kiter(String n, int keep) { super(n, "SCOUT", Color.PINK); this.keep = keep; }
    BotAction decide(Point me, List<Point> vis, int ammo) {
        if (spot == null) spot = within(me, 4 + rnd.nextInt(4));
        BotAction esc = lavaEscape(me, vis);
        if (esc != null) return esc;
        if (!vis.isEmpty()) {
            Point e = nearest(me, vis);
            int d = man(me, e);
            if (d < keep) {
                int best = -1, bestD = d;
                for (int k = 0; k < 4; k++) {
                    int nx = me.x + Nav.DX[k], ny = me.y + Nav.DY[k];
                    if (!Nav.in(nx, ny) || nav.wall[nx][ny] || !safe(nx, ny, t + 2)) continue;
                    boolean occ = false; for (Point p : vis) if (p.x == nx && p.y == ny) occ = true;
                    if (occ) continue;
                    int nd = man(nx, ny, e.x, e.y);
                    if (nd > bestD) { bestD = nd; best = k; }
                }
                if (best >= 0) return nav.dir(me, best, vis);
            }
            if (ammo > 0) return shoot(e);
        }
        BotAction mv = go(me, clampSafe(spot, t + 3), vis);
        if (mv != null) return mv;
        return healOrWait();
    }
}

/**
 * The "clever classmate" who noticed ATTACK has unlimited range: remembers stationary
 * enemies and keeps firing at them out of sight, and blind-fires the center 2x2 at the end.
 */
class Sharpshooter extends SmartBot {
    final int holdR, entryTurn;
    final int[][] seenT = new int[30][30], seenCount = new int[30][30];
    int blindIdx = 0;
    Sharpshooter(String n, String cls, int holdR, int entryTurn) {
        super(n, cls, Color.CYAN); this.holdR = holdR; this.entryTurn = entryTurn;
        for (int[] r : seenT) java.util.Arrays.fill(r, -99);
    }
    BotAction decide(Point me, List<Point> vis, int ammo) {
        for (Point p : vis) {
            if (seenT[p.x][p.y] == t - 1) seenCount[p.x][p.y]++; else seenCount[p.x][p.y] = 1;
            seenT[p.x][p.y] = t;
        }
        BotAction esc = lavaEscape(me, vis);
        if (esc != null) return esc;
        if (!vis.isEmpty() && ammo > 0) return shoot(nearest(me, vis));
        // memory fire at campers we saw sit still
        if (ammo > 1) {
            int bx = -1, by = -1, bt = -1;
            for (int x = 0; x < 30; x++) for (int y = 0; y < 30; y++)
                if (seenCount[x][y] >= 3 && t - seenT[x][y] <= 12 && seenT[x][y] > bt && !(x == me.x && y == me.y)) { bt = seenT[x][y]; bx = x; by = y; }
            if (bx >= 0 && rnd.nextInt(2) == 0) return shoot(new Point(bx, by));
        }
        // endgame: only the center 2x2 is safe, so somebody is probably there
        if (t >= 190 && ammo > 0) {
            int[][] c = {{14, 14}, {15, 15}, {14, 15}, {15, 14}};
            for (int k = 0; k < 4; k++) {
                int[] p = c[(blindIdx++) % 4];
                if (p[0] != me.x || p[1] != me.y) return shoot(new Point(p[0], p[1]));
            }
        }
        Point tgt = t < entryTurn ? clampSafe(spawn, t + 3) : clampSafe(within(me, holdR), t + 3);
        BotAction mv = go(me, tgt, vis);
        if (mv != null) return mv;
        return healOrWait();
    }
}
