# BAuthBridge 2

Bridge between [BaronessAuth](https://market.baronessdev.ru/shop/baronessauth.1/) on the auth server and a
**BungeeCord** proxy (plain BungeeCord API: no Waterfall/FlameCord API). One jar for both sides.

- Players stay on the auth server, and can only use the login commands, until BaronessAuth logs them in.
- Then they are routed to the right server:
  - first-time players (just registered) go to `first-join-server`;
  - returning players go back to their previous server;
  - each server can have its own fallback, and chains are followed (`event` → `survival` → `lobby`);
  - servers that don't answer a status ping are skipped right away, so a player whose server is down goes straight
    to a live fallback.
- A game server that kicks a player (restart, shutdown, `/kick`) or crashes sends them to that server's fallback
  chain instead of disconnecting them.
- `/lobby` and `/hub` go to `global-fallback`, or to its fallbacks if it's down.

Tested on BungeeCord master (2026-12-18, 26.1-R0.1-SNAPSHOT API) + Paper 26.3 build 277, BaronessAuth 0.2.0
(milky patch 20261220). The proxy side also runs on FlameCord 2.7.2 (it uses only the BungeeCord API), and the Paper side
on Purpur 1.20.4, so it can be rolled out before the proxy swap. Both sides must be updated together (new channel). The test rig and the scenarios are described in "Testing" below.

## Install

1. Put the same jar in the proxy's `plugins/` folder and in the auth server's `plugins/` folder (the auth server
   needs BaronessAuth).
2. Proxy `config.yml`: the listener `priorities` must contain only the auth server, with `force_default_server: true`.
3. Edit `plugins/BAuthBridge/config.yml` on the proxy (server names = keys of `servers:` in the proxy config).
   A 1.x config is migrated automatically: it's backed up as `config-v1.yml`, and the auth server, fallback server
   and excluded servers are carried over.
4. Previous servers are kept in `plugins/BAuthBridge/bridgedPlayers.yml`, the same file and layout as 1.x.

If the proxy side cannot start (bad config, auth server missing), it **stops the proxy**. Running without the bridge
would let unauthenticated players reach every server.

Auth server on 26.x: keep `enforce-secure-profile=false` (the captcha answer is typed in chat) and check
`white-list` (Paper 26.3 ships with the whitelist on).

## How routing works

Candidates for a run: the start server's fallback chain, then `default-server`'s chain, then `global-fallback`'s
chain (duplicates and the auth server removed). The start server is:
- `first-join-server` after registration;
- the previous server after a login (or its fallback if the previous server is in `excluded-previous-servers`;
  or `default-server` if there's no previous server);
- the fallback of the server the player was kicked from or lost.

Servers whose cached status says they answer pings are tried first. Every server except auth is pinged every
`ping-interval-ms`, each ping capped by `ping-timeout-ms`, because BungeeCord's own ping waits up to the proxy read
timeout on a hung backend.

Each attempt has two phases. This is the important part for hung servers and resource packs:

| Phase | Player state | On failure |
|---|---|---|
| Before the switch (until the target sends LoginSuccess) | still in play on their previous server | TCP failure, a plugin cancelling the connect, a refused login (whitelist, full), or no LoginSuccess within `login-timeout-ms` (a backend that accepts TCP but hangs, e.g. a frozen main thread): **try the next candidate** |
| After the switch (`ServerSwitchEvent`, until `ServerConnectedEvent`) | client in the target's configuration phase: resource-pack prompt or download, dialogs | **cannot be moved**: verified with a vanilla 26.3 client, which never finishes a second server's configuration. A kick (e.g. declined required pack) or the server dying ends the run with that reason; no world within `join-timeout-ms` (per-server overrides for big packs) disconnects with `join-failed`. That server is then skipped for the player for `failed-join-memory-minutes`, so the relog goes to the fallback |

BungeeCord's connect callback reports SUCCESS as soon as TCP connects, so an attempt only counts as done on
`ServerConnectedEvent` (on 1.20.2+ clients that's after the configuration phase).

## Security

- Auth server → proxy messages use the `milkyway:bauth` channel and are sent on the authenticated player's own
  connection. The proxy accepts one only if the sender is the auth server and the UUID is that connection's player.
  Messages on the channel are always cancelled: never forwarded to clients, and client-sent ones are dropped.
- Authorization lives in a per-connection session: it starts unauthorized for every new connection and dies with
  it, so a late message cannot pre-authorize a future connection.
- Unauthorized players can only be on the auth server, only use `/login`, `/l`, `/register`, `/reg` and
  `/bauth-antibotclick-…`, and only type numbers in chat (captcha). Tab completion is blocked.
- Authorized players can't go back to the auth server.
- Auth server guard (Paper side), on top of BaronessAuth's freeze: until BaronessAuth fires its login, session or
  register event, the player can't run any command except `/login` `/l` `/register` `/reg` and the captcha click (the
  command tree they get lists only those), can't tab-complete, change game mode (F3+F4) or game rules (26.x screen),
  move (server-side: a modified client ignores BaronessAuth's walk speed 0), teleport by pearl/portal/spectate, attack
  or break entities, hanging entities and vehicles, mount, interact, break or place blocks, use buckets, edit signs or
  books, drop, pick up, pick-block, swap hands, consume, or touch any inventory. A creative/spectator game mode saved on
  the auth server is reset at join. Tested gaps this closes, on Paper 26.3 with BaronessAuth 0.2.0: commands ran during
  the captcha (incl. `/lp` with an unregistered name that has LuckPerms perms); F3+F4 gave creative to anyone with
  gamemode permission, and creative allowed editing existing command blocks (= console commands); entities could be
  attacked and broken; free movement with a modified client. Runs on Paper 26.3 and Purpur 1.20.4.

## Commands

| Command | Permission | |
|---|---|---|
| `/lobby`, `/hub` | none (authorized players) | go to `global-fallback` |
| `/bauthbridge status` | `bauthbridge.admin` | ping status of every server, with its fallback |
| `/bauthbridge reset <player\|uuid>`, `/resetserver <player\|uuid>` | `bauthbridge.admin` | forget the player's previous server |

## Building

Java 21 bytecode (loads on Java 21 and 25), Maven. BaronessAuth is a paid plugin and is not committed. Install its
API events once from your copy of the jar:

```
mkdir baapi && cd baapi && unzip ../BaronessAuth.jar 'ru/baronessdev/paid/auth/api/events/*' && jar cf ../baronessauth-api-0.2.0.jar ru && cd ..
mvn install:install-file -Dfile=baronessauth-api-0.2.0.jar -DgroupId=ru.baronessdev -DartifactId=baronessauth-api -Dversion=0.2.0 -Dpackaging=jar
mvn clean package
```

Adventure (MiniMessage + legacy serializer, the version paper-api bundles) is shaded and relocated for the proxy
side only. The Paper side must not use Adventure.

## Testing

Local rig `D:/minecraft_dev/rigs/auth-test/net26`: BungeeCord master, Paper 26.3 auth/lobby/survival/event, `rp` (required
resource pack), fake backends `hangsilent`/`hanglogin`/`hangconfig`, MariaDB in docker, a mineflayer client that
solves the antibot challenges, and the `album-probe` real 26.3 client. See its README.
