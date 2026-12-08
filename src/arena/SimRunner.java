package arena;

import java.awt.Color;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Consumer;
import java.util.function.Supplier;
import java.util.stream.IntStream;

/**
 * ORIGINAL 30-bot harness for the previous bot (now LegacyTank). Superseded by Lab.java;
 * kept so the old numbers in NOTES.md can be reproduced. Reuses the real Arena (no GUI).
 *
 * Usage (from the repo root):
 *   java -cp out/arena arena.SimRunner [games] [main|sweep]
 *
 * "main"  : win rate of the bot (and a few baselines) in a weak, strong and mixed field.
 * "sweep" : holdRadius x ammoReserve grid for the TANK bot in the mixed and strong fields.
 *
 * Win = alive when the game ends (ties at turn 200 all count as wins, like Main.java).
 */
public class SimRunner {

    static final String[] COMMON = {"SOLDIER", "SOLDIER", "SCOUT", "SNIPER", "TANK"};
    static final String[] ALL_CLASSES = {"TANK", "SOLDIER", "SNIPER", "SCOUT"};

    public static void main(String[] args) {
        int games = args.length > 0 ? Integer.parseInt(args[0]) : 3000;
        String mode = args.length > 1 ? args[1] : "main";
        long t0 = System.currentTimeMillis();

        if (mode.equals("sweep")) sweep(games);
        else mainReport(games);

        System.out.printf("%n(done in %.1fs)%n", (System.currentTimeMillis() - t0) / 1000.0);
    }

    // ------------------------------------------------------------------
    // Reports
    // ------------------------------------------------------------------

    static void mainReport(int games) {
        System.out.println("Games per cell: " + games + "   (30 bots per game: 1 candidate + 29 opponents)");
        System.out.println("WEAK   = 14 Wanderer, 9 Hunter, 6 simple Camper");
        System.out.println("STRONG = 29 copies of our own logic: random class, holdRadius 0-9, half rush center / half ride the lava edge");
        System.out.println("MIXED  = 15 strong + 7 Wanderer + 5 Hunter + 2 Camper\n");
        System.out.printf("%-28s %16s %16s %16s%n", "candidate", "WEAK", "STRONG", "MIXED");

        row("LegacyTank (TANK, default)", () -> new LegacyTank(), games);
        row("  spec rush (entryTurn=0)", () -> { LegacyTank b = new LegacyTank(); b.entryTurn = 0; return b; }, games);
        for (String cls : new String[]{"SOLDIER", "SNIPER", "SCOUT"}) {
            row("  same logic as " + cls, () -> new LegacyTank("ME", cls), games);
        }
        row("baseline Camper TANK", () -> new Camper("ME", "TANK", Color.GREEN), games);
        row("control Wanderer SOLDIER", () -> new Wanderer("ME", "SOLDIER", Color.GREEN), games);
        System.out.println("\nEach cell: win% (avg turn of death, 200 = survived)");
    }

    static void row(String label, Supplier<BaseBot> cand, int games) {
        System.out.printf("%-28s %16s %16s %16s%n", label,
                fmt(eval(cand, "WEAK", games)), fmt(eval(cand, "STRONG", games)), fmt(eval(cand, "MIXED", games)));
    }

    static void sweep(int games) {
        int[] radii = {0, 1, 2, 3, 4, 5, 6};
        int[] reserves = {0, 2, 4};
        for (String field : new String[]{"MIXED", "STRONG"}) {
            System.out.println("\nSWEEP (TANK) in " + field + " field, " + games + " games per cell: win%");
            System.out.printf("%-14s", "holdR \\ resv");
            for (int r : reserves) System.out.printf("%8d", r);
            System.out.println();
            for (int h : radii) {
                System.out.printf("%-14d", h);
                for (int r : reserves) {
                    final int hh = h, rr = r;
                    double[] res = eval(() -> {
                        LegacyTank b = new LegacyTank();
                        b.holdRadius = hh;
                        b.ammoReserve = rr;
                        return b;
                    }, field, games);
                    System.out.printf("%7.1f%%", res[0]);
                }
                System.out.println();
            }
        }
        System.out.println("\nOther knobs (MIXED field, " + games + " games each):");
        knob("default", b -> { }, games);
        knob("avoidCenterTile=false", b -> b.avoidCenterTile = false, games);
        knob("crate disabled", b -> b.crateMaxDist = -1, games);
        knob("crate always (no skip)", b -> b.crateSkipHpFrac = 2.0, games);
        knob("crateMaxDist=4", b -> b.crateMaxDist = 4, games);
        knob("lavaLookahead=1", b -> b.lavaLookahead = 1, games);
        knob("lavaLookahead=6", b -> b.lavaLookahead = 6, games);
        for (int e : new int[]{0, 120, 150, 170, 999}) {
            knob("entryTurn=" + e, b -> b.entryTurn = e, games);
        }
    }

    static void knob(String label, Consumer<LegacyTank> tweak, int games) {
        double[] res = eval(() -> { LegacyTank b = new LegacyTank(); tweak.accept(b); return b; }, "MIXED", games);
        System.out.printf("  %-26s %s%n", label, fmt(res));
    }

    static String fmt(double[] r) {
        return String.format("%5.1f%% (%3.0f)", r[0], r[1]);
    }

    // ------------------------------------------------------------------
    // Evaluation
    // ------------------------------------------------------------------

    /** Returns {win %, average death turn (200 if survived)}. Games run in parallel. */
    static double[] eval(Supplier<BaseBot> candidate, String field, int games) {
        AtomicInteger wins = new AtomicInteger();
        AtomicLong lifeSum = new AtomicLong();
        IntStream.range(0, games).parallel().forEach(g -> {
            List<BaseBot> bots = new ArrayList<>();
            BaseBot me = candidate.get();
            bots.add(me);
            addOpponents(bots, field);
            runGame(bots);
            if (me.isAlive) wins.incrementAndGet();
            lifeSum.addAndGet(me.isAlive ? 200 : me.deathTurn);
        });
        return new double[]{100.0 * wins.get() / games, (double) lifeSum.get() / games};
    }

    static void addOpponents(List<BaseBot> bots, String field) {
        switch (field) {
            case "WEAK":   addStrong(bots, 0);  addBeginners(bots, 14, 9, 6); break;
            case "STRONG": addStrong(bots, 29); break;
            default:       addStrong(bots, 15); addBeginners(bots, 7, 5, 2); break;
        }
    }

    /** "Strong" opponents: our own logic with a random class and hold radius. */
    static void addStrong(List<BaseBot> bots, int n) {
        ThreadLocalRandom r = ThreadLocalRandom.current();
        for (int i = 0; i < n; i++) {
            LegacyTank b = new LegacyTank("S" + i, ALL_CLASSES[r.nextInt(ALL_CLASSES.length)]);
            b.holdRadius = r.nextInt(10);
            // half rush the center, half wait out the early game and ride the lava edge in
            b.entryTurn = r.nextBoolean() ? 0 : 60 + r.nextInt(140);
            bots.add(b);
        }
    }

    static void addBeginners(List<BaseBot> bots, int wanderers, int hunters, int campers) {
        ThreadLocalRandom r = ThreadLocalRandom.current();
        for (int i = 0; i < wanderers; i++) bots.add(new Wanderer("W" + i, COMMON[r.nextInt(COMMON.length)], Color.BLUE));
        for (int i = 0; i < hunters; i++) bots.add(new Hunter("H" + i, r.nextBoolean() ? "SNIPER" : "SCOUT", Color.RED));
        for (int i = 0; i < campers; i++) bots.add(new Camper("C" + i, COMMON[r.nextInt(COMMON.length)], Color.CYAN));
    }

    /** Headless copy of Main's game loop. */
    static void runGame(List<BaseBot> competitors) {
        Arena arena = new Arena(competitors);
        int turn = 0;
        while (turn < 200) {
            arena.runTurn(turn);
            int alive = 0;
            for (BaseBot b : competitors) if (b.isAlive) alive++;
            if (alive <= 1) break;
            turn++;
        }
    }
}
