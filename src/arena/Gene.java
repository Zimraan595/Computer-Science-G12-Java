package arena;

import java.awt.Color;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;

// A strategy described by a handful of numbers. Evolution tweaks these.
class Genome {
    static final String[] CLASSES = {"TANK", "SOLDIER", "SNIPER", "SCOUT"};

    String cls = "SOLDIER";
    int mode = 0;          // 0 = camp, 1 = roam until entryTurn, then camp
    int holdR = 0;         // how close to center to hold (Manhattan). big = lurk near the lava edge
    int entryTurn = 120;   // roam mode: when to head inward
    int look = 5;          // turns of lava lookahead when choosing where to stand
    boolean kite = false;  // step away from close enemies instead of shooting
    int kiteDist = 1;
    double emergFrac = 0;  // heal even under fire when hp below this fraction
    boolean crate = true;  // go for the crate at drop turns
    int reserve = 0;       // keep this much ammo unless late game or point-blank
    int reserveUntil = 0;
    boolean focus = true;  // keep shooting the same target if it is still nearby
    String label = "";

    double wins = 0;
    int apps = 0;

    double score() { return (wins + 1.0) / (apps + 10.0); }

    Genome copy() {
        Genome g = new Genome();
        g.cls = cls; g.mode = mode; g.holdR = holdR; g.entryTurn = entryTurn; g.look = look;
        g.kite = kite; g.kiteDist = kiteDist; g.emergFrac = emergFrac; g.crate = crate;
        g.reserve = reserve; g.reserveUntil = reserveUntil; g.focus = focus; g.label = label;
        return g;
    }

    static Genome random(Random r) {
        Genome g = new Genome();
        g.cls = CLASSES[r.nextInt(4)];
        g.mode = r.nextInt(3) == 0 ? 1 : 0;
        g.holdR = r.nextInt(13);
        g.entryTurn = 60 + r.nextInt(130);
        g.look = 1 + r.nextInt(10);
        g.kite = r.nextInt(4) == 0;
        g.kiteDist = 1 + r.nextInt(3);
        g.emergFrac = r.nextInt(3) == 0 ? r.nextDouble() * 0.5 : 0;
        g.crate = r.nextBoolean();
        g.reserve = r.nextInt(3) == 0 ? r.nextInt(8) : 0;
        g.reserveUntil = 100 + r.nextInt(90);
        g.focus = r.nextBoolean();
        g.label = "rand";
        return g;
    }

    void mutate(Random r) {
        if (r.nextDouble() < 0.10) cls = CLASSES[r.nextInt(4)];
        if (r.nextDouble() < 0.10) mode = 1 - mode;
        if (r.nextDouble() < 0.30) holdR = clamp(holdR + r.nextInt(5) - 2, 0, 14);
        if (r.nextDouble() < 0.30) entryTurn = clamp(entryTurn + r.nextInt(41) - 20, 55, 195);
        if (r.nextDouble() < 0.30) look = clamp(look + r.nextInt(5) - 2, 1, 12);
        if (r.nextDouble() < 0.10) kite = !kite;
        if (r.nextDouble() < 0.20) kiteDist = clamp(kiteDist + r.nextInt(3) - 1, 1, 4);
        if (r.nextDouble() < 0.20) emergFrac = Math.max(0, Math.min(0.7, emergFrac + (r.nextDouble() - 0.5) * 0.2));
        if (r.nextDouble() < 0.10) crate = !crate;
        if (r.nextDouble() < 0.20) reserve = clamp(reserve + r.nextInt(5) - 2, 0, 10);
        if (r.nextDouble() < 0.20) reserveUntil = clamp(reserveUntil + r.nextInt(41) - 20, 60, 199);
        if (r.nextDouble() < 0.10) focus = !focus;
        label = "evo";
    }

    static Genome of(String cls, int mode, int holdR, int entryTurn, int look, boolean kite, int kiteDist,
                     double emergFrac, boolean crate, int reserve, int reserveUntil, boolean focus) {
        Genome g = new Genome();
        g.cls = cls; g.mode = mode; g.holdR = holdR; g.entryTurn = entryTurn; g.look = look; g.kite = kite;
        g.kiteDist = kiteDist; g.emergFrac = emergFrac; g.crate = crate; g.reserve = reserve;
        g.reserveUntil = reserveUntil; g.focus = focus; g.label = "pool";
        return g;
    }

    String code() {
        return String.format(java.util.Locale.ROOT, "Genome.of(\"%s\", %d, %d, %d, %d, %b, %d, %.2f, %b, %d, %d, %b)",
                cls, mode, holdR, entryTurn, look, kite, kiteDist, emergFrac, crate, reserve, reserveUntil, focus);
    }

    static int clamp(int v, int lo, int hi) { return Math.max(lo, Math.min(hi, v)); }

    public String toString() {
        String s = cls + (mode == 1 ? " ROAM->in@" + entryTurn : " CAMP") + " holdR=" + holdR + " look=" + look;
        if (kite) s += " kite<=" + kiteDist;
        if (emergFrac > 0) s += String.format(" emergHeal<%.0f%%", emergFrac * 100);
        s += crate ? " crate" : " noCrate";
        if (reserve > 0) s += " reserve=" + reserve + "@<" + reserveUntil;
        s += focus ? " focus" : " nearest";
        return s;
    }
}

// One bot class that can play any strategy described by a Genome.
class GeneBot extends BaseBot {
    static final Point CENTER = new Point(15, 15);
    final Genome g;
    int t = -1;
    final Mover mover = new Mover();
    Point waypoint = null;
    Point lastTarget = null;
    boolean steppedOff = false;
    final Random rnd = new Random();

    GeneBot(String name, Genome g) { super(name, g.cls, Color.GREEN); this.g = g; }

    static int rawMargin(int turn) { return turn > 50 ? (turn - 50) / 10 : 0; }
    static int margin(int turn) { return Math.min(14, rawMargin(turn)); }
    static boolean safe(int x, int y, int m) { return x >= m && x < 30 - m && y >= m && y < 30 - m; }
    static int man(Point a, Point b) { return Math.abs(a.x - b.x) + Math.abs(a.y - b.y); }

    Point holdTarget(Point me) {
        int m = margin(t + g.look);
        int x = Math.max(m, Math.min(29 - m, me.x));
        int y = Math.max(m, Math.min(29 - m, me.y));
        while (Math.abs(x - 15) + Math.abs(y - 15) > g.holdR) {
            if (Math.abs(x - 15) >= Math.abs(y - 15)) x += (x < 15 ? 1 : -1);
            else y += (y < 15 ? 1 : -1);
        }
        return new Point(x, y);
    }

    Point newWaypoint() {
        int m = margin(t + g.look);
        int span = 30 - 2 * m;
        return new Point(m + rnd.nextInt(span), m + rnd.nextInt(span));
    }

    Point pickTarget(Point me, List<Point> vis) {
        if (g.focus && lastTarget != null) {
            for (Point v : vis) if (man(v, lastTarget) <= 1) { lastTarget = v; return v; }
        }
        Point best = BotUtil.nearest(me, vis);
        lastTarget = best;
        return best;
    }

    String awayDir(Point me, Point e) {
        String[] dirs = {"UP", "DOWN", "LEFT", "RIGHT"};
        int[][] d = {{0, -1}, {0, 1}, {-1, 0}, {1, 0}};
        int bestGain = 0; String best = null;
        int m1 = rawMargin(t + 1);
        for (int i = 0; i < 4; i++) {
            int nx = me.x + d[i][0], ny = me.y + d[i][1];
            if (nx < 0 || nx > 29 || ny < 0 || ny > 29 || !safe(nx, ny, m1)) continue;
            int gain = Math.abs(nx - e.x) + Math.abs(ny - e.y) - man(me, e);
            if (gain > bestGain) { bestGain = gain; best = dirs[i]; }
        }
        return best;
    }

    BotAction move(Point me, Point dest) { return new BotAction(MoveType.MOVE, mover.toward(me, dest)); }
    BotAction still(BotAction a) { mover.didNotMove(); return a; }

    @Override
    public BotAction act(Point me, List<Point> visibleEnemies, int myAmmo) {
        t++;
        List<Point> vis = visibleEnemies == null ? new ArrayList<Point>() : visibleEnemies;
        boolean unsafeSoon = !safe(me.x, me.y, rawMargin(t + 1));
        if (!me.equals(CENTER)) steppedOff = false;

        // where do we want to be?
        Point dest;
        boolean crateWin = g.crate && t >= 45 && (t % 45) <= 6 && man(me, CENTER) <= 4;
        boolean roaming = g.mode == 1 && t < g.entryTurn;
        if (crateWin) {
            dest = CENTER;
            if (me.equals(CENTER) && this.hp < this.maxHp - 10 && !steppedOff) {
                steppedOff = true;          // the crate only counts when you step ON it
                Point off = new Point(14, 15);
                return move(me, off);
            }
        } else if (roaming) {
            if (waypoint == null || me.equals(waypoint) || !safe(waypoint.x, waypoint.y, margin(t + g.look)) || t % 15 == 0)
                waypoint = newWaypoint();
            dest = waypoint;
        } else {
            dest = holdTarget(me);
        }

        // fight
        if (!vis.isEmpty() && !unsafeSoon) {
            Point e = pickTarget(me, vis);
            int d = man(me, e);
            if (g.emergFrac > 0 && this.hp < g.emergFrac * this.maxHp) return still(new BotAction(MoveType.HEAL));
            if (g.kite && d <= g.kiteDist) {
                String dir = awayDir(me, e);
                if (dir != null) { mover.didNotMove(); return new BotAction(MoveType.MOVE, dir); }
            }
            boolean canShoot = myAmmo > 0 && (myAmmo > g.reserve || t >= g.reserveUntil || d <= 1);
            if (canShoot) return still(new BotAction(MoveType.ATTACK, e));
        }

        // move or hold
        if (!me.equals(dest)) return move(me, dest);
        if (this.hp < this.maxHp) return still(new BotAction(MoveType.HEAL));
        return still(new BotAction(MoveType.WAIT));
    }
}
