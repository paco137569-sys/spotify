# Spotify Now Playing (Fabric, Minecraft 26.4.x, client side)

Cover art, title, artist, album, playing/paused and a progress bar in a corner of the screen.

**Status:** the Spotify and overlay-timing logic is covered by tests. The game code and the
Windows reader have **not** been compiled or run against Minecraft/Windows yet.

## 1. Build
Either way gives you `build/libs/nowplaying-1.0.0.jar`.

- **On your PC:** install JDK 25, open a terminal in this folder, run `gradlew.bat build`
  (macOS/Linux: `./gradlew build`). The first run downloads Minecraft and takes a while.
- **Without installing Java:** push this folder to your own GitHub repository (include the hidden
  `.github` folder). Open the Actions tab and download the `nowplaying-jar` artifact.

## 2. Install
Install Fabric Loader 0.20.1+ for 26.4, then put the jar and
[Fabric API](https://modrinth.com/mod/fabric-api) in your `mods` folder.

## 3. Connect Spotify (pick one)

### A. Windows, no setup
Nothing to do. Play something in the **Spotify desktop app** and start the game.
Works with a free Spotify account. It does not see the web player or your phone.
It runs a bundled PowerShell script (`media-session.ps1`, read-only) with
`-ExecutionPolicy Bypass` for that one process. Antivirus or work PCs may block it.

### B. Spotify Web API (any OS, follows any device)
Needs **Spotify Premium** on the account that owns the developer app.
1. Go to https://developer.spotify.com/dashboard and choose **Create app**.
2. Redirect URI, exactly: `http://127.0.0.1:8888/callback` (`localhost` is rejected).
3. Tick **Web API** and save. Under **User Management**, add your Spotify account.
4. Copy the **Client ID**. You never need the client secret.
5. In a world: `/nowplaying login <clientId>`, click the link and approve.

Spotify expires the sign-in after 6 months; run `/nowplaying login` again.

## Controls
Keys (rebindable): **N** show now, **J** overlay on/off, **K** move and resize
(drag, scroll, right-click to reset, Esc to save).

| Command | Effect |
|---|---|
| `/nowplaying move` | Same as the **K** key |
| `/nowplaying` | Which source is in use and what it sees (use this when troubleshooting) |
| `/nowplaying corner top_left\|top_right\|bottom_left\|bottom_right` | Position |
| `/nowplaying duration <seconds>` | Time on screen after a change; `0` = always |
| `/nowplaying scale <0.5-3>` / `opacity <0-1>` / `album` | Look |
| `/nowplaying source auto\|web\|windows` | Force a source |
| `/nowplaying logout` | Delete the saved token |

More options (margins, fade time, poll interval, port) are in `config/nowplaying/config.json`;
restart the game after editing it.

## Behaviour
- Appears on a new song and on pause/resume, fades out after 8 s by default.
- Hidden with F1 and while the F3 overlay is open.
- Web API: polled every 5 s while playing, 10 s when paused or idle, and at the end of a track.
  The progress bar is estimated between polls. Rate limits are honoured.

## Token security
Only the refresh token is saved (`config/nowplaying/token.dat`): encrypted with Windows DPAPI,
or an owner-only file on macOS/Linux (not encrypted). Access tokens stay in memory and nothing
token-related is logged. No mod can be protected from other mods running in the same game, so
don't share that folder and only install mods you trust.
