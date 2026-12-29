# IPTV Receiver for LG webOS

The **0.1.0 Developer Mode build** for LG webOS 4.x opens on a three-card home screen with **Live TV**, **Movies** and **Series**. It follows the Android TV layout and uses its illustrations, icons, colours and focus outline. The shortcut row contains TV Guide, Watch History and Favourites. Home favourites include all three types of content. Live TV has its own channel-only view of the same favourites.

The TV connects directly to an HTTP Xtream provider. It handles sign-in, browsing and a single native video player. No companion service runs on the packaging computer.

## Tested on the television

Device checks used an LG 49UK6400PLF with SDK 4.4.0 and firmware 05.50.70. The results below include 0.0.25, 0.0.26, candidate changes loaded during development and the installed 0.1.0 IPK. Remote key events were sent through the LG development connection. The app ran in the TV browser with an authorized account. Individual playback probes used a temporary progress recorder on the TV to avoid changing the viewer's library. No provider data or test harness ships in the IPK.

| Physical TV checks | Result |
| --- | --- |
| Replay comparison during development | Seven live channels were tried with both HLS configurations in the same app session. Six completed the revised HLS checks without a measured interruption or stream restart. For those six, median time from opening the channel to clock movement fell from 7.4 to 4.9 seconds. Network conditions varied. |
| Same HD channel, two 15 min 30 s samples | The first run had a 17-second pause. The revised player started in 4.4 seconds instead of 8. The clock advanced for 930 seconds with no measured gap, restart or dropped frame. Nine segment timeouts were absorbed. |
| Measured live formats | HLS samples included AVC with AAC or AC-3 and HEVC with AAC. The TV reported 1024 × 576, 1280 × 720, 1920 × 1080 and 3840 × 2160. Some UHD-labelled channels were Full HD. Native HLS and raw TS were tested separately. |
| Live TV guide | The preview showed one current and three upcoming programmes. Browsing preserved the guide for the playing channel. Guide mode followed the selected row. Full screen, statistics and Back kept the same stream. |
| Navigation | All ten sets of Home labels fit. The focus moved from Live TV through the other cards, Settings and shortcuts and returned to Live TV. On two episode lists, moving down and up took 12 and 13 ms on 0.1.0, versus 85 and 76 ms on 0.0.25. The latter runs created 142 and 126 elements. The updated lists reused the poster and created none. Right and Left crossed the six-poster page boundary. |
| On demand | Tests covered 11 films and 9 episodes across MP4, MKV and AVI. The measured picture sizes ranged from SD to 3840 × 1606 for movies and 3840 × 2160 for episodes. Tested pause, resume, ten-second skips and reopening. Five fast presses generated one seek after the change, down from five. |
| Recovery | A channel that froze in HLS played through the TS fallback. It reopened in 3.5 seconds and played for 50 seconds without an observed gap. Another entry returned a finite MP4 for both live formats. The app showed the wrong-format message. |
| Limits | In the first long 4K live check the clock advanced 834 seconds over 1015 seconds with 14 interruptions. Some UHD files and high-bitrate MKVs received too little data for continuous playback. One legacy MKV episode produced a decoder error on each attempt. |
| Installed 0.1.0 | The in-place update from 0.0.26 retained automatic login and opened Home. The package passed syntax, lint, dependency, locale and resource checks. Four film and four episode samples covered SD through UHD. Pause, play and ten-second seeks worked on each. In short checks the UHD film started in 6.8 seconds and the UHD episode started in 7 seconds with one 2.5-second pause. Network conditions were much better than during the earlier tests. |
| Resume on 0.1.0 | Eleven reopen checks included MP4, MKV and AVI films and episodes. The three longer checks resumed 2.8, 1.6 and 5.4 seconds early. The AVI movie took 17.8 seconds to resume and started 9.4 seconds early. Both UHD files advanced another 58 seconds without a measured gap. |
| Installed 0.1.0, live UHD | One 3840 × 2160 HEVC channel started in 5 seconds and played for 955.6 seconds with no measured gap or stream restart. The median buffer was 40 seconds. The TV counted 17 dropped frames out of 47,831. Memory samples from the LG CLI ranged from 201 to 212 MiB. The available network throughput was higher than in the earlier UHD test. |
| Channel sweep on 0.1.0 | Of 20 distinct channels, 17 played for the requested 40–72 seconds. Median startup time among those 17 was 4 seconds. Sixteen ran without a measured pause, including three that needed a recovery. One Full HD channel paused three times. All 17 kept the stream when switching between preview and full screen. One entry returned a finite MP4. Two other entries failed in both HLS players. Neither started when retried with HLS and then with TS on the same channel. |
| Channel retests on 0.1.0 | The Full HD channel with three pauses later played for 112 seconds without a pause, restart or dropped frame. A 1920 × 960 channel took 21 seconds to start on its first attempt and 4 seconds on the second. One 720p source ran out of playlist retries after 55.6 seconds in a longer check. Direct TS on the same entry started in 2 seconds and played for 132 seconds without a measured pause. |
| Longer on-demand checks on 0.1.0 | A 1916 × 816 MKV film, a 2558 × 1066 MP4 film and a 2561 × 1382 MP4 episode started in 2.3, 4 and 3.3 seconds respectively. Playback advanced for 122, 107 and 131 seconds with no measured gap. All three responded to pause, play and a ten-second skip. |
| Playlist refresh on 0.1.0 | On the 720p source that stopped, the revised HLS loader renewed the redirected address and played for 119 seconds with a 7.8-second pause. A separate on-device check covered network errors without a status, HTTP 509, a new redirect and cancellation. After reinstalling the revised IPK, the channel played for 132.2 seconds with one 7-second pause, three recovery attempts and no dropped frames. |
| Coverage on 0.1.0 | Across the channel sweep and other checks, 19 of 22 distinct live entries, 7 of 7 movies and 7 of 8 episodes from seven series started and completed at least one playback check. A completed check can include a pause or recovery. The legacy episode still produced a decoder error. |

A playback result requires the media clock to advance. The native LG player did not expose reliable video frame counts during these tests. Timings and buffer measurements depend on the stream, the network and the TV. A successful start or seek alone does not establish uninterrupted playback or audible sound.

### Earlier checks

Versions 0.0.23 and 0.0.24 used a synthetic catalogue in the TV's background Node runtime. These checks covered navigation, storage and player decisions with simulated APIs. In the simulated DOM, moving down and up in the guide and receiving one response created 9 elements in 0.0.24, down from 138 in the previous standard build. Twenty movie progress events created no new elements after the controls opened, down from 100. The earlier device checks below used the TV browser.

| Check | Result |
| --- | --- |
| First install and reopen (0.0.1) | After sign-in the TV listed channels. Closing and relaunching the app revalidated the account automatically. |
| In-place update to 0.0.2 | The TV reopened on Home in Italian with the saved account. The encrypted login remained in IndexedDB. |
| Home | All three Android illustrations loaded. The controls fit the 1920 × 1080 viewport with one focus indicator. |
| Movies | Opened a category, loaded six posters across a row and opened a movie with artwork and synopsis. Back restored the eighth selection. |
| Series | Opened a show with five seasons and selected season two, episode four. Switching to the description and back preserved the selection. |
| Catalogue controls | Used the genre filter and sorted by title. |
| Live update (0.0.6) | Automatic login succeeded. The TV loaded the bundled HLS library and reported Media Source support. Live searches opened the channel list without tuning. |
| Live navigation (0.0.7) | The in-place update retained automatic login and saved channels. Favourites appeared first. Checked every page of the live favourites, switched groups and returned to the previous selection. Browsing preserved the active channel. |
| Live playback (0.0.7) | Tested a provider group and Favourites. OK started a 704 × 396 preview, the second OK expanded it to 1920 × 1080 and Back restored the preview. In both tests the decoded frame count advanced, the source stayed the same and the player registered no reload during the transition. A longer viewing test encountered buffering and automatic retries. |
| Playlist recovery (0.0.8) | Reopened the same live channel in full screen after the update. During playback at 1920 × 1080, the first six HTTP 509 responses cleared in 1.6–1.8 seconds while decoding continued. On a later retry the provider returned an unrelated sequence window. The queue emptied and the player restarted automatically after a 9.3-second interruption. |
| Sequence recovery | During development on the TV, tested the new timestamp mapping across a forward and a backward sequence jump. Frames advanced through both joins. With 0.0.9 installed, the player recovered from eleven HTTP 509 responses over more than five minutes without a playback stall. |
| Buffer reserve (0.0.10) | Suspended new HLS segment downloads for 22.1 seconds on the TV while playlist updates continued. Playback advanced 22 seconds with no stall or restart. The reserve went from 41.4 to 19.4 seconds and returned above 34 seconds after downloads resumed. A separate live preview also filled its queue automatically. |
| Live channel retention and buffering (0.0.21) | Two live 3840 × 2160 sessions ran for 109 and 119 seconds after startup without a measured stall or restart. Separate 1080p, 720p and 576-line feeds also played. Other trials had interruptions, including one 13.6-second wait on a 1080p stream labelled 4K. |
| Decoder reset (0.0.22) | A test feed repeatedly rejected by MediaSource also failed in the native player. During development the app ended that attempt after roughly nine seconds. After installation, the original channel played at 1920 × 1080 for about 25 seconds before monitoring stopped. Longer playback is unverified on this version. |

## Controls

Use the arrows to highlight a field and OK to edit it. Select **Connect** after entering the base HTTP address and account details. The connection name is optional.

- Select **Movies** or **Series**, then a category and a poster. OK opens details without starting video. Back returns to the selected poster. Continue with Right from the last poster on a page or Left from the first to move between pages.
- In **Series**, choose a season to browse its episodes. Select an episode to play it. In **Movies**, choose **Play** on the details page. If a saved position exists, select **Resume** or **Restart**. During playback press OK to pause or continue and Left or Right to move ten seconds. Back returns to the details.
- Open **Live TV** to see groups on the left. **Favourites** lists saved live channels in their saved order. **All channels** and the provider groups follow it. Use the search button to filter the active column.
- Press **OK** or **Right** on a group to open the channel column. Up and Down move the highlight. Channel Up and Channel Down move by a page. Browsing leaves the playing channel alone.
- Press **OK** on a channel to start the preview on the right. The current programme and upcoming listings appear under the preview when available. They stay with the playing channel while you browse. Use Right and OK to switch to **TV Guide** and follow the highlighted channel instead. Press **OK** again on the playing channel for full screen. **Back** restores the same preview. **Left** returns to the groups and keeps the preview playing. Opening another group only changes the list. Use **Stop** to end playback or **Back** from the unfiltered groups to return Home.
- Select the star in the header to add or remove the highlighted channel. Removing a channel from the live Favourites group updates that list immediately.
- Press **OK** in full screen for live statistics. **Go live** appears when a newer safe position is available. Press OK again to jump or Up or Down to dismiss the panel. The panel closes automatically after 12 seconds.
- Use **Search** on Home to look across content types. **Settings** opens the account, language picker and sign-out controls. The connection count is a snapshot from sign-in.
- Logout requires confirmation and removes the saved account. If protected storage fails, the app offers a reset after confirmation.

## Live playback

The app loads hls.js and its TV adapter together on the first live HLS request on a TV with MediaSource. Later channel changes reuse the script. Sign-in, browsing, movies, episodes and direct TS playback use the TV's own APIs. If MediaSource is unavailable or the HLS engine is incompatible, the same IPK hands the stream to LG. In that case webOS controls segment loading, quality selection and buffering.

The app starts as soon as the player is ready. It prefers HLS when advertised by the provider. The bundled HLS engine sets **Go live** to three target segments behind the available edge, with a five-second minimum and respect for a longer hold-back specified by the playlist. At tune-in the player can start on an earlier segment boundary, skipping the oldest segment. The extra margin fits within six target segments and 60 seconds. This gives the queue more room to grow after playback starts. It adds some live delay without requiring a full queue at startup. It adapts quality within multivariant playlists and retries missing segments while retaining available video.

All live HLS sessions use the same buffering policy in preview and full screen. The player measures bytes per second of video for each rendition, including channels that omit the bitrate. It fills the available queue in the background without delaying the start or moving the viewer farther from live. The 120-second ceiling and 56 MiB sizing target limit how far it requests new segments. The final segment can extend past a target. If the TV reports a full buffer, the app reduces the byte target for that session. The actual reserve depends on the available playlist, playback position, connection and TV memory.

On compatible TVs with a direct live media playlist, the progressive reader sends clear transport stream packets to hls.js as they arrive. It uses 2048 packets per batch until a bitrate is available. The next batch size depends on the measured bitrate and the contiguous buffer. It targets a quarter second with less than six seconds left, half a second with less than twenty and 1.5 seconds otherwise, within a range of 256 to 4096 packets. Byte ranges, encrypted media, initialization data and low-latency parts stay on the standard loader. The reader checks progress in 64 KiB increments. If a response stops advancing, the HLS retry policy takes over after five seconds before the first block reaches the decoder or 8 to 15 seconds once part of a segment has been delivered. When retrying a partially delivered segment the next request uses the standard loader to avoid overwriting the same timestamps in small pieces. If the segment has already expired, the player can stream its successor progressively. This is separate from the overall download timeout. A sustained underflow can trigger a short refill with a two- to six-second target and an eight-second wait limit. A slow connection can still drain the entire queue.

The panel reports contiguous video already buffered and estimates the distance to the latest available media separately. This distance excludes the provider's own broadcast delay. A dash means the TV did not expose a measurement. Native LG playback handles TS and serves as a fallback for incompatible HLS playback. Native buffering and variant choices belong to webOS.

When a direct live playlist redirects to another address, a 509 response or an XHR network error without an HTTP status sends the next scheduled playlist retry to the channel's original address. After a successful refresh the player uses the working location. This retains buffered video and uses the existing stream. Cancelling a request leaves the location unchanged. Master playlists and native playback keep their own loading behaviour.

Some playlist updates jump to a different sequence of segments. When a simple live playlist lacks timing information, the player can signal a discontinuity and line up a new segment with the end of the buffered video. This preserves the queue. The programme may skip or repeat a few seconds because the feeds have no common clock. If the queue stops advancing and playback stalls, the player can restart the stream.

A live session keeps the selected catalogue entry through every retry. To change to another edition of the same channel, select it manually. A provider can still offer several HLS variants within one entry. The preview and full screen share the same video element and recovery state.

The app waits for the playback clock to advance before reporting success. If both the clock and decoded frames stop with playable video still in the queue, the player can hand the same channel to LG. For a stalled MediaSource decoder it prefers TS when the account advertises that format. The app remembers a working TS choice only for that in-memory channel entry. A failed attempt clears the preference. The first playlist can take up to 14 seconds to start arriving when the provider is bringing a source online. The startup timer leaves at least eight seconds after parsing to fetch video. A slow startup download can receive up to eight extra seconds while making progress. A finite MP4 response in place of the requested HLS playlist ends the attempt with a specific message and the option to try again. A MediaSource reset request before the first frame triggers a native LG attempt on the same entry. If that decoder also stalls on buffered media, the app offers a manual retry. Player recovery waits 1, 2, 4, 8 and 8 seconds between attempts. Twenty seconds of uninterrupted progress resets the retry budget. Changing channels, stopping playback or leaving the app cancels pending recovery.

## Movies and series

The app requests the original file from the provider. The TV handles decoding, buffering and seeking. For MP4 the player can pass the saved position through LG’s [mediaOption](https://webostv.developer.lge.com/develop/guides/resuming-media-with-mediaoption). Other files resume after a seekable range appears. The player also checks for an ignored MP4 start position. The decoder may resume several seconds before the saved point. Repeated Left or Right presses update the timeline immediately and trigger one seek after the last press.

During a refill the player shows the available buffer in seconds. It keeps the file open while the buffered range grows, even after 90 seconds. If neither playback nor the buffer advances for 45 seconds, the viewer can retry with OK. A manual retry uses the plain file URL and seeks to the last position. A decoder error has a separate message so the viewer can try another edition. Back and Stop release the player and cancel pending seeks.

A single non-adaptive file cannot switch to a lower bitrate when the connection slows down. Long pauses remain possible. Container names alone do not determine [codec support on webOS 4](https://webostv.developer.lge.com/develop/specifications/video-audio-40).

## Build and install

Use PowerShell 7 on Windows, Node.js 24 and [LG webOS CLI](https://webostv.developer.lge.com/develop/tools/cli-installation) 3.2.6. Packaging converts Android vector drawables to SVG, generates launcher icons and merges the selected Android translations with `strings.json`. The build produces one IPK in `webos/build/`. It contains the startup modules and strings in `receiver.js` and the live HLS code in `hls.min.js`.

The first build downloads [hls.js 1.7.5](https://github.com/video-dev/hls.js/releases/tag/v1.7.5) from npm and checks its pinned SHA-512 digest. Later builds recheck the cached archive under `webos/build`. The full UMD bundle retains alternate audio and HEVC and AC-3 support in transport streams. Its copyright and Apache 2.0 notices ship with the app. The TV never downloads executable code.

1. Install the CLI outside the repository. Put its executables on PATH and select the TV profile with `ares-config --profile tv`.
2. Follow [LG’s Developer Mode instructions](https://webostv.developer.lge.com/develop/getting-started/developer-mode-app) to pair the physical TV. Substitute the name of its existing profile for `my-tv` below.
3. From the repository root, package and deploy with the following commands.

```powershell
.\webos\Package.ps1
ares-install --device my-tv .\webos\build\io.github.antocanza.iptvreceiver_0.1.0_all.ipk
ares-launch --device my-tv io.github.antocanza.iptvreceiver
```

Check the remaining session time in Developer Mode and extend it before expiry. LG removes developer-installed apps when Developer Mode is disabled. A build installed this way has no LG Content Store listing.

## Privacy and implementation

The app generates a non-exportable [Web Crypto](https://www.w3.org/TR/webcrypto/) key on the television. The browser stores it with the encrypted account in IndexedDB. This relies on the TV’s application isolation. Code running with access to the app can still use the key. If storage is unavailable or unreadable, the app stops without falling back to plain text. The language preference is separate.

The TV stores favourites, watch history and playback positions separately from the login. These records use item identifiers under an account-specific key and survive sign-out. The app checks references against the current content filters before displaying them.

This private prototype uses **HTTP only**. Requests carry reusable credentials. [Unencrypted traffic](https://cheatsheetseries.owasp.org/cheatsheets/Transport_Layer_Security_Cheat_Sheet.html) can be read or changed on the network. The app refuses API redirects and uses provider-supplied adult flags, labels and category ancestry to filter listings. Automatic filtering depends on the provider’s metadata. Native player redirects and stream formats require testing.

Never put credentials, account names, provider addresses, stream URLs, catalog contents, inspector captures or pairing secrets in source, tickets, logs or packages. Keep Android’s release workflow separate. Run app checks only on the physical LG.

## Remaining work

Confirm sound on the TV speakers and repeat the interactions with a physical remote. Check persisted history across restarts, standby with Quick Start+, a cold restart and operation with the development computer off. Continue testing extended playback on additional TV models, especially across playlist changes and on high-bitrate files.

Catch-up, manual category locks, subscription reminders and audio, subtitle and display settings remain open.
