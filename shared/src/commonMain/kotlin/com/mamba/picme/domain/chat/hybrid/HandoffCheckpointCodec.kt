package com.mamba.picme.domain.chat.hybrid

import kotlinx.serialization.json.Json

/**
 * 检查点规范 JSON：`encodeDefaults = true`（全字段在场）+ 属性按声明序 → 与发送方键序/空白无关，
 * 哈希在解码后的对象上重算比对。未知键拒绝：协议演进须 bump [HandoffCheckpoint.PROTOCOL_VERSION]。
 */
object HandoffCheckpointCodec {

    val canonical: Json = Json {
        encodeDefaults = true
        prettyPrint = false
        ignoreUnknownKeys = false
        explicitNulls = true
    }

    fun encode(checkpoint: HandoffCheckpoint): String =
        canonical.encodeToString(HandoffCheckpoint.serializer(), checkpoint)

    /** 解码失败抛 [kotlinx.serialization.SerializationException]，调用方映射为 `checkpoint_malformed`。 */
    fun decode(text: String): HandoffCheckpoint =
        canonical.decodeFromString(HandoffCheckpoint.serializer(), text)
}
