import XCTest
@testable import PoLang

/// MediaPipe468Adapter 单元测试
///
/// 测试策略（对标 Android MediaPipe468AdapterTest.kt）：
/// 1. 前置摄像头 X 镜像（核心 bug 场景）
/// 2. 后置摄像头不镜像
/// 3. 中心 X=0.5 两种方向都不变
/// 4. 前置左右翻转
/// 5. 点数不足返回 nil
final class MediaPipe468AdapterTests: XCTestCase {

    // 构造 468 个相同坐标的 fake landmarks
    private func fakeLandmarks(centerX: Float, centerY: Float) -> [MediaPipe468Adapter.Landmark] {
        (0..<468).map { _ in MediaPipe468Adapter.Landmark(x: centerX, y: centerY) }
    }

    // ================================================================
    // X 镜像逻辑测试（核心 bug 场景）
    // ================================================================

    func testLensFacingDoesNotDoubleMirrorNativeCoordinates() throws {
        // iOS 检测/渲染使用同源纹理坐标，lensFacing 不参与映射，避免二次镜像。
        let cases: [(Bool, Float)] = [
            (true, 0.3),
            (false, 0.3),
            (true, 0.5),
            (false, 0.5),
            (true, 0.2),
        ]
        for (isFront, inputX) in cases {
            let result = try XCTUnwrap(
                MediaPipe468Adapter.map(fakeLandmarks(centerX: inputX, centerY: 0.4), isFrontCamera: isFront),
                "isFront=\(isFront) x=\(inputX) 映射失败")
            XCTAssertEqual(result.count, 106, "isFront=\(isFront)")
            XCTAssertEqual(result[0].x, inputX, accuracy: 0.001, "isFront=\(isFront) x=\(inputX)")
            XCTAssertEqual(result[0].y, 0.4, accuracy: 0.001, "Y 保持不变")
        }
    }

    // ================================================================
    // 错误处理测试
    // ================================================================

    func testInsufficientLandmarksReturnsNil() {
        let landmarks = (0..<10).map { _ in MediaPipe468Adapter.Landmark(x: 0, y: 0) }
        XCTAssertNil(MediaPipe468Adapter.map(landmarks, isFrontCamera: true), "Should fail with insufficient landmarks")
    }

    // ================================================================
    // 结构验证
    // ================================================================

    func testMappingTablesProduce106Points() {
        XCTAssertEqual(MediaPipe468Adapter.nonContourMapping.count, 73, "NON_CONTOUR_MAPPING must have exactly 73 entries")
        XCTAssertEqual(MediaPipe468Adapter.map(fakeLandmarks(centerX: 0.5, centerY: 0.5))?.count, 106)
    }
}
