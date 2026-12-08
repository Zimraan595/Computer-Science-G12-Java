package arena;

import java.awt.Color;
import java.util.*;

public class Evolve {
    static final Random R = new Random(42);
    static final String[] COMMON = {"SOLDIER", "SOLDIER", "SCOUT", "SNIPER", "TANK"};

    public static void main(String[] args) {
        int gens = args.length > 0 ? Integer.parseInt(args[0]) : 30;
        int gamesPerGen = args.length > 1 ? Integer.parseInt(args[1]) : 300;
        int evalGames = args.length > 2 ? Integer.parseInt(args[2]) : 1000;
        String forceCls = args.length > 3 ? args[3] : null;   // optional: evolve one class only

        List<Genome> named = namedStrategies();
        List<Genome> pop = new ArrayList<>();
        for (Genome n : named) pop.add(n.copy());
        while (pop.size() < 24) pop.add(Genome.random(R));
        if (forceCls != null) for (Genome g : pop) g.cls = forceCls;

        // ---------------- co-evolution ----------------
        for (int gen = 1; gen <= gens; gen++) {
            for (Genome g : pop) { g.wins = 0; g.apps = 0; }
            for (int game = 0; game < gamesPerGen; game++) {
                List<BaseBot> field = new ArrayList<>();
                Map<BaseBot, Genome> who = new HashMap<>();
                for (int i = 0; i < 15; i++) {
                    Genome g = pop.get(R.nextInt(pop.size()));
                    GeneBot b = new GeneBot("G" + i, g);
                    field.add(b); who.put(b, g);
                }
                addRealistic(field, 6);
                runGame(field);
                for (Map.Entry<BaseBot, Genome> en : who.entrySet()) {
                    en.getValue().apps++;
                    if (en.getKey().isAlive) en.getValue().wins++;
                }
            }
            pop.sort((a, b) -> Double.compare(b.score(), a.score()));
            if (gen == 1 || gen % 5 == 0 || gen == gens) {
                Genome best = pop.get(0);
                System.out.printf("gen %2d  best win/appearance=%.3f  %s [%s]%n", gen, best.wins / Math.max(1, best.apps), best, best.label);
            }
            if (gen < gens) {
                List<Genome> next = new ArrayList<>();
                for (int i = 0; i < 8; i++) next.add(pop.get(i).copy());          // keep the top 8
                while (next.size() < 24) {                                        // refill with mutants
                    Genome parent = pop.get(R.nextInt(8)).copy();
                    parent.mutate(R);
                    if (forceCls != null) parent.cls = forceCls;
                    next.add(parent);
                }
                pop = next;
            }
        }

        System.out.println("\n// top 12 genomes, paste into EvolvedPool (Lab.java):");
        for (int i = 0; i < 12; i++) System.out.println("        POOL.add(" + pop.get(i).code() + ");  // " + pop.get(i));
        if (evalGames <= 0) return;

        // ---------------- final league ----------------
        List<Genome> evolvedField = new ArrayList<>(pop.subList(0, 12));
        List<Genome> candidates = new ArrayList<>(named);
        for (int i = 0; i < 3; i++) { Genome g = pop.get(i).copy(); g.label = "EVOLVED-" + (i + 1); candidates.add(g); }

        System.out.println("\n=== LEAGUE: each strategy as 1 bot in a 30-bot field, " + evalGames + " games per cell ===");
        System.out.printf("%-16s %9s %9s %9s   %s%n", "strategy", "beginner", "evolved", "mixed", "details");
        for (Genome c : candidates) {
            double a = evalIn(c, "BEGINNER", evolvedField, evalGames);
            double b = evalIn(c, "EVOLVED", evolvedField, evalGames);
            double m = evalIn(c, "MIXED", evolvedField, evalGames);
            System.out.printf("%-16s %8.1f%% %8.1f%% %8.1f%%   %s%n", c.label, a, b, m, c);
        }
    }

    // The strategies we want to make sure get tested, including the roaming Tank idea
    static List<Genome> namedStrategies() {
        List<Genome> L = new ArrayList<>();
        for (String cls : Genome.CLASSES) {
            Genome g = new Genome(); g.cls = cls; g.label = "Center-" + cls; L.add(g);
        }
        Genome roam = new Genome(); roam.cls = "TANK"; roam.mode = 1; roam.entryTurn = 120; roam.label = "RoamTank-120"; L.add(roam);
        Genome roamLate = roam.copy(); roamLate.entryTurn = 165; roamLate.label = "RoamTank-165"; L.add(roamLate);
        Genome lurkSn = new Genome(); lurkSn.cls = "SNIPER"; lurkSn.holdR = 10; lurkSn.label = "Lurk-SNIPER"; L.add(lurkSn);
        Genome lurkSc = new Genome(); lurkSc.cls = "SCOUT"; lurkSc.holdR = 8; lurkSc.label = "Lurk-SCOUT"; L.add(lurkSc);
        Genome kite = new Genome(); kite.cls = "SCOUT"; kite.kite = true; kite.kiteDist = 2; kite.label = "Kite-SCOUT"; L.add(kite);
        Genome res = new Genome(); res.cls = "SOLDIER"; res.reserve = 5; res.reserveUntil = 150; res.label = "Reserve-SOLDIER"; L.add(res);
        return L;
    }

    static double evalIn(Genome cand, String fieldType, List<Genome> evolved, int games) {
        int wins = 0;
        for (int i = 0; i < games; i++) {
            List<BaseBot> field = new ArrayList<>();
            GeneBot me = new GeneBot("ME", cand);
            field.add(me);
            if (fieldType.equals("BEGINNER")) addBeginners(field, 14, 9, 6);
            else if (fieldType.equals("EVOLVED")) for (int k = 0; k < 29; k++) field.add(new GeneBot("E" + k, evolved.get(R.nextInt(evolved.size()))));
            else { for (int k = 0; k < 15; k++) field.add(new GeneBot("E" + k, evolved.get(R.nextInt(evolved.size())))); addBeginners(field, 7, 5, 2); }
            runGame(field);
            if (me.isAlive) wins++;
        }
        return 100.0 * wins / games;
    }

    /** n opponents drawn from the realistic archetypes in Bots.java / Opponents.java. */
    static void addRealistic(List<BaseBot> f, int n) {
        String[] all = {"TANK", "SOLDIER", "SNIPER", "SCOUT"};
        for (int i = 0; i < n; i++) {
            String c = all[R.nextInt(4)];
            switch (R.nextInt(10)) {
                case 0: f.add(new Wanderer("W" + i, c, Color.BLUE)); break;
                case 1: f.add(new Hunter("H" + i, c, Color.RED)); break;
                case 2: f.add(new Camper("C" + i, c, Color.CYAN)); break;
                case 3: f.add(new Rusher("R" + i, c, R.nextInt(4))); break;
                case 4: f.add(new CrateGrabber("CG" + i, c)); break;
                case 5: f.add(new EdgeRider("ER" + i, c, 1 + R.nextInt(5), 120 + R.nextInt(900), 1 + R.nextInt(5))); break;
                case 6: f.add(new Stalker("ST" + i, c)); break;
                case 7: f.add(new Kiter("K" + i, 2 + R.nextInt(3))); break;
                case 8: f.add(new Sharpshooter("SS" + i, c, 2 + R.nextInt(5), 60 + R.nextInt(100))); break;
                default: f.add(new LegacyTank("L" + i, c)); break;
            }
        }
    }

    static void addBeginners(List<BaseBot> field, int wanderers, int hunters, int campers) {
        for (int i = 0; i < wanderers; i++) field.add(new Wanderer("W" + i, COMMON[R.nextInt(COMMON.length)], Color.BLUE));
        for (int i = 0; i < hunters; i++) field.add(new Hunter("H" + i, R.nextBoolean() ? "SNIPER" : "SCOUT", Color.RED));
        for (int i = 0; i < campers; i++) field.add(new Camper("C" + i, COMMON[R.nextInt(COMMON.length)], Color.CYAN));
    }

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
