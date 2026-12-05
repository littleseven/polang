package com.mamba.picme.server.byok

import com.mamba.picme.agent.core.remote.catalog.ByokCatalogCodec
import java.io.File
import java.security.MessageDigest

class ByokCatalogCenter(private val file: File) {
    fun read(): String = file.readText().also { ByokCatalogCodec.parse(it) }

    fun etag(body: String): String = "\"" + MessageDigest.getInstance("SHA-256")
        .digest(body.toByteArray())
        .joinToString("") { "%02x".format(it.toInt() and 0xff) } + "\""
}
