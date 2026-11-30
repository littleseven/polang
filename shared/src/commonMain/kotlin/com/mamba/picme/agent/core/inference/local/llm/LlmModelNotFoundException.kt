package com.mamba.picme.agent.core.inference.local.llm

/**
 * LLM 模型未找到异常
 *
 * 用于区分"模型未下载"和"其他加载错误"，便于 UI 层引导用户下载。
 *
 * 位于 commonMain，供 `LocalModelService.ensureModelLoaded` 引用。
 */
class LlmModelNotFoundException(
    message: String,
    cause: Throwable? = null
) : Exception(message, cause)
