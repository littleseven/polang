package com.mamba.picme.data.remote.picme

import com.mamba.picme.agent.core.remote.catalog.ByokCatalogFetchResult
import com.mamba.picme.agent.core.remote.catalog.ByokCatalogTransport
import com.mamba.picme.data.remote.APP_CHANNEL_HEADER
import com.mamba.picme.data.remote.appChannelValue
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.job
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request

class ByokCatalogClient(
    private val baseUrl: String = DEFAULT_BASE_URL,
) : ByokCatalogTransport {
    private val client = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .addInterceptor { chain ->
            chain.proceed(
                chain.request().newBuilder()
                    .addHeader("X-Platform", "android")
                    .addHeader(APP_CHANNEL_HEADER, appChannelValue)
                    .build()
            )
        }
        .build()

    override suspend fun fetch(etag: String?): ByokCatalogFetchResult = withContext(Dispatchers.IO) {
        val request = Request.Builder()
            .url("$baseUrl/v1/byok/catalog")
            .apply { if (!etag.isNullOrBlank()) header("If-None-Match", etag) }
            .get()
            .build()
        val call = client.newCall(request)
        currentCoroutineContext().job.invokeOnCompletion { call.cancel() }
        try {
            call.execute().use { response ->
                when {
                    response.code == HTTP_NOT_MODIFIED -> ByokCatalogFetchResult.NotModified
                    !response.isSuccessful -> ByokCatalogFetchResult.Failure
                    else -> {
                        val body = response.body?.string()?.takeIf { it.isNotBlank() }
                            ?: return@use ByokCatalogFetchResult.Failure
                        ByokCatalogFetchResult.Success(body, response.header("ETag").orEmpty())
                    }
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            ByokCatalogFetchResult.Failure
        }
    }

    private companion object {
        const val DEFAULT_BASE_URL = "https://api.polang.net"
        private const val HTTP_NOT_MODIFIED = 304
    }
}
