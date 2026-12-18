# Pocket Globes

Snow globes that hold whole rooms. Set a globe down, walk into it, build inside, and watch what you built live in the
glass: its blocks, light, weather and creatures, one pixel per block. Carry it, put it inside another room, or link two
globes into portals.

Minecraft 26.3, Fabric and NeoForge. No other mods needed (Fabric API on Fabric).

## Playing

- **Craft a Pocket Globe:** three glass panes on top, a pane, an eye of ender and a pane in the middle, three slabs at the
  bottom. Any glass pane, any slab.
- **Set it down:** its room is a 14×14×14 space of its own.
- **Go in:** use the globe, with anything in your hand. The camera flies into the glass.
- **Come out:** aim at the glass from close by and hold use for half a second, with an empty hand. The Leave Pocket Globe
  key (B) leaves by the side you look at. You come out beside the globe, on that side.
- **Carry it:** break the globe and it keeps its room. Held in the hand, the item shows the room inside. A friend can be
  inside a globe you carry.
- **Rooms inside rooms:** set a globe down in a room. Its miniature shows in the outer globe, and leaving the inner room
  takes you back to the room round it.

## The room's sky, time and biome

A room follows the world round its globe: its sky, time, weather and biome.

- **A clock** used on the globe, or on the glass from inside, holds the sky as it is there now: its time and weather.
  Use it again to let go.
- **A compass** holds the biome where the globe stands. Use it again and the room takes the biome wherever the globe is
  set down next.
- Neither is used up.

## Bigger rooms: Globe Extensions

Eight glass panes round an ender pearl make a Globe Extension (unlocked once you hold a globe). Set one against a placed
globe or another extension and the room grows by a section in that direction. An extension comes off when its part of
the room is empty. Breaking the globe folds the whole room into one item; scroll while holding it to turn it before
setting it down.

## Swaps

Sneak and use a block with a globe in hand: a box shows what would be taken. Do it again on the same block and the build
in the box and the room trade places, with a shrink-and-grow animation. Servers can turn swaps off or leave them to
operators (`/pocketglobes swaps on|operators|off`).

## Portal globes: the Globe Link

Craft a Globe Link: amethyst shard, empty, amethyst shard / iron ingot, eye of ender, iron ingot / empty, iron ingot,
empty. Use it on two empty globes to make portals: each then shows the place round the other, and going into one brings
you out beside the other, across dimensions too. A free Link used on a portal globe says where its partner is; sneak and
use it to unlink the pair.

## Commands (operators)

- `/pocketglobes room time|weather|sun|biome|sky|name|info ...`: the room you stand in, else the globe you look at, else
  the one you hold.
- `/pocketglobes room rate frozen|normal`: stop everything in a room, or run it again.
- `/pocketglobes rooms lost`, `/pocketglobes recover <room>`, `/pocketglobes rooms delete <room>`: find rooms whose globe
  was lost, and make a new globe for one.
- `/pocketglobes give [size]`, `/pocketglobes extension [count]`, `/pocketglobes portal`.

## Server settings

`config/pocketglobes-server.properties`, written with its defaults on first start and read again while the server runs:

| Setting | Default | What it does |
| --- | --- | --- |
| `settings_editors` | `everyone` | Who may hold a room's sky or biome and unlink portal pairs: `everyone`, `owner` or `operators`. Claim mods that refuse a player the globe's block refuse this too. |
| `outside_simulation` | `true` | The few chunks round a globe keep running while someone is inside, as if a player stood there (nothing spawns). |
| `rooms_run_from_inside` | `8` | How many rooms in globes near a player inside a room keep running. |
| `sections_per_room` | `27` | The most sections one room may have (1 to 64; 1 allows no extensions). |
| `portal_views` | `everyone` | `owner`: only the player who made a portal pair may see through it and use it. |
| `portal_views_run` | `true` | A portal's view keeps the place round its partner running while someone stands near. |
| `portal_pairs_per_player` | `-1` | The most portal pairs one player may make; -1 is no limit. |

The client option **Globe Transitions** (Options, Accessibility Settings) makes the flights in and out full, short or a
plain cut.

## Known limits

- Under shader packs a globe's miniature is lit by its room's own light, so at night it looks lit from within.
- A room's clock stands still while the room is unloaded or frozen, so times carried between a room and the world (a
  cooldown started inside, say) come out late by that much.
- A build swapped in turned keeps other mods' stored offsets unturned.
- A room's own rain or snow falls as asked, whatever its biome.
- Very deep nesting stops showing below half a pixel.

## Licence

The code is under the PolyForm Shield licence 1.0.0 (`LICENSE`). The art (textures, models, sounds and the icon) is all
rights reserved (`LICENSE-ART`). Modpacks may include the released jar as it is.
