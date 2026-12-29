package io.github.antocanza.iptvreceiver

import android.app.Application
import coil3.ImageLoader
import coil3.disk.DiskCache
import coil3.memory.MemoryCache
import coil3.svg.SvgDecoder
import coil3.network.okhttp.OkHttpNetworkFetcherFactory
import coil3.network.cachecontrol.CacheControlCacheStrategy
import okio.Path.Companion.toOkioPath
import io.github.antocanza.iptvreceiver.data.artworkHttpClient
import io.github.antocanza.iptvreceiver.data.scheduleCacheCleanup
import io.github.antocanza.iptvreceiver.data.ConnectionStore
import io.github.antocanza.iptvreceiver.data.PlaybackPreferences
import io.github.antocanza.iptvreceiver.data.ViewingStore
import io.github.antocanza.iptvreceiver.data.SubscriptionReminders
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import io.github.antocanza.iptvreceiver.data.ParentalControls
import io.github.antocanza.iptvreceiver.data.ParentalCatalogRepository
import io.github.antocanza.iptvreceiver.data.CachedCatalogRepository
import io.github.antocanza.iptvreceiver.data.DeviceQuality
import io.github.antocanza.iptvreceiver.model.CatalogRepository
import io.github.antocanza.iptvreceiver.provider.XtreamCatalogRepository

class ReceiverApplication : Application() {
    override fun onCreate() { super.onCreate(); scheduleCacheCleanup(this) }
    val unfilteredRepository: CatalogRepository by lazy { XtreamCatalogRepository() }
    val parentalControls by lazy { ParentalControls(filesDir.resolve("parental-controls/settings.bin")) }
    val repository: CatalogRepository by lazy {
        val cached = CachedCatalogRepository(unfilteredRepository, cacheDir.resolve("catalog-v1"), persistenceScope)
        ParentalCatalogRepository(cached, parentalControls, DeviceQuality(this), Dispatchers.Default)
    }
    val connectionStore by lazy { ConnectionStore(this) }
    internal val playbackPreferences by lazy { PlaybackPreferences(getSharedPreferences("playback", MODE_PRIVATE)) }
    private val viewingStore by lazy { ViewingStore(this) }
    val downloads by lazy { io.github.antocanza.iptvreceiver.data.DownloadRepository(this, viewingStore) }
    val watchHistoryStore get() = viewingStore.history
    val playbackProgressStore get() = viewingStore.progress
    val subscriptionReminders by lazy { SubscriptionReminders(filesDir.resolve("subscription-reminders")) }
    // Final checkpoints must survive a navigation entry or Activity being destroyed.
    val persistenceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    val artworkLoader by lazy { createArtworkLoader() }

    fun clearArtworkDiskCaches() {
        artworkLoader.diskCache?.clear()
    }

    @OptIn(coil3.annotation.ExperimentalCoilApi::class)
    private fun createArtworkLoader(): ImageLoader = ImageLoader.Builder(this)
        .components {
            add(OkHttpNetworkFetcherFactory(callFactory = { artworkHttpClient() },
                cacheStrategy = { CacheControlCacheStrategy() }))
            add(SvgDecoder.Factory())
        }
        .memoryCache { MemoryCache.Builder().maxSizeBytes(12L * 1024 * 1024).build() }
        .diskCache {
            DiskCache.Builder().directory(cacheDir.resolve("artwork-compatible").toOkioPath())
                .maxSizeBytes(50L * 1024 * 1024).build()
        }.build()
}
