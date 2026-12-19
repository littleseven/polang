package com.mamba.picme.domain.model

import com.mamba.picme.beauty.api.facedetect.DevicePreference
import com.mamba.picme.beauty.api.facedetect.InferenceBackendType
import com.mamba.picme.beauty.api.facedetect.LandmarkDetectorType
import com.mamba.picme.beauty.api.facedetect.RoiDetectorType

internal fun DetectionModelType.toRoiDetectorType(): RoiDetectorType = when (this) {
    DetectionModelType.MEDIAPIPE -> RoiDetectorType.MEDIAPIPE
    DetectionModelType.DET_500M_MNN -> RoiDetectorType.DET10G
    else -> RoiDetectorType.MEDIAPIPE
}

internal fun DetectionModelType.toLandmarkDetectorType(): LandmarkDetectorType = when (this) {
    DetectionModelType.MEDIAPIPE -> LandmarkDetectorType.MEDIAPIPE
    DetectionModelType.FACE_2D106_MNN -> LandmarkDetectorType.INSIGHTFACE_2D106
    else -> LandmarkDetectorType.MEDIAPIPE
}

internal fun InferenceEngineType.toInferenceBackendType(): InferenceBackendType = when (this) {
    InferenceEngineType.MNN -> InferenceBackendType.MNN
    InferenceEngineType.TFLITE -> InferenceBackendType.TFLITE
}

internal fun InferenceDevicePreference.toDevicePreference(): DevicePreference = when (this) {
    InferenceDevicePreference.AUTO -> DevicePreference.AUTO
    InferenceDevicePreference.FORCE_CPU -> DevicePreference.FORCE_CPU
    InferenceDevicePreference.FORCE_GPU -> DevicePreference.FORCE_GPU
}
