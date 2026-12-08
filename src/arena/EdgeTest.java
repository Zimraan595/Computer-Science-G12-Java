package arena;

import java.util.*;
import java.util.function.Supplier;

public class EdgeTest {
    static final String[] ALL = {"TANK", "SOLDIER", "SNIPER", "SCOUT"};
    static final Random R = new Random(7);
    static int ri(int a, int b) { return a + R.nextInt(b - a + 1); }
    static String pick(String[] a) { return a[R.nextInt(a.length)]; }

    public static void main(String[] args) {
        int games = args.length > 0 ? Integer.parseInt(args[0]) : 3000;
        String variant = args.length > 1 ? args[1] : "base";
        if (variant.equals("sweep")) { runSweep(games); return; }
        Supplier<BaseBot> hermit = () -> make(variant);

        System.out.println("variant=" + variant + "  games=" + games);
        System.out.printf("  EDGE21 (1 vs 21 edge-riders) : %5.1f%%%n", run(hermit, "EDGE21", games));
        System.out.printf("  MIX (2 edge + 19 mixed)      : %5.1f%%%n", run(hermit, "MIX", games));
        System.out.printf("  STRONGish (no legacy/evolved): %5.1f%%%n", run(hermit, "STRONG", games));
    }

    static BaseBot make(String v) {
        if (v.equals("exploit")) return new ExploitDemo();
        if (v.equals("camp")) return new Camper("ME", "TANK", java.awt.Color.GREEN);  // sit dead-center
        if (v.equals("v2")) { HermitV h = new HermitV(); h.readField = false; return h; }
        ZimraanHadi z = new ZimraanHadi();
        z.readField = false;            // match the harness: no live file scan during sim
        return z;
    }

    static void addField(List<BaseBot> b, String field) {
        switch (field) {
            case "EDGE21":
                for (int i = 0; i < 21; i++) b.add(new EdgeRider("x" + i, pick(ALL), ri(1, 5), ri(120, 999), ri(1, 5)));
                break;
            case "MIX":
                for (int i = 0; i < 2; i++) b.add(new EdgeRider("E" + i, pick(ALL), ri(1, 5), ri(120, 999), ri(1, 5)));
                for (int i = 0; i < 5; i++) b.add(new Wanderer("W" + i, pick(ALL), java.awt.Color.BLUE));
                for (int i = 0; i < 4; i++) b.add(new Hunter("H" + i, R.nextBoolean() ? "SNIPER" : "SCOUT", java.awt.Color.RED));
                for (int i = 0; i < 4; i++) b.add(new Camper("C" + i, pick(ALL), java.awt.Color.CYAN));
                for (int i = 0; i < 2; i++) b.add(new Rusher("R" + i, pick(ALL), ri(0, 3)));
                for (int i = 0; i < 2; i++) b.add(new CrateGrabber("G" + i, pick(ALL)));
                for (int i = 0; i < 2; i++) b.add(new Stalker("S" + i, pick(ALL)));
                break;
            case "STRONG":
                for (int i = 0; i < 3; i++) b.add(new EdgeRider("E" + i, pick(ALL), ri(1, 5), ri(120, 999), ri(1, 5)));
                for (int i = 0; i < 4; i++) b.add(new Stalker("S" + i, pick(ALL)));
                for (int i = 0; i < 3; i++) b.add(new Kiter("K" + i, ri(2, 4)));
                for (int i = 0; i < 4; i++) b.add(new Sharpshooter("H" + i, pick(ALL), ri(2, 6), ri(60, 160)));
                for (int i = 0; i < 4; i++) b.add(new CrateGrabber("G" + i, pick(ALL)));
                for (int i = 0; i < 3; i++) b.add(new Rusher("R" + i, pick(ALL), ri(1, 3)));
                break;
        }
    }

    /** Field of nEdge edge-riders + (21-nEdge) varied realistic filler. */
    static void addMix(List<BaseBot> b, int nEdge) {
        for (int i = 0; i < nEdge; i++) b.add(new EdgeRider("E" + i, pick(ALL), ri(1, 5), ri(120, 999), ri(1, 5)));
        int fill = 21 - nEdge, k = 0;
        while (k < fill) {
            switch (k % 7) {
                case 0: b.add(new Wanderer("W" + k, pick(ALL), java.awt.Color.BLUE)); break;
                case 1: b.add(new Camper("C" + k, pick(ALL), java.awt.Color.CYAN)); break;
                case 2: b.add(new Rusher("R" + k, pick(ALL), ri(0, 3))); break;
                case 3: b.add(new Hunter("H" + k, R.nextBoolean() ? "SNIPER" : "SCOUT", java.awt.Color.RED)); break;
                case 4: b.add(new CrateGrabber("G" + k, pick(ALL))); break;
                case 5: b.add(new Stalker("S" + k, pick(ALL))); break;
                default: b.add(new Kiter("K" + k, ri(2, 4))); break;
            }
            k++;
        }
    }

    static double runMix(Supplier<BaseBot> cand, int nEdge, int games) {
        int wins = 0;
        for (int g = 0; g < games; g++) {
            List<BaseBot> bots = new ArrayList<>();
            BaseBot me = cand.get(); me.name = "ME"; bots.add(me);
            addMix(bots, nEdge);
            Arena arena = new Arena(bots);
            int turn = 0;
            while (turn < 200) {
                arena.runTurn(turn);
                int alive = 0; for (BaseBot x : bots) if (x.isAlive) alive++;
                if (alive <= 1) break; turn++;
            }
            if (me.isAlive) wins++;
        }
        return 100.0 * wins / games;
    }

    static void runSweep(int games) {
        System.out.println("edge-riders(of 21) | hermit% | centerCamp% | better");
        int[] Ns = {0, 2, 4, 6, 8, 10, 12, 14, 16, 18, 21};
        for (int n : Ns) {
            double h = runMix(() -> make("base"), n, games);
            double c = runMix(() -> make("camp"), n, games);
            String who = c > h + 1 ? "CAMP" : (h > c + 1 ? "hermit" : "~tie");
            System.out.printf("   %2d              | %5.1f   | %6.1f      | %s%n", n, h, c, who);
        }
    }

    static double run(Supplier<BaseBot> hermit, String field, int games) {
        int wins = 0;
        for (int g = 0; g < games; g++) {
            List<BaseBot> bots = new ArrayList<>();
            BaseBot me = hermit.get();
            me.name = "ME";
            bots.add(me);
            addField(bots, field);
            Arena arena = new Arena(bots);
            int turn = 0;
            while (turn < 200) {
                arena.runTurn(turn);
                int alive = 0;
                for (BaseBot b : bots) if (b.isAlive) alive++;
                if (alive <= 1) break;
                turn++;
            }
            if (me.isAlive) wins++;
        }
        return 100.0 * wins / games;
    }
}
