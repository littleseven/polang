package com.mamba.picme.domain.preview

import com.mamba.picme.beauty.api.BeautyPreviewProvider as BeautyEnginePreviewProvider

/**
 * 美颜预览提供者接口（typealias 桥接）
 *
 * 权威定义在 beauty-engine 模块的 [BeautyEnginePreviewProvider]，
 * 此 typealias 让 app 层调用方无感知引用。
 *
 * @see BeautyEnginePreviewProvider
 */
typealias BeautyPreviewProvider = BeautyEnginePreviewProvider
