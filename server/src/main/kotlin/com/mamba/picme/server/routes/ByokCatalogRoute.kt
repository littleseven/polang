package com.mamba.picme.server.routes

import com.mamba.picme.server.byok.ByokCatalogCenter
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.call
import io.ktor.server.request.header
import io.ktor.server.response.header
import io.ktor.server.response.respond
import io.ktor.server.response.respondText
import io.ktor.server.routing.Route
import io.ktor.server.routing.get

fun Route.byokCatalogRoute(center: ByokCatalogCenter) {
    get("/v1/byok/catalog") {
        val body = runCatching { center.read() }.getOrElse {
            return@get call.respondText(
                "{\"error\":\"byok_catalog_unavailable\"}",
                ContentType.Application.Json,
                HttpStatusCode.ServiceUnavailable,
            )
        }
        val etag = center.etag(body)
        call.response.header(HttpHeaders.CacheControl, "public, max-age=300")
        call.response.header(HttpHeaders.ETag, etag)
        if (call.request.header(HttpHeaders.IfNoneMatch) == etag) {
            call.respond(HttpStatusCode.NotModified)
        } else {
            call.respondText(body, ContentType.Application.Json)
        }
    }
}
