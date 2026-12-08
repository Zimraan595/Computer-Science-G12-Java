package arena;

import java.awt.Color;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;

/**
 * Visual match viewer. Runs a batch of games (default 20) in one window with your
 * ZimraanHadi in a realistic 22-bot field, then prints a final leaderboard of
 * everyone's wins and kills — same style as Main.java.
 *
 * Optional program arguments:
 *   arg0 = number of games   (default 20)
 *   arg1 = delay in ms/turn  (default 80; bigger = slower/easier to follow)
 */
public class Watch {
    static class BotStats {
        String name;
        int wins = 0;
        int kills = 0;
        BotStats(String name) { this.name = name; }
    }

    static final String[] ALL = {"TANK", "SOLDIER", "SNIPER", "SCOUT"};
    static final Random R = new Random();
    static int ri(int a, int b) { return a + R.nextInt(b - a + 1); }
    static String pick(String[] a) { return a[R.nextInt(a.length)]; }

    public static void main(String[] args) throws InterruptedException {
        int games = args.length > 0 ? Integer.parseInt(args[0]) : 20;
        int delay = args.length > 1 ? Integer.parseInt(args[1]) : 80;

        Map<String, BotStats> stats = new HashMap<>();
        ArenaFrame window = null;

        for (int game = 1; game <= games; game++) {
            List<BaseBot> bots = buildField();
            Arena arena = new Arena(bots);

            if (window == null) { window = new ArenaFrame(arena); window.setVisible(true); }
            else window.setArena(arena);
            window.setTitle("Grid Arena - Game " + game + "/" + games);

            int turn = 0;
            boolean over = false;
            while (!over && turn < 200) {
                arena.runTurn(turn);
                window.updateView();
                int alive = 0;
                for (BaseBot b : bots) if (b.isAlive) alive++;
                if (alive <= 1) over = true; else { Thread.sleep(delay); turn++; }
            }

            // Tally this game into the running totals (wins + kills per bot).
            StringBuilder winners = new StringBuilder();
            for (BaseBot b : bots) {
                stats.putIfAbsent(b.name, new BotStats(b.name));
                BotStats s = stats.get(b.name);
                s.kills += b.kills;
                if (b.isAlive) { s.wins++; if (winners.length() > 0) winners.append(", "); winners.append(b.name); }
            }
            System.out.println("Game " + game + "/" + games + " ended turn " + turn
                    + "  winner(s): " + (winners.length() == 0 ? "none" : winners));
            Thread.sleep(700);   // brief pause so you can see the result
        }

        printLeaderboard(stats, games);
    }

    static void printLeaderboard(Map<String, BotStats> statsMap, int games) {
        System.out.println("\n=========================================");
        System.out.println("       FINAL RESULTS (" + games + " games)");
        System.out.println("=========================================");
        List<BotStats> sorted = new ArrayList<>(statsMap.values());
        sorted.sort((a, b) -> {
            if (b.wins != a.wins) return b.wins - a.wins;   // most wins first
            return b.kills - a.kills;                       // then most kills
        });
        System.out.printf("%-20s | %-5s | %-5s%n", "NAME", "WINS", "KILLS");
        System.out.println("-----------------------------------------");
        for (BotStats s : sorted) {
            System.out.printf("%-20s | %-5d | %-5d%n", s.name, s.wins, s.kills);
        }
        System.out.println("=========================================");
    }

    static List<BaseBot> buildField() {
        List<BaseBot> bots = new ArrayList<>();
        bots.add(new HermitV());
        for (int i = 0; i < 2; i++) bots.add(new EdgeRider("Edge" + i, pick(ALL), ri(1, 5), ri(120, 999), ri(1, 5)));
        for (int i = 0; i < 2; i++) bots.add(new Stalker("Stalk" + i, pick(ALL)));
        for (int i = 0; i < 2; i++) bots.add(new Kiter("Kite" + i, ri(2, 4)));
        for (int i = 0; i < 2; i++) bots.add(new Sharpshooter("Sharp" + i, pick(ALL), ri(2, 6), ri(60, 160)));
        for (int i = 0; i < 3; i++) bots.add(new CrateGrabber("Crate" + i, pick(ALL)));
        for (int i = 0; i < 2; i++) bots.add(new Rusher("Rush" + i, pick(ALL), ri(0, 3)));
        for (int i = 0; i < 4; i++) bots.add(new Wanderer("Wand" + i, pick(ALL), Color.BLUE));
        for (int i = 0; i < 2; i++) bots.add(new Hunter("Hunt" + i, R.nextBoolean() ? "SNIPER" : "SCOUT", Color.RED));
        for (int i = 0; i < 2; i++) bots.add(new Camper("Camp" + i, pick(ALL), Color.CYAN));
        return bots;
    }
}
