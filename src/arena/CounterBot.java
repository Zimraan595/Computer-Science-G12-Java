package arena;

import java.awt.Color;
import java.util.List;

/*
 * Harness-only (NOT a submission): an anti-camper "corner hunter".
 * It patrols the corners of the shrinking safe square — where campers hide — and
 * shoots them from outside their vision. A corner TANK sees only 1 tile; this bot
 * as a SCOUT sees 4 (SNIPER 3), so it fires from range 2-4 while the camper is
 * blind and cannot shoot back. If an enemy reaches an adjacent tile it steps back
 * to re-open the gap instead of trading.
 */
class CornerHunter extends SmartBot {
    CornerHunter(String n, String cls) { super(n, cls, Color.WHITE); }

    @Override
    BotAction decide(Point me, List<Point> vis, int ammo) {
        Point e = nearest(me, vis);
        if (e != null) {
            int d = man(me, e);
            if (d <= 1) {
                // too close: step to the safe neighbour that opens the most distance
                int best = -1, bd = d;
                for (int k = 0; k < 4; k++) {
                    int nx = me.x + Nav.DX[k], ny = me.y + Nav.DY[k];
                    if (!Nav.in(nx, ny) || nav.wall[nx][ny] || !safe(nx, ny, t + 1)) continue;
                    int nd = Math.abs(nx - e.x) + Math.abs(ny - e.y);
                    if (nd > bd) { bd = nd; best = k; }
                }
                if (best >= 0) return nav.dir(me, best, vis);
            }
            if (ammo > 0) return shoot(e);
        }
        BotAction a = lavaEscape(me, vis);
        if (a != null) return a;
        if (t >= 182) { a = endgame(me, vis); return a != null ? a : healOrWait(); }
        if (hp < maxHp / 2 && ammo == 0) return new BotAction(MoveType.HEAL);
        // hunt: head for the nearest corner of the safe square as it will be in 3 turns
        int m = margin(t + 3), lo = m, hi = 29 - m;
        Point[] corners = {new Point(lo, lo), new Point(lo, hi), new Point(hi, lo), new Point(hi, hi)};
        Point tgt = corners[0]; int bd = 999;
        for (Point c : corners) { int dd = man(me, c); if (dd < bd) { bd = dd; tgt = c; } }
        a = go(me, tgt, vis);
        return a != null ? a : healOrWait();
    }
}
