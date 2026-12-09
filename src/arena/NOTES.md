# Grid Arena bot - notes (locked-down engine, lava 15, attacks limited to vision)

## TL;DR

* **Submission:** `ZimraanHadi.java`, a **TANK that rides the corner of the shrinking safe square**.
* **Validator:** `[PASS] ZimraanHadi.java`.
* **Time budget:** the worst `act()` call measured was 0.30 ms (limit 100 ms). The worst whole match was 10.6 ms (limit 2000 ms).
* **Fuzz test:** 44,000 calls with junk inputs (null position, null list, 500-enemy list, out-of-grid points, negative ammo) gave 0 invalid actions.
* **Win rates:** in 22-bot games it is alive at the end in **34.9%** of games, averaged over 4 fields. The best of the other strategies reached 24%. A typical opponent survives about 6% of games, because only about 1.3 of 22 bots are alive at the end.

| field (22 bots, 4000 games each) | WEAK | CLASS | STRONG | MIRROR | AVG |
|---|---|---|---|---|---|
| **ZimraanHadi (submitted)** | **57.7%** | **37.7%** | **28.0%** | **16.1%** | **34.9%** |
| same strategy as SNIPER | 48.5% | 31.6% | 24.8% | 7.6% | 28.1% |
| best non-corner candidate (TANK edge rider, tuned) | 41.1% | 26.2% | 22.0% | 7.7% | 24.3% |

"Win" means alive when the game ends, as `Main` reads it (`b.isAlive`): every survivor at turn 200 counts. The harness also prints *solo*, the share of games won as the only survivor, which is 25.8% for the submission.

## Run it (PowerShell, from the repo root)

```powershell
javac -nowarn -d out/arena src/arena/*.java
```
```powershell
java -cp out/arena arena.BotSubmissionValidator src/arena/ZimraanHadi.java
```
```powershell
java -cp out/arena arena.Tourney 2000 submit
```
The last command runs the one-line tournament: 2000 games per field, four fields, about 1-2 minutes on 16 cores. Other reports:

* `java -cp out/arena arena.Tourney 300 time`: timing of every `act()` call in real games, plus the junk-input fuzz test.
* `java -cp out/arena arena.Tourney 2000 submit submit:look=3`: the submission with one tuning knob changed.
* `java -cp out/arena arena.Tourney 1500 TANK:CORNER:cornerSlack=0 SCOUT:KITE`: candidate strategies, as `CLASS:MODE[:knob=v,...]`.
* `java -cp out/arena arena.Tourney 1000 arch`: survival rate of every opponent archetype and class, with no candidate in the game.
* `java -cp out/arena arena.Tourney 1500 diag SPEC`: death-turn histogram, and lava vs shot damage.
* `java -cp out/arena arena.Tourney 400 who SPEC`: each time SPEC is shot, which bots were in range, how far away, and when.
* Add `bots=N` to change the field size, and `fields=CLASS,STRONG` to pick fields.

## Files (`src/arena`, package `arena`)

| file | what |
|---|---|
| `ZimraanHadi.java` | **the submission** |
| `Tourney.java` | headless tournament runner (new Arena API; not a submission) |
| `Rivals.java` | 9 opponent archetypes for the harness (not a submission) |
| `CandidateBot.java` | every strategy tried, selectable by mode and knobs (harness only) |
| `Arena`, `BaseBot`, `GameEngine`, `Point`, `ArenaFrame`, `BotSubmissionValidator` | the teacher's engine, untouched |
| `NOTES_OLD_ENGINE.md` | the notes for the old engine (unlimited-range attacks, writable stats), kept for history |
| `ReconBot.java`, `HOW_THE_BOT_WORKS.md`, `EXPLOIT_EXPLAINED.md` | not written by me, left untouched. `HOW_THE_BOT_WORKS.md` describes the old lava-hermit bot. `ReconBot` writes a file, so it would fail the validator, but it compiles. |

Deleted because they no longer compile against the new engine or are obsolete:

* the exploit demos: `ExploitDemo`, `ExploitSniper`, `ExploitJuggernaut`, `ExploitWatch`, `DemoKills`
* the old bots: `HermitV`, `LegacyTank`
* the old harness: `SimRunner`, `Lab`, `Watch`, `EdgeTest`, `Gene`, `Evolve`, `Opponents`, `Bots`

They are still in git history if ever needed. `javac src/arena/*.java` now compiles cleanly.

## What the new engine changes (read from the source)

* **Stats are mirrors.**
  * The real hp, ammo and position live in the Arena's private `BotState`, and are copied into the bot before each `act()`.
  * Reading `hp`, `maxHp` and `visionRange` is fine and is used for hit detection.
  * The bot never assigns them (the validator bans it).
* **Attack range equals vision range.**
  * The engine only ever passes enemies within your vision, so every visible enemy can be hit, and every shot hits: the attack resolves immediately.
  * An ATTACK still spends ammo even if nothing is on the target tile.
* **A failed move means a wall.**
  * Visibility is computed right before your `act()` and your move resolves right after it, with nothing in between.
  * So a move into a tile where you saw no enemy can only fail because of a wall or the grid edge, and the bot marks a wall on the first failure.
  * A move into a tile with a visible enemy is just blocked for 2 turns.
* **Turn order within a turn:**
  1. Lava hits everyone (margin `(turn-50)/10`, so ring r burns from turn 60+10r).
  2. The crate drops on turns that are multiples of 45.
  3. Each bot acts once, in shuffled order.
  4. The dead are removed.
* **The crate** is collected only by MOVING onto (15,15). Standing on it when it drops does nothing.
* **The game** loops turns 0..199 and stops early when at most 1 bot is alive.
* **Spawns** are random tiles at least 10 (Euclidean) from the center and usually at least 5 from each other, so **everyone starts on the outer rim**.

## The strategy (what `ZimraanHadi` does each turn)

1. **Bookkeeping.**
   * Count turns.
   * Mark a wall when a move into an empty tile failed.
   * Work out whether hp fell by more than lava explains (after accounting for last turn's heal or a crate). If so, an unseen enemy shot us.
   * Track the crate: it is up from each turn that is a multiple of 45, and assumed gone when someone is seen on (15,15) or after 12 turns.
2. **Shoot** the nearest visible enemy if we have ammo. A Tank sees only adjacent tiles, and adjacent shooting won the trading-vs-retreating test.
3. **Opening:** sit and heal until turn 25 while the rim crowd walks to the middle.
4. **On the crate:** if we stand on (15,15) when a crate drops, step off so we can step back on.
5. **Shot by someone unseen:** run toward the center for 4 turns. A shooter stands still while it fires, so moving either breaks its line of sight or walks us next to it, where we can shoot back.
6. **Otherwise, walk** (BFS over the learned walls) to the goal:
   * a fresh crate, if we are within 6 steps of the center;
   * otherwise, from turn 178, a tile of the never-burning center 2x2;
   * otherwise, **the nearest corner of the safe square as it will be 5 turns from now**: tile (m, m) and its mirrors, where m = lava margin at turn+5.

   Each step is scored by BFS distance, minus 60 for a tile that burns next turn, minus 15 per ring outside the safe zone, and minus 15 for standing still right after an unseen hit. Staying put means HEAL.

**Why corners work.**
* A corner tile has 2 open neighbours instead of 4.
* Only about 15 tiles are within shooting range (4) of a corner, against 41 in open ground.
* Nobody passes through a corner on the way to the center.
* The safe square's corner moves one step diagonally inward every 10 turns, so the bot is always as far from the brawl as the lava allows.

## Candidate strategies (all in `CandidateBot.java`)

Every mode shares the same plumbing:
* shoot the nearest visible enemy;
* stay inside the zone of turn+`look`;
* learn walls;
* grab nearby crates;
* go to the 2x2 from turn 178.

Five ideas went in at the start and two came out of the diagnostics:

| mode | idea |
|---|---|
| CENTER | rush the 2x2 and hold it (the obvious play: it is the only safe ground) |
| LURK | hover 2-4 steps from the center, grab every crate, step in late |
| EDGE | ride the inside edge of the shrinking zone, away from the crowd |
| HIDE | stay anywhere in the zone, move only to avoid recently seen enemies |
| KITE | long-vision play: back off from enemies within 2, shoot at max range |
| CORNER | (added after diagnostics) ride the corner of the safe square |

### Round 1: every mode x every class (1500 games per cell, 22 bots, AVG of 4 fields)

| mode | TANK | SOLDIER | SNIPER | SCOUT |
|---|---|---|---|---|
| CENTER | 4.2% | 3.2% | 6.3% | 9.4% |
| LURK | 7.3% | 5.2% | 8.3% | 8.5% |
| EDGE | **20.7%** | 16.6% | 18.1% | 13.6% |
| HIDE | 18.5% | 14.5% | 15.5% | 11.2% |
| KITE | 11.9% | 8.2% | 10.6% | 12.4% |

Center play is a slaughter: 90%+ of center candidates die before turn 60, because half the field converges on the middle.

`arch` shows only about 1.3 of 22 bots are alive at the end, so a random bot survives about 6% of games. Of the archetypes, crate-running Tanks and kiting Scouts survive best, at 12-20%.

### Round 2: what kills the edge rider (`diag`, `who`)

* TANK:EDGE still died **before turn 60 in 30-40%** of games, almost all to shots.
* Hits peaked in turns 0-20, with the shooter **adjacent** about 45% of the time. Everyone spawns on the rim, so the rim is crowded early.
* Even against nothing but walk-to-the-center Campers, 27% of deaths came before turn 60. A Camper that spots you from up to 4 tiles away stops and fires until its ammo runs out, and a vision-1 Tank cannot see it.

Fixes tried (1000 games per cell, AVG):

| change | AVG |
|---|---|
| TANK:EDGE baseline | 20.6% |
| `look=0` (follow the zone exactly) | 13.1% (bad) |
| `look=5` | 22.3% |
| unseen hit: run in a random direction (onHit=1) | 21.2% |
| unseen hit: **charge toward the center** (onHit=2) | 22.9% |
| look=5 + charge | **24.3%** |
| + `evade=1` (step back from adjacent enemies instead of shooting) | 24.1% (kills drop by half: no gain) |
| SCOUT:EDGE with evade=3 (back off from anything within 3) | 21.4% (was 13.6%) |
| SNIPER:EDGE with evade=2 | 22.6% |
| threat-map weight 0 / 3 / 8 | 21.4 / 20.6 / 19.4% |
| endTurn 170 / 178 / 186 / 192 | 20.3 / 20.6 / 20.1 / 20.8% (no effect) |
| crate reach 0 / 6 / 12 | 20.0 / 20.6 / 19.8% (no effect) |

### Round 3: corners

| candidate (1000-4000 games per cell) | AVG |
|---|---|
| TANK:CORNER, within 1 of the zone corner (`cornerSlack=1`) | 25.0% |
| TANK:CORNER, **exact corner tile** (`cornerSlack=0`) | **33.5-35.5%** |
| TANK:CORNER, cornerSlack 2 / 3 | 24.8 / 23.2% |
| SNIPER / SCOUT / SOLDIER on the exact corner | 28.7 / 20.2 / 22.8% |
| exact corner + lava-budget finish (sit at the 4x4 corner in lava if hp covers it) | 23.8% at slack 1, no gain |
| + hold at spawn until turn 25 (4000 games) | 34.7% vs 33.8% |
| threat map off (4000 games) | 33.7% vs 33.8%: removed, simpler code |

The class choice comes from this data, not from an assumption. TANK beats SNIPER by 6-7 points on the same plan: 150 hp absorbs the shots it cannot see coming, and sits out lava longer.

### Plateau check: the submission with one knob changed (2000 games per cell, AVG; default 34.9%)

| knob | values tried -> AVG |
|---|---|
| look (default 5) | 3 -> 31.6%, 7 -> 33.5% |
| endTurn (default 178) | 170 -> 32.8%, 186 -> 33.7% |
| crateReach (default 6) | 0 -> 34.1%, 10 -> 34.6% |
| runTurns (default 4) | 2 -> 31.9%, 8 -> 33.8% |
| holdUntil (default 25) | 0 -> 33.4%, 40 -> 34.4% |

No single change beats the defaults by more than the noise (about +-0.5 points on the average), so the tuning has plateaued.

### Field size (2000 games per cell, AVG of 4 fields)

| bots per game | 12 | 18 | 22 | 26 | 30 |
|---|---|---|---|---|---|
| ZimraanHadi | 42.7% | 36.8% | 34.9% | 32.5% | 30.2% |
| TANK:EDGE | 29.3% | 23.3% | 24.3%* | 19.4% | 18.1% |

\* tuned version.

The corner plan stays about 12 points ahead at every field size.

## Opponent fields (`Rivals.java`; classes randomised every game)

* **Beginners:**
  * `Naive`: shoots what it sees, else `getDirectionTo(center)`, with no wall handling (half of them try a random step when stuck).
  * `Wanderer`: random walk and shoot; sometimes notices lava.
  * `Camper`: BFS to the center and sits.
* **Competent** (all lava aware, all learn walls, all go to the 2x2 late):
  * `CenterRush`: holds the 2x2 and steps onto crates.
  * `ZoneKeeper`: roams the zone with a buffer, heals, grabs close crates.
  * `Hunter`: chases the last enemy seen.
  * `Kiter`: Scout or Sniper; backs off from anything within 2 and shoots at max range.
  * `CrateRunner`: hovers near the center and dashes for every crate.
  * `EdgeTank`: rides the zone edge near its spawn and enters late.
* **Fields:**
  * WEAK: beginners only.
  * CLASS: half beginners, half competent (my best guess at the real class).
  * STRONG: competent only.
  * MIRROR: half the field are copies of the candidate. This tests what happens if others copy the idea: copies fight over 4 corners. It is the weakest field, and the submission still survives 16%, about 3x a random bot.

## Assumptions (picked without asking; tell me if any is wrong)

* The grade is "alive at the end" as `Main` reads `b.isAlive`. Kills are a tiebreak at most (the submission averages 0.7 kills a game).
* The real class has about 20-25 bots, mostly heading for the center. If many classmates also hide in corners, MIRROR (16%) is the relevant number.
* `Main` uses `Arena.runTurn` for turns 0..199 and stops at 1 or fewer alive, as the brief says. If it runs turn 200, the whole board burns that turn: a Tank with 15+ hp still survives it.

## Safety (the hard rules)

* One class extending `BaseBot`, `package arena;`, a public no-arg constructor, Java 17, ASCII only.
* Imports are only `java.awt.Color`, `java.util.Arrays`, `java.util.List` and `java.util.Random`.
* No file, network, reflection or thread use.
* It never writes its own stat fields or touches another bot.
* `act()` wraps everything in `try/catch (Throwable)` and falls back to HEAL, so it never returns null or a MOVE without a direction.
* Every loop is bounded: the visible list is capped at 40 entries, the BFS covers 900 tiles, and there are no while-loops on input.
