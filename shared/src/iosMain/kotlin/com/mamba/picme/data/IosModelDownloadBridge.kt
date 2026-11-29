package com.mamba.picme.data

/** Swift 模型下载器入口；返回值只描述任务是否受理，下载进度由 UserTask 适配器投影。 */
interface IosModelDownloadBridge {
    fun downloadModel(modelId: String): Boolean

    fun downloadAllRequired(): Int
}
