# elytra-flight

A [ZenithProxy](https://github.com/rfresh2/ZenithProxy) plugin that glides on a chestplate instead of an elytra.

The elytra only takes durability damage when it is worn at the end of a tick. This plugin keeps a chestplate in the
chest slot and, every few ticks, swaps the elytra on, sends a jump and `START_ELYTRA_FLYING`, and swaps the
chestplate back, all in the same tick. The server keeps the glide going and the elytra never loses durability. You
also keep the chestplate's armour while flying.

Built for and tested on 2b2t (1.21.4).

## How it works

- The proxy's cached glide flag is held on between bursts, so Zenith keeps simulating an elytra glide.
- When the server clears its glide flag, pong replies are held back until the next burst, so the server keeps
  treating the player as gliding. That is what makes an interval of 8 ticks work; without it the burst has to land
  within 7 ticks of the chestplate going on.
- Any teleport during a swap means the server is rejecting it. The elytra goes straight back on and the swap waits
  30 ticks before trying again.
- Below the minimum clearance, or when a client connects, the elytra goes back on. On the ground or in water or lava
  the swap just stops.

## Requirements

- ZenithProxy for Minecraft 1.21.4
- An elytra and a chestplate, one worn and the other anywhere in the inventory. The plugin moves the spare one into
  the hotbar if needed.

The swap only runs while ZenithProxy controls the account, i.e. no client is connected. The plugin does not steer or
fire rockets. Something else has to fly (Baritone, another plugin, or a glide already in progress when you
disconnect).

## Install

Build the jar (or take one from a release) and drop it into ZenithProxy's `plugins` folder, then restart the proxy.

```
./gradlew build
```

The jar ends up in `build/libs/`.

## Commands

| Command | |
| --- | --- |
| `chestswap on/off` | Turn the swap on or off |
| `chestswap status` | Current state, clearance, pair slot and counters |
| `chestswap every <ticks>` | Ticks between bursts (default 8) |
| `chestswap clearance <blocks>` | No swap below this height over the terrain (default 24) |
| `chestswap delay <ticks>` | Ticks of steady gliding before the first swap (default 20) |

Settings are saved in ZenithProxy's plugin config.

## Using it from another plugin

```java
var swap = MODULE.get(ChestSwapModule.class);
swap.pause(true);        // keep the elytra on, e.g. for a landing or a sharp turn
swap.release();          // elytra on now, before anything that needs a real glide
swap.rocketWaiting(true); // the next burst comes as early as possible
if (swap.rocketMayGo()) { /* a rocket will attach now */ }
```

Don't keep rockets in the hotbar slot the pair trades through (`swap.pairSlot()`), since a burst swaps that slot.

## License

MIT
