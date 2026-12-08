package arena;

import java.awt.Color;
import java.util.List;

/**
 * LegacyTank - the previous submission (center-camping Tank), kept as baseline + opponent for Grid Arena.
 *
 * Plan each turn (first rule that applies wins):
 *   0. (Before entryTurn the "hold zone" is simply any tile that stays safe for a
 *      few turns, so we sit near spawn and only move inward ahead of the lava.)
 *   1. Standing on a tile that burns next turn  -> step toward the safe core.
 *   2. Enemy visible and we have ammo            -> shoot the nearest one
 *      (keep a small ammo reserve until late game; point-blank always fires).
 *   3. Shortly after a crate drop, close to center and the crate is worth it
 *                                                -> step onto (15,15) to grab it.
 *   4. Not inside the hold zone                  -> walk there (BFS around known walls).
 *   5. Hurt and no enemy visible                 -> heal.
 *   6. Otherwise                                 -> wait.
 *
 * Engine facts this relies on (checked against Arena.java):
 *   - Lava at turn T burns tiles outside margin m = (T - 50) / 10 (T > 50), 8 HP.
 *     It is applied at the START of a turn, so after we act on turn t our tile
 *     must be safe for turn t + 1.
 *   - ATTACK hits whatever is on the exact tile, any range, through walls.
 *   - The crate is only collected by MOVING onto (15,15).
 *   - We see enemy positions only. Any adjacent tile is always within vision, so
 *     if a move fails and no visible enemy was on that tile, it must be a wall.
 *
 * Pure game logic: no I/O, no extra libraries, act() never throws.
 */
class LegacyTank extends BaseBot {

    // =====================================================================
    // TUNABLE STRATEGY NUMBERS
    // (instance fields, package-private, so the test harness can sweep them)
    // =====================================================================

    /** Stay within this Manhattan distance of the center (15,15). */
    int holdRadius = 3;
    /** Rounds kept in reserve for long-range shots before freeFireTurn. */
    int ammoReserve = 2;
    /** From this turn on, fire freely (ignore the reserve). */
    int freeFireTurn = 150;
    /** Only shots at or below this distance ignore the reserve. */
    int pointBlank = 1;
    /** A hold tile must still be safe this many turns from now. */
    int lavaLookahead = 3;
    /** Keep trying for the crate for this many turns after each drop. */
    int crateWindow = 8;
    /** Only go for the crate if we are at most this far from center. */
    int crateMaxDist = 2;
    /** Skip the crate if HP is at least this fraction of max ... */
    double crateSkipHpFrac = 0.9;
    /** ... AND ammo is at least this much. */
    int crateSkipAmmo = 8;
    /** Do not camp ON (15,15) itself; step back off after grabbing the crate. */
    boolean avoidCenterTile = true;
    /**
     * Before this turn we do not walk to center: we stay where we spawned and only
     * creep inward as the lava closes in, then settle into the hold zone at the end.
     * 0 = rush to center from turn 0 (the original plan). Simulation showed the
     * early rush is where a Tank (vision 1) dies most, so we wait it out.
     */
    int entryTurn = 185;

    // =====================================================================
    // CONSTANTS
    // =====================================================================
    private static final int GRID = 30;
    private static final int CX = 15, CY = 15;
    private static final int CRATE_PERIOD = 45;
    private static final int[] DX = {0, 0, -1, 1};
    private static final int[] DY = {-1, 1, 0, 0};
    private static final String[] DIR = {"UP", "DOWN", "LEFT", "RIGHT"};

    // =====================================================================
    // STATE KEPT ACROSS TURNS (the same object is reused all game)
    // =====================================================================
    private int turn = -1;                         // engine turn number (act is called once per turn)
    private final boolean[][] wall = new boolean[GRID][GRID];
    private boolean lastWasMove = false;
    private int lastX = -1, lastY = -1, lastDir = -1;
    private boolean lastMoveIntoEnemy = false;
    private int prevAmmo = -1;
    private int lastCrateGrabTurn = -999;          // turn we last collected a crate
    private int crateGiveUpCycle = -1;             // crate cycle we stopped chasing
    private int lastShotX = -1, lastShotY = -1;

    // scratch buffers for BFS (reused, no allocation per turn)
    private final int[] bfsDist = new int[GRID * GRID];
    private final int[] bfsFirst = new int[GRID * GRID];
    private final int[] bfsQueue = new int[GRID * GRID];
    private final boolean[][] enemyAt = new boolean[GRID][GRID];

    /** Used by the tournament Main: new LegacyTank(). */
    LegacyTank() {
        this("LegacyTank", "TANK");
    }

    /** Lets the test harness try other classes with the same logic. */
    LegacyTank(String name, String botClass) {
        super(name, botClass, new Color(255, 140, 0));
    }

    // =====================================================================
    // ENTRY POINT - wrapped so it can never throw or return a bad action
    // =====================================================================
    @Override
    public BotAction act(Point myPos, List<Point> visibleEnemies, int myAmmo) {
        turn++;
        try {
            BotAction a = decide(myPos, visibleEnemies, myAmmo);
            prevAmmo = myAmmo;
            if (a == null
                    || (a.type == MoveType.MOVE && a.direction == null)
                    || (a.type == MoveType.ATTACK && a.target == null)) {
                lastWasMove = false;
                return new BotAction(MoveType.HEAL);
            }
            return a;
        } catch (Throwable t) {
            lastWasMove = false;
            prevAmmo = myAmmo;
            return new BotAction(MoveType.HEAL);
        }
    }

    // =====================================================================
    // DECISION LOGIC
    // =====================================================================
    private BotAction decide(Point myPos, List<Point> visibleEnemies, int myAmmo) {
        int mx = myPos.x, my = myPos.y;

        boolean movedLastTurn = lastWasMove && (mx != lastX || my != lastY);

        // --- bookkeeping: learn walls from failed moves ---
        if (lastWasMove && mx == lastX && my == lastY && lastDir >= 0 && !lastMoveIntoEnemy) {
            int bx = mx + DX[lastDir], by = my + DY[lastDir];
            if (inside(bx, by)) wall[bx][by] = true;
        }
        lastWasMove = false;

        // --- bookkeeping: ammo only ever goes UP from the crate ---
        if (prevAmmo >= 0 && myAmmo > prevAmmo) lastCrateGrabTurn = turn - 1;

        // --- where are the enemies? (copy, never touch the engine's Points) ---
        for (int x = 0; x < GRID; x++) java.util.Arrays.fill(enemyAt[x], false);
        int enemyCount = 0;
        if (visibleEnemies != null) {
            for (Point p : visibleEnemies) {
                if (p != null && inside(p.x, p.y)) { enemyAt[p.x][p.y] = true; enemyCount++; }
            }
        }

        bfs(mx, my);

        // 1. lava escape: our tile burns next turn
        if (!safeAt(mx, my, turn + 1)) {
            BotAction step = stepToHold(mx, my);
            if (step != null) return step;
        }

        // 2. shoot
        if (enemyCount > 0 && myAmmo > 0) {
            int tx = -1, ty = -1, bestD = Integer.MAX_VALUE;
            for (Point p : visibleEnemies) {
                if (p == null) continue;
                int d = Math.abs(p.x - mx) + Math.abs(p.y - my);
                boolean focus = p.x == lastShotX && p.y == lastShotY;
                // nearest first; on ties keep shooting the one we hit last turn
                if (d < bestD || (d == bestD && focus)) { bestD = d; tx = p.x; ty = p.y; }
            }
            boolean fire = bestD <= pointBlank || myAmmo > ammoReserve || turn >= freeFireTurn;
            if (tx >= 0 && fire) {
                lastShotX = tx; lastShotY = ty;
                return new BotAction(MoveType.ATTACK, new Point(tx, ty));
            }
        }
        lastShotX = -1; lastShotY = -1;

        // 3. crate
        int dCenter = Math.abs(mx - CX) + Math.abs(my - CY);
        int cycle = turn / CRATE_PERIOD;
        boolean crateTime = turn >= CRATE_PERIOD
                && turn % CRATE_PERIOD <= crateWindow
                && lastCrateGrabTurn < cycle * CRATE_PERIOD
                && crateGiveUpCycle != cycle;
        if (crateTime && dCenter == 0 && movedLastTurn) {
            // we just stepped onto center and our ammo did not go up: someone beat us to it
            crateGiveUpCycle = cycle;
            crateTime = false;
        }
        boolean crateWorthIt = this.hp < crateSkipHpFrac * this.maxHp || myAmmo < crateSkipAmmo;
        if (crateTime && crateWorthIt && dCenter <= crateMaxDist) {
            // standing on center does not collect: step off first, then back on
            BotAction step = (dCenter == 0) ? anyOpenStep(mx, my) : stepTo(mx, my, CX, CY);
            if (step != null) return step;
        }

        // 4. get into the hold zone
        if (!isHoldTile(mx, my)) {
            BotAction step = stepToHold(mx, my);
            if (step != null) return step;
        }

        // 5. heal when nobody is in sight
        if (enemyCount == 0 && this.hp < this.maxHp) return new BotAction(MoveType.HEAL);

        // out of ammo with an enemy next to us: healing is the only useful thing left
        if (enemyCount > 0 && myAmmo <= 0 && this.hp < this.maxHp) return new BotAction(MoveType.HEAL);

        // 6. nothing to do
        return new BotAction(MoveType.WAIT);
    }

    // =====================================================================
    // MOVEMENT HELPERS
    // =====================================================================

    /** A tile we are happy to stand on for a while. */
    private boolean isHoldTile(int x, int y) {
        if (!inside(x, y) || wall[x][y]) return false;
        if (turn < entryTurn) return safeAt(x, y, turn + lavaLookahead);   // waiting out the early brawl
        int d = Math.abs(x - CX) + Math.abs(y - CY);
        if (d > holdRadius) return false;
        if (avoidCenterTile && d == 0 && holdRadius > 0) return false;
        return safeAt(x, y, turn + lavaLookahead);
    }

    /** Step toward the closest reachable hold tile (closest to center on ties). */
    private BotAction stepToHold(int mx, int my) {
        int best = -1, bestD = Integer.MAX_VALUE, bestC = Integer.MAX_VALUE;
        for (int x = 0; x < GRID; x++) {
            for (int y = 0; y < GRID; y++) {
                int i = idx(x, y);
                if (bfsDist[i] < 0 || enemyAt[x][y] || !isHoldTile(x, y)) continue;
                int c = Math.abs(x - CX) + Math.abs(y - CY);
                if (bfsDist[i] < bestD || (bfsDist[i] == bestD && c < bestC)) {
                    best = i; bestD = bfsDist[i]; bestC = c;
                }
            }
        }
        if (best < 0) return greedyStep(mx, my, CX, CY);   // nothing reachable: just head inward
        if (bestD == 0) return null;                        // already there
        return moveDir(mx, my, bfsFirst[best]);
    }

    /** Step toward a specific tile along the BFS path (greedy if unreachable). */
    private BotAction stepTo(int mx, int my, int tx, int ty) {
        if (mx == tx && my == ty) return null;
        int i = idx(tx, ty);
        if (bfsDist[i] > 0) return moveDir(mx, my, bfsFirst[i]);
        return greedyStep(mx, my, tx, ty);
    }

    /** Fallback: any non-wall, non-enemy neighbour that gets closer to the target. */
    private BotAction greedyStep(int mx, int my, int tx, int ty) {
        int bestDir = -1, bestD = Math.abs(mx - tx) + Math.abs(my - ty);
        for (int d = 0; d < 4; d++) {
            int nx = mx + DX[d], ny = my + DY[d];
            if (!inside(nx, ny) || wall[nx][ny] || enemyAt[nx][ny]) continue;
            int nd = Math.abs(nx - tx) + Math.abs(ny - ty);
            if (nd < bestD) { bestD = nd; bestDir = d; }
        }
        if (bestDir < 0) return null;
        return moveDir(mx, my, bestDir);
    }

    /** Any neighbour that is open and safe next turn (used to step off center). */
    private BotAction anyOpenStep(int mx, int my) {
        for (int d = 0; d < 4; d++) {
            int nx = mx + DX[d], ny = my + DY[d];
            if (inside(nx, ny) && !wall[nx][ny] && !enemyAt[nx][ny] && safeAt(nx, ny, turn + 1)) {
                return moveDir(mx, my, d);
            }
        }
        return null;
    }

    private BotAction moveDir(int mx, int my, int d) {
        if (d < 0 || d > 3) return null;
        lastWasMove = true;
        lastX = mx; lastY = my; lastDir = d;
        int nx = mx + DX[d], ny = my + DY[d];
        lastMoveIntoEnemy = inside(nx, ny) && enemyAt[nx][ny];
        return new BotAction(MoveType.MOVE, DIR[d]);
    }

    /**
     * Breadth-first search from our tile over everything that is not a known wall
     * or a visible enemy. Fills bfsDist (-1 = unreachable) and bfsFirst (first step).
     * Unknown tiles are assumed open; bumping into a wall teaches us about it.
     */
    private void bfs(int sx, int sy) {
        java.util.Arrays.fill(bfsDist, -1);
        int head = 0, tail = 0;
        int s = idx(sx, sy);
        bfsDist[s] = 0;
        bfsFirst[s] = -1;
        bfsQueue[tail++] = s;
        while (head < tail) {
            int cur = bfsQueue[head++];
            int cx = cur / GRID, cy = cur % GRID;
            for (int d = 0; d < 4; d++) {
                int nx = cx + DX[d], ny = cy + DY[d];
                if (!inside(nx, ny) || wall[nx][ny] || enemyAt[nx][ny]) continue;
                int n = idx(nx, ny);
                if (bfsDist[n] >= 0) continue;
                bfsDist[n] = bfsDist[cur] + 1;
                bfsFirst[n] = (cur == s) ? d : bfsFirst[cur];
                bfsQueue[tail++] = n;
            }
        }
    }

    // =====================================================================
    // SMALL UTILITIES
    // =====================================================================

    /** Lava margin the engine uses on a given turn. */
    static int margin(int t) {
        return t > 50 ? Math.min(14, (t - 50) / 10) : 0;
    }

    /** True if (x,y) does not burn on turn t. */
    static boolean safeAt(int x, int y, int t) {
        int m = margin(t);
        return x >= m && x < GRID - m && y >= m && y < GRID - m;
    }

    private static boolean inside(int x, int y) {
        return x >= 0 && x < GRID && y >= 0 && y < GRID;
    }

    private static int idx(int x, int y) {
        return x * GRID + y;
    }
}
