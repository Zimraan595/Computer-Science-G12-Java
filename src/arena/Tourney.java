package arena;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Supplier;
import java.util.stream.IntStream;

/**
 * Headless tournament runner for the locked-down engine (NOT a submission).
 * Uses the real Arena exactly like Main: new Arena(list), runTurn(turn) for turn 0..199
 * or until at most one bot is alive, then reads the bots' mirror fields (isAlive, kills).
 *
 *   java -cp out/arena arena.Tourney [games] [spec ...] [bots=N] [fields=A,B]
 *   java -cp out/arena arena.Tourney 2000 TANK:LURK SCOUT:KITE:kiteMin=3
 *   java -cp out/arena arena.Tourney 2000 submit        (the no-arg ZimraanHadi)
 *   java -cp out/arena arena.Tourney 2000 submit submit:look=4      (submission with a knob changed)
 *   java -cp out/arena arena.Tourney 1000 arch          (survival of each opponent archetype)
 *   java -cp out/arena arena.Tourney 1000 diag SPEC     (death turns, lava vs shot damage)
 *   java -cp out/arena arena.Tourney 400 who SPEC       (who was in range each time SPEC was shot)
 *   java -cp out/arena arena.Tourney 300 time           (act() timing + match budget)
 *
 * spec = CLASS:MODE[:knob=value,knob=value]   MODE in CENTER LURK EDGE HIDE KITE CORNER
 *        (CandidateBot.java: every strategy tried while building the submission)
 *
 * Fields (opponent classes randomised every game):
 *   WEAK    beginners only: straight-to-center shooters, random walkers, campers
 *   CLASS   best guess at a real class: half beginners, half competent archetypes
 *   STRONG  competent archetypes only (lava aware, wall learning, crates, kiting, edge riding)
 *   MIRROR  half the field are copies of the candidate, the rest the CLASS mix
 * Win = alive when the game ends (every survivor at turn 200 counts, as in Main).
 * solo = won as the only survivor.
 */
public class Tourney {
    static int BOTS = 22;
    static String[] FIELDS = {"WEAK", "CLASS", "STRONG", "MIRROR"};
    static final String[] ALL = {"TANK", "SOLDIER", "SNIPER", "SCOUT"};
    static final String[] COMMON = {"SOLDIER", "SOLDIER", "SCOUT", "SNIPER", "TANK"};

    public static void main(String[] args) {
        int games = args.length > 0 ? Integer.parseInt(args[0]) : 1000;
        List<String> specs = new ArrayList<>();
        for (int i = 1; i < args.length; i++) {
            if (args[i].startsWith("bots=")) BOTS = Integer.parseInt(args[i].substring(5));
            else if (args[i].startsWith("fields=")) FIELDS = args[i].substring(7).split(",");
            else specs.add(args[i]);
        }
        if (specs.isEmpty()) specs.add("submit");
        if (specs.get(0).equals("time")) { timing(games); return; }
        if (specs.get(0).equals("arch")) { archetypes(games); return; }
        if (specs.get(0).equals("who")) { who(specs.get(1), games); return; }
        if (specs.get(0).equals("diag")) { for (String sp : specs.subList(1, specs.size())) diag(sp, games); return; }

        long t0 = System.currentTimeMillis();
        System.out.printf("games/cell=%d  bots/game=%d%n%-36s", games, BOTS, "candidate");
        for (String f : FIELDS) System.out.printf("%8s", f);
        System.out.printf("%8s%8s%8s%n", "AVG", "solo", "kills");
        for (String spec : specs) {
            Supplier<BaseBot> cand = () -> build(spec);
            System.out.printf("%-36s", spec);
            double sum = 0, solo = 0, kills = 0;
            for (String f : FIELDS) {
                double[] r = eval(cand, f, games);
                sum += r[0]; solo += r[1]; kills += r[2];
                System.out.printf("%7.1f%%", r[0]);
            }
            int n = FIELDS.length;
            System.out.printf("%7.1f%%%7.1f%%%8.2f%n", sum / n, solo / n, kills / n);
        }
        System.out.printf("(std err per cell about +-%.1f pts at 40%%; %.0fs)%n",
                100 * Math.sqrt(0.24 / games), (System.currentTimeMillis() - t0) / 1000.0);
    }

    // ------------------------------------------------------------------ candidates

    static BaseBot build(String spec) {
        if (spec.startsWith("submit")) {
            ZimraanHadi z = new ZimraanHadi();
            String[] p = spec.split(":");
            if (p.length > 1) for (String kv : p[1].split(",")) setSubmitKnob(z, kv);
            return z;
        }
        String[] parts = spec.split(":");
        CandidateBot b = new CandidateBot(parts[0], modeOf(parts.length > 1 ? parts[1] : "LURK"));
        if (parts.length > 2) for (String kv : parts[2].split(",")) setKnob(b, kv);
        return b;
    }

    static int modeOf(String m) {
        switch (m) {
            case "CENTER": return CandidateBot.CENTER;
            case "EDGE": return CandidateBot.EDGE;
            case "HIDE": return CandidateBot.HIDE;
            case "KITE": return CandidateBot.KITE;
            case "CORNER": return CandidateBot.CORNER;
            default: return CandidateBot.LURK;
        }
    }

    /** The few tuning fields the submission keeps package-private (submit:look=4,holdUntil=0). */
    static void setSubmitKnob(ZimraanHadi z, String kv) {
        String[] p = kv.split("=");
        int v = Integer.parseInt(p[1]);
        switch (p[0]) {
            case "look": z.look = v; break;
            case "endTurn": z.endTurn = v; break;
            case "crateReach": z.crateReach = v; break;
            case "runTurns": z.runTurns = v; break;
            case "holdUntil": z.holdUntil = v; break;
            default: throw new IllegalArgumentException("unknown knob " + p[0]);
        }
    }

    static void setKnob(CandidateBot b, String kv) {
        String[] p = kv.split("=");
        int v = Integer.parseInt(p[1]);
        switch (p[0]) {
            case "look": b.look = v; break;
            case "lurkMin": b.lurkMin = v; break;
            case "lurkMax": b.lurkMax = v; break;
            case "crateReach": b.crateReach = v; break;
            case "endTurn": b.endTurn = v; break;
            case "threatW": b.threatW = v; break;
            case "threatR": b.threatR = v; break;
            case "memory": b.memory = v; break;
            case "dodgePen": b.dodgePen = v; break;
            case "lavaPen": b.lavaPen = v; break;
            case "ammoKeep": b.ammoKeep = v; break;
            case "kiteMin": b.kiteMin = v; break;
            case "onHit": b.onHit = v; break;
            case "evade": b.evade = v; break;
            case "holdUntil": b.holdUntil = v; break;
            case "endMode": b.endMode = v; break;
            case "budgetSafety": b.budgetSafety = v; break;
            case "cornerSlack": b.cornerSlack = v; break;
            case "fleeTurns": b.fleeTurns = v; break;
            default: throw new IllegalArgumentException("unknown knob " + p[0]);
        }
    }

    // ------------------------------------------------------------------ evaluation

    /** {win %, solo win %, avg kills} for the candidate in one field. */
    static double[] eval(Supplier<BaseBot> cand, String field, int games) {
        AtomicInteger wins = new AtomicInteger(), solos = new AtomicInteger();
        AtomicLong kills = new AtomicLong();
        IntStream.range(0, games).parallel().forEach(g -> {
            List<BaseBot> bots = new ArrayList<>();
            BaseBot me = cand.get();
            bots.add(me);
            if (field.equals("MIRROR")) {
                int copies = (BOTS - 1) / 2;
                for (int i = 0; i < copies; i++) bots.add(cand.get());
            }
            fill(bots, field.equals("MIRROR") ? "CLASS" : field);
            int alive = runGame(bots);
            if (me.isAlive) { wins.incrementAndGet(); if (alive == 1) solos.incrementAndGet(); }
            kills.addAndGet(me.kills);
        });
        return new double[]{100.0 * wins.get() / games, 100.0 * solos.get() / games, (double) kills.get() / games};
    }

    /** Top the list up to BOTS with opponents drawn from the field's mix. */
    static void fill(List<BaseBot> bots, String field) {
        Random r = ThreadLocalRandom.current();
        int i = 0;
        while (bots.size() < BOTS) {
            String n = "R" + (i++);
            int pick;
            if (field.startsWith("ONLY")) { bots.add(opponent(field.charAt(4) - '0', n, r)); continue; }
            switch (field) {
                case "WEAK":   pick = r.nextInt(3); break;            // beginners only
                case "STRONG": pick = 3 + r.nextInt(6); break;        // competent only
                default:       pick = r.nextInt(2) == 0 ? r.nextInt(3) : 3 + r.nextInt(6);
            }
            bots.add(opponent(pick, n, r));
        }
    }

    static BaseBot opponent(int pick, String n, Random r) {
        String any = ALL[r.nextInt(4)], common = COMMON[r.nextInt(COMMON.length)];
        switch (pick) {
            case 0: return new Naive(n, common, r.nextBoolean());
            case 1: return new Wanderer(n, common);
            case 2: return new Camper(n, common);
            case 3: return new CenterRush(n, any);
            case 4: return new ZoneKeeper(n, any, 1 + r.nextInt(4), 3 + r.nextInt(8));
            case 5: return new Hunter(n, any);
            case 6: return new Kiter(n, r.nextBoolean() ? "SCOUT" : "SNIPER");
            case 7: return new CrateRunner(n, any);
            default: return new EdgeTank(n, r.nextInt(3) == 0 ? any : "TANK", 165 + r.nextInt(25));
        }
    }

    /** Main's loop, headless. Returns how many bots are alive at the end. */
    static int runGame(List<BaseBot> bots) {
        Arena arena = new Arena(bots);
        try {
            for (int turn = 0; turn < 200; turn++) {
                arena.runTurn(turn);
                int alive = 0;
                for (BaseBot b : bots) if (b.isAlive) alive++;
                if (alive <= 1) break;
            }
        } finally {
            arena.shutdown();
        }
        int alive = 0;
        for (BaseBot b : bots) if (b.isAlive) alive++;
        return alive;
    }

    // ------------------------------------------------------------------ archetype survival

    /** Survival rate of every opponent archetype x class in each field (no candidate). */
    static void archetypes(int games) {
        for (String field : FIELDS) {
            if (field.equals("MIRROR")) continue;
            java.util.Map<String, int[]> tally = new java.util.concurrent.ConcurrentHashMap<>();
            AtomicLong survivors = new AtomicLong(), ended = new AtomicLong();
            IntStream.range(0, games).parallel().forEach(g -> {
                List<BaseBot> bots = new ArrayList<>();
                fill(bots, field);
                int alive = runGame(bots);
                survivors.addAndGet(alive);
                for (BaseBot b : bots) {
                    int[] c = tally.computeIfAbsent(b.getClass().getSimpleName() + "/" + b.botClass, k -> new int[2]);
                    synchronized (c) { c[0]++; if (b.isAlive) c[1]++; }
                }
            });
            System.out.printf("%n%s field: %.2f survivors per game of %d%n", field, survivors.get() / (double) games, BOTS);
            new java.util.TreeMap<>(tally).forEach((k, c) ->
                    System.out.printf("  %-24s n=%6d  survive %5.1f%%%n", k, c[0], 100.0 * c[1] / c[0]));
        }
    }

    // ------------------------------------------------------------------ diagnostics

    /** Candidate subclass that books every hp change as lava, heal, crate or shot. */
    static final class Diag extends CandidateBot {
        int lastHp = -1, turn = -1, lavaDmg, shotDmg, crates, lastShotTurn = -1;
        boolean healed;
        Diag(String cls, int mode) { super(cls, mode); }
        @Override
        public BotAction act(Point p, List<Point> v, int a) {
            turn++;
            if (lastHp >= 0) {
                int exp = healed ? Math.min(maxHp, lastHp + 5) : lastHp;
                int m = turn > 50 ? (turn - 50) / 10 : 0;
                int ring = Math.min(Math.min(p.x, p.y), Math.min(29 - p.x, 29 - p.y));
                if (ring < m) { exp -= 15; lavaDmg += 15; }
                if (hp == maxHp && hp > exp) crates++;
                else if (hp < exp) { shotDmg += exp - hp; lastShotTurn = turn; }
            }
            BotAction r = super.act(p, v, a);
            healed = r.type == MoveType.HEAL;
            lastHp = hp;
            return r;
        }
    }

    static void diag(String spec, int games) {
        String[] parts = spec.split(":");
        int[] edges = {0, 60, 100, 140, 170, 180, 190, 200};
        for (String field : FIELDS) {
            long[] hist = new long[edges.length];
            AtomicLong lava = new AtomicLong(), shot = new AtomicLong(), crates = new AtomicLong();
            AtomicInteger lavaDeaths = new AtomicInteger(), shotDeaths = new AtomicInteger();
            IntStream.range(0, games).parallel().forEach(g -> {
                List<BaseBot> bots = new ArrayList<>();
                Diag me = new Diag(parts[0], modeOf(parts.length > 1 ? parts[1] : "LURK"));
                if (parts.length > 2) for (String kv : parts[2].split(",")) setKnob(me, kv);
                bots.add(me);
                if (field.equals("MIRROR")) for (int i = 0; i < (BOTS - 1) / 2; i++) bots.add(build(spec));
                fill(bots, field.equals("MIRROR") ? "CLASS" : field);
                runGame(bots);
                int dt = me.isAlive ? 200 : me.deathTurn;
                int b = 0;
                while (b + 1 < edges.length && dt >= edges[b + 1]) b++;
                synchronized (hist) { hist[b]++; }
                lava.addAndGet(me.lavaDmg); shot.addAndGet(me.shotDmg); crates.addAndGet(me.crates);
                if (!me.isAlive) {
                    int ring = Math.min(Math.min(me.pos.x, me.pos.y), Math.min(29 - me.pos.x, 29 - me.pos.y));
                    int m = dt > 50 ? (dt - 50) / 10 : 0;
                    if (ring < m && me.lastShotTurn < dt - 1) lavaDeaths.incrementAndGet(); else shotDeaths.incrementAndGet();
                }
            });
            System.out.printf("%-7s %s  death turn:", field, spec);
            for (int i = 0; i < edges.length; i++)
                System.out.printf(" %s%4.1f", i == edges.length - 1 ? "alive=" : "<" + (i + 1 < edges.length ? edges[i + 1] : 200) + "=", 100.0 * hist[i] / games);
            System.out.printf("%n        lava dmg %.0f, shot dmg %.0f, crates %.2f, lava deaths %.1f%%, shot deaths %.1f%%%n",
                    lava.get() / (double) games, shot.get() / (double) games, crates.get() / (double) games,
                    100.0 * lavaDeaths.get() / games, 100.0 * shotDeaths.get() / games);
        }
    }

    /** Each time the candidate loses hp to a shot: who could have fired, from where, when. */
    static void who(String spec, int games) {
        java.util.Map<String, Integer> tally = new java.util.TreeMap<>();
        int[] turnB = new int[21];
        int[] rel = new int[3]; // shooter closer to center than me / same / farther
        int[] distH = new int[6];
        int[] stillMe = new int[2];
        for (int g = 0; g < games; g++) {
            List<BaseBot> bots = new ArrayList<>();
            BaseBot me = build(spec);
            bots.add(me);
            fill(bots, FIELDS[0]);
            Arena arena = new Arena(bots);
            int prevHp = me.hp; Point prevPos = new Point(me.pos.x, me.pos.y);
            for (int turn = 0; turn < 200; turn++) {
                arena.runTurn(turn);
                int alive = 0;
                for (BaseBot b : bots) if (b.isAlive) alive++;
                int m = turn > 50 ? (turn - 50) / 10 : 0;
                int ring = Math.min(Math.min(prevPos.x, prevPos.y), Math.min(29 - prevPos.x, 29 - prevPos.y));
                int lost = prevHp - me.hp - (ring < m ? 15 : 0);
                if (lost > 5 && turn < 200) {
                    turnB[Math.min(20, turn / 10)]++;
                    for (BaseBot b : bots) {
                        if (b == me || (!b.isAlive && b.deathTurn != turn)) continue;
                        int d = Math.abs(b.pos.x - me.pos.x) + Math.abs(b.pos.y - me.pos.y);
                        if (d <= b.visionRange + 1) {
                            tally.merge(b.getClass().getSimpleName() + "/" + b.botClass, 1, Integer::sum);
                            distH[Math.min(5, d)]++;
                            int dcB = Math.abs(b.pos.x - 15) + Math.abs(b.pos.y - 15), dcM = Math.abs(me.pos.x - 15) + Math.abs(me.pos.y - 15);
                            rel[dcB < dcM ? 0 : dcB == dcM ? 1 : 2]++;
                        }
                    }
                    stillMe[me.pos.equals(prevPos) ? 0 : 1]++;
                }
                prevHp = me.hp; prevPos = new Point(me.pos.x, me.pos.y);
                if (alive <= 1 || !me.isAlive) break;
            }
            arena.shutdown();
        }
        System.out.println("possible shooters (within vision+1) when hit: " + tally);
        System.out.println("hits by 10-turn bucket: " + java.util.Arrays.toString(turnB));
        System.out.println("shooter distance histogram 0..5+: " + java.util.Arrays.toString(distH));
        System.out.println("shooter nearer center / same / farther: " + java.util.Arrays.toString(rel));
        System.out.println("I was standing still / had moved: " + java.util.Arrays.toString(stillMe));
    }

    // ------------------------------------------------------------------ timing

    /** Subclass that times every act() call of the real submission (mirrors still sync to it). */
    static final class Timed extends ZimraanHadi {
        long worst, total;
        int calls;
        @Override
        public BotAction act(Point p, List<Point> v, int a) {
            long t0 = System.nanoTime();
            BotAction r = super.act(p, v, a);
            long dt = System.nanoTime() - t0;
            worst = Math.max(worst, dt);
            total += dt;
            calls++;
            if (r == null || r.type == null || (r.type == MoveType.MOVE && r.direction == null))
                throw new IllegalStateException("invalid action");
            return r;
        }
    }

    static void timing(int games) {
        long worst = 0, worstMatch = 0, calls = 0, total = 0;
        for (int g = 0; g < games; g++) {
            List<BaseBot> bots = new ArrayList<>();
            Timed me = new Timed();
            bots.add(me);
            fill(bots, g % 2 == 0 ? "CLASS" : "STRONG");
            runGame(bots);
            worst = Math.max(worst, me.worst);
            worstMatch = Math.max(worstMatch, me.total);
            calls += me.calls;
            total += me.total;
        }
        System.out.printf("%d games, %d act() calls: mean %.1f us, worst call %.2f ms, worst match total %.2f ms%n",
                games, calls, total / 1000.0 / Math.max(1, calls), worst / 1e6, worstMatch / 1e6);
        System.out.println("limits: 100 ms per call, 2000 ms per match");

        // fuzz: junk inputs straight into act(); every answer must be a usable action
        Random r = new Random(1);
        int bad = 0, calls2 = 0;
        long worst2 = 0;
        for (int bot = 0; bot < 200; bot++) {
            ZimraanHadi z = new ZimraanHadi();
            for (int k = 0; k < 220; k++) {
                Point me = r.nextInt(50) == 0 ? null : new Point(r.nextInt(34) - 2, r.nextInt(34) - 2);
                List<Point> vis = null;
                if (r.nextInt(30) != 0) {
                    vis = new ArrayList<>();
                    int n = r.nextInt(100) == 0 ? 500 : r.nextInt(6);
                    for (int i = 0; i < n; i++) vis.add(r.nextInt(40) == 0 ? null : new Point(r.nextInt(40) - 5, r.nextInt(40) - 5));
                }
                long t0 = System.nanoTime();
                BotAction a = z.act(me, vis, r.nextInt(30) - 3);
                worst2 = Math.max(worst2, System.nanoTime() - t0);
                calls2++;
                if (a == null || a.type == null || (a.type == MoveType.MOVE && a.direction == null)) bad++;
            }
        }
        System.out.printf("fuzz: %d junk calls, %d invalid actions, worst call %.2f ms%n", calls2, bad, worst2 / 1e6);
    }
}
