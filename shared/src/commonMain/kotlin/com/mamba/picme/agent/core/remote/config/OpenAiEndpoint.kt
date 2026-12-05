package com.mamba.picme.agent.core.remote.config

data class OpenAiEndpoint(
    val origin: String,
    val chatCompletionsPath: String,
) {
    companion object {
        fun resolve(baseUrl: String, explicitChatCompletionsPath: String = ""): OpenAiEndpoint {
            val trimmed = baseUrl.trim()
            require(trimmed.isNotEmpty() && !trimmed.contains('?') && !trimmed.contains('#')) {
                "invalid OpenAI base URL"
            }
            val match = URL_REGEX.matchEntire(trimmed) ?: throw IllegalArgumentException("invalid OpenAI base URL")
            val origin = match.groupValues[1] + "://" + match.groupValues[2]
            if (explicitChatCompletionsPath.isNotBlank()) {
                return OpenAiEndpoint(origin, explicitChatCompletionsPath.trim().trim('/'))
            }
            val existingPath = match.groupValues[3].trim('/')
            val path = when {
                existingPath.isEmpty() -> DEFAULT_CHAT_COMPLETIONS_PATH
                existingPath.endsWith(CHAT_COMPLETIONS_SUFFIX) -> existingPath
                else -> "$existingPath/$CHAT_COMPLETIONS_SUFFIX"
            }
            return OpenAiEndpoint(origin, path)
        }

        private val URL_REGEX = Regex("^(https?)://([^/]+)(?:/(.*))?$", RegexOption.IGNORE_CASE)
        private const val DEFAULT_CHAT_COMPLETIONS_PATH = "v1/chat/completions"
        private const val CHAT_COMPLETIONS_SUFFIX = "chat/completions"
    }
}
