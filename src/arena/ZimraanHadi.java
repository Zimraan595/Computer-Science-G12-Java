package arena;

import java.awt.Color;
import java.util.Arrays;
import java.util.List;
import java.util.Random;

/**
 * ZimraanHadi - "corner tank" for the locked-down Grid Arena (lava 15, attacks limited to vision).
 *
 * The plan, picked by measuring 20+ candidate strategies in Tourney.java (see NOTES.md):
 *   1. TANK: 150 hp is the most lava and the most shots we can absorb.
 *   2. Ride the CORNER of the safe square. The zone shrinks one ring every 10 turns from
 *      turn 60, so the corner moves diagonally inward: (m,m) where m = lava margin a few
 *      turns ahead. A corner has 2 neighbours instead of 4 and only a quarter of the tiles
 *      within shooting range, and nobody passes through it on the way to the center.
 *   3. Shoot anything we can see (vision 1 = adjacent only; every visible enemy is in range).
 *   4. Opening: everyone spawns on the rim. Sit and heal until turn 25 while the crowd
 *      walks to the middle, then travel (unless shot first).
 *   5. Shot by someone we cannot see: run toward the center for a few turns. The shooter
 *      stands still while it fires, so moving breaks line of sight or brings it into reach.
 *   6. Grab a fresh crate (full hp + 10 ammo) when it is close.
 *   7. From turn 178 take a tile of the center 2x2, the only ground that never burns.
 *
 * Walls are never given: a move into a tile no enemy stood on can only fail on a wall,
 * so that tile is marked as a wall. act() is a few BFS passes over 900 tiles (well under 1 ms).
 *
 * Rules kept: one class, no imports outside java.awt.Color / java.util, no file or network
 * access, never writes its own stat fields, act() cannot throw and never returns null or a
 * MOVE without a direction. ASCII only.
 */
public class ZimraanHadi extends BaseBot {

    private static final int G = Arena.GRID_SIZE;
    private static final int LAVA_DMG = 15, HEAL_HP = 5;
    private static final int[] DX = {0, 0, -1, 1, 0};   // index 4 = stay
    private static final int[] DY = {-1, 1, 0, 0, 0};
    private static final String[] DIR = {"UP", "DOWN", "LEFT", "RIGHT"};
    private static final int INF = 9999;

    // ---- tuning (values chosen with Tourney.java; the harness can still change them) ----
    int look = 5;           // aim for the corner of the zone as it will be this many turns ahead
    int endTurn = 178;      // from here on, head for the never-burning 2x2
    int crateReach = 6;     // chase a fresh crate if we are at most this far from (15,15)
    int runTurns = 4;       // how long to run after an unexplained hit
    int holdUntil = 25;     // sit at the spawn point (healing) while the crowd leaves the rim
    private static final int LAVA_PEN = 60;    // a tile that burns next turn costs 6 steps
    private static final int DODGE_PEN = 15;   // standing still right after being shot

    // ---- memory ----
    private int turn = -1, curX = -1, curY = -1;
    private final boolean[][] wall = new boolean[G][G];
    private final int[][] blockedUntil = new int[G][G];
    private final boolean[][] occ = new boolean[G][G];
    private int lastX = -1, lastY = -1, lastDir = -1, lastHp = -1, lastAmmo = -1;
    private boolean lastHealed = false, lastTargetSeen = false;
    private int hitTurn = -99, runDir = -1, runUntil = -1;
    private boolean crateUp = false;
    private int crateTurn = -99;
    private final int[] dist = new int[G * G], queue = new int[G * G];
    private final Random rng = new Random();

    public ZimraanHadi() {
        super("ZimraanHadi", "TANK", new Color(200, 30, 30));
    }

    @Override
    public BotAction act(Point myPos, List<Point> visibleEnemies, int myAmmo) {
        BotAction a = null;
        try {
            a = decide(myPos, visibleEnemies, myAmmo);
        } catch (Throwable e) {
            a = null;
        }
        if (a == null || a.type == null || (a.type == MoveType.MOVE && a.direction == null)) {
            a = new BotAction(MoveType.HEAL);
        }
        try {
            lastDir = -1;
            lastHealed = a.type == MoveType.HEAL;
            if (a.type == MoveType.MOVE && myPos != null) {
                for (int d = 0; d < 4; d++) if (DIR[d].equals(a.direction)) lastDir = d;
                lastX = myPos.x;
                lastY = myPos.y;
            }
            lastHp = hp;
            lastAmmo = myAmmo;
        } catch (Throwable e) {
            lastDir = -1;
        }
        return a;
    }

    // =====================================================================

    private BotAction decide(Point me, List<Point> vis, int ammo) {
        turn++;
        if (me == null || !inside(me.x, me.y)) return null;
        int mx = me.x, my = me.y;
        curX = mx;
        curY = my;

        // --- who is around (capped: the engine never sends more than the field size) ---
        for (int x = 0; x < G; x++) Arrays.fill(occ[x], false);
        int nVis = vis == null ? 0 : Math.min(vis.size(), 40);
        Point target = null;
        int td = INF;
        for (int i = 0; i < nVis; i++) {
            Point p = vis.get(i);
            if (p == null || !inside(p.x, p.y)) continue;
            occ[p.x][p.y] = true;
            if (p.x == 15 && p.y == 15) crateUp = false;       // someone is on the drop
            int d = Math.abs(p.x - mx) + Math.abs(p.y - my);
            if (d < td) { td = d; target = p; }
        }

        // --- walls: a move into a tile nobody stood on can only fail on a wall ---
        if (lastDir >= 0 && mx == lastX && my == lastY) {
            int bx = mx + DX[lastDir], by = my + DY[lastDir];
            if (inside(bx, by)) {
                if (!lastTargetSeen) wall[bx][by] = true;
                else blockedUntil[bx][by] = turn + 2;
            }
        }

        // --- hp bookkeeping: anything not explained by lava, heal or crate was a shot ---
        if (lastHp >= 0) {
            int expect = lastHealed ? Math.min(maxHp, lastHp + HEAL_HP) : lastHp;
            if (burns(mx, my, turn)) expect -= LAVA_DMG;
            if (ammo >= lastAmmo + 10) { crateUp = false; expect = hp; }
            if (hp < expect) hitTurn = turn;
        }

        // --- crate: drops at (15,15) every 45 turns; assume it is gone after a while ---
        if (turn > 0 && turn % 45 == 0) { crateUp = true; crateTurn = turn; }
        if (crateUp && turn - crateTurn > 12) crateUp = false;

        // --- 1. shoot: every enemy we can see is in range ---
        if (target != null && ammo > 0 && td <= visionRange) {
            return new BotAction(MoveType.ATTACK, new Point(target.x, target.y));
        }

        lastTargetSeen = false;
        // --- 2. opening: everyone spawns on the rim; let them walk off before we travel ---
        if (turn < holdUntil && hitTurn < 0) return new BotAction(MoveType.HEAL);

        // --- 3. standing on the drop does not collect it: step off, step back on next turn ---
        if (crateUp && mx == 15 && my == 15) {
            int d = stepOff(mx, my);
            if (d >= 0) return move(d, mx, my);
        }

        // --- 4. shot by someone unseen: run toward the center for a few turns ---
        if (nVis == 0) {
            if (hitTurn == turn && runUntil < turn) { runDir = pickRun(mx, my); runUntil = turn + runTurns - 1; }
            if (runUntil >= turn) {
                int nx = mx + DX[Math.max(0, runDir)], ny = my + DY[Math.max(0, runDir)];
                if (runDir < 0 || !passable(nx, ny) || burns(nx, ny, turn + 1)) runDir = pickRun(mx, my);
                if (runDir >= 0) return move(runDir, mx, my);
            }
        }

        // --- 5. walk toward the goal (zone corner / crate / center), scoring each step ---
        bfs(mx, my);
        int best = 4, bestScore = Integer.MIN_VALUE;
        int m = margin(turn + look);
        for (int k = 0; k < 5; k++) {
            int nx = mx + DX[k], ny = my + DY[k];
            if (k < 4 && !passable(nx, ny)) continue;
            int dd = dist[nx * G + ny];
            int s = -10 * (dd >= INF ? 50 : dd);
            if (burns(nx, ny, turn + 1)) s -= LAVA_PEN;
            if (ring(nx, ny) < m && turn < endTurn) s -= 15 * (m - ring(nx, ny));
            if (k == 4 && hitTurn == turn && nVis == 0) s -= DODGE_PEN;
            if (s > bestScore) { bestScore = s; best = k; }
        }
        if (best < 4) return move(best, mx, my);
        return new BotAction(MoveType.HEAL);
    }

    private BotAction move(int d, int mx, int my) {
        int nx = mx + DX[d], ny = my + DY[d];
        lastTargetSeen = inside(nx, ny) && occ[nx][ny];
        return new BotAction(MoveType.MOVE, DIR[d]);
    }

    /** A step toward the center that does not burn next turn (a little randomness breaks ties). */
    private int pickRun(int mx, int my) {
        int best = -1, bs = Integer.MIN_VALUE;
        int m = margin(turn + look);
        for (int d = 0; d < 4; d++) {
            int nx = mx + DX[d], ny = my + DY[d];
            if (!passable(nx, ny) || burns(nx, ny, turn + 1)) continue;
            int s = rng.nextInt(10) - 20 * (Math.abs(nx - 15) + Math.abs(ny - 15));
            if (ring(nx, ny) < m) s -= 50;
            if (s > bs) { bs = s; best = d; }
        }
        return best;
    }

    /** Any legal step off (15,15), preferring the rest of the 2x2. */
    private int stepOff(int mx, int my) {
        int best = -1, bs = Integer.MIN_VALUE;
        for (int d = 0; d < 4; d++) {
            int nx = mx + DX[d], ny = my + DY[d];
            if (!passable(nx, ny)) continue;
            int s = core(nx, ny) ? 10 : 0;
            if (s > bs) { bs = s; best = d; }
        }
        return best;
    }

    // ---- goals and pathing ----

    /** Where we want to be this turn. */
    private boolean isGoal(int x, int y) {
        if (wall[x][y] || occ[x][y]) return false;
        if (crateUp && turn - crateTurn <= 10 && crateReach > 0
                && Math.abs(curX - 15) + Math.abs(curY - 15) <= crateReach) return x == 15 && y == 15;
        if (turn >= endTurn) return core(x, y);
        int lo = margin(turn + look), hi = G - 1 - lo;
        return (x == lo || x == hi) && (y == lo || y == hi);       // a corner of the safe square
    }

    /** Multi-source BFS: distance from every tile to the nearest goal. */
    private void bfs(int mx, int my) {
        Arrays.fill(dist, INF);
        int h = 0, t = 0;
        for (int x = 0; x < G; x++) for (int y = 0; y < G; y++) {
            if (isGoal(x, y)) { dist[x * G + y] = 0; queue[t++] = x * G + y; }
        }
        if (t == 0) {
            // every goal is a wall or taken: settle for anywhere near the center
            for (int x = 13; x <= 16; x++) for (int y = 13; y <= 16; y++) {
                if (!wall[x][y] && !occ[x][y]) { dist[x * G + y] = 0; queue[t++] = x * G + y; }
            }
        }
        while (h < t) {
            int c = queue[h++], cx = c / G, cy = c % G;
            for (int d = 0; d < 4; d++) {
                int nx = cx + DX[d], ny = cy + DY[d];
                if (!inside(nx, ny) || wall[nx][ny]) continue;
                if (occ[nx][ny] && !(nx == mx && ny == my)) continue;
                int n = nx * G + ny;
                if (dist[n] != INF) continue;
                dist[n] = dist[c] + 1;
                queue[t++] = n;
            }
        }
    }

    // ---- geometry ----

    private boolean passable(int x, int y) {
        return inside(x, y) && !wall[x][y] && !occ[x][y] && blockedUntil[x][y] <= turn;
    }

    private static boolean inside(int x, int y) { return x >= 0 && y >= 0 && x < G && y < G; }

    private static boolean core(int x, int y) { return x >= 14 && x <= 15 && y >= 14 && y <= 15; }

    /** 0 on the outer rim, 14 in the center 2x2. */
    private static int ring(int x, int y) { return Math.min(Math.min(x, y), Math.min(G - 1 - x, G - 1 - y)); }

    /** Rings below this burn on turn t (engine: (t - 50) / 10 after turn 50). */
    private static int margin(int t) { return t > 50 ? Math.min(14, (t - 50) / 10) : 0; }

    private static boolean burns(int x, int y, int t) { return ring(x, y) < margin(t); }
}
