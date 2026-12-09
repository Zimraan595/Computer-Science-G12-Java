package arena;

import java.awt.Color;
import java.util.Arrays;
import java.util.List;

/**
 * Harness-only: every candidate strategy tried while building ZimraanHadi, one mode each.
 * NOT a submission (Tourney.java builds it from specs like TANK:CORNER:look=5).
 */
class CandidateBot extends BaseBot {

    private static final int G = Arena.GRID_SIZE;
    private static final int LAVA_DMG = 15, HEAL_HP = 5;
    private static final int[] DX = {0, 0, -1, 1, 0};
    private static final int[] DY = {-1, 1, 0, 0, 0};
    private static final String[] DIR = {"UP", "DOWN", "LEFT", "RIGHT"};
    private static final int INF = 9999;

    static final int CENTER = 0, LURK = 1, EDGE = 2, HIDE = 3, KITE = 4, CORNER = 5;

    // ---- knobs (the harness changes these; the submission uses the defaults) ----
    int mode = LURK;
    int look = 2;           // stay inside the zone as it will be this many turns from now
    int lurkMin = 2, lurkMax = 4;
    int crateReach = 6;     // chase a fresh crate if it is at most this many steps away
    int endTurn = 178;      // from here on, head for the never-burning 2x2
    int threatW = 3;        // movement penalty per point of threat on a tile
    int threatR = 4;        // assume an enemy can shoot this far
    int memory = 5;         // turns a sighting stays in the threat map
    int dodgePen = 15;      // penalty for standing still right after an unexplained hit
    int lavaPen = 60;       // penalty for a tile that burns next turn
    int ammoKeep = 0;       // before endTurn keep this many rounds unless the enemy is adjacent
    int kiteMin = 2;        // KITE: back away from enemies this close instead of shooting
    int cornerSlack = 1;    // CORNER: how far (Chebyshev) from the zone's corner still counts
    int endMode = 0;        // 0: 2x2 from endTurn; 1: keep mode goals (zone capped at ring 13) while hp covers the lava
    int budgetSafety = 20;  // hp to keep in hand when planning to sit in lava until the end
    int holdUntil = 0;      // stay at the spawn point (healing) until this turn, letting the crowd leave the rim
    int evade = 0;          // non-KITE modes: step away from enemies this close instead of shooting
    int onHit = 0;          // unexplained hit: 0 dodge penalty only, 1 run in a straight line, 2 charge inward
    int fleeTurns = 4;      // how long a run or charge lasts

    // ---- memory ----
    private int turn = -1, curX = -1, curY = -1;
    private final boolean[][] wall = new boolean[G][G];
    private final int[][] blockedUntil = new int[G][G];
    private int lastX = -1, lastY = -1, lastDir = -1, lastHp = -1, lastAmmo = -1;
    private boolean lastHealed = false, lastTargetSeen = false;
    private int hitTurn = -99, fleeDir = -1, fleeUntil = -1;
    private final java.util.Random rng = new java.util.Random();
    private boolean crateUp = false;
    private int crateTurn = -99;
    private static final int MEM = 64;
    private final int[] sx = new int[MEM], sy = new int[MEM], st = new int[MEM];
    private int sCount = 0, sHead = 0;
    private final int[] dist = new int[G * G], queue = new int[G * G];
    private final boolean[][] occ = new boolean[G][G];

    CandidateBot() {
        this("TANK", LURK);
    }

    CandidateBot(String cls, int mode) {
        super("Candidate", cls, new Color(200, 30, 30));
        this.mode = mode;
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
        if (me == null) return null;
        int mx = me.x, my = me.y;
        curX = mx;
        curY = my;

        // --- occupancy and sightings ---
        for (int x = 0; x < G; x++) Arrays.fill(occ[x], false);
        int nVis = vis == null ? 0 : Math.min(vis.size(), 40);
        for (int i = 0; i < nVis; i++) {
            Point p = vis.get(i);
            if (p == null || !inside(p.x, p.y)) continue;
            occ[p.x][p.y] = true;
            sx[sHead] = p.x; sy[sHead] = p.y; st[sHead] = turn;
            sHead = (sHead + 1) % MEM;
            if (sCount < MEM) sCount++;
            if (p.x == 15 && p.y == 15) crateUp = false;
        }

        // --- wall learning: a move into a tile nobody stood on can only fail on a wall ---
        if (lastDir >= 0 && mx == lastX && my == lastY) {
            int bx = mx + DX[lastDir], by = my + DY[lastDir];
            if (inside(bx, by)) {
                if (!lastTargetSeen) wall[bx][by] = true;
                else blockedUntil[bx][by] = turn + 2;
            }
        }

        // --- hit inference ---
        if (lastHp >= 0) {
            int expect = lastHealed ? Math.min(maxHp, lastHp + HEAL_HP) : lastHp;
            if (burns(mx, my, turn)) expect -= LAVA_DMG;
            if (ammo >= lastAmmo + 10) { crateUp = false; expect = hp; }
            if (hp < expect) hitTurn = turn;
        }

        // --- crate ---
        if (turn > 0 && turn % 45 == 0) { crateUp = true; crateTurn = turn; }
        if (crateUp && turn - crateTurn > 12) crateUp = false;

        // --- attack ---
        Point target = null;
        int td = INF;
        for (int i = 0; i < nVis; i++) {
            Point p = vis.get(i);
            if (p == null) continue;
            int d = Math.abs(p.x - mx) + Math.abs(p.y - my);
            if (d < td) { td = d; target = p; }
        }
        boolean shoot = target != null && ammo > 0 && td <= visionRange;
        if (shoot && ammo <= ammoKeep && turn < endTurn && td > 1) shoot = false;
        int backOff = mode == KITE ? kiteMin : evade;
        if (target != null && td <= backOff && turn < endTurn) {
            BotAction away = retreat(mx, my, target);
            if (away != null) return away;
        }
        if (shoot) return new BotAction(MoveType.ATTACK, new Point(target.x, target.y));

        // --- movement ---
        lastTargetSeen = false;
        if (crateUp && mx == 15 && my == 15) {
            // standing on the drop does not collect it: step off, step back on next turn
            int d = bestStep(mx, my, true);
            if (d >= 0) return move(d, mx, my);
        }
        if (turn < holdUntil && hitTurn < 0) return new BotAction(MoveType.HEAL);
        if (onHit > 0 && nVis == 0) {
            if (hitTurn == turn && fleeUntil < turn) { fleeDir = pickRun(mx, my); fleeUntil = turn + fleeTurns - 1; }
            if (fleeUntil >= turn) {
                int nx = mx + DX[Math.max(0, fleeDir)], ny = my + DY[Math.max(0, fleeDir)];
                if (fleeDir < 0 || !passable(nx, ny) || burns(nx, ny, turn + 1)) fleeDir = pickRun(mx, my);
                if (fleeDir >= 0) return move(fleeDir, mx, my);
            }
        }
        bfs(mx, my);
        int best = 4;
        int bestScore = Integer.MIN_VALUE;
        for (int k = 0; k < 5; k++) {
            int nx = mx + DX[k], ny = my + DY[k];
            if (k < 4 && !passable(nx, ny)) continue;
            int s = -10 * (dist[nx * G + ny] >= INF ? 50 : dist[nx * G + ny]);
            if (burns(nx, ny, turn + 1)) s -= (endMode == 1 && turn >= 189 && affordable()) ? 5 : lavaPen;
            int m = margin(turn + look);
            if (ring(nx, ny) < m && turn < endTurn) s -= 15 * (m - ring(nx, ny));
            s -= threatW * threat(nx, ny);
            if (k == 4 && hitTurn == turn && nVis == 0) s -= dodgePen;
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

    /** Direction for a run (onHit 1: random safe direction, 2: toward the center). */
    private int pickRun(int mx, int my) {
        int best = -1, bs = Integer.MIN_VALUE;
        int m = margin(turn + look);
        for (int d = 0; d < 4; d++) {
            int nx = mx + DX[d], ny = my + DY[d];
            if (!passable(nx, ny) || burns(nx, ny, turn + 1)) continue;
            int s = rng.nextInt(10);
            if (ring(nx, ny) < m) s -= 50;
            if (onHit == 2) s -= 20 * (Math.abs(nx - 15) + Math.abs(ny - 15));
            if (s > bs) { bs = s; best = d; }
        }
        return best;
    }

    /** Step that gets furthest from e without stepping into lava; null if none helps. */
    private BotAction retreat(int mx, int my, Point e) {
        int best = -1, bd = Math.abs(mx - e.x) + Math.abs(my - e.y);
        for (int d = 0; d < 4; d++) {
            int nx = mx + DX[d], ny = my + DY[d];
            if (!passable(nx, ny) || burns(nx, ny, turn + 1)) continue;
            int nd = Math.abs(nx - e.x) + Math.abs(ny - e.y);
            if (nd > bd) { bd = nd; best = d; }
        }
        return best < 0 ? null : move(best, mx, my);
    }

    /** Any legal step, preferring the center 2x2 and avoiding lava. */
    private int bestStep(int mx, int my, boolean preferCore) {
        int best = -1, bs = Integer.MIN_VALUE;
        for (int d = 0; d < 4; d++) {
            int nx = mx + DX[d], ny = my + DY[d];
            if (!passable(nx, ny)) continue;
            int s = (preferCore && core(nx, ny) ? 10 : 0) - (burns(nx, ny, turn + 1) ? 100 : 0);
            if (s > bs) { bs = s; best = d; }
        }
        return best;
    }

    // ---- goals and pathing ----

    private boolean isGoal(int x, int y) {
        if (wall[x][y] || occ[x][y]) return false;
        if (crateUp && turn - crateTurn <= 10 && crateReachable()) return x == 15 && y == 15;
        int m = margin(turn + look);
        if (turn >= endTurn) {
            if (endMode == 0 || (turn >= 189 && !affordable())) return core(x, y);
            m = Math.min(m, 13);
        }
        if (ring(x, y) < m) return false;
        int dc = Math.abs(x - 15) + Math.abs(y - 15);
        switch (mode) {
            case CENTER: return core(x, y);
            case EDGE:   return ring(x, y) <= m + 1;
            case HIDE:   return true;
            case CORNER: {
                int lo = m, hi = G - 1 - m;
                int cx = Math.min(x - lo, hi - x), cy = Math.min(y - lo, hi - y);
                return Math.max(cx, cy) <= cornerSlack;
            }
            case KITE:   return dc >= lurkMin && dc <= lurkMax + 2;
            default:     return dc >= lurkMin && dc <= lurkMax;
        }
    }

    /** Can we sit in lava (net -10 a turn) from next turn until the game ends? */
    private boolean affordable() {
        return hp > (LAVA_DMG - HEAL_HP) * (199 - turn) + HEAL_HP + budgetSafety;
    }

    private boolean crateReachable() {
        return crateReach > 0 && Math.abs(curX - 15) + Math.abs(curY - 15) <= crateReach;
    }

    /** Multi-source BFS distance from every goal tile. */
    private void bfs(int mx, int my) {
        Arrays.fill(dist, INF);
        int h = 0, t = 0;
        for (int x = 0; x < G; x++) for (int y = 0; y < G; y++) {
            if (isGoal(x, y)) { dist[x * G + y] = 0; queue[t++] = x * G + y; }
        }
        if (t == 0) {
            // nothing qualifies (all goals taken): fall back to anywhere near the center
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

    private int threat(int x, int y) {
        int sum = 0;
        for (int i = 0; i < sCount; i++) {
            int age = turn - st[i];
            if (age > memory) continue;
            int d = Math.abs(x - sx[i]) + Math.abs(y - sy[i]);
            if (d <= threatR) sum += (threatR + 1 - d) * (age == 0 ? 2 : 1);
        }
        return sum;
    }

    // ---- geometry ----

    private boolean passable(int x, int y) {
        return inside(x, y) && !wall[x][y] && !occ[x][y] && blockedUntil[x][y] <= turn;
    }

    private static boolean inside(int x, int y) { return x >= 0 && y >= 0 && x < G && y < G; }

    private static boolean core(int x, int y) { return x >= 14 && x <= 15 && y >= 14 && y <= 15; }

    private static int ring(int x, int y) { return Math.min(Math.min(x, y), Math.min(G - 1 - x, G - 1 - y)); }

    private static int margin(int t) { return t > 50 ? (t - 50) / 10 : 0; }

    private static boolean burns(int x, int y, int t) { return ring(x, y) < margin(t); }
}
