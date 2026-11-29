package io.github.wolfraam.knooppunten.data

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** Laadt de meegeleverde plaatsenlijst één keer uit de assets. */
class PlaceRepository(private val context: Context) {
    private val mutex = Mutex()
    @Volatile private var cached: PlaceIndex? = null

    suspend fun index(): PlaceIndex = cached ?: mutex.withLock {
        cached ?: withContext(Dispatchers.IO) {
            context.assets.open(ASSET).bufferedReader(Charsets.UTF_8).useLines { PlaceIndex.parse(it) }
        }.also { cached = it }
    }

    private companion object {
        const val ASSET = "plaatsen.tsv"
    }
}
