package arena;

import java.awt.Color;
import java.util.List;

public abstract class BaseBot {
    public final String name;
    public final String botClass;
    public final Color color;

    // One-way mirror fields synced by Arena (never trusted by the engine)
    public int hp;
    public int maxHp;
    public int ammo;
    public int visionRange;
    public int damage;

    public int kills = 0;
    public int damageDealt = 0;
    public int cratesCollected = 0;
    public int deathTurn = -1;
    public Point pos = new Point(0, 0);
    public boolean isAlive = true;

    public BaseBot(String name, String botClass, Color color) {
        this.name = (name == null || name.isEmpty()) ? "Unknown" : name;
        this.botClass = (botClass == null) ? "SOLDIER" : botClass.toUpperCase();
        this.color = (color == null) ? Color.WHITE : new Color(color.getRGB(), false);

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

    public abstract BotAction act(Point myPos, List<Point> visibleEnemies, int myAmmo);

    public final int distanceTo(Point p) {
        return Math.abs(this.pos.x - p.x) + Math.abs(this.pos.y - p.y);
    }

    public final String getDirectionTo(Point p) {
        if (this.pos.x < p.x) return "RIGHT";
        if (this.pos.x > p.x) return "LEFT";
        if (this.pos.y < p.y) return "DOWN";
        if (this.pos.y > p.y) return "UP";
        return "NONE";
    }

    public final void takeDamage(int dmg) {
        this.hp -= dmg;
        if (this.hp <= 0) {
            this.hp = 0;
            this.isAlive = false;
        }
    }

    @Override
    public final boolean equals(Object o) {
        return super.equals(o);
    }

    @Override
    public final int hashCode() {
        return super.hashCode();
    }

    @Override
    protected final Object clone() throws CloneNotSupportedException {
        throw new CloneNotSupportedException("Cloning bots is not allowed");
    }
}