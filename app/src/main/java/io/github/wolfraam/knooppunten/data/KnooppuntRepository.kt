package io.github.wolfraam.knooppunten.data

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** Laadt het meegeleverde knooppuntennetwerk één keer uit de assets. */
class KnooppuntRepository(private val context: Context) {
    private val mutex = Mutex()
    @Volatile private var cached: KnooppuntNetwork? = null

    suspend fun network(): KnooppuntNetwork = cached ?: mutex.withLock {
        cached ?: withContext(Dispatchers.IO) {
            context.assets.open(ASSET).bufferedReader().useLines { KnooppuntNetwork.parse(it) }
        }.also { cached = it }
    }

    private companion object {
        const val ASSET = "knooppunten.csv"
    }
}
