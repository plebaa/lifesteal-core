# LifeStealCore

![Paper](https://img.shields.io/badge/Paper-1.20.4-blue)
![Java](https://img.shields.io/badge/Java-17-orange)
![Build](https://img.shields.io/badge/maven-clean%20package-success)

A production-grade **LifeSteal survival engine** for Paper 1.20.4: kill-transfer heart economics,
physical anti-dupe heart tokens backed by `PersistentDataContainer`, configurable hardcore
elimination, and a fully atomic runtime reload path — built around a strict
**zero per-player state** architecture.

No databases. No caches to invalidate. No leaks to hunt.

---

## Architecture

```
net.plebaa.lifestealcore
├── LifeStealCore.java                 # Entry point: fail-fast init, volatile DI wiring
├── command/
│   └── HeartCommand.java              # Switch-expression command router & Stream-filtered completer
├── config/
│   └── LifeStealSettings.java         # Immutable validated record configuration snapshot
├── heart/
│   └── HeartManager.java              # Attribute abstraction & memoized PDC token factory
├── listener/
│   └── PlayerListener.java            # High-performance event subscriber with dual-hand guards
└── text/
    └── Messages.java                  # Kyori MiniMessage rendering & context tag resolver
```

Dependencies flow in exactly one direction. The entry point constructs every component and wires
them exclusively through constructors — there is no service locator, no `getInstance()`, no field
injection, no static mutable state anywhere in the codebase. Components never reach upward toward
the plugin class; they ingest what they need, typed as narrowly as possible
(`Supplier<LifeStealSettings>` rather than the plugin instance).

---

## Engineering Highlights

### 1. Zero Per-Player State — the leak bug class does not exist here

There is not a single `Map<UUID, ?>`, `WeakHashMap<Player, ?>`, or cached `Player` reference in the
project. Heart totals are mapped directly onto the server-native
`Attribute.GENERIC_MAX_HEALTH` base value:

```java
public int hearts(Player player) {
    AttributeInstance attribute = player.getAttribute(Attribute.GENERIC_MAX_HEALTH);
    double base = attribute != null ? attribute.getBaseValue() : FALLBACK_BASE_HEALTH;
    return (int) Math.round(base / HEALTH_PER_HEART);
}
```

The consequences compound:

- **Persistence is free.** Attribute values are serialized by the vanilla save pipeline — player
  data survives restarts, crashes, and world transfers with zero plugin-side I/O.
- **Reload-safe by construction.** `/reload` or a plugin manager hot-swap cannot orphan state,
  because there is no plugin-owned state to orphan.
- **Zero GC pressure from bookkeeping.** No eviction policies, no cleanup schedulers, no
  `onDisable()` flush logic — the shutdown hook is absent because there is nothing to tear down.

### 2. Lock-Free Atomic State Swaps & Pure DI

Configuration lives in one immutable record behind one `volatile` reference in the entry point:

```java
public final class LifeStealCore extends JavaPlugin {

    private volatile LifeStealSettings settings;
```

Every consumer ingests it as a supplier — pure constructor injection, no coupling to the plugin
type beyond the reload trigger owned by the command layer:

```java
heartManager = new HeartManager(new NamespacedKey(this, "heart_token"), this::settings);
```

A reload parses a brand-new snapshot off-thread-safe-by-immutability, validates it through
compact-record constructors, then performs a **single atomic reference write**. Readers either see
the complete old snapshot or the complete new one — never a hybrid:

```java
public boolean reloadConfiguration() {
    reloadConfig();
    try {
        // Atomic swap: concurrent readers observe either the full old snapshot or the full new one.
        settings = LifeStealSettings.load(getConfig());
        return true;
    } catch (IllegalArgumentException rejected) {
        getSLF4JLogger().error("Rejected configuration, keeping previous state: {}", rejected.getMessage());
        return false;
    }
}
```

Each business operation captures its snapshot **once** at entry (`LifeStealSettings snapshot =
settings.get()`), so a kill handler running while a reload lands applies internally consistent
rules — victim floor, killer cap, and messages all come from the same immutable generation.
A rejected configuration leaves the previous snapshot serving traffic untouched.

### 3. Memoized Token Templates

Minting a cosmetic-rich `ItemStack` per request (display name, lore components, glow flags, custom
model data, PDC payload) is wasted allocation when nothing changed. `HeartManager` builds the
template once and re-validates it against the live snapshot using **reference identity**:

```java
private ItemStack tokenTemplate() {
    LifeStealSettings snapshot = settings.get();
    ItemStack cached = tokenTemplate;
    if (cached == null || templateSource != snapshot) {
        cached = buildTemplate(snapshot);
        tokenTemplate = cached;
        templateSource = snapshot;
    }
    return cached;
}
```

Identity comparison — two pointer reads — is the entire cache-invalidation strategy. Because each
reload produces a fresh record instance, the cache self-invalidates instantly with no manual
bust hooks, no listener plumbing, and no version counters. Mints are `template.clone()`.
All accesses run on the main thread, making the racy double-check benign by definition.

### 4. Tamper-Proof Token Verification

Physical hearts authenticate against a dedicated `NamespacedKey` (`lifestealcore:heart_token`)
carrying a `byte` marker in the item's `PersistentDataContainer`. The PDC is the **sole source of
truth**: items crafted, spawned, or forged by third-party plugins fail validation regardless of how
perfectly their material, name, and lore mimic the original.

```java
public boolean isToken(ItemStack item) {
    if (item == null || item.getType() != tokenTemplate().getType()) {
        return false;
    }
    ItemMeta meta = item.getItemMeta();
    return meta != null && meta.getPersistentDataContainer()
        .getOrDefault(tokenKey, PersistentDataType.BYTE, (byte) 0) == TOKEN_MARKER;
}
```

`PlayerInteractEvent` fires on *every* right-click a player makes. The material equality check acts
as an O(1) fast-path that rejects the overwhelming majority of interactions **before any metadata
or NBT access occurs** — `getItemMeta()` clones and allocates, so it is only ever reached for
material-matched stacks. The dual-hand guard additionally prevents a single click from burning two
tokens when both hands hold one:

```java
// Both hands fire for one click; skip the off-hand echo when the main hand already consumed a token,
// otherwise dual wielding would burn two tokens per click.
if (event.getHand() == EquipmentSlot.OFF_HAND
    && hearts.isToken(event.getPlayer().getInventory().getItemInMainHand())) {
    return;
}
```

### 5. Independent Clamping, Guard Clauses & Non-Blocking Dispatch

Kill transfer clamps victim and killer **independently** against the configured floor and ceiling:

```java
int stolen = Math.min(rules.transferOnKill(), victimHearts - rules.minimum());
int gained = Math.min(rules.transferOnKill(), rules.maximum() - killerHearts);
...
if (victimHearts <= rules.minimum()) {
    eliminate(victim, snapshot);
}
```

A capped killer still takes everything the victim can lose, and the victim is eliminated upon
touching the floor regardless — closing the classic boundary exploit where full-health killers
would bank risk-free kills. Elimination dispatches configured commands through
`Bukkit.dispatchCommand` on the server's native command queue: no thread parking, no blocking I/O
on the tick loop, placeholders (`%player%`, `%uuid%`) resolved before dispatch.

Stylistically, the codebase holds a hard line: guard clauses over nesting (handlers exit within
one indentation level), switch expressions for sub-command routing, `OptionalInt`-based numeric
parsing with no swallowed exceptions, and tab completion filtered through streams that respect the
permission graph — players never see suggestions they cannot execute.

---

## Event Pipeline

```mermaid
flowchart LR
    subgraph Death ["PlayerDeathEvent · HIGH · ignoreCancelled"]
        A[victim dies] --> B{killer present<br/>and distinct?}
        B -- no --> Z[return]
        B -- yes --> C["independent clamp<br/>victim ↓ / killer ↑"]
        C --> D{victim ≤ minimum?}
        D -- yes --> E[console dispatch + broadcast]
    end
```

```mermaid
flowchart LR
    subgraph Interact ["PlayerInteractEvent · LOW"]
        A[right-click] --> B{action is RIGHT_CLICK?}
        B -- no --> Z[return]
        B --> C{item denied upstream?}
        C -- yes --> Z
        C --> D{material matches template?}
        D -- no --> Z
        D --> E{PDC byte-marker authentic?}
        E -- no --> Z
        E --> F[cancel event · consume · grant hearts]
    end
```

Death handling runs at `HIGH` with `ignoreCancelled = true`: mutations land before `MONITOR`
observers, and deaths revoked by other plugins are never acted upon.

---

## Gameplay Model

| Mechanic | Behavior |
|---|---|
| Kill transfer | `transfer-on-kill` hearts move victim → killer, both sides clamped independently |
| Elimination | Reaching `minimum` executes console commands (`%player%`, `%uuid%`) and broadcasts |
| Heart tokens | Right-click consumes one authenticated PDC token; grants are capped at `maximum` |
| Withdrawal | Converts hearts into physical tokens, hard-guarded against breaching the floor |
| First join | Seeded with `starting` hearts; subsequent joins renormalize against current limits |

Token grants that exceed headroom are partially applied rather than rejected — the item is consumed
only when at least one heart fits, so players at the cap never waste currency.

---

## Configuration Snapshot

Full schema ships in [`src/main/resources/config.yml`](src/main/resources/config.yml); every text
field is MiniMessage with a globally-resolved `<prefix>` tag.

```yaml
settings:
  hearts:
    starting: 10           # granted on first join
    minimum: 5             # reaching this floor triggers elimination
    maximum: 40
    transfer-on-kill: 1
    grant-per-token: 1

token:
  material: RED_DYE
  glow: true
  custom-model-data: -1    # resource-pack hook, -1 disables
  name: "<gradient:#ff3d3d:#ff9d00><bold>Heart</bold></gradient>"
  lore:
    - "<gray>Consume to permanently gain</gray> <red>+1 heart</red><gray>.</gray>"
    - ""
    - "<dark_gray>Right-click to use</dark_gray>"

elimination:
  broadcast: "<dark_red>☠</dark_red> <red><player></red> <gray>ran out of hearts.</gray>"
  commands:
    - "ban %player% You ran out of hearts."
```

Invalid configurations are fatal at startup and inert on reload: contradictory bounds throw from
compact record constructors, the entry point disables itself with a diagnostic log, and a failed
reload preserves the serving snapshot.

---

## Commands & Permissions

| Command | Permission | Default |
|---|---|---|
| `/lifesteal withdraw <amount>` | `lifesteal.user` | everyone |
| `/lifesteal give <player> <amount>` | `lifesteal.admin.give` | operator |
| `/lifesteal take <player> <amount>` | `lifesteal.admin.take` | operator |
| `/lifesteal set <player> <amount>` | `lifesteal.admin.set` | operator |
| `/lifesteal reload` | `lifesteal.admin.reload` | operator |

Aliases: `/ls`, `/hearts`. Granting `lifesteal.admin` expands to all four child permissions via the
declared hierarchy in [`plugin.yml`](src/main/resources/plugin.yml).

---

## Building

Requirements: **JDK 17+**, Maven 3.8+.

```bash
git clone https://github.com/plebaa/lifesteal-core.git
cd lifesteal-core
mvn clean package
```

Compiles with **zero errors and zero warnings** against
`io.papermc.paper:paper-api:1.20.4-R0.1-SNAPSHOT` (release target 17). The artifact is emitted to
`target/lifesteal-core-1.0.0.jar`, ready to drop into `plugins/` — `api-version: '1.20'`,
no soft/hard dependencies, no library shading required because the runtime surface is
the server API plus Adventure, both provided by Paper itself.
