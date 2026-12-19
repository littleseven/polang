package com.mamba.picme.data.local

import android.content.Context
import com.mamba.picme.agent.core.remote.catalog.ByokCatalogCacheStore
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

class FileByokCatalogCacheStore(context: Context) : ByokCatalogCacheStore {
    private val directory = File(context.filesDir, "byok_catalog")
    private val file = File(directory, "snapshot.json")

    override suspend fun read(): String? = withContext(Dispatchers.IO) {
        runCatching { if (file.isFile) file.readText() else null }.getOrNull()
    }

    override suspend fun write(snapshotJson: String) {
        withContext(Dispatchers.IO) {
            runCatching {
                directory.mkdirs()
                val temporary = File(directory, "snapshot.json.tmp")
                temporary.writeText(snapshotJson)
                if (!temporary.renameTo(file)) {
                    file.writeText(snapshotJson)
                    temporary.delete()
                }
            }
        }
    }
}
