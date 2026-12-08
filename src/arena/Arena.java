package arena;

import java.awt.Color;
import java.util.*;
import java.util.concurrent.*;

public class Arena {
    // --- SETTINGS ---
    public static final int GRID_SIZE = 30;
    public static final int LAVA_DAMAGE = 15;
    public static final long TURN_TIMEOUT_MS = 100;
    public static final long MAX_TOTAL_TIME_MS = 2000;
    public static final long CONSTRUCTOR_TIMEOUT_MS = 250;

    public int currentTurn = 0;

    // --- AUTHORITATIVE ENGINE STATE ---
    private final List<BotState> botStates = new CopyOnWriteArrayList<>();
    private final List<BotState> graveyardStates = new CopyOnWriteArrayList<>();
    private final List<Point> walls = new ArrayList<>();
    private final List<String> eventLog = new CopyOnWriteArrayList<>();
    private Point supplyDrop = null;

    // --- UNMODIFIABLE PUBLIC MIRRORS (keeps Main.java compatible, blocks mutations) ---
    private final List<BaseBot> aliveMirrorBacking = new CopyOnWriteArrayList<>();
    private final List<BaseBot> graveyardMirrorBacking = new CopyOnWriteArrayList<>();
    public final List<BaseBot> bots = Collections.unmodifiableList(aliveMirrorBacking);
    public final List<BaseBot> graveyard = Collections.unmodifiableList(graveyardMirrorBacking);

    private final ExecutorService actionExecutor = Executors.newCachedThreadPool(r -> {
        Thread t = new Thread(r, "bot-action-worker");
        t.setDaemon(true);
        return t;
    });

    private final Random rand = new Random();

    public static final class BotState {
        private final BaseBot bot;
        private final String name;
        private final String botClass;
        private final Color color;

        private int hp;
        private int maxHp;
        private int ammo;
        private int visionRange;
        private int damage;

        private int kills = 0;
        private int damageDealt = 0;
        private int cratesCollected = 0;
        private int deathTurn = -1;
        private long totalTimeMs = 0;
        private Point pos = null;
        private boolean isAlive = true;

        private BotState(BaseBot bot) {
            this.bot = Objects.requireNonNull(bot, "Bot cannot be null");
            this.name = sanitizeName(bot.name);
            this.botClass = (bot.botClass == null) ? "SOLDIER" : bot.botClass.toUpperCase();
            this.color = (bot.color == null) ? Color.WHITE : new Color(bot.color.getRGB(), false);

            switch (this.botClass) {
                case "TANK":
                    this.hp = 150; this.maxHp = 150; this.ammo = 8;
                    this.visionRange = 1; this.damage = 20;
                    break;
                case "SCOUT":
                    this.hp = 70; this.maxHp = 70; this.ammo = 20;
                    this.visionRange = 4; this.damage = 15;
                    break;
                case "SNIPER":
                    this.hp = 60; this.maxHp = 60; this.ammo = 5;
                    this.visionRange = 3; this.damage = 40;
                    break;
                default: // SOLDIER
                    this.hp = 100; this.maxHp = 100; this.ammo = 10;
                    this.visionRange = 2; this.damage = 20;
                    break;
            }
        }

        private static String sanitizeName(String raw) {
            if (raw == null) return "Unknown";
            String cleaned = raw.replaceAll("[^\\x20-\\x7E]", "").trim();
            if (cleaned.isEmpty()) return "Unknown";
            return cleaned.length() > 20 ? cleaned.substring(0, 20) : cleaned;
        }

        private void takeDamage(int dmg) {
            if (dmg <= 0 || !isAlive) return;
            this.hp -= dmg;
            if (this.hp <= 0) {
                this.hp = 0;
                this.isAlive = false;
            }
        }

        private void eliminate() {
            this.hp = 0;
            this.isAlive = false;
        }

        private void syncToBot() {
            bot.hp = this.hp;
            bot.maxHp = this.maxHp;
            bot.ammo = this.ammo;
            bot.visionRange = this.visionRange;
            bot.damage = this.damage;
            bot.kills = this.kills;
            bot.damageDealt = this.damageDealt;
            bot.cratesCollected = this.cratesCollected;
            bot.deathTurn = this.deathTurn;
            bot.isAlive = this.isAlive;
            bot.pos = (this.pos == null) ? new Point(0, 0) : new Point(this.pos.x, this.pos.y);
        }

        public String getName() { return name; }
        public String getBotClass() { return botClass; }
        public Color getColor() { return color; }
        public int getHp() { return hp; }
        public int getMaxHp() { return maxHp; }
        public int getAmmo() { return ammo; }
        public int getVisionRange() { return visionRange; }
        public int getDamage() { return damage; }
        public int getKills() { return kills; }
        public int getDamageDealt() { return damageDealt; }
        public int getCratesCollected() { return cratesCollected; }
        public int getDeathTurn() { return deathTurn; }
        public boolean isAlive() { return isAlive; }
        public Point getPos() { return pos == null ? null : new Point(pos.x, pos.y); }
    }

    /**
     * Optional helper for Main.java: constructs a bot under a strict timeout
     * so a malicious constructor cannot hang or crash match startup.
     */
    public static BaseBot createSafeBot(Callable<BaseBot> factory) {
        ExecutorService initPool = Executors.newSingleThreadExecutor(r -> {
            Thread t = new Thread(r, "bot-init-worker");
            t.setDaemon(true);
            return t;
        });
        Future<BaseBot> future = initPool.submit(factory);
        try {
            return future.get(CONSTRUCTOR_TIMEOUT_MS, TimeUnit.MILLISECONDS);
        } catch (Throwable t) {
            future.cancel(true);
            return null;
        } finally {
            initPool.shutdownNow();
        }
    }

    public Arena(List<BaseBot> initialBots) {
        if (initialBots != null) {
            for (BaseBot b : initialBots) {
                if (b != null) {
                    botStates.add(new BotState(b));
                }
            }
        }
        createWalls();
        assignSpawnPoints();
        syncPublicMirrors();
    }

    public int getCurrentTurn() {
        return currentTurn;
    }

    public List<BotState> getBotStates() {
        return Collections.unmodifiableList(new ArrayList<>(botStates));
    }

    public List<BotState> getGraveyardStates() {
        return Collections.unmodifiableList(new ArrayList<>(graveyardStates));
    }

    public List<Point> getWalls() {
        List<Point> copy = new ArrayList<>(walls.size());
        for (Point w : walls) copy.add(new Point(w.x, w.y));
        return Collections.unmodifiableList(copy);
    }

    public Point getSupplyDrop() {
        return supplyDrop == null ? null : new Point(supplyDrop.x, supplyDrop.y);
    }

    public List<String> getEventLog() {
        return Collections.unmodifiableList(new ArrayList<>(eventLog));
    }

    public void shutdown() {
        actionExecutor.shutdownNow();
    }

    private void createWalls() {
        for (int i = 0; i < 45; i++) {
            int wx = rand.nextInt(GRID_SIZE);
            int wy = rand.nextInt(GRID_SIZE);
            if (wx == GRID_SIZE / 2 && wy == GRID_SIZE / 2) continue;
            walls.add(new Point(wx, wy));
        }
    }

    private void assignSpawnPoints() {
        Point center = new Point(GRID_SIZE / 2, GRID_SIZE / 2);

        for (BotState s : botStates) {
            Point chosen = null;

            for (int attempts = 0; attempts < 500; attempts++) {
                Point p = new Point(rand.nextInt(GRID_SIZE), rand.nextInt(GRID_SIZE));
                if (isWall(p) || isOccupied(p)) continue;

                double distToCenter = Math.hypot(p.x - center.x, p.y - center.y);
                if (attempts < 400 && distToCenter < 10) continue;

                if (attempts < 200) {
                    boolean tooClose = false;
                    for (BotState other : botStates) {
                        if (other != s && other.pos != null) {
                            if (Math.hypot(p.x - other.pos.x, p.y - other.pos.y) < 5) {
                                tooClose = true;
                                break;
                            }
                        }
                    }
                    if (tooClose) continue;
                }

                chosen = p;
                break;
            }

            // Deterministic fallback so spawning can never infinite-loop
            if (chosen == null) {
                outer:
                for (int x = 0; x < GRID_SIZE; x++) {
                    for (int y = 0; y < GRID_SIZE; y++) {
                        Point candidate = new Point(x, y);
                        if (!isWall(candidate) && !isOccupied(candidate)) {
                            chosen = candidate;
                            break outer;
                        }
                    }
                }
            }

            if (chosen != null) {
                s.pos = chosen;
            } else {
                s.eliminate();
            }
        }
    }

    public void runTurn(int turnCount) {
        this.currentTurn = turnCount;

        // --- SAFE SHUFFLE ---
        List<BotState> shuffled = new ArrayList<>(botStates);
        Collections.shuffle(shuffled);
        botStates.clear();
        botStates.addAll(shuffled);

        // 1. LAVA DAMAGE
        int safeMargin = 0;
        if (turnCount > 50) {
            safeMargin = (turnCount - 50) / 10;
        }

        for (BotState s : botStates) {
            if (!s.isAlive) continue;

            if (s.pos.x < safeMargin || s.pos.x >= GRID_SIZE - safeMargin ||
                s.pos.y < safeMargin || s.pos.y >= GRID_SIZE - safeMargin) {
                s.takeDamage(LAVA_DAMAGE);
                log(s.name + " burned in lava!");
            }
        }

        // 2. SUPPLY DROP (Every 45 turns)
        if (turnCount > 0 && turnCount % 45 == 0 && supplyDrop == null) {
            supplyDrop = new Point(GRID_SIZE / 2, GRID_SIZE / 2);
            log("SUPPLY DROP INCOMING AT CENTER!");
        }

        // 3. PROCESS BOT ACTIONS (with per-turn timeout + cumulative CPU budget)
        List<BotState> aliveBots = new ArrayList<>();
        for (BotState s : botStates) {
            if (s.isAlive) aliveBots.add(s);
        }

        for (BotState actor : aliveBots) {
            if (!actor.isAlive) continue;

            List<Point> visibleEnemies = new ArrayList<>();
            for (BotState enemy : botStates) {
                if (enemy != actor && enemy.isAlive &&
                    manhattanDistance(actor.pos, enemy.pos) <= actor.visionRange) {
                    visibleEnemies.add(new Point(enemy.pos.x, enemy.pos.y));
                }
            }

            final Point posSnapshot = new Point(actor.pos.x, actor.pos.y);
            final List<Point> enemiesSnapshot = Collections.unmodifiableList(visibleEnemies);
            final int ammoSnapshot = actor.ammo;

            actor.syncToBot();
            BotAction action = executeBotTurnWithTimeout(actor, posSnapshot, enemiesSnapshot, ammoSnapshot);
            actor.syncToBot();

            if (actor.isAlive && action != null) {
                processAction(actor, action);
            }
        }

        // 4. CLEANUP DEAD BOTS
        for (BotState s : new ArrayList<>(botStates)) {
            if (!s.isAlive) {
                s.deathTurn = turnCount;
                graveyardStates.add(s);
                botStates.remove(s);
                log(s.name + " has been eliminated.");
            }
        }

        syncPublicMirrors();
    }

    private BotAction executeBotTurnWithTimeout(
            BotState actor, Point posSnapshot, List<Point> enemiesSnapshot, int ammoSnapshot) {
        long startNanos = System.nanoTime();
        Future<BotAction> future = actionExecutor.submit(() ->
            actor.bot.act(posSnapshot, enemiesSnapshot, ammoSnapshot)
        );

        try {
            BotAction result = future.get(TURN_TIMEOUT_MS, TimeUnit.MILLISECONDS);
            long elapsedMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startNanos);
            actor.totalTimeMs += elapsedMs;
            if (actor.totalTimeMs > MAX_TOTAL_TIME_MS) {
                actor.eliminate();
                log(actor.name + " EXCEEDED TOTAL CPU BUDGET! Disqualified.");
                return null;
            }
            return result;
        } catch (TimeoutException e) {
            future.cancel(true);
            actor.eliminate();
            log(actor.name + " TIMED OUT (>" + TURN_TIMEOUT_MS + "ms)! Disqualified.");
            return null;
        } catch (ExecutionException e) {
            Throwable cause = e.getCause();
            if (cause instanceof Error) {
                actor.eliminate();
                log(actor.name + " FATAL ERROR (" + cause.getClass().getSimpleName() + ")! Disqualified.");
            } else {
                log(actor.name + " CRASHED! Skipping turn.");
            }
            return null;
        } catch (InterruptedException e) {
            future.cancel(true);
            Thread.currentThread().interrupt();
            return null;
        }
    }

    private void processAction(BotState actor, BotAction act) {
        if (act == null || act.type == null) return;

        switch (act.type) {
            case HEAL:
                actor.hp = Math.min(actor.hp + 5, actor.maxHp);
                return;

            case SCAN:
            case WAIT:
                return;

            case ATTACK:
                if (actor.ammo <= 0) return;
                actor.ammo--;
                if (isWithinBounds(act.target) &&
                    manhattanDistance(actor.pos, act.target) <= actor.visionRange) {
                    for (BotState target : botStates) {
                        if (target != actor && target.isAlive && target.pos.equals(act.target)) {
                            target.takeDamage(actor.damage);
                            actor.damageDealt += actor.damage;
                            if (!target.isAlive) actor.kills++;
                            log(actor.name + " hit " + target.name);
                            break;
                        }
                    }
                }
                return;

            case MOVE:
                if (act.direction == null) return;
                Point newPos = new Point(actor.pos.x, actor.pos.y);
                switch (act.direction) {
                    case "UP":    newPos.y--; break;
                    case "DOWN":  newPos.y++; break;
                    case "LEFT":  newPos.x--; break;
                    case "RIGHT": newPos.x++; break;
                    default: return;
                }

                if (isValidMove(newPos)) {
                    actor.pos = newPos;
                    if (supplyDrop != null && actor.pos.equals(supplyDrop)) {
                        actor.hp = actor.maxHp;
                        actor.ammo += 10;
                        actor.cratesCollected++;
                        log(actor.name + " looted the crate!");
                        supplyDrop = null;
                    }
                }
                return;
        }
    }

    private void syncPublicMirrors() {
        List<BaseBot> alive = new ArrayList<>(botStates.size());
        for (BotState s : botStates) {
            s.syncToBot();
            alive.add(s.bot);
        }
        aliveMirrorBacking.clear();
        aliveMirrorBacking.addAll(alive);

        List<BaseBot> dead = new ArrayList<>(graveyardStates.size());
        for (BotState s : graveyardStates) {
            s.syncToBot();
            dead.add(s.bot);
        }
        graveyardMirrorBacking.clear();
        graveyardMirrorBacking.addAll(dead);
    }

    private static boolean isWithinBounds(Point p) {
        return p != null && p.x >= 0 && p.x < GRID_SIZE && p.y >= 0 && p.y < GRID_SIZE;
    }

    private static long manhattanDistance(Point a, Point b) {
        return Math.abs((long) a.x - (long) b.x) + Math.abs((long) a.y - (long) b.y);
    }

    private boolean isValidMove(Point p) {
        if (!isWithinBounds(p)) return false;
        if (isWall(p)) return false;
        if (isOccupied(p)) return false;
        return true;
    }

    private boolean isWall(Point p) {
        for (Point w : walls) if (w.equals(p)) return true;
        return false;
    }

    private boolean isOccupied(Point p) {
        for (BotState s : botStates) {
            if (s.isAlive && s.pos != null && s.pos.equals(p)) return true;
        }
        return false;
    }

    private void log(String s) {
        eventLog.add(0, s);
        if (eventLog.size() > 10) eventLog.remove(eventLog.size() - 1);
    }
}