package arena;

import java.awt.Color;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;
import java.util.function.Supplier;
import java.util.stream.IntStream;

/**
 * Extended headless harness. 22 bots per game (1 candidate + 21 opponents), the real Arena engine.
 *
 *   java -cp out/arena arena.Lab [games] [report]
 *
 * Fields (21 opponents each, classes randomised per game):
 *   WEAK    beginners: Wanderers, Hunters, sit-on-center Campers
 *   CLASS   best guess at a real class: a few beginners + wall-aware rushers, crate grabbers,
 *           edge riders, lava-aware stalkers, a kiter, a blind-firing sharpshooter, the old bot
 *   STRONG  only competent bots (edge riders, stalkers, kiters, sharpshooters, old bot, evolved)
 *   EVOLVED genomes evolved by Evolve.java against a realistic field (see EvolvedPool)
 *   MIRROR  half the field is copies of the candidate itself (what if others copy the idea?)
 * Win = alive at game end (all survivors at turn 200 win).
 */
public class Lab {
    static final String[] ALL = {"TANK", "SOLDIER", "SNIPER", "SCOUT"};
    static final String[] COMMON = {"SOLDIER", "SOLDIER", "SCOUT", "SNIPER", "TANK"};
    static final String[] FIELDS = {"WEAK", "CLASS", "STRONG", "EVOLVED", "MIRROR"};

    public static void main(String[] args) {
        int games = args.length > 0 ? Integer.parseInt(args[0]) : 2000;
        String report = args.length > 1 ? args[1] : "main";
        long t0 = System.currentTimeMillis();
        if (report.startsWith("diag")) { diagReport(games, report); return; }
        if (report.equals("arch")) { printArchetypes(); return; }
        if (report.startsWith("solo")) { soloReport(games, report); return; }
        Map<String, Supplier<BaseBot>> cands = Experiments.get(report);
        System.out.println("report=" + report + "  games/cell=" + games + "  (" + BOTS + " bots per game)");
        System.out.printf("%-34s", "candidate");
        for (String f : FIELDS) System.out.printf("%9s", f);
        System.out.printf("%9s%n", "AVG");
        for (Map.Entry<String, Supplier<BaseBot>> e : cands.entrySet()) {
            System.out.printf("%-34s", e.getKey());
            double sum = 0;
            for (String f : FIELDS) {
                double w = eval(e.getValue(), f, games);
                sum += w;
                System.out.printf("%8.1f%%", w);
            }
            System.out.printf("%8.1f%%%n", sum / FIELDS.length);
        }
        System.out.printf("(+-%.1f pts std err per cell at ~30%%; done in %.0fs)%n",
                100 * Math.sqrt(0.3 * 0.7 / games), (System.currentTimeMillis() - t0) / 1000.0);
    }

    static double eval(Supplier<BaseBot> cand, String field, int games) {
        AtomicInteger wins = new AtomicInteger();
        IntStream.range(0, games).parallel().forEach(g -> {
            List<BaseBot> bots = new ArrayList<>();
            BaseBot me = cand.get();
            bots.add(me);
            addField(bots, field, cand);
            resize(bots, field, cand);
            injectProfile(me, bots);
            runGame(bots);
            if (me.isAlive) wins.incrementAndGet();
        });
        return 100.0 * wins.get() / games;
    }

    /** When does the candidate die, and how much shot damage does it take? */
    static void diagReport(int games, String report) {
        Map<String, Supplier<BaseBot>> cands = Experiments.get(report);
        int[] edges = {0, 30, 60, 100, 140, 160, 180, 190, 200};
        for (Map.Entry<String, Supplier<BaseBot>> e : cands.entrySet()) {
            System.out.println("\n" + e.getKey() + "   death-turn histogram (% of games), last col = survived; avg shot dmg taken");
            for (String f : FIELDS) {
                int[] hist = new int[edges.length];
                java.util.concurrent.atomic.AtomicLongArray h = new java.util.concurrent.atomic.AtomicLongArray(edges.length + 1);
                IntStream.range(0, games).parallel().forEach(g -> {
                    List<BaseBot> bots = new ArrayList<>();
                    BaseBot me = e.getValue().get();
                    bots.add(me);
                    addField(bots, f, e.getValue());
                    runGame(bots);
                    int bucket = edges.length - 1;
                    if (!me.isAlive) for (int k = 0; k < edges.length - 1; k++) if (me.deathTurn < edges[k + 1]) { bucket = k; break; }
                    h.incrementAndGet(bucket);
                    if (me instanceof ZimraanHadi) h.addAndGet(edges.length, ((ZimraanHadi) me).damageTaken);
                });
                System.out.printf("  %-8s", f);
                for (int k = 0; k < edges.length - 1; k++) System.out.printf(" <%3d:%5.1f", edges[k + 1], 100.0 * h.get(k) / games);
                System.out.printf("  WIN:%5.1f  shotDmg:%5.1f%n", 100.0 * h.get(edges.length - 1) / games, (double) h.get(edges.length) / games);
            }
        }
    }

    /** Candidates vs fields made of a single archetype: which tactic hurts us? */
    static void soloReport(int games, String report) {
        String[] xs = {"X_Wanderer", "X_Hunter", "X_Camper", "X_Rusher", "X_Crate", "X_Edge", "X_Stalker", "X_Kiter", "X_Sharp", "X_Legacy"};
        Map<String, Supplier<BaseBot>> cands = Experiments.get(report);
        System.out.printf("%-26s", "candidate");
        for (String f : xs) System.out.printf("%10s", f.substring(2));
        System.out.println();
        for (Map.Entry<String, Supplier<BaseBot>> e : cands.entrySet()) {
            System.out.printf("%-26s", e.getKey());
            for (String f : xs) System.out.printf("%9.1f%%", eval(e.getValue(), f, games));
            System.out.println();
        }
    }

    // ---- emulate the bot's turn-0 source reading inside the harness ----
    // Each archetype's own source text is run through the bot's real classifier once; per game the
    // candidate then gets the profile it would have read if every opponent were a separate .java file.
    static final Map<String, int[]> ARCH = new java.util.HashMap<>();
    static {
        for (String file : new String[]{"Bots.java", "Opponents.java", "Gene.java", "LegacyTank.java", "ZimraanHadi.java"}) {
            try {
                String text = new String(java.nio.file.Files.readAllBytes(java.nio.file.Paths.get("src", "arena", file)));
                java.util.regex.Matcher mm = java.util.regex.Pattern.compile("\\nclass (\\w+)|\\npublic class (\\w+)").matcher(text);
                List<int[]> starts = new ArrayList<>();
                List<String> names = new ArrayList<>();
                while (mm.find()) { starts.add(new int[]{mm.start()}); names.add(mm.group(1) != null ? mm.group(1) : mm.group(2)); }
                for (int k = 0; k < starts.size(); k++) {
                    int a = starts.get(k)[0], z = k + 1 < starts.size() ? starts.get(k + 1)[0] : text.length();
                    ARCH.put(names.get(k), ZimraanHadi.FieldReader.classify(text.substring(a, z)));
                }
            } catch (Exception ex) { System.err.println("cannot read " + file + " (run from repo root)"); }
        }
        // our own file is skipped at runtime (self marker); copies of us do not roam
        ARCH.put("ZimraanHadi", new int[]{1, 0, 0, 0, 0, 0});
    }

    /** Candidates named "ADAPT..." get the profile injected (file reading is off in the harness). */
    static void injectProfile(BaseBot me, List<BaseBot> bots) {
        if (!(me instanceof ZimraanHadi) || !me.name.startsWith("ADAPT")) return;
        int[] prof = new int[6];
        for (BaseBot b : bots) {
            if (b == me) continue;
            int[] c = ARCH.get(b.getClass().getSimpleName());
            if (c == null) continue;
            prof[0]++; prof[1] += c[1];
            switch (b.botClass) { case "TANK": prof[2]++; break; case "SNIPER": prof[4]++; break; case "SCOUT": prof[5]++; break; default: prof[3]++; }
        }
        ((ZimraanHadi) me).applyFieldProfile(prof);
    }

    static void printArchetypes() {
        for (Map.Entry<String, int[]> e : new java.util.TreeMap<>(ARCH).entrySet())
            System.out.printf("  %-14s roamer=%d%n", e.getKey(), e.getValue()[1]);
    }

    /** -Dbots=N: trim or pad the field (same field type) to N bots in total. Default 22. */
    static final int BOTS = Integer.getInteger("bots", 22);

    static void resize(List<BaseBot> bots, String field, Supplier<BaseBot> cand) {
        ThreadLocalRandom r = ThreadLocalRandom.current();
        int guard = 0;
        while (bots.size() < BOTS && guard++ < 20) {
            List<BaseBot> extra = new ArrayList<>();
            addField(extra, field, cand);
            java.util.Collections.shuffle(extra);
            for (BaseBot b : extra) if (bots.size() < BOTS) bots.add(b);
        }
        while (bots.size() > BOTS) bots.remove(1 + r.nextInt(bots.size() - 1));
    }

        static String pick(String[] a) { return a[ThreadLocalRandom.current().nextInt(a.length)]; }
    static int ri(int lo, int hi) { return lo + ThreadLocalRandom.current().nextInt(hi - lo + 1); }

    static void addField(List<BaseBot> b, String field, Supplier<BaseBot> cand) {
        switch (field) {
            case "WEAK":
                beginners(b, 8, 7, 6);
                break;
            case "CLASS":
                beginners(b, 4, 3, 3);
                for (int i = 0; i < 2; i++) b.add(new Rusher("R" + i, pick(COMMON), ri(0, 3)));
                for (int i = 0; i < 2; i++) b.add(new CrateGrabber("CG" + i, pick(COMMON)));
                for (int i = 0; i < 2; i++) b.add(new EdgeRider("ER" + i, pick(ALL), ri(1, 5), ri(120, 999), ri(1, 5)));
                for (int i = 0; i < 2; i++) b.add(new Stalker("ST" + i, pick(new String[]{"SOLDIER", "SCOUT", "SNIPER"})));
                b.add(new Kiter("K0", ri(2, 4)));
                b.add(new Sharpshooter("SS0", pick(new String[]{"SNIPER", "SOLDIER"}), ri(2, 6), ri(60, 160)));
                b.add(legacy("L0"));
                break;
            case "STRONG":
                for (int i = 0; i < 3; i++) b.add(new EdgeRider("ER" + i, pick(ALL), ri(1, 5), ri(120, 999), ri(1, 5)));
                for (int i = 0; i < 3; i++) b.add(new Stalker("ST" + i, pick(new String[]{"SOLDIER", "SCOUT", "SNIPER"})));
                for (int i = 0; i < 2; i++) b.add(new Kiter("K" + i, ri(2, 4)));
                for (int i = 0; i < 3; i++) b.add(new Sharpshooter("SS" + i, pick(new String[]{"SNIPER", "SOLDIER"}), ri(2, 6), ri(60, 160)));
                for (int i = 0; i < 2; i++) b.add(new CrateGrabber("CG" + i, pick(ALL)));
                for (int i = 0; i < 2; i++) b.add(new Rusher("R" + i, pick(ALL), ri(1, 3)));
                for (int i = 0; i < 3; i++) b.add(legacy("L" + i));
                for (int i = 0; i < 3; i++) b.add(new GeneBot("E" + i, EvolvedPool.random()));
                break;
            case "X_Wanderer": for (int i = 0; i < 21; i++) b.add(new Wanderer("x" + i, pick(ALL), Color.BLUE)); break;
            case "X_Hunter": for (int i = 0; i < 21; i++) b.add(new Hunter("x" + i, pick(ALL), Color.BLUE)); break;
            case "X_Camper": for (int i = 0; i < 21; i++) b.add(new Camper("x" + i, pick(ALL), Color.BLUE)); break;
            case "X_Rusher": for (int i = 0; i < 21; i++) b.add(new Rusher("x" + i, pick(ALL), ri(0, 4))); break;
            case "X_Crate": for (int i = 0; i < 21; i++) b.add(new CrateGrabber("x" + i, pick(ALL))); break;
            case "X_Edge": for (int i = 0; i < 21; i++) b.add(new EdgeRider("x" + i, pick(ALL), ri(1, 5), ri(120, 999), ri(1, 5))); break;
            case "X_Stalker": for (int i = 0; i < 21; i++) b.add(new Stalker("x" + i, pick(ALL))); break;
            case "X_Kiter": for (int i = 0; i < 21; i++) b.add(new Kiter("x" + i, ri(2, 4))); break;
            case "X_Sharp": for (int i = 0; i < 21; i++) b.add(new Sharpshooter("x" + i, pick(ALL), ri(2, 6), ri(60, 160))); break;
            case "X_Legacy": for (int i = 0; i < 21; i++) b.add(legacy("x" + i)); break;
            case "EVOLVED":
                for (int i = 0; i < 21; i++) b.add(new GeneBot("E" + i, EvolvedPool.random()));
                break;
            case "MIRROR":
                for (int i = 0; i < 10; i++) { BaseBot c = cand.get(); c.name = "M" + i; b.add(c); }
                beginners(b, 2, 2, 1);
                b.add(new Stalker("ST0", "SCOUT"));
                b.add(new EdgeRider("ER0", pick(ALL), 2, 999, 3));
                b.add(new Sharpshooter("SS0", "SNIPER", 4, 100));
                b.add(legacy("L0"));
                b.add(new GeneBot("E0", EvolvedPool.random()));
                b.add(new CrateGrabber("CG0", "SOLDIER"));
                break;
            default:
                throw new IllegalArgumentException(field);
        }
    }

    static LegacyTank legacy(String name) {
        LegacyTank l = new LegacyTank(name, pick(new String[]{"TANK", "TANK", "SCOUT", "SOLDIER"}));
        l.holdRadius = ri(1, 5);
        l.entryTurn = ThreadLocalRandom.current().nextBoolean() ? 185 : ri(0, 150);
        return l;
    }

    static void beginners(List<BaseBot> b, int w, int h, int c) {
        for (int i = 0; i < w; i++) b.add(new Wanderer("W" + i, pick(COMMON), Color.BLUE));
        for (int i = 0; i < h; i++) b.add(new Hunter("H" + i, pick(new String[]{"SNIPER", "SCOUT", "SOLDIER"}), Color.RED));
        for (int i = 0; i < c; i++) b.add(new Camper("C" + i, pick(COMMON), Color.CYAN));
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

    // helper for experiments
    static Supplier<BaseBot> zh(String cls, Consumer<ZimraanHadi> tweak) {
        return () -> { ZimraanHadi z = new ZimraanHadi("ME", cls); z.readField = false; tweak.accept(z); return z; };
    }

    static Supplier<BaseBot> adapt(String cls, Consumer<ZimraanHadi> tweak) {
        return () -> { ZimraanHadi z = new ZimraanHadi("ADAPT", cls); z.readField = false; tweak.accept(z); return z; };
    }
}

/**
 * Candidate lists, by report name. The intermediate experiment reports (r2..r7) tested options
 * that were later removed from the bot; their numbers are recorded in NOTES.md.
 */
class Experiments {
    static Map<String, Supplier<BaseBot>> get(String report) {
        Map<String, Supplier<BaseBot>> m = new LinkedHashMap<>();
        switch (report) {
            case "knobs":   // sensitivity of the final bot to its main numbers
                m.put("FINAL", Lab.adapt("TANK", z -> { }));
                for (int r : new int[]{0, 5, 20, 40}) m.put("  lavaReserve " + r, Lab.adapt("TANK", z -> z.lavaReserve = r));
                for (int e : new int[]{1, 3, 4, 6}) m.put("  edgeLook " + e, Lab.adapt("TANK", z -> z.edgeLook = e));
                m.put("  threatDecay 0.6", Lab.adapt("TANK", z -> z.threatDecay = 0.6));
                m.put("  quietFactor 1.0", Lab.adapt("TANK", z -> z.quietFactor = 1.0));
                m.put("  crate off", Lab.adapt("TANK", z -> z.crateMaxDist = -1));
                m.put("  fleeWhenDry on", Lab.adapt("TANK", z -> z.fleeWhenDry = true));
                break;
            case "league":  // other whole strategies entered as the candidate
            case "solo":
                m.put("FINAL ZimraanHadi", Lab.adapt("TANK", z -> { }));
                m.put("LegacyTank (old submission)", () -> new LegacyTank("ME", "TANK"));
                if (report.equals("solo")) break;
                m.put("Sharpshooter SNIPER (blind fire)", () -> new Sharpshooter("ME", "SNIPER", 4, 100));
                m.put("Kiter SCOUT (ghost)", () -> new Kiter("ME", 4));
                m.put("Stalker SOLDIER (hunter)", () -> new Stalker("ME", "SOLDIER"));
                m.put("EdgeRider TANK never enter", () -> new EdgeRider("ME", "TANK", 2, 999, 3));
                m.put("CrateGrabber TANK", () -> new CrateGrabber("ME", "TANK"));
                m.put("Rusher TANK r2", () -> new Rusher("ME", "TANK", 2));
                m.put("best evolved genome TANK", () -> new GeneBot("ME", EvolvedPool.POOL.get(0)));
                break;
            case "diag":
                m.put("FINAL ZimraanHadi", Lab.adapt("TANK", z -> { }));
                break;
            default:        // "main": the final bot, its ablations, other classes, the old bot
                m.put("FINAL ZimraanHadi", Lab.adapt("TANK", z -> { }));
                m.put("  without field reading", Lab.zh("TANK", z -> { }));
                m.put("  without threat dodge (no dodge)", Lab.adapt("TANK", z -> z.dodgeUnseen = false));
                m.put("  without lava dwelling", Lab.adapt("TANK", z -> z.lavaDwell = false));
                m.put("  same logic as SOLDIER", Lab.adapt("SOLDIER", z -> { }));
                m.put("  same logic as SNIPER", Lab.adapt("SNIPER", z -> { }));
                m.put("  same logic as SCOUT", Lab.adapt("SCOUT", z -> { }));
                m.put("LegacyTank (old submission)", () -> new LegacyTank("ME", "TANK"));
        }
        return m;
    }
}

/** Evolved opponent genomes (filled from Evolve.java output). */
class EvolvedPool {
    static Genome random() {
        List<Genome> pool = POOL;
        return pool.get(ThreadLocalRandom.current().nextInt(pool.size()));
    }
    static final List<Genome> POOL = new ArrayList<>();
    static {
        // From `java -cp out/arena arena.Evolve 40 400 0 [CLASS]` (15 GeneBots + 6 realistic opponents
        // per game). Free-class evolution converged on Tanks; the per-class runs keep the field diverse.
        POOL.add(Genome.of("TANK", 0, 5, 170, 5, true, 1, 0.00, false, 0, 199, true));
        POOL.add(Genome.of("TANK", 0, 4, 170, 7, true, 2, 0.00, false, 0, 199, true));
        POOL.add(Genome.of("TANK", 0, 2, 166, 2, false, 2, 0.05, false, 3, 143, true));
        POOL.add(Genome.of("SOLDIER", 0, 9, 141, 2, false, 1, 0.09, false, 0, 171, true));
        POOL.add(Genome.of("SOLDIER", 0, 7, 140, 4, false, 1, 0.14, false, 0, 130, false));
        POOL.add(Genome.of("SOLDIER", 0, 8, 140, 4, true, 1, 0.14, false, 0, 130, false));
        POOL.add(Genome.of("SNIPER", 0, 10, 166, 1, true, 1, 0.00, true, 0, 141, true));
        POOL.add(Genome.of("SNIPER", 0, 12, 172, 2, true, 1, 0.00, true, 0, 141, true));
        POOL.add(Genome.of("SNIPER", 0, 12, 166, 1, true, 1, 0.00, true, 0, 141, true));
        POOL.add(Genome.of("SCOUT", 0, 6, 129, 4, false, 1, 0.00, true, 4, 155, false));
        POOL.add(Genome.of("SCOUT", 0, 5, 121, 1, true, 2, 0.00, true, 2, 182, false));
        POOL.add(Genome.of("SCOUT", 0, 6, 129, 4, true, 1, 0.00, true, 4, 155, false));
    }
}
