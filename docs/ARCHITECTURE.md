# Architecture

## Product decisions

Android is the released application. A separate webOS 4.x prototype in `webos/`
uses one HTML video element, Web Crypto and IndexedDB. A single IPK handles
movies, episodes and direct TS with the LG player. On the first live HLS
request with MediaSource, `stream.js` loads a local script containing hls.js,
the playlist adapter and the progressive reader. LG handles HLS if the
engine is unavailable or incompatible. For a redirected live media playlist,
the engine can renew its location on the next scheduled retry after HTTP 509.
For disjoint sequence ranges on simple live playlists without a shared clock,
`webos/src/hls.js` can start a new timestamp mapping at the end of the buffered
range. This uses the pinned hls.js fragment model at `LEVEL_UPDATED`.
When updating hls.js, check event ordering and playback across forward and
backward sequence changes on the physical TV.

The LG runtime has a Fetch reader and lacks AbortController. On a direct
live media playlist, `fragment.js` can stream ordinary clear segments
to hls.js after the first segment loads in full. Install the fragment
loader at `FRAG_LOADED` so it receives the second request. Playlists,
ranges, keys and initialization segments continue through the XHR policy.
Stopping cancels the reader. A request still waiting for headers on older
webOS has its response body cancelled as soon as the headers arrive.
The loader discards callbacks from cancelled requests.

The same session sizes its forward queue from each rendition's declared
and measured bitrates. The estimate uses media duration and byte count,
independent of how fast a segment arrived. A full buffer lowers the byte
budget for subsequent requests and retries. The live synchronization
target stays independent of that budget.
The session checks access to the selected channel at each retry. Only a
viewer action can switch to another catalogue entry. The player confirms
that the media clock advances before recording a successful start.

The packaging script converts Android TV vector illustrations and icons to SVG
and reuses the Android translations and launcher artwork. It merges the selected
strings and startup modules into `receiver.js`. The app indexes account records
in memory when it opens the library and updates the index on each write.
IndexedDB retains the original version 1 array. The prototype ports
selected Xtream and parental filtering rules to JavaScript. The compiled TV
clients and the Windows client below remain design proposals.

- One Android package for phones, tablets and TV. A TV launcher entry selects the same activity.
- Native Kotlin, Jetpack Compose, lifecycle-aware ViewModels, coroutines and Flow.
- Xtream-compatible provider login: HTTP or HTTPS base URL, username and password.
- No separate application account or backend in the initial release.
- One active provider connection and one player at a time.
- Account APIs, video and artwork accept HTTP and HTTPS automatically. HTTPS retains platform certificate verification; HTTP traffic is unencrypted.
- Android 8.0 (API 26) minimum; compile SDK 37.2, target API 36 and Build Tools 36.0.0.
- Device language by default, English fallback and ten selectable interface languages; see [localization](LOCALIZATION.md).

The current application is 0.4.0 (versionCode 24). The [version catalog](../gradle/libs.versions.toml) pins the Android Gradle plugin, Kotlin, the Compose compiler plugin and Media3. The [Gradle Wrapper](../gradle/wrapper/gradle-wrapper.properties) pins Gradle and its distribution checksum. CI uses JDK 21 and the application targets Java 17 bytecode. See the [build settings](../README.md#run-locally). AGP provides built-in Kotlin for Android, so do not also apply `org.jetbrains.kotlin.android`.

Lint treats correctness warnings as errors. Dependency-version and target-SDK migration notices remain informational. Dependencies are handled through Dependabot review; the deliberately pinned API 36 target must be reviewed against current platform/store requirements before release. This avoids an unrelated upstream release unexpectedly breaking a development build.

## TV navigation

The configuration UI mode selects TV independently of width, orientation and night mode. A tablet in landscape keeps the touch layout. The TV Home and catalog grids share the same session, filtered repositories, view models, watch progress and download storage as mobile. Search and credential editors activate on explicit selection.

The TV grid follows column indices and restores a content key with a bounded index fallback. TV controls draw a two-tone outline at the active focus target. Screen entry waits for the resumed navigation entry. Video uses the existing Media3 engine with a remote transport and no automatic picture-in-picture. The full guide stops a browser preview. Opening the guide from a standalone player pauses it and returning restores its previous play state.

## Platform expansion

The priority is reliable playback and responsive interaction on each device.
Code sharing must preserve access to the platform's media pipeline, hardware
decoders, lifecycle, input and storage facilities. Framework choice alone does
not establish which implementation is fastest; measure release builds on hardware.

### Initial implementation candidates

| Platform | Application and interface | Playback boundary |
| --- | --- | --- |
| Android | Retain Kotlin and Jetpack Compose | Retain Media3 and the existing recovery/session handling |
| Windows | C# and WinUI 3 as the initial native desktop candidate | Evaluate Windows MediaPlayer/Media Foundation against the required streams before selecting the engine |
| LG webOS | Evaluate the vendor's compiled Flutter SDK | Prove the public native media integration, supported formats and release eligibility before porting features |
| Samsung Tizen | Evaluate Flutter for Tizen, allowing TV code reuse with LG | Use the supported TV media integration; verify playback, plugin/toolchain compatibility and distribution |

Flutter uses its own rendered widgets; compiling an application with Flutter does
not make it use Windows, Android or TV system widgets. The proposed TV clients
would be compiled applications rather than hosted websites. Their common source
must still build separately with each vendor's SDK. No migration of the existing
Android interface to Flutter is implied.

Vendor documentation checked on 2026-10-27:

- [LG Flutter SDK requirements](https://github.com/lg-flutter-webos/flutter-webos/blob/main/doc/getting-started.md):
  webOS 26 Re:New or later; Ubuntu is the supported build host, with WSL2 or a
  compatible container suggested for Windows. The web simulator does not validate
  this native application's media integration.
- [Samsung Flutter TV support](https://developer.samsung.com/smarttv/develop/native/flutter.html):
  Tizen 6.0 / 2021 models or later. Use the required current TV SDK and compatible
  native libraries. [Distribution instructions](https://github.com/flutter-tizen/flutter-tizen/blob/main/doc/publish-app.md)
  require release-device testing and describe partnership requirements for
  distribution outside the United States.
- [Windows media playback](https://learn.microsoft.com/en-us/windows/apps/develop/media-playback/media-playback):
  WinUI 3 integrates Windows playback facilities, including adaptive streaming.
  This does not establish compatibility with every provider codec or transport.

The owner selected compiled native applications on supported TVs as the priority.
The planning baselines are webOS 26 Re:New or later for LG and Tizen 6.0 / 2021
models or later for Samsung. Exact model groups and test devices still need to be
identified. An older-TV web application is outside this plan. Confirm LG's public
playback APIs and Store submission path for the native package; developer-mode
installation alone does not prove release eligibility.

This work is planning only. Implementing clients, installing SDKs, changing
application code, creating releases and submitting to stores are separate work.

### What to share

- Share provider operation definitions, normalized data contracts, error meanings,
  parental-control behavior, history/progress semantics and feature acceptance
  criteria across all clients. Use one set of synthetic input/expected-output
  fixtures to verify independent implementations.
- Reuse translations, original artwork and design conventions, adapting layout,
  focus, typography and navigation for touch, desktop and remote control.
- Keep the existing Kotlin models/provider modules reusable by Android clients.
  They are JVM modules today, not portable binaries for WinUI or the TV SDKs.
- If both TV prototypes pass, share Dart provider/domain logic and appropriate TV
  interface components between the Flutter clients. Keep player, storage, input
  and lifecycle integrations behind explicit platform boundaries. Share only
  dependencies compatible with both vendor toolchains.
- Introduce a common compiled library across additional languages only after a
  measured benefit and successful packaging/distribution proof. A universal FFI
  layer is not a prerequisite for starting Windows or TV development.

Each client owns its HTTP implementation, secure credential handling, local
persistence, media session and hardware decoder integration. Preserve TLS
validation, credential redaction, account isolation and default parental blocking
from [security](../SECURITY.md). Shared fixtures must contain fictional providers
and media identifiers; private account responses must never become fixtures.

### Playback and performance proof

Before a full feature port, build a small client per new platform that can log in,
read a bounded catalog, play a live channel and play/seek a movie or episode.
Cover HLS and progressive MPEG-TS where required, HTTP/HTTPS delivery and redirects,
session expiry/reconnect, audio/subtitle selection and supported codecs. The
existing Android implementation is the behavioral reference, not proof that a TV
or Windows player supports the same input.

Record device/model, firmware, SDK, release build, stream format and test procedure
with cold/warm launch time, time to first frame, channel-switch time, seek/recovery
latency, frame drops, CPU and peak/steady memory. Confirm hardware decoding where
the device exposes evidence. Evaluate catalog scrolling/search at repeatable sizes
and verify cancellation and player release. Establish budgets from those baselines;
do not label an unmeasured implementation as providing maximum performance.

Physical TV playback is a release gate. Simulator, emulator, build and contract
test results remain useful but cannot replace it. Complete native SDK/media and
Store eligibility checks before expanding TV features or restructuring shared code.

## Boundaries

```mermaid
flowchart TD
    UI[Android Compose screens] --> VM[Screen ViewModels]
    VM --> Contract[CatalogRepository contract]
    Provider[XtreamCatalogRepository] -. implements .-> Contract
    Provider --> HTTP[Bounded HTTP/HTTPS JSON transport]
    HTTP --> Service[User-supplied provider]
    VM --> Storage[Encrypted connections and local viewing database]
    VM --> Player[Single retained Media3 player]
    Player --> Stream[Provider stream]
```

`core:model` has no Android or networking dependency. `core:provider` implements the repository contract and translates provider JSON into application models. The application creates dependencies once in `ReceiverApplication` and injects them explicitly into ViewModels. Composables never make HTTP requests.

Optional `ContentMetadata` enriches catalog and detail models at the provider boundary. Browsing uses only metadata returned by the list request; details are fetched only when opened. Missing detail fields preserve listing metadata. Catalog sort and genre selection are saved with the navigation entry, along with the grid position. Details use a compact phone layout, expandable synopsis/credits, a reachable movie Play action and one selected season at a time. Extra artwork still loads only while visible. Provider metadata and external trailer URLs are not added to durable watch history.

Home presents six destinations including Live TV, Movies, Series, TV guide, Watch history and Downloads, plus My lists, Search and Settings. Account details/logout, server information, language, parental controls, download preferences and history/progress clearing live under Settings. The login screen also exposes the last connected account's offline library until explicit logout. Login retains a language icon before authentication; content screens keep the header focused on Back and the current title. Optional server timezone/clock values are settings-only sign-in snapshots, never used to rewrite the connection or playback address.

The Live TV navigation entry owns one `LiveBrowserViewModel`. Changing categories retains its player. Choosing a different authorized channel clears the previous player before the replacement starts. Expansion resizes the same video surface. A visible schedule debounces focus changes for 350 ms and tracks programme boundaries. The protected repository keeps at most twelve schedules for validating replay requests.

My lists and the live favourites filter share one ordered list of typed identifiers. The first import for each account retains the order of the local 0.3.0 library and appends any additional favourites from the 0.2.1 preferences in their saved order. An atomic write records the combined library and its format version together. The original preferences stay intact. A later removal cannot trigger a second import. Listings resolve through the current parental policy, including IDs that belong to a group of quality variants. Removing a favourite leaves playback history and progress intact.

Home reads the same account-specific, policy-filtered history as the history screen. It offers up to eight resumable or next-episode entries, considering only the latest entry per movie or series. A tap follows the detail playback path and checks authorization and the saved position again. History keeps the separate Resume or Start over dialog. The signed-in navigation stack is retained while Downloads is open and discarded on sign-out.

Settings also contains a parental panel with memory-only authentication. `ParentalControls` persists a salted password verifier and immutable policy; its default policy blocks adult content even before setup. Reset constructs the default policy and removes the password and all account/category selections atomically. `ParentalCatalogRepository` wraps the provider contract to enforce category descendants, provider adult flags and adult labels consistently, including all-title searches and stream resolution. The panel alone uses the unfiltered repository after password verification to list categories. Policy revisions recreate catalog ViewModels and clear/refilter visible history. History identifiers are resolved against provider listings so legacy records cannot bypass category restrictions. Provider failures and unreadable settings fail closed. See [security](../SECURITY.md#parental-controls) for storage, reset behavior and classification limits.

Keep feature screens in `app/ui` until separate ownership, independent build needs or TV reuse justify a Gradle module. Avoid an empty module for each screen. Shared player/storage modules can be extracted when TV work starts.

## Navigation

```mermaid
flowchart TD
    Login[Provider login] --> Home[Home]
    Home --> Search[Search all content types]
    Search --> Player
    Search --> Movie
    Search --> Seasons
    Home --> Resume[Continue watching]
    Resume --> Player
    Player -. Back from a streaming episode .-> Seasons
    Home --> Live[Live TV categories]
    Home --> Movies[Movie categories]
    Home --> Series[Series categories]
    Home --> Guide[Channel programme guide]
    Home --> History[Watch history and resume]
    Login --> Downloads[Offline Downloads]
    Home --> Downloads
    Downloads --> Player
    Home --> Settings[Settings]
    Settings --> Account[Account and logout]
    Settings --> ServerInfo[Server information]
    Settings --> Parental[Parental controls]
    Settings --> Viewing[Clear account history and progress]
    Live --> Channels[Subcategories and channels]
    Movies --> Titles[Subcategories and movies]
    Series --> Shows[Subcategories and series]
    Channels --> Player[Player]
    Titles --> Movie[Movie details]
    Movie --> Player
    Shows --> Seasons[Series details and seasons]
    Seasons --> Episodes[Episode]
    Episodes --> Player
    History --> Player
    Guide --> Player
```

Nested category routes can repeat. Branch categories may also contain media, so the browser requests both child categories and media for the selected category. Root categories with absent/missing parents remain accessible. Cyclic provider hierarchies need an explicit fallback before broad provider support is claimed.

Navigation arguments contain only content types and IDs. Credentials and playback URLs stay in memory and never enter navigation routes or saved-state bundles. The session ViewModel retains the current title and optional episode. After authorization, Home and Watch history shortcuts put one episode list behind the player. A launch from that list reuses it. The list resolves the requested identifier against the filtered catalog and restores the season, row and position. Sign-out discards the selection. Android process death can still require reopening the title.

## State and lifecycle

Each screen ViewModel exposes immutable state with loading, data and error values. The UI collects it with `collectAsStateWithLifecycle`. Retry cancels an earlier load. Cancellation propagates to OkHttp. The unfinished login form uses an activity ViewModel across configuration changes and is cleared after authentication; credentials do not use SavedStateHandle. Parental password fields use memory-only Compose state.

The player destination's retained `PlaybackViewModel` owns one engine/ExoPlayer. Activity recreation reattaches the view without preparing the source again. Native picture-in-picture keeps that session visible when leaving the full app; closing the window, stopping the activity or switching the screen off pauses playback. Detaching or replacing the bound model explicitly pauses the previous model even if the activity stays `STARTED`, including an `open_downloads` notification navigating the `singleTask` activity to Downloads. Unlocking and reopening do not resume automatically. Removing the player destination releases its resources. It uses device decoders; a supported container does not guarantee support for every embedded codec.

PiP keeps the responsibilities distinct:

| Component | Responsibility |
| --- | --- |
| Android system | Floating window, edge positions, allowed sizes, resize gestures, expand/close menu and per-app PiP permission. |
| Activity and `PlaybackPictureInPicture` | Entry policy, configuration/transition state, video bounds/aspect, current-player binding and app-scoped action routing. |
| Playback UI | Hide the normal header, toolbar and dialogs in PiP; keep the video and selected subtitles visible; restore the controls when expanded. |
| Retained playback engine/ViewModel | One player, source and decoder session; play/pause/seek, live recovery, progress and screen-awake policy. |

Streaming and offline playback share this path. `RemoteAction` controls require no playback service, overlay permission or additional dependency; their intents expose no provider addresses or credentials. The controller does not own provider fetching or durable storage. Audio-only background playback remains a future product choice. See the [PiP lifecycle and transition contract](CACHE_AND_PLAYBACK.md#picture-in-picture), [user gestures and troubleshooting](USER_GUIDE.md#picture-in-picture), and [recorded device checks](VERIFICATION.md).

The engine also retains the screen-awake policy and exposes its state through the ViewModel. Playback keeps the screen awake; idle states release it to Android's normal inactivity timeout. Buffering and reconnects share a bounded grace period across rotation; see [screen sleep](CACHE_AND_PLAYBACK.md#screen-sleep).

## Implemented persistence and remaining cache work

## Persistence and catalog refresh

`CachedCatalogRepository` keeps bounded account-scoped category and listing snapshots. Disk reads trigger a background refresh to repopulate artwork. In-memory lists refresh after 15 minutes on access. Entries expire after a day. `ParentalCatalogRepository` filters before grouping quality variants and authorizes playback and guide access by the original IDs. Selection uses the display mode, decoder capabilities and quality markers. Alternative streams remain in memory. A single Media3 player tries authorized alternative qualities sequentially, retaining VOD position. Archive and offline paths are excluded from this fallback.

`PersonalLibraryStore` stores ordered references, hidden cards and episode observations privately per account. Home resolves those references against the current policy and checks followed series while active. Account or policy changes discard the resolved state. Track language preferences use account and optional series keys.

Optional encrypted connection storage and durable watch history are implemented. `ViewingStore` owns a version-1 app-private SQLite database with indexed progress/history tables and transactional writes. Account keys hash normalized server/account identifiers; connection names and password changes do not create new history. History records contain content/episode identifiers, display titles, stream extensions and last playback-start timestamps. Artwork, provider responses, playback URLs and credentials are never serialized. Old atomic files import once per account in one transaction. Unsupported versions fail visibly without overwriting sources; import markers prevent old files from resurrecting subsequent edits or cleared data.

History records only the first `isPlaying` event of each playback session. Rewatching replaces the same content/episode entry and sorts it first. Movie/episode entries expire after 180 days; live entries after ten days. Reads and daily maintenance prune expired entries. History reads 50 entries initially, with explicit loading of older entries, and resolves parental visibility before displaying progress. It refreshes on resume and at the next expiration while visible. Cache cleanup preserves unexpired history. Signing out hides history without deleting it; Settings offers confirmed account-specific clearing.

Home search uses a navigation-scoped `LibrarySearchViewModel` keyed to the parental policy revision. A nonblank query triggers sequential catalog requests for the selected types through the protected repository. Matching and stable relevance ranking run off the main thread. Edits reuse the loaded catalogs and cancel obsolete rankings. Failures are tracked per type so a retry keeps successful results.

Catalog controls stay visible in roomy windows and scroll with results on smaller screens or with large text. All three content roots can load a protected full catalog on demand; search defaults to relevance while preserving explicit sort choices. Catalog grids save their position with Compose state scoped to the Navigation entry. Changing the search query or All movies mode creates a new grid state; returning from details or playback restores the existing state without a scroll-to-top effect. This covers in-session navigation and configuration changes; complete catalog/detail restoration after process death remains planned.

Movie/episode checkpoints update one indexed progress row. They survive recent-history expiry, logout and cache cleanup until explicit clearing. The watched flag is independent of the current viewing’s completion/position; rewatching preserves it. `DetailsViewModel` reads only the selected title’s progress, persists manual marks and reports storage failures separately from provider errors. Details display progress and watched counts and select a continuation episode/season in numeric order. `ReceiverViewModel` publishes checkpoint revisions so returning details refresh even when final application-owned saves finish after player disposal. Parental policy revisions recreate detail ViewModels. Saved seeks run before preparation; ended/95%-played titles complete the current viewing. See [playback lifecycle](CACHE_AND_PLAYBACK.md#durable-movie-and-episode-progress) for migration and process-kill limits.

`SubscriptionReminders` evaluates the provider's authentication expiry using local calendar dates and stores account/expiry-specific acknowledgement times under `filesDir/subscription-reminders`. ReceiverViewModel exposes notices; the foreground navigation host checks on resume and every minute while browsing, suppressing popups during playback and resume choices. No background notification job is created.

Offline downloads have an account-scoped atomic index and encrypted pending requests, independent of the provider-authenticated navigation tree. Native storage/HTTP APIs and existing WorkManager/Media3 dependencies add no new library. Local playback uses a file/content-only source; the online stream guard remains HTTP(S)-only. See [download lifecycle](CACHE_AND_PLAYBACK.md#explicit-offline-downloads) for completion, storage, policy and cancellation rules.

Prefer the existing native SQLite and Android settings/storage facilities when category/item persistence is introduced. Add a persistence library only for a demonstrated need after reviewing its lifetime maintenance and license costs. Scope every persisted record by provider account and content type and test migrations alongside schema changes.

## References

- [Android architecture recommendations](https://developer.android.com/topic/architecture/recommendations)
- [Android modularization guidance](https://developer.android.com/topic/modularization)
- [AGP and Gradle compatibility](https://developer.android.com/build/releases/about-agp)
- [Media3 format support](https://developer.android.com/media/media3/exoplayer/supported-formats)
- [Compose for TV](https://developer.android.com/training/tv/playback/compose)
