# Changelog

All notable changes to VioletWire are documented in this file.

## [Unreleased]

### Fixes

- Android: "Try again" now clears the offline screen when the stream comes back.
- Android: streams no longer start playing sound while the app is in the background, and playback recovers after an error or falling too far behind live.
- Android: calls and other apps pause or duck the stream, and unplugging headphones pauses it. A play button resumes it at the live edge.
- Android: a default quality that a channel does not offer now picks the nearest one instead of the highest, which used far more mobile data.
- Android: signing out during a sign-in refresh no longer signs you back in.
- Android: Kick bans and timeouts now hide that viewer's messages, Kick reply previews show emote names, and channel emotes win over global ones with the same name.
- Android: all of your subscriber emotes load, not only the first page.
- Desktop and Android: quiet Twitch chats no longer reconnect every few minutes, and a dropped chat reconnects quickly instead of waiting up to 32 seconds.
- Desktop: chat connects on networks where IPv6 does not work, and every Kick stream in a multistream line-up gets its title and viewer count.

## [0.3.4-alpha.34] - 2026-12-28

### Additions

- Sign in to Kick from Android Settings, see live follows on Home, and send chat messages with Kick emotes.
- Load more categories and channels on Android, or retry a failed page without losing the previous results.

### Improvements

- Kick browsing and playback share recent channel lookups on desktop and Android. Desktop gives visible previews priority when you switch pages.
- If Kick declines the first category request, Browse can still show categories from the live directory. Viewer totals appear only when Kick supplies them.

### Fixes

- Fixed a Windows crash when a stream or chat needed a font that DirectWrite could not find.
- Restored Kick stream previews by preserving the exact thumbnail addresses Kick accepts.
- Fixed Kick-only Home and account refresh on Windows. A temporary network or verification failure no longer signs you out.
- Fixed Android Kick channel paging and chat room selection, and kept native Kick emotes available when third-party emotes are disabled.

## [0.3.4-alpha.33] - 2026-12-15

### Improvements & Fixes

- **Desktop animated chat emotes & GIFs (Windows & Linux)**:
  - Replaced the hard still-frame fallback on long or wide animated emotes and
    subscriber GIFs (such as 910-frame 7TV emotes like `aobobDance`) with
    streaming frame-stride decimation that folds dropped frame delays into kept
    frames, keeping animations playing smoothly at their original speed inside
    the memory and frame caps.
- **Android self-updater & animated FFZ emotes**:
  - Added an in-app GitHub Releases APK updater with a launch update badge on
    Settings, a **Settings -> About -> App Updates** card with live download
    progress, HTTPS/host + APK header validation, and automatic package
    installer permission handling.
  - Preferred animated FrankerFaceZ emote URLs over static fallbacks so
    animated FFZ emotes animate in Android chat.

## [0.3.4-alpha.32] - 2026-12-13

### Fixes

- **Desktop Browse & playback stability (Windows & Linux)**:
  - Cancelled stale hover pre-resolves when moving to another card or clicking
    a stream, and failed fast on HTTP 403/404/410 or repeated upstream playlist
    errors instead of hanging on `"Connecting"` for 150 seconds.
  - Fixed Windows GPU playback killing streams right after long pre-roll ads or
    Kick checks, guarded progressive/ended reconnects against per-frame
    reconnect storms, and added an RAII guard so cancelled Kick WebView2 loads
    never wedge future Kick requests.
  - Fixed Browse/Search category photos, thumbnails, and avatars staying blank
    while a stream is in the mini player or after closing a player/Multistream,
    prioritized visible Browse/Search images in the download queue, and added
    automatic retries on transient CDN failures.
  - Fixed multi-monitor stuck hover states across mini-player controls, chat
    overlay handles, Multistream remove buttons, chat link previews, overlay
    composer, and message Reply buttons.
  - Fixed popped-out players losing controls when navigating to Home/Browse,
    Multistream tile 0 sticking in mini mode, popped-out chat turning
    translucent on Overlay Chat toggle, Chat Users search firing player
    hotkeys, live Settings sync for Volume normalizer / FPS overlay, popped-out
    frame polling, and CPU fallback frame-callback leaks.
- **Android reliability, playback, and chat**:
  - Stopped transient offline/network errors on launch from signing out saved
    Twitch accounts; serialized OAuth refreshes with a mutex; added automatic
    `401` refresh & retry (with anonymous Browse/Search fallback) across Home,
    Browse, Search, Chat send, and Chat assets; recovered safely from Android
    Keystore corruption.
  - Returned `503` instead of fatal `404` during Twitch pre-roll ads, unlocked
    the relay playlist mutex during upstream fetches, resolved relative HLS
    variant URIs and `#EXT-X-MAP`/`#EXT-X-KEY` URIs, paused ExoPlayer cleanly
    on `ON_STOP` (PiP dismiss / screen lock), and fixed relay/PlayerView leaks
    and chat overlay drag/resize state desync.
  - Preferred `2x.webp` over `2x.avif` for animated 7TV emotes, fixed Kick
    Cloudflare comma-URL & `srcset` parsing, upscaled Twitch search category
    box art, added Kick WebSocket read timeout and dynamic Pusher credentials,
    and fixed Compose duplicate-key crashes, `ImageLoader` leaks, and Browse
    system Back navigation.

## [0.3.4-alpha.31] - 2026-12-10

### Improvements

- **Desktop player icons**: replaced the ambiguous Chat Overlay, Theater Mode,
  and Pop-out Player icons with distinct stacked layers, widescreen chevrons,
  and pop-out arrow icons.
- **Desktop in-chat settings popover**: clicking the gear icon at the bottom of
  chat now opens a quick-settings popover right above the composer (timestamps,
  mention sound, dim deleted messages, chat on left, subscriber GIFs, font size,
  emote size, overlay opacity, and recent messages), and **More chat settings**
  opens directly to the Chat section.
- **Android player metadata & redesigned settings**: the top-left video overlay
  now displays the streamer's name, game/category, and stream title; the
  bottom-left shows viewer count and live-ticking uptime without the `"LIVE"`
  label; and Settings, Quick Settings, and Quality dialogs use sleek neutral
  dark / OLED-aware cards with segmented selectors.
- **Chat overlay usability**: added resize handles and player-controls clearance
  on both Desktop and Android, smooth GPU-translated dragging on Android, and
  auto-hiding overlay borders/composer when idle.

### Fixes

- **Kick thumbnails & profile pictures (Desktop & Android)**: allowed
  `web.kick.com` stream thumbnails, fixed cache-bust query separators (`&t=`),
  transcoded static WebP Kick avatars and category banners to PNG for GPUI, and
  fixed Kick category banner and search profile/thumbnail parsing on Android.
- **Windows fullscreen taskbar**: removed `NonRudeHWND` and notified
  `ITaskbarList2::MarkFullscreenWindow` when entering true fullscreen so the
  Windows taskbar hides cleanly behind the video (main window and pop-out
  player).
- **Desktop multi-monitor hover lock**: cleared the chat-edge reopen tab and
  bottom player bar hover state when the cursor leaves the window onto another
  monitor.
- **Android Twitch launch auth**: waited for expired OAuth tokens to refresh
  before firing the first Home request, and added automatic token refresh +
  retry on `401 Unauthorized`.

## [0.3.4-alpha.30] - 2026-12-10

### Additions

- **VioletWire for Android**: native Kotlin + Jetpack Compose + Media3 (ExoPlayer)
  client backed by the shared Rust core (`violetwire-core`, `arm64-v8a` &
  `x86_64`), with Twitch & Kick ad-filtering HLS playback, foldable/tablet
  side-by-side chat and swappable side navigation rail, Compact & Large feed
  modes, categorized emote picker (`7TV`, `Twitch`, `BTTV`, `FFZ`), inline
  animated emotes in the composer, movable/resizable translucent chat overlay,
  in-stream Quick Settings, PiP, and adaptive VioletWire launcher icon.

### Improvements

- **Mini player close button**: the desktop mini player's `X` close button is
  now always visible (instead of hidden until hovered) with a clear red hover
  highlight.
- **Offline search thumbnails & badges**: Desktop and Android search results now
  show 16:9 channel cards where offline channels display `"Offline"` on the
  thumbnail and a grey `OFFLINE` badge instead of red `LIVE` (including in the
  desktop quick-search dropdown).

### Fixes

- **Offline channel detection**: Opening an offline channel (or watching a
  stream that ends) on Windows, Linux, or Android now immediately shows a clean
  `OFFLINE` overlay instead of falling back to the Streamlink CPU pipeline or
  reporting a generic playback error.
- **Bundled Streamlink `PYTHONPATH`**: Fixed `No module named streamlink_cli`
  when launching Streamlink's bundled Windows Python by automatically adding its
  sibling `pkgs` directory to `PYTHONPATH`.
- **Android fast-chat auto-scroll**: Fixed chat locking up in fast-moving rooms
  once the message buffer filled or during rapid bursts.

## [0.3.4-alpha.29] - 2026-12-09

### Improvements

- The volume slider now shows a handle, keeps tracking if your cursor drifts
  outside the bar while dragging, and responds to the mouse wheel.
- The quality menu now anchors directly above the Quality button at any window
  size, and its description reflects smooth quality switching.
- Pressing Escape or clicking the video now dismisses both the quality menu and
  the video stats panel.
- The mini player now includes a visible button to return to the full player,
  and its resize handle moves to the opposite top corner when dragged to the
  left side of the window.
- Player popups and overlays now follow OLED mode, and disabled buttons no
  longer look clickable on hover.

### Fixes

- Minimizing VioletWire on Windows no longer stalls the video or takes several
  seconds to recover when you bring the window back. Media Engine's video
  presenter now stays drained while minimized, and any residual stall recovers
  promptly on restore.
- Clicking "Try again" after a playback error now keeps your mute state, volume,
  layout mode, and mini-player state instead of resetting them.
- Kick streams no longer time out prematurely at 25 seconds while waiting on
  Kick's initial browser check.
- Fixed root-relative HLS segment URL resolution and removed a busy-sleep loop
  in the progressive stream relay.

## [0.3.4-alpha.28] - 2026-12-08

### Additions

- VioletWire now runs on Linux. Each release carries an AppImage
  (`VioletWire-x86_64.AppImage`): download it, mark it executable and run it.
  Streamlink and FFmpeg are included, so nothing else needs installing. It
  plays Twitch and Kick with chat, the quality menu, video statistics, the
  volume normaliser, low latency and Twitch's ads filtered out, adds itself to
  the application menu with its icon, and updates itself from Settings.

- Not on Linux yet: signing in to Kick, the twitch.tv link for ad-free
  playback, the "audio only" quality, and video above 1080p, which is scaled
  down. This first Linux version has had little testing on real desktops.

### Fixes

- The chat box no longer keeps a message you have already sent. It was
  cleared only once Twitch or Kick confirmed the message, so anything typed in
  that moment left the sent text behind. It now clears as you press Enter, and
  a message that fails to send is put back.

## [0.3.4-alpha.27] - 2026-11-24

### Improvements

- VioletWire is moving to a new version of the app, rebuilt as a native
  Windows program rather than on Electron, and this update takes you there.
  Shortly after it opens, VioletWire downloads the new version, checks the
  download, installs it, removes this one and opens the new app. Windows may
  ask for administrator permission to remove the old version; if you decline,
  the new app is still installed and opens from then on.

- Your settings, favorite channels, blocked chatters and multistream line-ups
  carry over. You will need to sign in to Twitch, and to Kick if you use it,
  once more in the new app.

## [0.3.4-alpha.25] - 2026-11-12

### Fixes

- Streams such as UFDTech no longer load forever or fail in low latency mode.
  Their broadcasters send a key frame only every eight seconds or so, so some
  of Twitch's pieces of their video have none, and playback that began in one
  of those never showed a picture. VioletWire now finds where the key frames
  are and starts playback on one. If a stream still cannot start, it retries
  with whole segments, and shows an error instead of loading forever.

- A channel whose broadcaster has a 7TV account but no active emote set no
  longer reports an error each time its chat loads; it just has no 7TV channel
  emotes.

- Low-latency playback no longer jumps forward shortly after a stream starts
  just to remove a small initial delay. Small differences settle gradually.

- Stream loading and ended-stream messages use the channel's known display name
  immediately, preserving capitalization while fresh stream details load.

### Improvements

- Twitch streams start about two seconds sooner. VioletWire keeps Streamlink
  running in the background instead of starting it afresh for every stream,
  and gets the quality list from the same lookup. If the background copy ever
  fails, or a custom Streamlink is set, streams start the way they did before.

- On launch, your followed channels appear straight away as they were last
  time while the fresh list loads, and settings and sign-in load side by side.

- The window's minimize, maximize and close buttons are now VioletWire's own,
  matching its theme (OLED included), so tooltips near the top of the window
  are no longer hidden behind them. Tooltips also measure themselves to stay
  inside the window.

## [0.3.4-alpha.24] - 2026-10-23

### Fixes

- Low latency mode no longer stutters every 20 to 30 seconds on streams whose
  video comes in uneven lengths, which is common for IRL streams. After a
  shorter or longer piece than usual, the next was mistaken for an
  advertisement and held back until it was complete, so playback briefly ran
  dry. Each piece is now measured by the video it holds.
- Security update: VioletWire now runs on Electron 43.8.3, which no longer
  trusts the compromised eMudhra intermediate certificates and brings
  Chromium and V8 security fixes, with its built-in Node.js updated to
  24.22.0.

## [0.3.4-alpha.23] - 2026-10-14

### Additions

- Browse shows how many people are watching each category, on Twitch and Kick.
  Twitch's official API never says, so the count comes from the same source
  Twitch's own site uses; if that is ever unavailable, the cards simply go
  without it.

### Fixes

- Kick live chat displays messages again after Kick changed its chat connection
  settings. Chat now discovers the current settings automatically, refreshes
  them when reconnecting, and responds to connection heartbeats.
- Kick chat only shows as connected once the server confirms the chat
  subscription, and retries rejected connections automatically.

## [0.3.4-alpha.22] - 2026-09-30

### Fixes

- Low latency mode no longer smears blocky patches across the picture on some
  Twitch channels, such as xQc. Their stream sometimes carries the end of one
  video frame into the start of the next, and cutting it into pieces there cost
  that frame its last bytes; the damage then spread until the next key frame.
  Pieces are now only cut where a frame really begins.

## [0.3.4-alpha.21] - 2026-09-29

### Additions

- Press ? anywhere outside a text box for a list of every keyboard shortcut.
  The same list lives in a new card under Settings > Interface.
- Once you have saved a multistream preset, the Multistream button in the top
  bar gets a menu that opens any preset straight away, or swaps it in for the
  grid you already have open.
- Mention alerts now work in multistream, using your name on each tile's own
  service. A chat tab that is not on screen shows a dot when new messages come
  in and a red @ when somebody mentions you; opening the tab clears it.
- The stream stats show how far behind the broadcaster the picture is (the
  same figure as "Latency To Broadcaster" in Twitch's own player), whether the
  stream is MPEG-TS or fragmented MP4, and the last error the player reported.

### Improvements

- Low latency mode now plays Twitch streams about three seconds behind the
  broadcaster, down from six and a half, and a little ahead of Twitch's own
  player on the same machine. The fragment Twitch is still writing is handed
  to the player a third of a second at a time instead of waiting two seconds
  for it to finish, and playback holds itself two seconds behind the newest
  piece. A stream reaches that distance within a few seconds of opening, and
  gently speeds up by a few percent if it ever falls behind. After a stall it
  keeps a little more in hand, and hands that back half a second at a time
  once it has played a minute without another, so a long session does not
  creep seconds behind. Balanced mode and Kick are unchanged.
- A busy chat in a multistream tab you are not reading no longer makes the
  rest of the app redraw with every message.
- While multistream is open, the sidebar says that clicking a channel adds it
  to the grid, or that the grid is full.
- The playback engine is updated (hls.js 1.7), bringing its fixes for
  low-latency stalls and for recovering a stream that stops unexpectedly.

### Fixes

- When part of the window fails to draw, VioletWire now shows what went wrong
  with Reload and Try to carry on, instead of leaving an empty window that only
  a restart would fix. Reloading also stops the previous stream and chats,
  which used to keep running unseen in the background.
- A setting that cannot be saved now says so. Before, the screen showed the
  new value and the old one quietly came back the next time VioletWire
  started.
- Messages typed into a Kick tile's chat in multistream go to that tile's
  channel. They could fail, or land in a different Kick channel opened earlier.
- Closing a Kick stream disconnects its chat. It stayed connected in the
  background and could play the mention sound with nothing on screen.
- Kick chat recognises mentions of your Kick name rather than your Twitch
  name, for the highlight, the alert and the chat over the video.
- In multistream, the chat box on a Kick tile checks your Kick sign-in; it was
  checking Twitch's instead. The chat there no longer claims to be connecting
  to Twitch chat either.
- A stream added after closing a tile goes after the others instead of taking
  the closed one's place, and a line-up that finishes loading after you have
  left multistream no longer pops back up.
- Your Kick session is no longer handed to Streamlink on its command line,
  where other programs on the PC could read it. The window that shows a Kick
  channel page now stays on Kick and opens other links in your browser.
- A Twitch stream no longer stops when Twitch renews the address of a segment
  it has already listed.
- The component VioletWire uses to read its update feed (js-yaml) is updated
  to clear a high-severity security advisory.

## [0.3.4-alpha.20] - 2026-09-15

### Additions

- Multistream line-ups can be saved. Name the streams you have open from the
  new Presets menu in the bar, bring that set back whenever you like, and save
  over one once you have added or dropped somebody.
- Streams can be rearranged in the grid: drag one by its name plate onto
  another to trade places, or focus the plate and use the left and right arrow
  keys. The chat tabs follow the grid, and a swap never interrupts playback.
- A Chat button in the multistream bar puts the chat column away and gives its
  width to the streams.
- With multistream open, picking a channel in the sidebar or the search box
  adds it to the grid instead of replacing it with a single player. Add stream
  has left the bar as a result; an empty grid still offers its picker.

### Improvements

- The multistream bar now keeps out of the way in theater and fullscreen: it
  goes once the mouse has been still, handing its row to the streams, and comes
  back on the next movement. In fullscreen the cursor goes with it. Resting on
  a button to read its tooltip keeps the bar where it is.
- A stream's quality list is collected as soon as it starts playing, so its
  menu opens with the resolutions already in it rather than sitting on
  "Loading…" for a few seconds.
- Channels in the add-stream list carry their service's colour around their
  avatar, and theater mode shows the same icon in multistream as in the single
  player.

### Fixes

- Opening a stream, closing it and opening it again could leave the picture
  updating about once every five seconds, with the buffer full and no error
  reported. The audio compressor's graph was rebuilt for each playback session
  although it belongs to the video itself, which left the video attached to an
  audio output that had been closed. Chromium paces the picture off the audio
  clock, so the frames crawled along with it.
- Chat in multistream could leave the newest messages below the fold for a
  moment on a busy channel, correcting itself a second later. Nothing held the
  view at the bottom in the moment the messages arrived, and once the buffer is
  full every batch drops as many lines off the top as it adds, so the list
  often does not change size at all and the one thing watching for it never
  fired.
- Leaving multistream while fullscreen kept the window fullscreen, so whatever
  came next opened filling the screen.
- The button that brings chat back could not be clicked in fullscreen, where
  the faded toolbar above it went on swallowing clicks across the top of the
  picture.

## [0.3.4-alpha.19] - 2026-09-03

### Fixes

- Kick logins no longer disappear on their own. The account was checked every
  minute and thrown away on a single refusal — including any reply Kick did not
  return in the expected shape, such as a rate limit or one of its edge
  challenges — which emptied the whole Kick session, so a login made in the
  evening was often gone by morning. It now takes several refusals in a row,
  and an unrecognized reply is no longer counted as one at all.
- Chat over the video showed Twitch's emotes on Kick channels: the suggestions
  while typing, and the picker above them, were Twitch's 7TV, FrankerFaceZ, and
  BetterTTV sets whatever you were watching. It now shows Kick's own emotes and
  that channel's 7TV set, as the main window already did.
- A zero-width emote sent on its own — how FirstTimeClanka and its like are
  usually sent — was drawn over the sender's badges and name and hung off the
  side of the message. With nothing to stack on it is now drawn where it was
  sent, and still stacks whenever an emote precedes it.

## [0.3.4-alpha.18] - 2026-08-24

### Fixes

- Kick sign-in through Google and other social providers now returns through
  Kick correctly, allowing VioletWire to recognize the completed login.
- Kick chat messages and username-color changes now use Kick's current
  bearer-and-session authentication flow instead of rejecting a valid account
  because an obsolete XSRF cookie is absent.

## [0.3.4-alpha.17] - 2026-08-24

### Additions

- Twitch subscriber GIFs now appear directly in chat as bounded, lazy-loaded
  media with a readable text fallback. Chat settings can turn them off without
  hiding the message that carried them.

### Improvements

- Kick sign-in now waits until both the account and chat-writing session are
  ready, so an account is not shown as connected while sending is unavailable.
- Kick authentication checks distinguish an expired login from a temporary
  service or network outage, avoiding false sign-outs when Kick cannot be
  reached.

### Fixes

- Signing out of Kick now removes the complete isolated Kick and Kick Identity
  session, so restarting VioletWire cannot silently sign the account back in.
- Expired Kick sessions are cleared with a startup warning, and trying to send
  while signed out reports the problem immediately instead of waiting on a
  hidden session-repair attempt.
- Country flag emoji now display as flags in the emoji picker, message box,
  regular chat, and fullscreen chat overlay instead of Windows showing their
  two-letter regional codes.
- Hovering a live stream card now reveals its complete stream title rather than
  only saying which channel the card opens.
- Twitch emotes and subscriber GIFs no longer shift onto the wrong text when a
  reply mention is hidden after Unicode emoji earlier in the message.

## [0.3.4-alpha.16] - 2026-08-21

### Additions

- Chatters can be blocked. A **Block** button sits on a chatter's card, and the
  whole list lives in Chat settings, where a name can be added by hand or let
  back in. A blocked person is hidden everywhere chat appears — the side panel,
  the overlay over the player, chat in its own window, and every multistream
  tab — and their messages no longer sound a mention or take up room in a busy
  chat. The list is VioletWire's own and changes nothing on your Twitch or Kick
  account.

### Fixes

- Typing an emote's name in full and pressing Tab appeared to do nothing: the
  word stayed as letters, and the next Tab moved to a different emote rather
  than confirming the one already typed. It now becomes the emote.
- An emote in the message box could have a sliver cut off its top, because the
  box was measured only when the text changed and was short by the width of its
  own border. It now fits the emote, including when the image arrives a moment
  after the word it replaced.

## [0.3.4-alpha.15] - 2026-08-16

### Fixes

- Streams that publish one-second HLS fragments no longer freeze shortly after
  starting when Twitch renews their signed segment URLs. The filtered relay now
  keeps a stable media timeline across those playlist refreshes.
- 7TV zero-width emotes now stack over the preceding Twitch or provider emote
  instead of appearing beside it, including in the fullscreen chat overlay.

## [0.3.4-alpha.14] - 2026-08-09

### Additions

- Twitch messages marked as a chatter's first in the channel now show a compact
  **New Chatter** label and subtle purple highlight in every chat layout.

### Fixes

- Emote downloads now stop at a safe size and timeout, including across CDN
  redirects, instead of reading an unexpectedly large or stalled response into
  memory. Redirects are rechecked against the approved emote hosts.
- Emptying the emote cache now cancels active downloads, and cache writes and
  pruning are serialized so simultaneous emotes cannot corrupt its size count.
- Switching channels no longer lets the previous channel's delayed emote warmup
  continue or skip the new channel's startup grace period.
- Signing out of the Twitch website session now removes its playback cookie from
  the media relay session as well as the visible app session.

## [0.3.4-alpha.13] - 2026-08-07

### Additions

- Emotes are now kept in a cache of VioletWire's own, holding up to 512 MB of
  artwork. Chat settings, under Emotes, shows how many emotes are held and how
  much space they take, and can empty them. Past the limit the emotes nobody has
  seen for longest are dropped.

### Improvements

- Emotes appear with the message that uses them rather than trailing in
  afterwards. Each is downloaded once and read from disk from then on, including
  after a restart — where before every emote was fetched again from the internet
  on each launch, and repeatedly during a session.
- Emote images are fetched at the size they are drawn rather than at twice it: an
  animated emote is 66 KB instead of 158 KB, and a large channel's whole set 44
  MB rather than 104 MB.
- A channel's lighter emotes are fetched quietly a little after it opens, so they
  are already there when a message uses one or a picker is opened. The heavy
  animated ones are left until something actually draws them.
- Opening an emote picker asks only for the emotes on screen; the rest arrive as
  they are scrolled to, and not at all if they never are.

### Fixes

- Emotes in a busy chat could take tens of seconds to appear, and a message of
  nothing but emotes drew as an empty line while they were on their way, which
  read as a message that had failed.
- An emote whose download failed stayed blank for as long as the message was on
  screen. It is retried now, and shown as its name if it cannot be fetched.
- The video being streamed filled the same cache as the emotes — around two
  gigabytes an hour — and pushed them out within minutes, so chat fetched the
  same emotes again and again. Emote artwork is kept apart from it, and what the
  video does cache no longer grows without limit.
- The cache figure in settings counted everything the browser was holding, video
  and thumbnails included, so it bore little relation to emotes. It reports
  emotes and nothing else.

## [0.3.4-alpha.12] - 2026-08-05

### Additions

- Pressing Enter on a highlighted name while typing @ now fills that name in
  rather than sending the message half-written. The Enter after it sends.
- Chat settings can now choose what Tab does while naming someone: fill in the
  highlighted name as before, or step through the list and take one with Enter.

### Improvements

- Building from source no longer lets dependencies run code as they install.
  The three that genuinely need to, all of which only fetch a platform binary,
  are approved by name and version, so a package republished at another version
  cannot inherit the permission.

### Fixes

- Hovering an emote in chat popped out into its own window showed the enlarged
  preview back on the main window, positioned against the wrong screen.
- The message box in popped-out chat could not complete an emote or a name,
  could not paste, and dropped emotes from anything sent or copied — a message
  typed with emotes in it arrived without them.
- Typing a space anywhere but the end of a message moved the caret to the end
  of it, in every chat.

## [0.3.4-alpha.11] - 2026-08-04

### Fixes

- Chat text size and emote size had no effect on chat popped out into its own
  window, which drew at a fixed size regardless of either setting. Both now
  apply there and update as they are changed.

## [0.3.4-alpha.10] - 2026-08-04

### Improvements

- Packaged VioletWire windows now load the interface from the stable
  `violetwire://app` origin instead of a random localhost port. The address
  used to change every launch, so anything the interface kept against it was
  discarded each time the app opened; it now persists. Windows Chromium labels,
  such as picture in picture, name VioletWire rather than a local port.
- Kick badge artwork is downloaded once into VioletWire's own data and served
  from there afterwards, rather than fetched from its publisher on every
  launch. Badges keep working when that host does not, and it is re-checked
  about weekly so new artwork still arrives.
- F12 and Ctrl+Shift+I open the developer tools again, in the main window and
  the pop-out chat window. VioletWire's own menu had replaced the one carrying
  that shortcut.

### Fixes

- Tooltips did nothing anywhere in popped-out chat, and messages arriving there
  never gained one at all.
- Clicking a name in popped-out chat opened the profile card back on the main
  window. It now opens beside the name, and can be closed and dragged there —
  previously nothing closed it, and pressing any of its buttons did nothing
  because a drag began instead and swallowed the click.
- The paused-chat notice lost the space beneath it when chat was popped out,
  and kept the wrong spacing after docking until the channel changed.
- Hardened the app protocol against malformed paths, traversal, unsupported
  request methods, directory requests, and packaged builds inheriting an
  untrusted development-renderer address. Static assets also regain explicit
  cache and content-type protections.

## [0.3.4-alpha.9] - 2026-08-03

### Additions

- Chat can be popped out into a window of its own, from the button beside the
  other chat controls. It is the same chat, not a copy: history, replies, the
  emote picker, the user list, and its scroll position all come with it, and
  the player takes back the space it leaves behind. Closing the window docks
  chat again.
- The chat window stands itself against the side of a screen, filling its
  height without covering the taskbar and without tiling anything else. A
  control in its header shows the screens and moves it to either side of any
  of them.

### Improvements

- Kick chat badges now render from Kick's own artwork, including badge types
  VioletWire has never seen, instead of only the handful drawn in by hand.
  Anything without artwork still falls back to the drawn badge or a chip.
- Playback latency is now a single Low latency switch, on by default, rather
  than a pair of buttons to choose between.

### Fixes

- Picture in picture did nothing when pressed. The player had moved to a
  surface that follows the player, the mini player, and multistream tiles, and
  the button was still looking for it where it used to be.
- Moving chat to the other side of the window left the video at its old size
  and position until the window was resized.
- Hovering a Kick badge drawn from artwork showed nothing; it named itself
  only to screen readers.

## [0.3.4-alpha.8] - 2026-08-02

### Improvements

- Twitch video fragments now download directly from allowlisted Twitch CDN
  hosts through Chromium's native network stack. VioletWire continues to
  filter playlists locally without copying high-bitrate media through Node or
  an Electron protocol.
- Playback settings now offer Low latency as the default and a larger-buffer
  Balanced mode. Both use completed Twitch fragments; the proprietary
  in-progress PREFETCH path has been removed because hls.js could not consume
  it reliably without repeated stalls, especially at high bitrates.
- Video Stats now identifies the selected latency profile and whether media is
  using direct Twitch CDN, Chromium protocol, or localhost compatibility
  transport, and shows these details immediately while live measurements load.

### Fixes

- Removed the proprietary growing-fragment path that caused recurring stalls,
  frozen starts, and catch-up lag, most visibly on 1440p streams. Low latency
  now uses completed fragments with a stable four-second live cushion.
- Stream startup no longer changes latency profiles after decoding begins or
  launches a competing Streamlink quality-discovery process, preventing frozen
  first frames and regressions on otherwise healthy 1080p streams.
- Cancelled media requests now terminate their corresponding upstream download,
  preventing abandoned transfers from competing with active playback.
- Direct Twitch media requests are restricted to Twitch's `ttvnw.net` and
  `twitchcdn.net` CDN domains by both URL validation and the renderer security
  policy.

## [0.3.4-alpha.7] - 2026-08-02

### Improvements

- Native playback now uses the proven Chromium HLS pipeline exclusively. The
  legacy libmpv texture/window backends, native addon, GPU texture bridge,
  renderer preference, bundled DLLs, and native build dependencies were
  removed, substantially reducing package complexity and size while keeping
  Streamlink authentication, quality selection, low latency, multistream, and
  player controls.
- Chromium HLS playback now uses an explicit three-second live target instead
  of multiplying Twitch's oversized advertised target duration, refreshes the
  filtered playlist at the actual content-segment cadence, bridges tiny media
  timestamp gaps, and adds jitter headroom only after a real stall so
  high-bitrate streams remain smooth without increasing baseline latency.
- Twitch's in-progress low-latency prefetch segments now pass through the
  filtered HLS relay as playable live segments, then reconcile with their
  completed metadata without duplication while retaining ad filtering.
- Moving the pointer in fullscreen now reveals the same floating stream-info
  toolbar used by theater mode, and it fades away with the player controls.
- HLS playback now keeps one persistent media element when moving between the
  full player and the floating mini-player, eliminating the black restart and
  brief live-edge catch-up when returning to the home page.
- Twitch prefetch responses now stream progressively into Chromium instead of
  waiting for a complete segment, reducing short stalls while the initial
  low-latency buffer is forming.
- The followed-channel sidebar now memoizes channel rows, lazily loads profile
  images, and skips layout and painting work for offscreen rows so player,
  uptime, and chat updates no longer make long lists stutter while scrolling.
- Long followed-channel lists now use true row virtualization instead of
  activating every offscreen entry during scrolling, keeping only the visible
  offline channels and a small buffer mounted for much smoother navigation.
- Video statistics now measure Chromium HLS throughput progressively and
  report playback stalls, making bitrate and buffering behavior easier to
  diagnose without the removed native runtime.

### Fixes

- Switching between Kick and Twitch now fully resets the persistent Chromium
  media pipeline between sessions, preventing a newly opened stream from
  becoming a silent, extremely slow slideshow.
- Large emotes wrapping onto another line no longer overlap adjacent chat text
  or each other in regular and overlay chat composers.

## [0.3.4-alpha.6] - 2026-07-31

### Additions

- Twitch and Kick side chat now include a searchable user list grouped by
  broadcaster, moderators, VIPs, and recently active chatters, each group
  marked with that service's own badge. Selecting a user opens their existing
  VioletWire user card, and the list stays open so several can be checked in a
  row.
- Typing an emote name now lists the matching emotes above the chat box. The
  arrow keys move through them and Tab completes the highlighted one, after
  which Tab keeps stepping through the matches as before.
- Chat settings can now choose how emote autocomplete matches what you type:
  names that start with it, or names that contain it anywhere, so "ek" reaches
  "kekw". Names that start with the word are still offered first either way.

### Improvements

- Side-chat settings now live at the bottom-left of the composer, matching
  multistream chat, while the former header position opens the user list.

## [0.3.4-alpha.5] - 2026-07-30

### Additions

- Hidden pinned messages can now be reopened from a pin button beside chat
  settings, and Kick's current pinned message is available in regular and
  multistream chat.
- Chat settings now offer opt-in generic website previews using Open Graph
  metadata, with Always, Ctrl-hover, and Alt-hover activation choices.
- Kick chat now displays reply context and can send replies through the
  existing reply composer and conversation-thread interface.
- Kick accounts can view and change their Kick chat username color from the
  same chat settings used for Twitch colors.

### Improvements

- Twitch chat history now uses Zonian's multi-instance recent-message
  aggregator first, with Robotty retained as an automatic fallback.
- Generic previews warn that the destination can observe the user's IP
  address and protect local networks with HTTPS-only fetching, DNS and redirect
  validation, strict timeouts, response-size limits, and script-free metadata
  parsing.
- Expected chat-send failures now appear beside the chat composer instead of
  as app-wide toasts. Slow-mode messages wait locally, and explicit rate-limit
  rejections retry once after the required delay.

### Fixes

- Twitch chat history now performs one delayed catch-up refresh after joining,
  preventing newly sent messages from being missed while the history provider
  is still indexing them.
- Repeated Twitch messages now retry once with an invisible differentiator
  instead of showing Twitch's 30-second duplicate-message error.
- YouTube channel and `@handle` links now show trusted hover previews without
  requiring generic link previews, including channel pages with unusually
  large document headers and their channel profile pictures.
- Kick message deletions, timeouts, and bans now use the same revealable
  deleted-message treatment as Twitch chat, including moderation durations,
  normalized live-message IDs, and current and legacy deletion payloads.
- Kick user cards now use Kick profile data, Kick profile links, and the
  badges retained from that user's current chat messages.

## [0.3.4-alpha.4] - 2026-07-30

### Additions

- Settings now use dedicated Account, Playback, Chat, Emotes, and Appearance
  sections with a persistent navigation rail.
- The full Settings modal now includes chat color, timestamps, mention audio,
  deleted-message style, chat placement, font and emote sizing, history, and
  overlay-opacity controls.
- Added an About section with update checks, version history, project links,
  branded Ko-fi and GitHub support links, license information, and core
  dependency credits.

### Improvements

- In-player chat settings menus now link directly to the full Chat settings
  section while keeping their existing quick controls.
- Update checks now use a compact button beside About, while version details
  and changelog access live in the About section.
- Settings now open in a taller modal and include a searchable option index
  that links directly to matching account, playback, chat, emote, appearance,
  update, support, and dependency settings.
- The top-right playback, Multistream, account, and Settings controls now share
  a consistent height and corner radius.

## [0.3.4-alpha.3] - 2026-07-30

### Additions

- Kick clip links now show rich hover previews with the clip thumbnail, title,
  channel, duration, views, and creation date. Both current and legacy Kick
  clip URL formats are supported.
- Direct Imgur image links and Imgur album links now show image previews when
  hovered in chat.

### Improvements

- Sent Twitch messages now appear immediately in regular and multistream chat,
  then update with Twitch's authoritative badges, colors, emotes, and reply
  metadata without creating a duplicate.
- Picture-in-picture now sits directly before Theater mode, while overlay-chat
  scrollbars reserve their space without shifting messages when hovered.
- The followed-channel sidebar is controlled consistently by its saved collapse
  button instead of silently collapsing when the window is resized.
- VioletWire now keeps a usable minimum window width that scales consistently
  with Windows per-monitor display scaling.

### Fixes

- Links inside Twitch pinned messages are now clickable, open safely in the
  default browser, and use the same hover previews as normal chat links.
- The centered search bar now switches to a collision-safe responsive layout
  before it can overlap navigation, playback, multistream, or account controls.

## [0.3.4-alpha.2] - 2026-07-29

### Additions

- Efficient HLS playback now includes Chromium picture-in-picture support with
  a dedicated player control and live-edge synchronization when playback
  resumes.
- Windows taskbar previews now provide Play/Pause and Mute/Unmute controls for
  Native playback, with icons that stay synchronized with the current state.
- Middle-clicking a passive video surface now toggles mute in the main player,
  mini player, and multistream tiles.

### Improvements

- Multistream chat tabs use a more compact connected layout, distinguish
  Twitch and Kick status and active audio, and show bounded stream-detail
  tooltips without overflowing the window.
- Stream uptime now updates every second without forcing the channel grid to
  rerender.
- Username autocomplete always includes the broadcaster, retains up to 2,000
  recently observed chatters per channel, and renders recognized mentions in
  bold.
- Paused HLS playback keeps the displayed frame stable and resumes at the
  current live edge instead of briefly replaying stale buffered video.
- Picture-in-picture uses Chromium's stable native video path, avoiding the
  Electron crash caused by the experimental document-based implementation.

### Fixes

- Community gift bombs now appear as one summary card instead of filling chat
  with a separate card for every recipient; standalone gift notices remain
  visible.
- Resubscription and renewal message cards now show the sender's badges in
  both regular chat and the fullscreen chat overlay.
- Explicitly paused HLS streams are no longer restarted by manifest refreshes,
  media recovery, or other background playback events.
- Native HLS connection messages no longer incorrectly refer to mpv.
- Followers-only warnings no longer flash while VioletWire is still resolving
  the viewer's follow status after switching channels.

## [0.3.4-alpha.1] - 2026-07-26

### Additions

- Native playback now includes an Efficient HLS backend that sends
  Streamlink-resolved Twitch and Kick streams through Chromium's
  hardware-accelerated video pipeline while retaining VioletWire's controls,
  overlays, quality selection, and audio features.
- Efficient HLS uses a low-latency live profile by default and is available in
  multistream mode, where each tile receives an isolated playback session and
  audio focus.
- Chat settings now include Twitch's official username-color controls, with
  the standard color palette and custom hex colors for eligible Prime or Turbo
  accounts.
- Efficient HLS playback now has a compact Chromium video-statistics panel and
  a live latency gauge in the player controls.
- Twitch pinned chat messages can appear beneath the chat header with their
  sender, emotes, and a local dismiss control when Twitch authorizes the
  signed-in account to read the channel's current pin.
- Twitch sign-in now requests the permissions needed for the next moderation
  tools batch: moderated-channel discovery, bans and timeouts, message
  deletion, announcements, chat settings, warnings, and Shield Mode.

### Improvements

- The libmpv compatibility backend now uses the shared-texture Direct
  VideoFrame renderer as its single Windows presentation path. The separate
  mpv child window, transparent controls window, and ImageBitmap presentation
  option have been removed, reducing renderer-process memory use and
  eliminating native-window z-order workarounds.
- Efficient HLS uses platform-specific upstream request headers for Twitch and
  Kick and keeps the libmpv texture renderer as an automatic compatibility
  fallback when a stream cannot start through Chromium.
- The Chromium latency control now previews its compact playback statistics on
  hover, remains clickable for the persistent panel, and targets a closer live
  position without returning to the unstable one-segment buffer.
- The native graphics bridge now attempts to render directly into Electron's
  exported D3D11 texture. Drivers that cannot share the keyed texture through
  OpenGL automatically retain the compatible GPU-copy path, and video
  statistics report which texture bridge is active.
- Windows packages no longer include the unused standalone mpv executable;
  VioletWire now ships only Streamlink and the libmpv runtime used by Native
  playback.

### Fixes

- Native HLS no longer labels the normal live-sync distance as being behind
  live; the indicator now appears only after playback drifts materially beyond
  hls.js's current target latency.
- Chromium playback statistics now report the selected stream level's encoded
  bitrate instead of mistakenly displaying localhost relay throughput.
- Fast manual chat scrolling no longer competes with stale per-batch scroll
  anchors, and background latency-stat refreshes pause while reading older
  messages.
- Efficient HLS keeps playback at the source rate instead of accelerating
  video to chase small latency changes, while isolated chat scroll layers
  reduce video-compositor interference.
- Native player construction no longer reads playback preferences before the
  settings service has initialized, preventing an application-load failure.
- Native mute controls now move the displayed volume to zero and restore the
  previous audible level when unmuted, consistently across Efficient HLS,
  libmpv texture playback, mini-player, and multistream controls.
- Volume sliders now remain stable under the pointer while being dragged and
  avoid redundant mute-state commands during rapid volume changes.
- Efficient HLS is now the default Native backend for new installations;
  existing saved backend choices remain unchanged.
- Multistream now routes HLS commands and playback state to the correct tile
  instead of leaving tiles on the texture renderer.
- Removed Native and presentation preferences are migrated without discarding
  unrelated saved settings.
- Changelog entries now use semantic-version ordering, keeping multi-digit
  alpha versions such as alpha.10 above alpha.9.

## [0.3.3-alpha.12] - 2026-07-25

### Additions

- Playback settings now include an optional Direct VideoFrame presentation
  mode for embedded Native playback. It bypasses the intermediate ImageBitmap
  conversion while preserving quality selection, controls, fullscreen, chat,
  overlays, audio features, and multistream support.

### Improvements

- Native video statistics identify whether the active embedded presentation
  route is ImageBitmap or Direct VideoFrame, making the two modes easy to
  compare on systems affected by mixed-refresh frame limiting.

## [0.3.3-alpha.11] - 2026-07-25

### Additions

- VioletWire now remembers the main window's size, position, and maximized
  state between launches. Saved placement is constrained to connected displays
  so unplugging a monitor cannot leave the window off-screen.
- Native video statistics now separate frames delivered by mpv from frames
  actually presented to the embedded canvas, making display-pacing problems
  easier to identify.

### Improvements

- Embedded Native playback now converts one shared texture at a time and keeps
  only the newest waiting frame, reducing unnecessary GPU work and releasing
  superseded textures immediately.

### Fixes

- Embedded Native playback no longer discards a converted frame merely because
  a newer frame arrived while Chromium was processing it. This targets
  avoidable 60-to-30 FPS drops seen on some mixed-refresh monitor setups.

## [0.3.3-alpha.10] - 2026-07-25

### Additions

- The window-hosted Native player now reports its render path, decoder,
  display refresh, video output, dropped and mistimed frames, VSync jitter,
  buffer, and A/V synchronization in the existing video-statistics panel.
- The optional corner FPS counter now works with both the embedded and
  window-hosted Native players, making backend and mixed-refresh comparisons
  possible without leaving VioletWire.

### Improvements

- Window-hosted Native playback now explicitly uses mpv's D3D11 renderer and
  keeps its diagnostics visible after the rest of the player controls hide.

### Fixes

- The window-hosted Native player now retries placing mpv above its host after
  playback actually begins, reducing intermittent black video that previously
  disappeared only after restarting VioletWire.

## [0.3.3-alpha.9] - 2026-07-25

### Additions

- The Native player's video statistics now identify Chromium's preferred GPU,
  the D3D11 texture adapter, the OpenGL renderer, and both the requested and
  selected hardware decoder, making multi-GPU playback problems easier to
  diagnose.

### Fixes

- NVIDIA systems now select NVDEC from the graphics adapter the embedded player
  actually created. Previously, Chromium could report every adapter as inactive
  and make VioletWire unnecessarily fall back to `d3d11va-copy`, even while the
  Native renderer was running on an RTX GPU.

## [0.3.3-alpha.8] - 2026-07-24

### Additions

- A "Show FPS in the corner" option in the Native player's video stats. When on,
  the live frame rate sits at the top-left of the stream and stays visible while
  the controls fade, so a drop is easy to spot.

### Improvements

- Offline followed channels now dim their avatar and its service ring, so live
  channels stand out.

### Fixes

- The Native player's frame-rate reading now shows a real, live value that dips
  when frames drop, instead of staying at 0.

## [0.3.3-alpha.7] - 2026-07-24

### Additions

- The search box takes a `twitch:` or `kick:` prefix, which becomes a small
  service chip; pressing Enter then opens whatever name you type straight on that
  service — a quick jump to a known channel.

### Improvements

- Multistream tiles and chat tabs now show a small service logo and the plain
  channel name instead of a raw `kick:<name>` key.
- The multistream add box has a service toggle: click the logo to switch between
  Twitch and Kick, then add a channel by name on that service.
- The multistream chat tab bar is now the same height as the stream bar beside
  it, so their tops line up.
- In the collapsed followed list, a divider now separates live from offline and
  offline channels are dimmed a little more, so live ones read first.
- The subscribe modal opens centered on the app's own window instead of always
  the primary monitor.

### Fixes

- Kick chat now connects for Kick streams watched in multistream; previously each
  tile tried to join Twitch and a Kick tile's chat stayed empty.
- Kick sign-in is picked up on launch, so chat, following, and the Kick settings
  card no longer look signed out until the followed filter is switched to Kick.
- The console no longer fills with mpv/demuxer logging during playback, nor with
  repeated Twitch errors for Kick multistream tiles.

## [0.3.3-alpha.6] - 2026-07-24

### Additions

- Search has its own results page. Pressing Enter opens a full page of matching
  channels and categories, with "Go to <name>" shortcuts for opening an exact
  login on Twitch or Kick. The quick type-ahead dropdown stays for fast picks.
- Search now has its own Twitch/Kick/Both scope, separate from the followed
  list, and remembers it.
- Browse now covers Kick. A service toggle switches the directory between Twitch
  and Kick; Kick's categories and the live channels within one load without a
  Twitch account, highest viewer count first, and keep loading as you scroll.
- Search covers Kick categories too, so a query returns Kick categories
  alongside its channels; choosing one opens it in Browse on the Kick tab.

### Improvements

- The subscribe button opens a titled modal showing the channel's real subscribe
  page — Twitch or Kick, from that service's signed-in session — replacing the
  cropped drawer that broke whenever Twitch renamed a class.
- Search results group by service: the channel lists read "Twitch" and "Kick",
  the category lists read "Twitch Categories" and "Kick Categories", and the
  go-to shortcuts sit at the top.
- Kick search is capped to a shortlist like Twitch's rather than returning every
  match, so short queries no longer flood the results.

### Fixes

- The search page and the Browse service toggle now follow OLED mode instead of
  keeping a dark-grey background, and the selected service stays visibly purple
  in OLED.

## [0.3.3-alpha.5] - 2026-07-23

### Additions

- Added Kick.com alongside Twitch. Kick channels play in the Native player, and
  the header, viewer count, category, uptime, thumbnail, and offline state all
  read the same as a Twitch channel.
- Search now covers Kick. A selector by the search box chooses Twitch, Kick, or
  both, and each result is marked with the service it belongs to.
- Kick sign-in lives in Settings. Once signed in, your followed Kick channels
  join the sidebar, and the Both filter rings each avatar in purple for a Twitch
  follow or green for a Kick follow so the two stay legible when collapsed.
- Kick chat reads and sends, with history loaded on connect, Kick and 7TV emotes
  (grouped by set in the picker), and Kick's built-in badges — moderator,
  verified, VIP, sub gifter, and subscriber tiers — drawn from its own artwork.
- Following a Kick channel now works from the player, with a spinner while it is
  in flight and the button settling on the real follow state.

### Improvements

- The toolbar's open-in-browser, subscribe, and clip buttons follow the channel's
  service: on Kick they open the channel, its subscribe page, and its clip editor
  on kick.com. The emote picker and its tabs also name the right service.
- Chat shows when a channel restricts posting — followers-only, subscribers-only,
  slow mode, and the like — and blocks sending when it is certain a message would
  be refused.

### Fixes

- Fixed search hanging on "Searching Twitch…" when the filter was set to Kick
  only.
- Fixed the chat-on-left layout breaking after the title-bar changes.
- Fixed three errors logged every time a Kick channel loaded, from Twitch-only
  emote lookups being handed a Kick channel identifier.

## [0.3.3-alpha.4] - 2026-07-22

### Additions

- Added a video stats panel to the Native player, opened from an info button in
  the player controls. It reports resolution, frame rate, codec, hardware
  decoder, bitrate, dropped frames, buffer, and A/V sync, read live from the
  player while the panel is open.
- Added a title bar of VioletWire's own in place of the system one. It follows
  OLED mode and names where you are, showing Home, Browse, the category you are
  browsing, the channel you are watching, or Multistream.

### Improvements

- Updates now install silently. Choosing Restart applies the update in a few
  seconds and reopens VioletWire instead of running the installer again.
  Per-machine installations still show a Windows elevation prompt.
- The stream picture is noticeably sharper above 100% display scaling. Video is
  now rendered at the display's real pixel count rather than being drawn smaller
  and scaled back up, and downscaling to smaller windows uses a filter matched
  to the scale instead of discarding most of the source.
- Theater mode floats the channel information over the video and fades it with
  the player controls, so the picture fills the height.
- Chat now runs the full height of the page rather than starting below an empty
  strip, and its header lines up with the player toolbar.
- Player toggles show their state in the icon rather than tinting the button
  purple, so the audio compressor, chat overlay, and theater each read at a
  glance.
- The chat layout menu is now a single button that turns the overlay on and off.
  Hiding chat entirely is unchanged, from the toolbar button or the C shortcut.
- Settings dialogs dim the window instead of blurring it, which the system
  window buttons could not follow.

### Fixes

- Fixed the chat-on-left layout putting chat in the wide column and squeezing
  the video into the narrow one.
- Fixed the chat-on-left header controls, sidebar collapse, restore-chat tab,
  and chat settings panel opening on the wrong side or off screen, and restored
  the app name hidden behind the top bar in that layout.
- Fixed the audio compressor icon shifting slightly when toggled.

### Additions

- Added native Unicode emoji to the emote picker, organized into familiar
  categories with a compact skin-tone selector. Emoji data is cached locally,
  and unsupported characters are filtered against the installed Windows emoji
  font so blank or broken glyphs are not offered.
- Added a saved globe toggle to search every emote provider at once. Search
  results remain grouped by their useful subcategories, including channel,
  global, event, and native emoji groups.

### Improvements

- Native emoji categories now load as they approach the visible area, keeping
  the complete catalog available without mounting thousands of emoji at once
  or making picker resizing sluggish.
- Pressing Tab after an emote name now starts completion and repeatedly pressing
  Tab cycles through matching emotes. Exact matches are prioritized, and Tab no
  longer unexpectedly moves focus to another chat control when nothing matches.
- Ctrl-clicking an emote inserts it while keeping the picker open; Alt-clicking
  still toggles favorites. Their tooltip now presents both shortcuts on clear,
  separate lines.
- Emotes inserted into the composer now match the configured chat emote size.
- Twitch account-wide and event emotes are grouped into meaningful sections
  instead of appearing as fake channel-owned collections.
- The VioletWire website now reads the latest version and download totals from
  GitHub, and its main Windows download button links directly to the newest
  installer.

### Fixes

- Kept Twitch and native emoji category icons at a consistent size when the
  picker is shortened, and removed the unwanted horizontal category scrollbar.
- Prevented Alt-clicking an emote from revealing Electron's default
  File/Edit/View application menu.

## [0.3.3-alpha.2] - 2026-07-21

### Additions

- Added a VioletWire project website and refreshed the README with current
  screenshots, including the Multistream view, so new users can see the app
  before installing it.

### Improvements

- The global search field now keeps the text you entered when you open a
  stream, rather than replacing it with the selected channel's username.

### Fixes

- Kept the top app bar above sticky category headers while browsing, preventing
  category content from drawing over the navigation controls.

## [0.3.3-alpha.1] - 2026-07-21

### Additions

- Added favorite channels: right-click any followed channel to add or remove it
  from favorites. Favorites are marked with a star on their avatar and sort to
  the top of the Live and Offline groups, so a favorite that goes offline drops
  out of the way of channels that are actually live. Favorites are saved across
  launches.

### Improvements

- Chat emotes and badges are now cached per channel instead of being unloaded
  and refetched on every chat switch, and all multistream tile channels are
  warmed in the background when multistream opens. Switching a chat tab is now
  instant with the right custom emotes already loaded.
- Hiding chat no longer unmounts it, so bringing it back is instant instead of
  re-rendering the whole message list. It re-pins to the newest message on
  re-show if it was following live.
- Stopped two timers running when there was nothing to do: the multistream chat
  batch flush no longer ticks when multistream is closed, and the shared uptime
  tick (which re-renders the app) only runs while a stream is open or a
  followed channel is live.

### Fixes

- Fixed the followed-channel right-click menu closing itself a second after
  opening, caused by live chat's auto-scrolling triggering its close handler.

## [0.3.2-alpha.7] - 2026-07-21

### Additions

- Added multistream Theater mode and a Fullscreen button that hide the app
  sidebar and top bar so the stream grid and chat fill the window. Both toggle
  from the bar or with the T and F shortcuts.
- Added a per-tile volume slider and an audio compressor toggle to each
  multistream tile, alongside mute, matching the single player's audio
  controls.
- Kept every multistream tile's chat connected at once, each with its own
  buffered history, so switching chat tabs is instant and nothing is missed
  while a tab is in the background.
- Saved and restored the native player volume: each stream now opens at your
  last level instead of resetting to 100%.

### Improvements

- Multistream tile controls now auto-hide when idle and reveal on mouse
  movement, using the same auto-hide delay and cursor-hiding as the single
  player. The channel name moved to its own box at the top-left, with the
  active-audio dot always visible.
- Restyled the multistream top bar to match the single player toolbar — a back
  chevron, borderless hover buttons, and matching height — laid out as Add
  stream, Theater, Fullscreen, and Exit.
- Clicking a tile moves audio focus and switches its chat into view; the
  add-stream menu closes when clicking outside it.

### Fixes

- Fixed the multistream chat sometimes getting stuck "scrolled up" after
  switching tabs; it now only pauses on a deliberate scroll and shows the
  paused indicator like the main chat.
- Formatted chat timeout durations into readable units (for example "1m 30s"
  or "2d 2h") instead of a raw seconds count.
- The chat overlay button now toggles the overlay on and off instead of
  switching to the side layout when the overlay is already on.
- The followed-channels scrollbar now sits flush against the sidebar edge.

## [0.3.2-alpha.6] - 2026-07-20

### Additions

- Added Multistream: watch up to four native streams at once in a grid. Toggle
  it from the new Multistream button in the top bar, then add channels from
  your live followed list or by name. Two streams stack vertically and three or
  four use a 2×2 grid; tiles sit flush and theme to OLED mode.
- Added multistream audio focus: only one stream plays sound at a time — click
  a tile to move audio to it, and its bar marks the active stream.
- Added per-tile multistream controls in each tile's hover bar: mute a stream
  independently and change its resolution without affecting the others.
- Added a tabbed Stream Chat for multistream with a tab per stream. Selecting a
  tab, or giving a tile audio focus, switches the chat to that channel with the
  full message rendering, emote picker, chat settings, and user cards.

## [0.3.2-alpha.5] - 2026-07-20

### Additions

- Added rich hover cards for Twitch Clip links using Twitch's official clip
  metadata, including the thumbnail, title, broadcaster, duration, publish
  date, and view count.
- Added keyless YouTube hover cards with the video thumbnail, title, and
  channel name. Full YouTube statistics intentionally remain out of scope
  because they require a separate YouTube Data API key.
- Added a resizable side chat: drag its inner edge to set the width between
  300 and 620 pixels, double-click the handle to reset, and the width is
  saved and restored across sessions.
- Added a movable, resizable overlay chat for the Native player: drag its
  top bar to reposition it, drag the top-left grip to resize it (280–560
  wide, 200–1000 tall), and its position and size are clamped to the video
  area and remembered across sessions. Double-click to reset.
- Added a Settings control for how long the Native player controls stay
  visible before auto-hiding, adjustable from 1 to 10 seconds and saved
  across sessions.
- Added a four-sound mention alert picker (Ping, Chime, Pop, Knock) with a
  preview button, and raised the mention volume ceiling to 200% (default
  100%).
- Added the ability to collapse the followed-channels sidebar to icons.

### Improvements

- Moved the Native live indicator from a fixed corner into the control bar,
  left of the quality button, so it no longer sits underneath the overlay
  chat, and restyled it as a transparent label with a red live dot.
- Hide the mouse cursor over the Native player once the controls auto-hide in
  windowed mode as well as fullscreen, and hide the controls immediately when
  the pointer leaves the video for chat instead of waiting out the timer.
- Made the "Show stream chat" button match the "Hide chat" button size so the
  control no longer changes size when toggled.
- Open the emote picker at the user's saved size immediately instead of
  briefly showing the default size and then resizing.
- Made the pop and knock mention sounds noticeably louder so they are audible
  on small speakers.

### Fixes

- Make the “Open channel on Twitch” control launch the channel in the user’s default browser instead of VioletWire’s isolated action window.
- Treat expected 404 responses from 7TV, FrankerFaceZ, and BetterTTV channel-emote endpoints as an empty channel set instead of emitting Electron handler errors.
- Keep the Native player selected for offline channels, with VioletWire's own offline state and Retry control instead of replacing it with Twitch's Standard offline page.
- Removed the stray status dot from the Native offline screen and made its loading spinner easier to see.
- Keep the known channel avatar in the player toolbar while metadata loads, and label offline channels simply as “Offline.”
- Carry the selected channel’s display name and avatar from followed, browse, and search cards into the player immediately instead of briefly showing the lowercase login.
- Preserve that same identity when opening an exact channel match through Enter or the “Go to…” search action.
- Show the known viewer count and stream uptime from a selected live card immediately while Twitch metadata refreshes in the background.
- Show the known category, language, and stream tags immediately as a live card opens; category navigation activates once its Twitch ID is refreshed.
- Enriched live search results with viewer count, uptime, language, tags, and mature-state data using one batched Twitch stream lookup.
- Treat a GitHub release that is temporarily missing `latest.yml` while its
  assets are still uploading as a non-error update state instead of displaying
  an alarming updater failure.
- Ensure the automatic post-update changelog waits for fresh GitHub Release
  notes instead of briefly displaying a stale cached changelog.
- Ensure an explicit fresh changelog request cannot be satisfied by an
  in-flight cached request from app startup.
- Reliably detect offline channels even when Streamlink exits without any
  diagnostic output, so they stay on the offline surface instead of showing an
  "Embedded Native unavailable" notice and falling back to the window-hosted
  Native player.
- Read Streamlink's output on process close rather than exit so resolved
  stream URLs, quality lists, and offline error messages are captured
  completely instead of being intermittently truncated.
- Show a clear "stream ended" state over the Native player when a channel goes
  offline mid-broadcast, instead of freezing on the last frame, and recover
  automatically if the channel goes live again.
- Fixed the Native overlay chat settings so the panel is no longer part of the
  draggable title bar (settings stay adjustable), gave its Hide/Settings
  buttons top spacing, stopped clicks in the divider gaps above toggles from
  flipping them, and centered the toggle knobs so they no longer drift lower in
  fullscreen.
- Kept long chat tooltips on-screen without wrapping their text awkwardly near
  the window edge.
- Fixed the top-bar alignment when chat is placed on the left so the
  followed-channels header lines up with the account bar.

## [0.3.2-alpha.3] - 2026-07-19

### Additions

- Added Twitch-style rendering for chat `/me` action messages, including
  correct removal of IRC control bytes and colored action text.
- Added enlarged hover previews for chat badges and supported image links,
  including direct HTTPS images plus compatible Imgur and Gyazo image pages.

### Improvements

- Refresh the signed-in followed-channel list in the background and whenever
  VioletWire returns to the foreground, without surfacing transient refresh
  failures as disruptive notices.
- Improved emote hover cards so wide emotes stay contained and previews scale
  appropriately with the user's configured chat emote size.
- Keep chat-user-card message history pinned to the newest message unless the
  viewer deliberately scrolls upward.
- Improved the embedded Native player's Go Live behavior by reloading the
  current channel at the live edge instead of starving playback after a buffer
  drop.

### Fixes

- Prevented chat from pausing itself when late-loading emotes or layout reflow
  changes the scroll position; pausing now requires recent user scroll intent.

## [0.3.2-alpha.2] - 2026-07-19

### Additions

- Added versioned GitHub Release notes as the changelog viewer's primary
  source, with validated responses, a bounded local cache, and the bundled
  changelog retained as an offline fallback.

### Fixes

- Prevented automatic and manual update checks from opening duplicate restart
  prompts after the same installer has already downloaded.
- Fixed the in-app changelog viewer omitting every entry under Improvements.

## [0.3.2-alpha.1] - 2026-07-19

### Additions

- Added a persistent mention-sound volume control with an in-settings preview
  button, and replaced chat-setting checkboxes with clearer toggle switches.
- Added a large centered play control whenever Native playback is paused.
- Added a Twitch-style floating mini player while browsing, with draggable and
  resizable bounds, pause, mute, close, and click-to-restore controls.
- Added hover-intent stream pre-resolution so followed and browse cards can
  begin preparing Native playback before the channel is clicked.

### Improvements

- Reworked embedded Native channel and quality switching to reuse the healthy
  mpv process, D3D/OpenGL bridge, and shared-texture pool through mpv's
  `loadfile replace` path instead of starting an entirely new player.
- Made stream switches stop outgoing playback immediately, discard stale
  in-flight frames, suppress intentional end-of-file events, and report
  whether the active transition is changing channel or quality.
- Overlapped fresh mpv/addon initialization with Streamlink URL resolution,
  cached resolved URLs for 60 seconds with in-flight deduplication and bounded
  concurrency, and skipped unnecessary FFmpeg container probing for HLS.
- Unified side chat and Native overlay chat behind one feed engine for message
  batching, scroll pause/resume, bottom anchoring, history trimming, and
  deleted-message reveal state.
- Rendered the embedded player at the mini player's actual pixel dimensions
  and preserved a seamless video transition when moving between full and
  floating layouts.
- Cached chat-user profile lookups for 60 seconds with in-flight deduplication,
  bounded third-party subscription-age requests to five seconds, and memoized
  retained user-card messages.
- Debounced preference persistence so rapidly adjusted chat and overlay
  controls no longer issue a settings write for every intermediate value.
- Hardened Electron's trust boundaries by isolating the official Twitch player
  cross-origin, locking privileged renderer navigation, validating every IPC
  sender, and narrowing the legacy controls window's preload capabilities.
- Kept authenticated/source-quality Streamlink playback while moving the
  website token from visible process arguments to a private stdin handoff.
- Moved the application renderer into an ephemeral storage partition while
  retaining encrypted playback credentials and synchronizing only the
  in-memory Twitch cookie required by the official player.
- Hardened release automation with exact dependency versions, immutable
  GitHub Action commits, read-only build permissions, non-replaceable release
  assets, automated dependency update proposals, and signing-ready Windows
  configuration.
- Made reply threads compact and content-sized above the chat composer instead
  of occupying a tall fixed panel.
- Refined overlay chat so its border, composer, tools, and scrollbar stay out
  of the way until needed, while the paused-chat indicator remains available.
- Made overlay chat resize smoothly above its revealed composer and keep live
  messages pinned to the newest entry without moving readers who scrolled up.
- Kept profile cards inside the visible application area as asynchronous
  profile data changes their size or the window is resized.

### Fixes

- Fixed rapid Native stream switches allowing a cancelled older startup or
  stale end-of-file event to clear the new stream, reset its state, or trigger
  the legacy window-player fallback.
- Fixed reselecting the channel already playing from rebuilding its metadata,
  chat, and player; it now simply restores the existing player surface.
- Fixed closing playback briefly flashing a loading state by unmounting the
  player page before tearing down its main-process session.
- Fixed paused or history-trimmed chat drifting while new messages arrive by
  sharing the same anchored feed logic between side and overlay layouts.
- Fixed profile-card data loading or application resizing moving the card
  partly outside the visible window.
- Fixed overlay-opacity changes racing between synchronized renderer state and
  rapidly cycling through stale percentages.
- Fixed overlay scrollbars remaining visible while inactive and extending
  behind the chat composer.
- Fixed resuming Native playback from a paused stream causing frame skips or
  failing to return to the live edge.
- Reduced delays when opening chat-user profiles and other external links in
  the system browser.

## [0.3.1-alpha.1] - 2026-07-19

### Additions

- Added clickable chat usernames with an in-app profile card showing Twitch
  profile details, badges, available follow and subscription status, and the
  user's retained messages from the current chat.
- Added a live paused-chat indicator with its pending message count and a
  one-click return to the newest message.
- Rendered embedded Native controls directly in the main app window so player
  menus, chat overlays, and profile cards share the video canvas's compositor
  without a second Electron renderer. The separate controls window remains
  available only for the legacy window-hosted fallback.

### Fixes

- Hid Twitch's redundant leading `@username` in reply messages while preserving
  the official reply relationship and original message contents.
- Batched fast-moving chat updates and preserved the reader's position while
  paused, including when old messages must eventually be trimmed.
- Fixed rapid stream switching so a cancelled older startup cannot clear the
  selected embedded backend, trigger the window-hosted fallback, or tear down
  the newer stream.
- Fixed embedded video turning black after moving Native controls into the main
  window by isolating the video canvas and controls into explicit compositor
  layers.
- Kept the legacy Native fallback working when an embedded texture session
  fails after startup by switching its backend and controls together.
- Kept Twitch event cards purple when hovered in OLED mode and limited the
  hover feedback to the row behind the card.

## [0.3.0-alpha.1] - 2026-07-18

### Additions

- Added an embedded Native playback backend that renders libmpv through
  Electron's shared D3D11 texture pipeline, keeping video and React controls,
  menus, chat, and overlays in one composited window.
- Added GPU-accelerated OpenGL rendering for embedded Native playback, with
  orientation correction, bounded frame transport, renderer recovery, and the
  existing external-window Native backend retained as a fallback.
- Bundled the Windows texture-player addon and its required libmpv runtime into
  packaged builds so the embedded backend is available after installation.
- Made Native playback and the embedded renderer the defaults for new
  installations while keeping the official Twitch Standard player available.
- Added clickable Twitch reply threads that show retained conversation context,
  badges, emotes, timestamps, and reply actions in side and overlay chat.
- Added timeout and permanent-ban handling with a persistent choice between
  revealable placeholders and dimmed moderated messages.
- Replaced native browser tooltips with a consistent app-wide React tooltip
  layer that works above the embedded player.
- Added Twitch stream tags to followed-live and category stream cards.
- Added an in-app changelog viewer beside update controls, with an automatic
  once-per-version What's New popup after an update.

### Fixes

- Fixed Native overlays, quality menus, fullscreen chat, and keyboard shortcuts
  freezing or disappearing over video, and added M as the mute shortcut.
- Improved embedded-player startup so the player surface appears immediately
  while libmpv initializes, and restored controls after optimistic mounting.
- Hardened embedded playback against transient shared-texture import failures,
  stale frames, renderer-surface replacement, rapid channel switching, and
  resize-related white or black frames.
- Fixed the embedded video orientation and reduced CPU usage by replacing the
  software rendering path with the GPU-backed OpenGL bridge.
- Restored Native control visibility and five-second mouse-idle auto-hiding,
  including over fullscreen chat overlays and player menus.
- Fixed Standard fullscreen recovery so Escape and F11 cannot leave the app
  trapped in Chromium's HTML fullscreen state.
- Fixed missing Twitch badges by retrying multiple official CDN image sizes and
  hiding assets cleanly when every variant fails.
- Improved emote startup by loading 7TV, FrankerFaceZ, and BetterTTV
  independently, preserving provider priority, and lazily loading picker images
  below the visible rows.
- Fixed malformed Twitch emote-owner identifiers preventing otherwise valid
  badges and emotes from loading.
- Fixed small provider emotes being enlarged to the normal emote height.
- Fixed chat reply previews, deleted-message explanations, event-card hover
  styling, and Scroll to current positioning as the composer changes height.
- Fixed custom tooltips disappearing whenever live chat generated a scroll
  event; tooltips now remain attached to their hovered or focused controls.
- Fixed category pages failing when Twitch returns a null stream-tags field.
- Made Standard playback retry its initial play request and recover from
  Chromium blocking audible autoplay.
- Added a Twitch access refresh action so newly requested permissions, including
  user emotes, can be authorized without first deleting the existing session.
- Tightened the Twitch subscription drawer, removed overlapping website
  navigation, and constrained tall drawers to their internally scrollable
  content area.
- Applied the VioletWire icon to authentication, Twitch action, and detached
  control windows instead of Electron's default icon.
- Added loading and open states to the Subscribe button and delayed the
  subscription drawer reveal until Twitch's panel has rendered.
- Kept the Subscribe star unfilled while its drawer is merely open, reserving
  the filled state for a confirmed active subscription.

## [0.2.0-alpha.1] - 2026-07-17

### Additions

- Added FrankerFaceZ and BetterTTV global and channel emotes alongside Twitch
  and 7TV emotes.
- Added provider-aware emote rendering, rich emote previews, provider logos,
  animated variants, and support for FFZ and BetterTTV modifier effects.
- Redesigned the emote picker with resizing, favorites via Alt+Click, provider
  navigation, global and channel groups, unified search, and predictable
  progressive loading.
- Added official Twitch chat replies, reply context previews, and reply-thread
  metadata.
- Added username and emote autocomplete with mouse, keyboard, and Tab
  selection.
- Added subscription, resubscription, gift, raid, and other Twitch chat
  notices.
- Added clickable HTTP, HTTPS, and common bare-domain links that open safely in
  the system browser.
- Added mention highlighting and an optional mention notification sound.
- Added persistent chat font size, emote size, timestamps, history length,
  overlay transparency, chat-side placement, OLED mode, and audio-compression
  preferences.
- Added a settings modal that keeps the current stream open in the background.
- Added richer stream metadata with clickable categories, language, tags,
  subscription state, and channel details.
- Added a resizable native-player chat overlay and improved parity between the
  Standard and Native player chat experiences.
- Added project screenshots and expanded feature documentation.
- Licensed VioletWire-authored source under GPL-3.0-or-later and documented
  bundled third-party software and assets separately.

### Fixes

- Fixed player-mode and chat preferences not surviving application restarts.
- Fixed the Standard player opening paused and improved reuse of the
  authenticated Twitch playback session.
- Fixed chat autoscroll moving while the user reads older messages, including
  when bounded history removes old entries.
- Fixed duplicated chat messages and reduced unnecessary chat asset and emote
  fetching.
- Fixed slow or out-of-order emote loading with cached, deduplicated provider
  data and deterministic rendering.
- Fixed emote replacement spacing, URL parsing, wide emotes, and modifier
  emotes rendering as standalone images.
- Fixed native-player overlay ordering and bounds for the emote picker, search
  results, settings, and other application surfaces.
- Fixed emote and settings menus remaining open after clicking elsewhere.
- Fixed chat shortcuts activating while modifier keys are held, including
  Ctrl+C.
- Fixed OLED-mode hover states and improved chat-row hover and reply controls.
- Fixed native-player control and overlay positioning across resizing,
  fullscreen, and chat layout changes.
- Improved shutdown and IPC safeguards to avoid destroyed-window and broken-pipe
  errors.

## [0.1.0-alpha.1] - 2026-07-17

### Additions

- Initial public alpha release of VioletWire.
- Added Twitch authentication, followed streams, category browsing, Standard
  Twitch playback, experimental Native playback, native chat, and 7TV emotes.
- Added Windows packaging, bundled Streamlink and mpv runtimes, and GitHub
  release-based automatic updates.

### Fixes

- Fixed the packaged Standard player session and initial release startup.
