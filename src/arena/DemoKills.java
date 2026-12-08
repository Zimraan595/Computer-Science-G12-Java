package arena;

import java.util.ArrayList;
import java.util.List;

public class DemoKills {
    public static void main(String[] args) {
        int games = args.length > 0 ? Integer.parseInt(args[0]) : 300;
        int wins = 0, killSum = 0, elimSum = 0;
        for (int g = 0; g < games; g++) {
            List<BaseBot> bots = new ArrayList<>();
            ExploitDemo me = new ExploitDemo();
            bots.add(me);
            EdgeTest.addMix(bots, 2);          // 2 edge-riders + 19 mixed = 21 opponents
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
            killSum += me.kills;
            int dead = 0;
            for (BaseBot b : bots) if (!b.isAlive) dead++;
            elimSum += dead;
        }
        System.out.printf("games=%d  win=%.1f%%  avg reaper kills=%.1f  avg total eliminated=%.1f  reaper share=%.0f%%%n",
            games, 100.0 * wins / games, (double) killSum / games, (double) elimSum / games,
            100.0 * killSum / Math.max(1, elimSum));
    }
}
