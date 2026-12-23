# Future Echo

Future Echo is a NeoForge mod for Minecraft **1.21.1** that draws a short **ghost preview**
of a Warden's possible near future.

The ghost is a read-only visualization of the Warden's current state. It is **not** a second
Warden, does not run a hidden AI simulation, and is not a guarantee of what the Warden will
actually do.

> **Early public preview (0.1.0).** Behavior and visuals may change in later versions.

> **快速开始（中文）**：需要 Minecraft 1.21.1、NeoForge 21.1.268 和 Java 21。把下载的
> `futureecho-0.1.0-mc1.21.1.jar` 同时放入服务端和每个客户端的 `mods/`；在游戏里用
> `/summon minecraft:warden ~ ~ ~6` 生成监守者，靠近 64 格内即可看到幽灵预览。
> `/futureecho on|off|status` 控制本地显示，`/futureecho style wireframe|translucent` 切换样式，
> `/futureecho label on|off` 开关头顶标签。这是只读、近似的未来预览，不是真实 AI 推演，不保证准确。

## Features

- **Read-only forecast** — the server samples the Warden's current target, path/walk target,
  pose, velocity, and observed actions, then projects a short timeline. It does not create a
  hidden Warden, tick a brain, or modify the world.
- **61 boundary samples** — frames 0–60 cover 60 ticks (3 seconds) of data.
- **Hybrid refresh** — a 1 Hz heartbeat is combined with event-driven updates when a tracked
  Warden starts or changes relevant behavior.
- **Compressed playback** — the client plays those 60 ticks of data over 20 real ticks (3×),
  so a forecast finishes in about one second.
- **Two visual styles** — the default is a wireframe ghost with a pale core and dark
  sculk-green edge. A translucent ghost is available with a command.
- **Head label** — off by default. When enabled it reads
  `POSSIBLE FUTURE · 3s PREVIEW`, fades out between 44 and 48 blocks, and is hidden beyond
  48 blocks.
- **SonicBoom preview** — once a SonicBoom action has started, it can appear in the forecast.
  Melee actions are not predicted.
- **Bounded scope** — up to four tracked Wardens per player, within 64 blocks.

## Requirements

- Minecraft **1.21.1**
- NeoForge **21.1.268**
- Java **21** (required by Minecraft 1.21.1)

## Installation

1. Install Minecraft 1.21.1 with NeoForge 21.1.268.
2. Download `futureecho-0.1.0-mc1.21.1.jar` from the
   [Releases page](https://github.com/Slarper/future-echo-1.21.1/releases).
3. Place the jar in the `mods/` folder of the dedicated server and of every client that should
   see the ghost.

The same jar contains both the server-side forecast and the client-side rendering. In
singleplayer the integrated server runs inside the client, so the jar only needs to be installed
in the client. In LAN worlds install it in the host and in every client that should see the
ghost. On a dedicated server it must be installed on both the server and every client: if either
side is missing the mod, no ghost will appear.

## In game

Summon a Warden nearby in a world with cheats enabled:

```text
/summon minecraft:warden ~ ~ ~6
```

Stay within 64 blocks of it. A ghost should appear near the live Warden and follow a short
forecast of its movement and actions. The default style is wireframe; the head label is off by
default.

If no ghost appears, check that:

- the mod is installed on both the client and the server (or the integrated server),
- the Warden is alive and within 64 blocks,
- you are not in spectator mode,
- `/futureecho status` reports the ghost layer as enabled.

### Commands

All commands are client-side. They do not change the server's forecast or the world.

```text
/futureecho
/futureecho status
/futureecho on
/futureecho off
/futureecho style wireframe
/futureecho style translucent
/futureecho label on
/futureecho label off
```

- `/futureecho` (same as `/futureecho status`) shows the local toggle state, the number of
  cached forecasts, and the per-player ghost limit.
- `/futureecho on` and `/futureecho off` enable or disable the local ghost layer.
- `/futureecho style wireframe|translucent` switches the local style. Switching does not
  restart the forecast stream or change server state.
- `/futureecho label on|off` shows or hides the local head label.

The ghost layer, style, and label state are kept in memory and reset when the client restarts:
the layer is on, the style is wireframe, and the label is off.

## What does “3s PREVIEW” mean?

The label says **3s PREVIEW**, not “3 seconds ahead”:

- A forecast contains 61 boundary samples covering 60 ticks (3 seconds) after the sampled tick.
- The client compresses those 60 ticks into **20 real ticks (1 second)**, a 3× fast-forward.
- During playback the live Warden advances only 20 ticks, so at zero latency the visible history
  can lead the live Warden by at most about **40 ticks (2 seconds)**. Network latency reduces
  that lead further.
- Each new heartbeat or event-driven forecast replaces the previous one and snaps the ghost back
  to the live Warden. Without events, updates happen roughly once per second.

The result is a short, repeating preview of one possible continuation — not a continuous
tracker that stays three seconds ahead.

## 1.21.1 port status

This repository is the standalone 1.21.1 codebase for Future Echo, separate from the 26.4
project. It ports the 26.4 feature set to Minecraft 1.21.1 / NeoForge 21.1.268: forecast
sampling and sending, the network payload, client-side state, commands and cache, the Warden
model/animation reuse, and the wireframe and translucent ghost styles. The JUnit suite runs
headlessly; in-game verification of this port is still in progress, so visuals and behavior may
differ from the 26.4 release until it completes.

## Limitations

- **Not a real AI fork.** The mod does not create a hidden Warden, tick its brain, copy sensor
  or navigation state, or modify the world.
- **The forecast is approximate.** It can continue the current path, pose, velocity, and action
  timing, but it does not plan new paths or predict new decisions such as retargeting, random
  wandering, or sniff cooldowns.
- **SonicBoom is previewed only after it starts.** Melee actions are not forecast. A prediction
  can be wrong.
- **Visual scope.** The head label is off by default. No timeline bar or origin marker is shown.
- **Early release.** Expect behavior, visuals, and balance to change.

## Building from source

You need JDK 21. Set `JAVA_HOME` to a JDK 21 installation, then run the Gradle wrapper.

Windows:

```bat
set JAVA_HOME=C:\path\to\jdk-21
gradlew.bat build
```

Linux / macOS:

```bash
export JAVA_HOME=/path/to/jdk-21
./gradlew build
```

`build` compiles the mod, runs the JUnit test suite, and produces
`build/libs/futureecho-0.1.0.jar`. Release assets are published as
`futureecho-0.1.0-mc1.21.1.jar` (the same jar, with the Minecraft version in the file name).

The first build downloads NeoForge and decompiles Minecraft and may take several minutes. To
run a development client or server:

```bash
./gradlew runClient
./gradlew runServer
```

## Project layout

```text
src/main/java/net/naive/futureecho/    Mod source
  client/                              Client cache, commands, styles, rendering
  client/animation/                    Warden model and animation reuse
  forecast/                            Read-only sampling and forecast timeline
  network/                             Payloads and registration
  wireframe/                           Wireframe geometry and rendering
src/main/resources/                    Mod resources (currently the English language file)
src/main/templates/META-INF/           Mod metadata template
src/test/java/                         JUnit tests
```

## Project information

| Item | Value |
|---|---|
| Mod id | `futureecho` |
| Version | `0.1.0` |
| Author | Slarper |
| Minecraft | `1.21.1` |
| NeoForge | `21.1.268` |
| Java | `21` |
| Gradle | `8.14.2` |
| ModDevGradle | `2.0.91` |
| License | AGPL-3.0-only |

## License

Future Echo is licensed under the **GNU Affero General Public License v3.0 only**
(AGPL-3.0-only). See [LICENSE](LICENSE).

Copyright (C) 2026 Slarper.

Files derived from the NeoForged MDK template retain their MIT license; see
[TEMPLATE_LICENSE.txt](TEMPLATE_LICENSE.txt).

## Links

- Source: <https://github.com/Slarper/future-echo-1.21.1>
- Releases: <https://github.com/Slarper/future-echo-1.21.1/releases>
- Issues: <https://github.com/Slarper/future-echo-1.21.1/issues>
