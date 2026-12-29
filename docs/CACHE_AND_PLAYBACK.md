# Playback and artwork lifecycle

## Rotation and fullscreen

Each player navigation entry owns one PlaybackViewModel and ExoPlayer, built with the application context. Preparing the stream happens once when that ViewModel is created. Activity recreation detaches and reattaches PlayerView without preparing or releasing the player, preserving position and play/pause state. Leaving the player releases it; stopping the visible player pauses it. A visible picture-in-picture window continues the same session. Movie/episode checkpoints also support durable resume after process death, as described below.

Landscape automatically hides the header and system bars. The player fullscreen button can request landscape; exit/Back releases that request and returns to the device's orientation policy. Synchronizing Media3's icon temporarily disconnects its listener, because Media3 also emits the fullscreen callback for programmatic state changes.

## Volume leveling

With leveling enabled, `ExoPlaybackEngine` selects `LevelingRenderersFactory` for both network and local media. The Media3 sink supplies interleaved PCM16 to a separate `VolumeLevelingAudioProcessor` per session. Float output and audio offload bypass that chain and stay disabled. For clear compressed audio the sink prefers decoding to PCM when a compatible decoder and PCM output are available. Direct-only routes keep their original audio. Turning leveling off selects the normal ExoPlayer configuration at the next player creation.

The leveler measures channel-averaged power in a centered triangular window spanning 100 ms. Two rolling averages require constant work per frame. A shared gain preserves the channel balance and brings active passages toward −28 dBFS RMS at a 48:1 compression ratio. Positive gain is limited to 14 dB. It fades in between −55 and −44 dBFS to avoid amplifying very low background levels. The target is a maximum 2 dB spread across 400 ms RMS windows of continuous active audio. Silence, pauses, very quiet passages and individual sample peaks are outside that target.

The leveler buffers 50 ms for its centered measurement. A separate limiter looks ahead another 5 ms and caps digital sample peaks at −9 dBFS with a 32 ms release. Android's system volume is unchanged. At end of stream the processor emits its delayed frames after the sink consumes the previous output. A seek or stream flush discards pending samples and resets both stages. Rotation and picture-in-picture keep the same player.

## Picture-in-picture

`MainActivity` declares native PiP support and handles orientation, screen-size and layout configuration changes. `PlaybackPictureInPicture` binds the current `PlaybackViewModel` and video view; streaming and downloaded playback share this integration. Android owns window positioning, edge snapping, supported sizes and resizing gestures. The app supplies the video bounds for transitions and a bounded aspect ratio derived from video dimensions, pixel shape and the selected display override. Pinching changes window size, not the video aspect setting. Invalid or extreme stream dimensions are normalized before building the system parameters. PiP hides the header, normal controls and dialogs while retaining video and subtitles.

On Android 12+, the controller updates auto-entry parameters while playback is intended, including buffering and live reconnects. Older supported versions enter from `onUserLeaveHint`. Auto-entry follows the active player's intent rather than `isPlaying` alone, so a temporary buffering interval does not cancel it. Paused playback, completed on-demand media, terminal failure and audio-focus suppression do not auto-enter. The player toolbar also allows manual entry while paused. Catalog navigation without a bound player clears the entry/actions state. Unsupported devices or denied PiP entry leave normal background pausing in place.

Platform `RemoteAction` buttons provide play/pause and ten-second backward/forward seeking for seekable non-live media, bounded to the current timeline. Live classification comes from the playback engine, so a progressive live source does not acquire on-demand seek actions merely because of its container. Immutable, app-scoped pending intents carry only a session token and command; the non-exported receiver checks the active session, visible PiP state and unlocked screen before controlling the player. Detaching cancels its pending actions. No playback service, overlay permission, new dependency or persistent media URL is introduced.

Visible PiP remains in the started activity lifecycle, so switching away from the full app does not pause it. Closing PiP or stopping the activity pauses and checkpoints playback. Screen-off handling also pauses immediately, and waking/unlocking only refreshes PiP availability. Expanding preserves the same player and its current play/pause state. Closing the window can end its activity; reopening must not implicitly prepare/play a replacement. Existing durable movie/episode bookmarks support an explicit later Resume. Full player-route restoration after process death is still outside the current guarantee.

Detaching or replacing the bound playback model also pauses the previous model, independently of activity stop. This covers navigation delivered to the `singleTask` activity while it remains `STARTED`, such as an `open_downloads` notification opening Downloads over playing PiP. Clearing the binding cancels stale actions and prevents the hidden session from continuing playback or live recovery.

The Downloads notification uses a launcher intent with explicit `NEW_TASK | RESET_TASK_IF_NEEDED` flags to expand an existing PiP task. `MainActivity` signals every new Downloads request to its navigation flow, which returns to the list even when an offline player was already open. The removed player pauses and its destination is popped rather than displaying a library screen inside PiP.

| Transition | Required playback behavior |
| --- | --- |
| Playing/buffering/reconnecting → Home | Continue in PiP when supported and allowed. |
| Paused → Home | Remain paused without automatic PiP entry. |
| Paused → manual PiP → expand | Retain the paused position and same session. |
| PiP → drag/resize/expand | Preserve player identity, selected display settings and play/pause state. |
| PiP → close, or any player → screen off | Pause, save eligible progress and cancel pending live recovery. |
| Bound player → detach or replace | Pause the previous model even if the activity remains started. |
| Screen on/unlock/reopen | Refresh availability/UI without automatically resuming. |

Audio-only playback with a locked screen or closed window is outside this feature. Live pausing remains limited by the stream's available buffer/window; PiP adds no recording or time-shift storage. Offline PiP retains the local file/content-only source and existing parental checks. Android/OEM window behavior remains system-owned, so minimum API support does not promise identical gestures or sizes on every device.

See the [user guide](USER_GUIDE.md#picture-in-picture) for gestures, [Android's PiP guide](https://developer.android.com/develop/ui/views/picture-in-picture) for the platform contract, and [verification](VERIFICATION.md) for the device evidence and remaining coverage.

## Screen sleep

The retained playback engine owns the screen-awake policy. Actual playback keeps the display on; pause, stop, end, suppressed playback and terminal failure release the activity's `FLAG_KEEP_SCREEN_ON`. Android then handles input and its normal screen timeout. The app does not draw a black overlay, change system display settings or request device-administrator permissions.

Startup, buffering and automatic live recovery receive at most 60 seconds of screen-awake grace per continuous wait. Reconnect attempts share that deadline; rotation cannot renew it. Actual playback or an explicit Retry starts a fresh allowance. Exhausted recovery releases the hold immediately, and leaving the player removes listeners and cancels the timer. Releasing the hold does not itself cancel recovery; stopping the player or switching the screen off pauses playback and cancels recovery. Visible PiP retains the active session.

The precise screen-off time follows device settings and Android policy; the grace period is not a forced-lock deadline. Follow [Android's screen-awake guidance](https://developer.android.com/develop/background-work/background-tasks/awake/screen-on). JVM policy tests cover state changes and deadlines; hardware checks are recorded in [verification](VERIFICATION.md).

## Durable movie and episode progress

After playback actually starts, movie and episode positions are checkpointed every five seconds and on seek, pause, activity stop and player removal. Final writes use an application-owned I/O scope so leaving a navigation entry does not cancel them. A forced process kill can lose the last few seconds since the latest completed checkpoint. Live TV and catch-up never receive movie/episode bookmarks.

Positions are isolated by normalized provider/account, content type, title ID and episode ID in the app-private version-1 `viewing.db` SQLite database. Each checkpoint updates one row with position, optional duration, current completion, a persistent watched flag and last actual playback timestamp. No titles, credentials or URLs enter progress rows. History keeps identifiers, display titles, stream extensions and playback-start timestamps; it is read in 50-entry increments and enriched with individual progress lookups. Movies/episodes remain in recent history for 180 days; live channels for ten days. Watched status and resume points do not expire and survive logout/cache cleanup. Settings clears the connected account’s history/progress after confirmation. App-data clearing/uninstallation removes all local records; there is no cloud/device synchronization.

Movie details and episode rows show Unwatched, In progress, Watched or Watched/watching again, with position/duration, progress and remaining time where available. Resume starts directly at the latest stored position; Start over is separate. History retains its Resume/Start over choice. Saved seeks run before preparation without resetting on rotation. Start over resets the current bookmark while preserving duration and watched status. Manual Mark watched/Mark unwatched edits are durable; marking unwatched clears the current position. Opening details or manually marking a title never creates a playback-history entry or invents a play date.

A title becomes resumable after five seconds. Playback ending or reaching 95% of a known duration completes the current viewing and sets the watched flag. Completed titles start from the beginning; rewatching keeps the watched flag independently of the new position. Unknown durations permit resume when seeking is supported and complete only on playback end or a manual mark. The bar represents playback position, not accumulated viewing time. Out-of-order saves cannot overwrite a newer restart/manual edit; callbacks queued before confirmed clearing cannot repopulate the data.

Series Continue selects the latest played regular episode when resumable, otherwise the next unwatched episode in numeric season/episode order. Legacy bookmarks without dates still supply a resumable episode. Unwatched series start at the first regular episode; specials remain selectable and are the fallback when no regular episodes exist. Details initially select the continuation season and show its watched count. Player return, lifecycle resume and completed checkpoint writes refresh details. Only Media3's ended state triggers the next-episode prompt. The timer runs in a resumed screen outside PiP. Switching episodes replaces the player destination while retaining the season screen. A change of season also updates the selected row for Back.

Existing version-1 progress/history account files import together in one transaction with a durable account import marker. The compatibility progress reader also supports version 2 (watched flag and optional playback timestamp). Unreadable/unsupported legacy files roll back import without overwriting sources; repaired files can retry. Existing history dates seed last-played timestamps only when still available; expired dates cannot be reconstructed. Imported files cannot overwrite later database edits or resurrect cleared progress.

## Subscription expiry reminders

The foreground browsing UI checks the provider's sign-in expiry snapshot on entry/resume and once per minute while visible. The first reminder becomes eligible when the local expiry date is at most two calendar months away. An unknown/invalid expiry produces no reminder. Renewed expiry values have independent acknowledgements; the provider date is refreshed by authentication on app reopening, not inferred from playback or a device notification schedule.

| Local days to expiry | Minimum time after the last acknowledgement |
| --- | --- |
| More than 30, within the two-month window | 14 days |
| 15–30 | 7 days |
| 8–14 | 3 days |
| 4–7 | 1 day |
| 3 or fewer, including expired active sessions | 12 hours |

OK, Android Back or outside dismissal closes the popup and records acknowledgement for that account and exact expiry value. Acknowledgements survive app restarts in app-private files outside caches. The current urgency band determines when a repeat becomes due, so entering a closer band can bring the next reminder forward. The player and resume-choice dialog defer expiry popups until browsing. These are in-app prompts while the app is open; no background/system notifications are scheduled.

## Display and track controls

The player exposes icon controls for display settings, available subtitles, stream information and a live channel's guide. Multiple audio tracks add an audio-language control. Subtitle selection includes a true disabled-text option, including forced tracks; the CC icon appears from prepared text tracks and reflects actual selection. Native track menus use Media3 translations. An advertised caption track does not establish that cues are transmitted continuously.

Fit, Zoom and Stretch are independent of automatic/16:9/4:3/21:9 aspect overrides. The retained PlaybackViewModel holds these choices during the session. The custom PlayerView applies overrides on subsequent video-size events and applies layout settings only when they change. The view reattaches its player when Compose reuses it with a different playback session; it retains Media3's SurfaceView and enables the library's Android 14 Compose synchronization workaround. Changing the display does not reload the source. Stream information reads actual video/audio input formats, tracks and timeline on the main thread while its dialog is open; missing fields remain unknown and declared bitrates are not throughput measurements.

Opening the full guide from the live browser stops the preview. From a standalone live player the guide pauses playback and Back restores the previous play state. Choosing another programme replaces the player behind that guide. Catch-up uses finite playback and a programme-length clip; watch history continues to record the channel using the existing schema. It does not persist programme URLs or act as an archive bookmark.

## Playback buffer

At normal speed Media3 loads ahead to a target of 120 seconds for live TV and 90 seconds for movies, episodes, catch-up programmes and completed downloads. It resumes loading when less than 60 seconds remain. The player can start as soon as its separate startup threshold is met.

| Source | Startup | Resume after buffering | Memory target |
| --- | ---: | ---: | --- |
| Live TV | 1.5 s | 4 s | 56 MiB |
| Streaming movies, episodes and catch-up | 1 s | 2 s | Automatic by track |
| Local files and shared downloads | 1 s | 1 s | Automatic by track |

The byte target takes priority over duration. High bitrates, slow transfers, short clips and the provider's live window can all reduce the available reserve. Media3 can also shorten the live restart threshold based on the target live offset. Buffering uses memory and creates no permanent copy.

## Live stream buffering and recovery

Live channels use the provider's `PlaybackSource.isLive` flag to enable recovery. When advertised by the provider, live playback prefers HLS (`m3u8`) over a progressive TS connection; TS remains the fallback. Format names are normalized before preference selection. HLS provides a rolling segmented stream rather than a sequence of ended TS media items.

Live playback requests a 30-second offset from the broadcast. The provider's timestamps and HLS window affect the actual delay.

Live HTTP requests use five seconds to connect and 15 seconds to read. Remote on-demand playback allows 15 and 45 seconds respectively. The loading message changes after ten seconds. Temporary loader failures can retry up to ten attempts, with delays capped at 1.5 seconds, while already-buffered samples remain usable. Invalid schemes, TLS validation failures, permanent HTTP rejections and Media3's non-retryable failures retain their terminal decisions. Requests and their headers stay under Media3's normal loading lifecycle; no TS byte-stream concatenation is used.

Some providers reject an expired redirected live playlist with HTTP 509. A timeout, disconnected socket, failed host lookup or unexpected end of input during the redirected request can also trigger a single renewal. For a single-media live HLS playlist, manifest loading can renew that session through the original authenticated stream address and retain the latest resolved delivery address for subsequent refreshes. This happens inside manifest loading, preserving already-buffered samples and decoder state. The parser enables it only when the initial result is a media playlist: master/variant routing stays under Media3's normal control, and segment/key requests never use this manifest-only renewal. The original request is never recursively renewed. All addresses stay in memory and the session's diagnostic string is redacted.

The player samples live progress every five seconds. It allows continued buffering while more data arrives. Thirty seconds without growth, a frozen playback position with at least three seconds of buffered media, live EOF, an expired window or a temporary network failure can trigger recovery. If data or playback resumes during the delay, the watchdog preserves the current stream. Otherwise the player resolves the same channel again under the current parental policy and reopens it at the default position. A provider-advertised TS stream can replace HLS after two failed retries, a malformed manifest or container, a decoder failure or a stall with enough data buffered. Manual Retry restores the preferred format. Unsupported decoding can select another compatible quality of the same title. Denied access and certificate failures remain terminal.

Movies and episodes keep their finite playback behavior. Rapid ten-second touch, TV and picture-in-picture commands accumulate into one bounded seek after a 250 ms quiet period. Pausing through the transport model or leaving the player cancels a pending seek.

Reconnect delays are 1, 2, 4, 8 and 8 seconds. Ten seconds of uninterrupted clock movement renews the retry budget, allowing recovery across recurring provider disconnects while bounding retries during a persistent outage. After five unsuccessful attempts, the existing Retry action is shown. Invalid URI schemes, TLS handshake or certificate failures and permanent HTTP failures such as 401/403 stop automatic recovery. Temporary HTTP responses (404/408/410/429 and 5xx) can be retried.

The recovery controller belongs to the retained player and runs on its main thread. Rotation cannot duplicate it. Pause, stopping the visible player, screen-off, audio-focus/noisy-output pauses and leaving the player cancel pending recovery; reconnects never force `playWhenReady` back on. A visible PiP session can continue reconnecting. Buffering/reconnects show a spinner, successful playback clears stale errors, and the first-playback listener still records each viewing session only once. No stream URLs or provider errors are logged by recovery.

Media3 documents its [buffer controls](https://developer.android.com/reference/androidx/media3/exoplayer/DefaultLoadControl.Builder), [error-to-IDLE event order and prepare behavior](https://developer.android.com/media/media3/exoplayer/listening-to-player-events) and [default-position recovery for expired live windows](https://developer.android.com/media/media3/exoplayer/live-streaming).

## Artwork requests

Provider artwork fields are normalized into ordered HTTP(S) candidates. Relative URLs resolve against the provider. Invalid primary values no longer hide usable alternate fields; movie details can supply additional artwork. HTTP sources are tried through HTTPS first, with the supplied HTTP URL retained as a fallback. The image client accepts both schemes and cross-protocol redirects automatically; there is no per-connection HTTP option. TLS validation remains enabled for HTTPS. Invalid or unavailable artwork keeps a stable placeholder; a client cannot repair a provider's missing file.

Compose lazy layouts may precompose cells outside the viewport. The browser checks visible grid keys and instantiates AsyncImage only for visible cards; a cell leaving the viewport disposes its request. Details artwork is gated by visible list keys. Memory/disk cache hits are reused on return. No independent prefetcher is installed.

One application-owned Coil loader uses a 12 MiB memory limit and a 50 MiB disk limit in `cache/artwork-compatible`. Decoding uses rendered dimensions and supports common bitmap formats plus SVG. Cache-Control is respected by the Coil 3 cache-control strategy.

## Periodic app maintenance

WorkManager schedules one unique daily job with a six-hour flex window, battery-not-low constraint and initial one-day delay. It retries while the process is in the foreground. While backgrounded it removes files older than 24 hours from the app's `cache/tmp` and `cache/temporary` directories and prunes expired recent-history entries. It clears the artwork disk cache through Coil's API once at least seven days have elapsed since the last clearing. Cache size limits apply independently between maintenance runs; durable progress is not pruned.

Only app-owned cache directories are eligible. Canonical containment and symlink checks prevent temp pruning from following external paths. Preferences, encrypted account data, databases, downloaded media and project workspace files are excluded. Android can delay background work; the app promises no precise cleanup time. Ordinary streaming uses no persistent video cache.

## Explicit offline downloads

`DownloadRepository` manages direct movie/episode files with the existing WorkManager scheduler and an app-owned native HttpURLConnection transfer implementation. One transfer runs at a time. A versioned atomic `files/downloads/index.bin` tracks opaque account/content identifiers, safe display/classification metadata, local file/document locations, status, byte totals, validators and worker generations. Unsupported/corrupt indexes fail visibly without being overwritten. Provider artwork, playback addresses and credentials are excluded from this index. Pending request URLs are stored separately using Android Keystore AES-GCM encryption and removed on completion/removal/logout.

Private files live under `files/download-media`; selected local document trees use persisted read/write grants and seekable file descriptors directly, without an additional internal copy. Existing entries retain their original location. ContentResolver operations accept only granted local ExternalStorageProvider trees; private-file access checks containment and symlinks. Cloud document providers and adaptive/offline-DRM/live recording are outside this initial implementation. Files in user-selected shared folders can be accessed outside the receiver, so app parental controls cannot govern other applications.

Resume uses Range plus If-Range only with a strong ETag or Last-Modified validator. A server returning a full response restarts/truncates the destination; invalid ranges/changed validators are rejected. A file without a resume validator restarts when retried. Empty/truncated responses, manifests and error documents never become Ready. Pause/removal changes the generation before cancelling work; stale callbacks cannot mark files complete or recreate removed entries. Jobs respect network constraints and Android's background execution limits; foreground notifications reopen Downloads. Individual scheduling times and uninterrupted background completion are not guaranteed.

The offline navigation entry works independently of provider authentication. Its retained Media3 player reads through a file/content-only data source with no HTTP fallback; provider playback keeps its HTTP(S)-only manifest/segment guard. Current parental policy is evaluated using the downloaded item's category ancestry/adult snapshot, and blocks active playback when policy changes. Blocked list entries retain generic storage-management controls without title exposure. Offline checkpoints/history use the initialized account's existing viewing.db rows, version ordering and clear tombstones. Explicit logout hides retained media and removes pending request secrets; app reopening after network failure does not require reauthentication to open completed downloads.
