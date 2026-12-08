package arena;

import javax.swing.*;
import java.awt.*;
import java.util.ArrayList;
import java.util.List;

public class ArenaFrame extends JFrame {
    private final Arena arena;
    private final GamePanel gamePanel;
    private final DashboardPanel dashboardPanel;

    private final int CELL_SIZE = 25;

    public ArenaFrame(Arena arena) {
        this.arena = arena;
        this.gamePanel = new GamePanel();
        this.dashboardPanel = new DashboardPanel();

        this.setTitle("Grid Arena 30x30 - Lava Update");
        this.setDefaultCloseOperation(JFrame.EXIT_ON_CLOSE);
        this.setLayout(new BorderLayout());
        this.add(gamePanel, BorderLayout.CENTER);
        this.add(dashboardPanel, BorderLayout.EAST);
        this.pack();
        this.setVisible(true);
        this.setLocationRelativeTo(null);
    }

    public void updateView() {
        gamePanel.repaint();
        dashboardPanel.repaint();
    }

    private class GamePanel extends JPanel {
        public GamePanel() {
            this.setPreferredSize(new Dimension(Arena.GRID_SIZE * CELL_SIZE, Arena.GRID_SIZE * CELL_SIZE));
            this.setBackground(Color.DARK_GRAY);
        }

        @Override
        protected void paintComponent(Graphics g) {
            super.paintComponent(g);

            int margin = 0;
            int turn = arena.getCurrentTurn();
            if (turn > 50) {
                margin = (turn - 50) / 10;
            }
            int maxMargin = Arena.GRID_SIZE / 2;
            if (margin > maxMargin) margin = maxMargin;

            g.setColor(new Color(200, 40, 0));
            g.fillRect(0, 0, getWidth(), getHeight());

            g.setColor(Color.DARK_GRAY);
            int safeX = margin * CELL_SIZE;
            int safeY = margin * CELL_SIZE;
            int safeSize = (Arena.GRID_SIZE - (margin * 2)) * CELL_SIZE;
            g.fillRect(safeX, safeY, safeSize, safeSize);

            g.setColor(Color.LIGHT_GRAY);
            for (Point w : arena.getWalls()) {
                g.fillRect(w.x * CELL_SIZE, w.y * CELL_SIZE, CELL_SIZE, CELL_SIZE);
            }

            Point drop = arena.getSupplyDrop();
            if (drop != null) {
                g.setColor(Color.YELLOW);
                g.fillRect(drop.x * CELL_SIZE, drop.y * CELL_SIZE, CELL_SIZE, CELL_SIZE);
                g.setColor(Color.ORANGE);
                g.drawRect(drop.x * CELL_SIZE + 4, drop.y * CELL_SIZE + 4, CELL_SIZE - 8, CELL_SIZE - 8);
            }

            for (Arena.BotState bot : arena.getBotStates()) {
                Point pos = bot.getPos();
                if (pos == null) continue;

                if (!bot.isAlive()) {
                    g.setColor(Color.BLACK);
                    g.drawLine(pos.x * CELL_SIZE, pos.y * CELL_SIZE, (pos.x + 1) * CELL_SIZE, (pos.y + 1) * CELL_SIZE);
                    g.drawLine((pos.x + 1) * CELL_SIZE, pos.y * CELL_SIZE, pos.x * CELL_SIZE, (pos.y + 1) * CELL_SIZE);
                    continue;
                }

                g.setColor(bot.getColor());
                g.fillOval(pos.x * CELL_SIZE + 2, pos.y * CELL_SIZE + 2, CELL_SIZE - 4, CELL_SIZE - 4);

                g.setColor(Color.BLACK);
                g.drawOval(pos.x * CELL_SIZE + 2, pos.y * CELL_SIZE + 2, CELL_SIZE - 4, CELL_SIZE - 4);

                g.setColor(Color.RED);
                g.fillRect(pos.x * CELL_SIZE + 2, pos.y * CELL_SIZE - 5, CELL_SIZE - 4, 4);
                g.setColor(Color.GREEN);
                int hpWidth = (int) ((bot.getHp() / (double) bot.getMaxHp()) * (CELL_SIZE - 4));
                g.fillRect(pos.x * CELL_SIZE + 2, pos.y * CELL_SIZE - 5, hpWidth, 4);
            }
        }
    }

    private class DashboardPanel extends JPanel {
        public DashboardPanel() {
            this.setPreferredSize(new Dimension(250, Arena.GRID_SIZE * CELL_SIZE));
            this.setBackground(new Color(30, 30, 30));
        }

        @Override
        protected void paintComponent(Graphics g) {
            super.paintComponent(g);
            g.setColor(Color.WHITE);
            g.setFont(new Font("Consolas", Font.BOLD, 16));
            g.drawString("TURN: " + arena.getCurrentTurn(), 10, 20);

            g.drawString("LEADERBOARD", 10, 50);
            g.drawLine(10, 55, 240, 55);

            List<Arena.BotState> sortedBots = new ArrayList<>(arena.getBotStates());
            sortedBots.sort((b1, b2) -> {
                if (!b1.isAlive() && b2.isAlive()) return 1;
                if (b1.isAlive() && !b2.isAlive()) return -1;
                if (b2.getKills() != b1.getKills()) return b2.getKills() - b1.getKills();
                return b2.getHp() - b1.getHp();
            });

            g.setFont(new Font("Consolas", Font.PLAIN, 12));
            int y = 75;
            for (int i = 0; i < sortedBots.size(); i++) {
                if (i >= 20) break;
                Arena.BotState b = sortedBots.get(i);
                if (!b.isAlive()) g.setColor(Color.GRAY);
                else g.setColor(b.getColor());

                String name = b.getName();
                String stats = String.format("%-10s K:%d HP:%d",
                    name.length() > 10 ? name.substring(0, 9) : name, b.getKills(), b.getHp());
                g.drawString((i + 1) + ". " + stats, 10, y);
                y += 18;
            }

            y += 20;
            g.setColor(Color.YELLOW);
            g.setFont(new Font("Consolas", Font.BOLD, 14));
            g.drawString("LOGS", 10, y);
            y += 20;
            g.setColor(Color.LIGHT_GRAY);
            g.setFont(new Font("Consolas", Font.PLAIN, 11));
            for (String log : arena.getEventLog()) {
                g.drawString("> " + log, 10, y);
                y += 16;
            }
        }
    }
}