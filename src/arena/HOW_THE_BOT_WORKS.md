# How the Bot Works (`ZimraanHadi`)

A plain-language guide to what the Grid Arena bot does and how it does it. Skim the headings to see **what** it does; read a section to see **how**.

---

## The one-sentence idea

It is a **Tank that wins by outlasting everyone, not by out-fighting them.** It hides, heals, and lets the lava and the other bots destroy each other, then is one of the last ones standing.

Tank stats (chosen on purpose): 150 HP, vision 1 tile, 20 damage, 8 ammo. The huge health pool is the whole point; the tiny vision is the price, and the strategy is built around hiding that weakness.

---

## Core strategy: wait, don't fight

**What it does:** it avoids the chaotic early game entirely. It stays near where it spawned, keeps still, and only moves when it has to.

**How it works:** every move makes it visible and gives someone a shot, and with vision 1 it can't see who's shooting back. So moving is dangerous and sitting is safe. Most other bots rush toward the center and brawl, or wander into the lava on their own — the bot just lets that happen. It counts the turns itself (its `act()` method is called once per turn) so it always knows how far into the game it is.

---

## Living in the lava (the "hermit" trick)

**What it does:** late in the game it deliberately sits *inside* the lava and heals, while everyone else is crammed into the shrinking safe center fighting.

**How it works:** this is the bot's cleverest move, and it comes from the game's own numbers. Lava does **8 damage per turn**, and the HEAL action restores **5 HP per turn**. So a bot that heals every turn while standing in lava only loses a net **3 HP per turn** — and with 150 HP, a Tank can survive roughly **45 turns** in the lava. Each turn the bot runs a small "can I afford this?" check: *if I sit on this exact tile and heal every turn until the game ends (turn 200), will I still have about 10 HP left?* Around turn 150–160 the answer becomes yes, so it stops and camps in the lava. Everyone hunting for safety is piled into the center shooting each other; the bot is off in the fire where nobody else wants to be, quietly topping up its health.

---

## Dodging shots it can't see

**What it does:** when something is shooting it from a distance it can't see, it figures out roughly where the shooter is and steps out of the line of fire. This single behavior is worth about **20 percentage points** of win rate.

**How it works:** the bot predicts its own health each turn — "I healed, so I should be at X; I'm standing in lava, so subtract 8." If its real HP is **lower than that prediction** and it can see no enemy, the only explanation is that an unseen bot (2–4 tiles away, since attacks have unlimited range) is shooting it. It keeps a small internal **map of where that shooter probably is**, based on the direction the damage is coming from, and takes a step away from that area. It's essentially echo-locating its attacker from the damage alone.

---

## Fighting

**What it does:** when it actually sees an enemy, it shoots the nearest one. If it's cornered with no ammo, it heals instead.

**How it works:** because the Tank's vision is only 1 tile, any enemy it can see is right next to it — so "shoot the nearest visible enemy" always means a point-blank shot, and it always takes it when it has ammo. (Attacks in this game have unlimited range and ignore walls, but the bot can only *aim* at enemies it can see, so in practice it fires at whatever is adjacent.) If an enemy is next to it and it's out of ammo, there's nothing better to do than heal and tank the hits with its big HP pool.

---

## Grabbing the supply crate

**What it does:** it picks up the center supply drop (full heal + 10 ammo) when it's worth the detour.

**How it works:** a crate appears at the center `(15,15)` every 45 turns, and you only collect it by **moving onto that tile** (sitting there doesn't count). So the bot only goes for it when three things are true: it's already close, the crate is freshly dropped, and it actually needs the health or ammo. Otherwise the exposure of walking into the center isn't worth it, and it stays hidden.

---

## Moving around and learning the walls

**What it does:** it navigates around the arena's walls without being told where they are.

**How it works:** the game never hands the bot a map of the walls. So it learns them by trying: if it attempts to move onto a tile and its position *doesn't change*, and there was no enemy there to block it, that tile must be a **wall** — and it remembers it. It then plans its routes with a **breadth-first search (BFS)** around the walls it has discovered, so it takes real paths instead of walking face-first into obstacles.

---

## Reading the field at the start (runtime opponent analysis)

**What it does:** on the very first turn, it takes a quick look at the other bots to adjust one of its own settings to the kind of field it's in.

**How it works:** the competition rules allow a bot to read the other bots *while the match is running*. This bot uses the mildest, safest form of that: a small helper (`FieldReader`) opens the other bots' `.java` files **as plain text** and scans them. It counts how many bots of each class there are and how many appear to move randomly ("roamers"). If at least 40% of the field looks like random movers, it dodges **2 steps** instead of 1 when shot (random bots are more likely to blunder back into you, so a bigger step helps). That's the whole effect — worth about +3% against beginner-heavy fields and +0.5% on average.

**What it deliberately does NOT do:** it does not read the other bots' live state out of the machine's memory, and it does not run their code to simulate them. Both are allowed by the rules, but the first isn't actually possible for a normal bot in this engine, and the second adds complexity and risk for almost no gain against the field we expect. So the bot sticks to reading source text, with strict limits (see next section).

---

## Safety and staying inside the rules

**What it does:** it can never crash the match, never hang it, and never breaks the one hard competition rule.

**How it works:**
- The entire `act()` method is wrapped in a catch-all, so if anything ever goes wrong it falls back to a safe action instead of throwing. It never returns an empty or invalid move.
- The field-reading is tightly capped — it looks at most 3 folders deep, 80 files, 3 MB of text, and 200 milliseconds, and if anything fails it just uses its defaults. It never writes or runs anything, and it skips its own file (even after the teacher renames the class).
- It only ever **reads** other bots — it never changes another bot's fields or anything else in the arena, which is the one thing that gets you disqualified.
- It was stress-tested with 60,000 calls of deliberately bad input (empty lists, off-grid points, huge enemy lists) with no crashes, and its slowest single turn was 11 milliseconds.

---

## How well it does (in simulation)

Measured as 1 bot in a 22-bot game, win = still alive at the end, averaged over several opponent types (these are *modeled* opponents, not the real classmates, so treat them as a strong signal, not a guarantee):

| Opponent field | Win rate |
|---|---|
| Beginner-ish mix | ~79% |
| Guess at the real class | ~66% |
| Strong bots only | ~57% |
| Evolved bots | ~71% |
| Copies of itself | ~58% |
| **Average** | **~66%** |

For comparison, the earlier center-camping Tank averaged about **32%**, and a purely random bot wins about **3%** (1 in 30). It also finished first when the field was resized to 18 and 26 bots.

---

## Known weaknesses

**What can beat it:** about 9–16% of its losses happen in the first 30 turns — a bot walking in from its own spawn passes 2–4 tiles away and shoots the Tank, which (vision 1) can't see it to shoot back. Its hardest specific matchups are bots that ride the shrinking lava edge (~36% win for us), lava-aware hunters (~43%), and keep-away Scouts (~39%). These only matter if a lot of classmates happen to build those; against a normal mixed field it's well ahead.

---

## Possible next improvement (not yet in the bot)

A tested-but-not-yet-added tweak: when the bot notices it's **taking fire while sitting in the lava**, stop treating that lava tile as "affordable" and relocate toward the never-burning center core instead of healing in place. In side tests this added about +2% against edge-riders and +1% elsewhere with no downside. It's a safe, small gain if you want to fold it in.
