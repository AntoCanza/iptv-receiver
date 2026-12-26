# IPTV Receiver for LG webOS

The **0.0.24 Developer Mode build** for LG webOS 4.x opens on a three-card home screen with **Live TV**, **Movies** and **Series**. It follows the Android TV layout and uses its illustrations, icons, colours and focus outline. The shortcut row contains TV Guide, Watch History and Favourites. Home favourites include all three types of content. Live TV has its own channel-only view of the same favourites.

The TV connects directly to an HTTP Xtream provider. It handles sign-in, browsing and a single native video player. No companion service runs on the packaging computer.

## Tested on the television

The physical test device was an LG 49UK6400PLF with SDK 4.4.0 and firmware 05.50.70. The installed builds through 0.0.22 used an authorized subscription. Navigation events were sent through LG’s development connection.

For **0.0.23**, both packages were checked in the TV's background Node runtime with synthetic data and simulated browser, storage and player APIs. The same setup covered the single **0.0.24** IPK with and without MediaSource. Checks included navigation, catalogue filtering, favourites, history, playback decisions and retries.

With the same synthetic catalogue, moving down and up in the guide and receiving one response created 9 elements in 0.0.24, down from 138 in the previous standard build. Twenty movie progress events created no new elements after the controls opened, down from 100. These counts measure work requested from a simulated DOM. Rendering time, audio and video still need an on-screen check in the webOS browser.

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

- Select **Movies** or **Series**, then a category and a poster. OK opens details without starting video. Back returns to the selected poster.
- In **Series**, choose a season to browse its episodes. Select an episode to play it. In **Movies**, choose **Play** on the details page.
- Open **Live TV** to see groups on the left. **Favourites** lists saved live channels in their saved order. **All channels** and the provider groups follow it. Use the search button to filter the active column.
- Press **OK** or **Right** on a group to open the channel column. Up and Down move the highlight. Channel Up and Channel Down move by a page. Browsing leaves the playing channel alone.
- Press **OK** on a channel to start the preview on the right. Press **OK** again on that channel for full screen. **Back** restores the same preview. **Left** returns to the groups and keeps the preview playing. Opening another group only changes the list. Use **Stop** to end playback or **Back** from the unfiltered groups to return Home.
- Select the star in the header to add or remove the highlighted channel. Removing a channel from the live Favourites group updates that list immediately.
- Press **OK** in full screen for live statistics. **Go live** appears when a newer safe position is available. Press OK again to jump or Up or Down to dismiss the panel. The panel closes automatically after 12 seconds.
- Use **Search** on Home to look across content types. **Settings** opens the account, language picker and sign-out controls. The connection count is a snapshot from sign-in.
- Logout requires confirmation and removes the saved account. If protected storage fails, the app offers a reset after confirmation.

## Live playback

The app loads hls.js and its TV adapter together on the first live HLS request on a TV with MediaSource. Later channel changes reuse the script. Sign-in, browsing, movies, episodes and direct TS playback use the TV's own APIs. If MediaSource is unavailable or the HLS engine is incompatible, the same IPK hands the stream to LG. In that case webOS controls segment loading, quality selection and buffering.

The app starts as soon as the player is ready. It prefers HLS when advertised by the provider. The bundled HLS engine sets **Go live** to three target segments behind the available edge, with a five-second minimum and respect for a longer hold-back specified by the playlist. At tune-in it can choose up to one earlier segment when the playlist is long enough. The extra margin is capped at a 45-second target and keeps a segment clear of expiry. This gives the queue more room to grow after playback starts. It adds some live delay without requiring a full queue at startup. It adapts quality within multivariant playlists and retries missing segments while retaining available video.

All live HLS sessions use the same buffering policy in preview and full screen. The player measures bytes per second of video for each rendition, including channels that omit the bitrate. It fills the available queue in the background without delaying the start or moving the viewer farther from live. The 120-second ceiling and 56 MiB sizing target limit how far it requests new segments. The final segment can extend past a target. If the TV reports a full buffer, the app reduces the byte target for that session. The actual reserve depends on the available playlist, playback position, connection and TV memory.

On compatible TVs, the player loads the first full segment to set up the decoder. For direct live media playlists it can then feed clear transport stream data to hls.js in smaller chunks before the segment finishes downloading. Batch size tracks the channel's measured bitrate, aiming for about half a second of video per batch within a 512 to 4096 packet range. Byte ranges, encrypted media, initialization data and low-latency parts stay on the standard loader. The reader checks progress in 64 KiB increments. If a response stops advancing, the HLS retry policy takes over after five seconds before the first block reaches the decoder or 8 to 15 seconds once part of a segment has been delivered. When retrying a partially delivered segment the next request uses the standard loader to avoid overwriting the same timestamps in small pieces. If the segment has already expired, the player can stream its successor progressively. This is separate from the overall download timeout. A sustained underflow can trigger a short refill with a two- to six-second target and an eight-second wait limit. A slow connection can still drain the entire queue.

The panel reports contiguous video already buffered and estimates the distance to the latest available media separately. This distance excludes the provider's own broadcast delay. A dash means the TV did not expose a measurement. Native LG playback handles TS and serves as a fallback for incompatible HLS playback. Native buffering and variant choices belong to webOS.

For a direct live media playlist delivered through a redirect, an HTTP 509 response makes the next scheduled playlist retry use the channel's original address. The player then keeps the working location. This retains buffered video and uses the existing stream. Master playlists and native playback keep their own loading behaviour.

Some playlist updates jump to a different sequence of segments. When a simple live playlist lacks timing information, the player can signal a discontinuity and line up a new segment with the end of the buffered video. This preserves the queue. The programme may skip or repeat a few seconds because the feeds have no common clock. If the queue stops advancing and playback stalls, the player can restart the stream.

A live session keeps the selected catalogue entry through every retry. To change to another edition of the same channel, select it manually. A provider can still offer several HLS variants within one entry. The preview and full screen share the same video element and recovery state.

The app waits for the playback clock to advance before reporting success. If the clock stops inside several seconds of buffered video, the player can reattach the same stream. The first playlist can take up to 14 seconds to start arriving when the provider is bringing a source online. The startup timer leaves at least eight seconds after parsing to fetch video. A slow startup download can receive up to eight extra seconds while making progress. A finite MP4 response in place of the requested HLS playlist ends the attempt with a specific message and the option to try again. A MediaSource reset request before the first frame triggers a native LG attempt on the same entry. If that decoder also stalls on buffered media, the app offers a manual retry. Player recovery waits 1, 2, 4, 8 and 8 seconds between attempts. Twenty seconds of uninterrupted progress resets the retry budget. Changing channels, stopping playback or leaving the app cancels pending recovery. Movies and series use separate controls and retain their original playback behaviour.

## Build and install

Use PowerShell 7 on Windows, Node.js 24 and [LG webOS CLI](https://webostv.developer.lge.com/develop/tools/cli-installation) 3.2.6. Packaging converts Android vector drawables to SVG, generates launcher icons and merges the selected Android translations with `strings.json`. The build produces one IPK in `webos/build/`. It contains the startup modules and strings in `receiver.js` and the live HLS code in `hls.min.js`.

The first build downloads [hls.js 1.7.5](https://github.com/video-dev/hls.js/releases/tag/v1.7.5) from npm and checks its pinned SHA-512 digest. Later builds recheck the cached archive under `webos/build`. The full UMD bundle retains alternate audio and HEVC and AC-3 support in transport streams. Its copyright and Apache 2.0 notices ship with the app. The TV never downloads executable code.

1. Install the CLI outside the repository. Put its executables on PATH and select the TV profile with `ares-config --profile tv`.
2. Follow [LG’s Developer Mode instructions](https://webostv.developer.lge.com/develop/getting-started/developer-mode-app) to pair the physical TV. Substitute the name of its existing profile for `my-tv` below.
3. From the repository root, package and deploy with the following commands.

```powershell
.\webos\Package.ps1
ares-install --device my-tv .\webos\build\io.github.antocanza.iptvreceiver_0.0.24_all.ipk
ares-launch --device my-tv io.github.antocanza.iptvreceiver
```

Check the remaining session time in Developer Mode and extend it before expiry. LG removes developer-installed apps when Developer Mode is disabled. A build installed this way has no LG Content Store listing.

## Privacy and implementation

The app generates a non-exportable [Web Crypto](https://www.w3.org/TR/webcrypto/) key on the television. The browser stores it with the encrypted account in IndexedDB. This relies on the TV’s application isolation. Code running with access to the app can still use the key. If storage is unavailable or unreadable, the app stops without falling back to plain text. The language preference is separate.

The TV stores favourites, watch history and playback positions separately from the login. These records use item identifiers under an account-specific key and survive sign-out. The app checks references against the current content filters before displaying them.

This private prototype uses **HTTP only**. Requests carry reusable credentials. [Unencrypted traffic](https://cheatsheetseries.owasp.org/cheatsheets/Transport_Layer_Security_Cheat_Sheet.html) can be read or changed on the network. The app refuses API redirects and uses provider-supplied adult flags, labels and category ancestry to filter listings. Automatic filtering depends on the provider’s metadata. Native player redirects and stream formats require testing.

Never put credentials, account names, provider addresses, stream URLs, catalog contents, inspector captures or pairing secrets in source, tickets, logs or packages. Keep Android’s release workflow separate. Run app checks only on the physical LG.

## Remaining work

Confirm sound on the TV speakers and test playback of a movie and an episode. Verify pause, seeking, resume, errors and retries with the physical remote. Continue observing long HLS sessions, especially when playlist sequences change. Check sustained playback on additional TV models and recheck decoder startup across app restarts. Check watch history and the current and upcoming guide entries. Test Quick Start+ standby separately from a cold restart and repeat with the development computer off.

Catch-up, manual category locks, subscription reminders and audio, subtitle and display settings remain open.
