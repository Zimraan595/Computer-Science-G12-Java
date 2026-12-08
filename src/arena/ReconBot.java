package arena;

import java.awt.Color;
import java.util.ArrayList;
import java.util.List;
import java.io.FileWriter;

// ReconBot
// A safe "observer" bot: it stays inside the shrinking safe zone (never dwells in
// lava), heals when nobody is in sight, and records everything it can learn about
// how the arena actually behaves. All findings are written to ReconData.txt in the
// folder the game runs from, and echoed to the console with a "RECON " prefix.
//
// It measures the rules rather than assuming them, so it adapts to harness changes
// automatically. (Note: lava is currently 15 damage/turn vs HEAL's +5, i.e. a net
// -10/turn in the lava, so this bot deliberately keeps a buffer and never sits in it.)
//
// ASCII only (windows-1252 safe), Java 17. act() can never crash the match.

public class ReconBot extends BaseBot {

    private int turn = 0;
    private int lastX = -1, lastY = -1;
    private int lastHp = -1;
    private int lastAmmo = -1;
    private boolean lastVisibleEmpty = true;
    private boolean lastActionWasMove = false;
    private boolean scannedLastTurn = false;
    private boolean headerWritten = false;
    private boolean altToggle = false;

    public ReconBot() {
        // SOLDIER = 100 HP, vision 2: balanced observer. Change the class string to
        // "SCOUT" (vision 4) for richer sighting data, or "TANK" for more longevity.
        super("Recon", "SOLDIER", Color.GRAY);
    }

    @Override
    public BotAction act(Point myPos, List<Point> visibleEnemies, int myAmmo) {
        BotAction action;
        try {
            turn++;
            if (visibleEnemies == null) visibleEnemies = new ArrayList<Point>();

            Point center = new Point(15, 15);
            int radius = (int) distanceTo(center);

            if (!headerWritten) {
                log("=== NEW MATCH === startHp=" + this.hp + " maxHp=" + this.maxHp
                        + " vision=" + this.visionRange + " dmg=" + this.damage
                        + " ammo=" + myAmmo + " startPos=(" + myPos.x + "," + myPos.y + ")");
                headerWritten = true;
            }

            // ---- what changed since last turn ----
            int hpDelta = (lastHp >= 0) ? (this.hp - lastHp) : 0;
            boolean stuck = lastActionWasMove && lastX >= 0 && myPos.x == lastX && myPos.y == lastY;

            log("T" + turn + ",STATE,pos=(" + myPos.x + "," + myPos.y + "),hp=" + this.hp
                    + ",ammo=" + myAmmo + ",radius=" + radius + ",visible=" + visibleEnemies.size());

            // HP down with nobody visible last turn => probably lava (reveals the 15/turn rule);
            // HP up by more than a heal => crate.
            if (hpDelta < 0) {
                log("T" + turn + ",HPDROP,delta=" + hpDelta + ",radius=" + radius
                        + ",turn=" + turn + ",sawNoEnemyLastTurn=" + lastVisibleEmpty);
            } else if (hpDelta > 5) {
                log("T" + turn + ",HPUP,delta=" + hpDelta + ",pos=(" + myPos.x + "," + myPos.y + ")");
            }
            if (lastAmmo >= 0 && myAmmo > lastAmmo) {
                log("T" + turn + ",AMMOUP,delta=" + (myAmmo - lastAmmo) + ",ammo=" + myAmmo);
            }

            // Did a SCAN last turn change what we can see? (tests whether SCAN does anything)
            if (scannedLastTurn) {
                int maxD = -1;
                for (int i = 0; i < visibleEnemies.size(); i++) {
                    int d = (int) distanceTo(visibleEnemies.get(i));
                    if (d > maxD) maxD = d;
                }
                log("T" + turn + ",SCANRESULT,visibleNow=" + visibleEnemies.size()
                        + ",maxDist=" + maxD + ",vision=" + this.visionRange);
                scannedLastTurn = false;
            }

            // Every sighting: maps out the vision shape and confirms the distance metric.
            for (int i = 0; i < visibleEnemies.size(); i++) {
                Point e = visibleEnemies.get(i);
                log("T" + turn + ",SIGHT,dx=" + (e.x - myPos.x) + ",dy=" + (e.y - myPos.y)
                        + ",dist=" + distanceTo(e));
            }

            // Turn 1: probe distanceTo at known offsets to pin down Manhattan/Chebyshev/Euclid.
            if (turn == 1) probeDistanceMetric(myPos);

            // ---- decide an action: stay safely inside the shrinking zone ----
            int m = (turn > 50) ? (turn - 50) / 10 : 0;
            if (m > 14) m = 14;
            // margin to the nearest burning edge; <0 means we are standing in lava
            int edge = Math.min(Math.min(myPos.x - m, (29 - m) - myPos.x),
                                Math.min(myPos.y - m, (29 - m) - myPos.y));

            if (edge <= 1) {
                // in lava or about to be as the zone shrinks -> move inward
                action = moveToward(center, stuck);
            } else if (this.hp < this.maxHp && visibleEnemies.isEmpty()) {
                action = new BotAction(MoveType.HEAL);
            } else if (visibleEnemies.isEmpty() && turn % 6 == 0) {
                action = new BotAction(MoveType.SCAN);     // periodically test SCAN
                scannedLastTurn = true;
            } else {
                action = new BotAction(MoveType.WAIT);     // hold position and keep observing
            }

            // ---- remember state for next turn ----
            lastX = myPos.x;
            lastY = myPos.y;
            lastHp = this.hp;
            lastAmmo = myAmmo;
            lastVisibleEmpty = visibleEnemies.isEmpty();
            lastActionWasMove = (action.type == MoveType.MOVE);
            return action;

        } catch (Throwable t) {
            try { log("T" + turn + ",ERROR," + t.toString()); } catch (Throwable ignore) { }
            return new BotAction(MoveType.HEAL);   // always-legal fallback, never crashes
        }
    }

    private void probeDistanceMetric(Point me) {
        // (3,3): Manhattan=6, Chebyshev=3, Euclid~4.24 ; (3,4): Manhattan=7, Chebyshev=4, Euclid=5
        int[][] offs = { {3, 0}, {0, 3}, {3, 3}, {3, 4}, {1, 2} };
        int sx = (me.x < 15) ? 1 : -1;
        int sy = (me.y < 15) ? 1 : -1;
        for (int i = 0; i < offs.length; i++) {
            int tx = clamp(me.x + sx * offs[i][0]);
            int ty = clamp(me.y + sy * offs[i][1]);
            log("T1,METRIC,dx=" + (tx - me.x) + ",dy=" + (ty - me.y) + ",dist=" + distanceTo(new Point(tx, ty)));
        }
    }

    private BotAction moveToward(Point target, boolean stuck) {
        String dir = getDirectionTo(target);
        if (dir == null || dir.length() == 0 || dir.equals("NONE")) dir = "UP";
        if (stuck) {
            if (dir.equals("UP") || dir.equals("DOWN")) dir = altToggle ? "LEFT" : "RIGHT";
            else dir = altToggle ? "UP" : "DOWN";
            altToggle = !altToggle;
        }
        return new BotAction(MoveType.MOVE, dir);
    }

    private int clamp(int v) { return v < 0 ? 0 : (v > 29 ? 29 : v); }

    private void log(String line) {
        System.out.println("RECON " + line);
        try {
            FileWriter fw = new FileWriter("ReconData.txt", true);
            fw.write(line);
            fw.write(System.lineSeparator());
            fw.close();
        } catch (Throwable t) { /* console still has it */ }
    }
}
