package arena;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Supplier;
import java.util.stream.IntStream;

/*
 * Harness-only: can anything beat a field of corner-camping tanks?
 *   java -cp out/arena arena.CounterTest 2000
 * Each row drops ONE candidate into a field of 21 ZimraanHadi-style corner tanks
 * and reports: how often the candidate survives, how many tanks it kills, and the
 * tanks' own survival rate. The last row swaps in a 22nd corner tank as the
 * "candidate", so its win% is the natural baseline for this all-corner field.
 */
public class CounterTest {
    static final int BOTS = 22;

    static BaseBot cornerTank(String n) {
        CandidateBot b = new CandidateBot(n, CandidateBot.CORNER);
        b.cornerSlack = 0; b.look = 5; b.onHit = 2; b.holdUntil = 25; b.threatW = 0;
        return b;
    }
    static BaseBot kite(String cls) {
        CandidateBot b = new CandidateBot(cls, CandidateBot.KITE);
        b.kiteMin = 3;
        return b;
    }

    public static void main(String[] args) {
        int g = args.length > 0 ? Integer.parseInt(args[0]) : 2000;
        System.out.printf("Field = 1 candidate + 21 corner tanks, %d games%n%n", g);
        System.out.printf("%-20s %8s %8s %12s%n", "candidate", "win%", "kills", "tanks win%");
        System.out.println("------------------------------------------------------");
        test("SNIPER hunter", () -> new CornerHunter("X", "SNIPER"), g);
        test("SCOUT hunter",  () -> new CornerHunter("X", "SCOUT"),  g);
        test("SNIPER kite",   () -> kite("SNIPER"), g);
        test("SCOUT kite",    () -> kite("SCOUT"),  g);
        test("(corner tank)", () -> cornerTank("X"), g);
    }

    static void test(String name, Supplier<BaseBot> cand, int games) {
        AtomicInteger win = new AtomicInteger();
        AtomicLong kills = new AtomicLong();
        AtomicLong tanksAlive = new AtomicLong();
        IntStream.range(0, games).parallel().forEach(gi -> {
            List<BaseBot> bots = new ArrayList<>();
            BaseBot me = cand.get();
            bots.add(me);
            for (int i = 1; i < BOTS; i++) bots.add(cornerTank("T" + i));
            Arena arena = new Arena(bots);
            try {
                for (int turn = 0; turn < 200; turn++) {
                    arena.runTurn(turn);
                    int alive = 0; for (BaseBot b : bots) if (b.isAlive) alive++;
                    if (alive <= 1) break;
                }
            } finally { arena.shutdown(); }
            if (me.isAlive) win.incrementAndGet();
            kills.addAndGet(me.kills);
            int ta = 0; for (int i = 1; i < bots.size(); i++) if (bots.get(i).isAlive) ta++;
            tanksAlive.addAndGet(ta);
        });
        double tanksWin = 100.0 * tanksAlive.get() / ((double) games * (BOTS - 1));
        System.out.printf("%-20s %7.1f%% %8.2f %11.1f%%%n",
                name, 100.0 * win.get() / games, (double) kills.get() / games, tanksWin);
    }
}
