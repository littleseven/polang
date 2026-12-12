import XCTest
@testable import PoLang

/// 证照域纯逻辑测试（对标 specs/screens/idphoto.yaml §6/§7/§9/§10 契约；
/// 语义对齐 Android androidApp/src/test .../domain/matting/ 测试组，fixture 独立构造）
final class IdPhotoDomainTests: XCTestCase {

    // MARK: - coverCropRect

    func testCoverCropRect_cases() {
        let cases: [(Int, Int, Int, Int, CropRect)] = [
            (100, 100, 50, 100, CropRect(left: 25, top: 0, width: 50, height: 100)),
            (200, 100, 100, 100, CropRect(left: 50, top: 0, width: 100, height: 100)),
            (300, 400, 150, 200, CropRect(left: 0, top: 0, width: 300, height: 400)),
        ]
        for (srcW, srcH, dstW, dstH, expected) in cases {
            XCTAssertEqual(IDPhotoComposer.coverCropRect(srcW: srcW, srcH: srcH, dstW: dstW, dstH: dstH), expected)
        }
    }

    // MARK: - subjectBounds

    func testSubjectBounds_emptyAndValid() {
        let empty = [Float](repeating: 0.2, count: 8 * 6)
        XCTAssertNil(IDPhotoComposer.subjectBounds(empty, w: 8, h: 6))

        var alpha = [Float](repeating: 0, count: 8 * 6)
        for y in 2...3 {
            for x in 2...6 { alpha[y * 8 + x] = 0.9 }
        }
        let bounds = IDPhotoComposer.subjectBounds(alpha, w: 8, h: 6)
        XCTAssertEqual(bounds?.top, 2)
        XCTAssertEqual(bounds?.centerX ?? -1, 4, accuracy: 0.01)
    }

    // MARK: - subjectAwareCropRect（砍头修复回归）

    func testSubjectAwareCropRect_cases() {
        // 保留头顶不砍头
        let head = IDPhotoComposer.subjectAwareCropRect(
            subject: (top: 100, centerX: 500), offsetX: 0, offsetY: 0, zoom: 1,
            srcW: 1000, srcH: 2000, dstW: 1000, dstH: 1400)
        XCTAssertEqual(head.top, 0)
        XCTAssertEqual(head.height, 1400)

        // 8% 头顶留白
        let headroom = IDPhotoComposer.subjectAwareCropRect(
            subject: (top: 500, centerX: 500), offsetX: 0, offsetY: 0, zoom: 1,
            srcW: 1000, srcH: 3000, dstW: 1000, dstH: 1400)
        XCTAssertEqual(headroom.top, 388)

        // 无主体回退居中
        let fallback = IDPhotoComposer.subjectAwareCropRect(
            subject: nil, offsetX: 0, offsetY: 0, zoom: 1,
            srcW: 1000, srcH: 2000, dstW: 1000, dstH: 1400)
        XCTAssertEqual(fallback.top, 300)

        // 水平主体居中
        let horiz = IDPhotoComposer.subjectAwareCropRect(
            subject: (top: 500, centerX: 1200), offsetX: 0, offsetY: 0, zoom: 1,
            srcW: 2000, srcH: 2000, dstW: 1000, dstH: 1400)
        XCTAssertEqual(horiz.width, 1428)
        XCTAssertEqual(horiz.left, 486)

        // 用户偏移与越界钳制
        let inRange = IDPhotoComposer.subjectAwareCropRect(
            subject: (top: 500, centerX: 500), offsetX: 0, offsetY: 0.5, zoom: 1,
            srcW: 1000, srcH: 3000, dstW: 1000, dstH: 1400)
        XCTAssertEqual(inRange.top, 1088)
        let clamped = IDPhotoComposer.subjectAwareCropRect(
            subject: (top: 500, centerX: 500), offsetX: 0, offsetY: 10, zoom: 1,
            srcW: 1000, srcH: 3000, dstW: 1000, dstH: 1400)
        XCTAssertEqual(clamped.top, 1600)
        XCTAssertEqual(clamped.left, 0)

        // 缩放收缩窗口与 zoom<1 钳制
        let zoomed = IDPhotoComposer.subjectAwareCropRect(
            subject: (top: 500, centerX: 500), offsetX: 0, offsetY: 0, zoom: 2,
            srcW: 1000, srcH: 3000, dstW: 1000, dstH: 1400)
        XCTAssertEqual([zoomed.width, zoomed.height, zoomed.top, zoomed.left], [500, 700, 444, 250])

        let zoomUnder = IDPhotoComposer.subjectAwareCropRect(
            subject: nil, offsetX: 0, offsetY: 0, zoom: 0.1,
            srcW: 1000, srcH: 2000, dstW: 1000, dstH: 1400)
        XCTAssertEqual([zoomUnder.width, zoomUnder.height], [1000, 1400])
    }

    // MARK: - clampFraming 与坐标桥接

    func testClampFramingAndCoordinateMapping() {
        let over = IDPhotoComposer.clampFraming(
            subject: (top: 500, centerX: 500), offsetX: 0, offsetY: -10, zoom: 1,
            srcW: 1000, srcH: 3000, dstW: 1000, dstH: 1400)
        XCTAssertEqual(over.offsetY, -388.0 / 1400.0, accuracy: 0.001)
        XCTAssertEqual(over.zoom, 1)

        let ok = IDPhotoComposer.clampFraming(
            subject: (top: 500, centerX: 500), offsetX: 0.1, offsetY: 0.1, zoom: 2,
            srcW: 1000, srcH: 3000, dstW: 1000, dstH: 1400)
        XCTAssertEqual(ok.offsetX, 0.1, accuracy: 0.0001)
        XCTAssertEqual(ok.offsetY, 0.1, accuracy: 0.0001)
        XCTAssertEqual(ok.zoom, 2)

        let p = IDPhotoComposer.frameToSource(
            px: 50, py: 50, frameW: 100, frameH: 100,
            crop: CropRect(left: 100, top: 200, width: 50, height: 100))
        XCTAssertEqual(p.x, 125, accuracy: 0.01)
        XCTAssertEqual(p.y, 250, accuracy: 0.01)

        XCTAssertEqual(
            IDPhotoComposer.frameRadiusToSource(
                radiusPx: 10, frameW: 100, crop: CropRect(left: 0, top: 0, width: 500, height: 1000)),
            50)
    }

    // MARK: - MaskPostProcessor

    func testMaskPostProcessor_operations() {
        XCTAssertEqual(MaskPostProcessor.binarize([0.2, 0.5, 0.7]), [0, 1, 1])

        let up = MaskPostProcessor.upsample([0, 1, 1, 1], srcW: 2, srcH: 2, dstW: 4, dstH: 4)
        XCTAssertEqual(up.count, 16)
        XCTAssertEqual(up[0], 0, accuracy: 0.01)
        XCTAssertEqual(up[15], 1, accuracy: 0.01)
        XCTAssertEqual(up[5], 0.4375, accuracy: 0.01)

        let ones = [Float](repeating: 1, count: 16)
        XCTAssertEqual(MaskPostProcessor.feather(ones, w: 4, h: 4, radius: 0), ones)
        var edge: [Float] = []
        for _ in 0..<4 { for x in 0..<4 { edge.append(x < 2 ? 0 : 1) } }
        let soft = MaskPostProcessor.feather(edge, w: 4, h: 4, radius: 1)
        XCTAssertGreaterThan(soft[1], 0)
        XCTAssertLessThan(soft[1], 1)

        let sharp = MaskPostProcessor.sharpenAlpha([0, 0.6, 1], contrast: 2.5)
        XCTAssertEqual(sharp[0], 0)
        XCTAssertEqual(sharp[2], 1)
        XCTAssertGreaterThan(sharp[1], 0.6)
        XCTAssertEqual(MaskPostProcessor.sharpenAlpha([0.1, 0.4, 0.9], contrast: 1), [0.1, 0.4, 0.9])

        var stripe = [Float](repeating: 0, count: 8)
        for i in 2...5 { stripe[i] = 1 }
        XCTAssertEqual(MaskPostProcessor.erode(stripe, w: 8, h: 1, radius: 1), [0, 0, 0, 1, 1, 0, 0, 0])
        XCTAssertEqual(MaskPostProcessor.dilate(stripe, w: 8, h: 1, radius: 1), [0, 1, 1, 1, 1, 1, 1, 0])

        let m: [Float] = [0, 0.6, 1, 0.3]
        XCTAssertEqual(MaskPostProcessor.adjustEdges(m, w: 4, h: 1, params: .defaultValue),
                       MaskPostProcessor.sharpenAlpha(m, contrast: 2.5))
    }

    // MARK: - StrokeLayer

    func testStrokeLayer_replaySemantics() {
        let zeros = [Float](repeating: 0, count: 10 * 10)
        let ones = [Float](repeating: 1, count: 10 * 10)
        let restore = BrushStroke(mode: .restore, radiusPx: 2, softness: 0,
                                  points: [StrokePoint(x: 5, y: 5), StrokePoint(x: 5, y: 5)])
        let erase = BrushStroke(mode: .erase, radiusPx: 2, softness: 0,
                                points: [StrokePoint(x: 5, y: 5), StrokePoint(x: 5, y: 5)])

        let restored = StrokeLayer.replay(strokes: [restore], base: zeros, w: 10, h: 10)
        XCTAssertEqual([restored[55], restored[0]], [1, 0])

        let erased = StrokeLayer.replay(strokes: [erase], base: ones, w: 10, h: 10)
        XCTAssertEqual([erased[55], erased[0]], [0, 1])

        let ordered = StrokeLayer.replay(strokes: [restore, erase], base: zeros, w: 10, h: 10)
        XCTAssertEqual(ordered[55], 0)

        let base = [Float](repeating: 0.5, count: 4)
        XCTAssertEqual(StrokeLayer.replay(strokes: [], base: base, w: 2, h: 2), base)
        _ = StrokeLayer.replay(strokes: [BrushStroke(mode: .erase, radiusPx: 1, softness: 0,
                                                     points: [StrokePoint(x: 1, y: 1), StrokePoint(x: 1, y: 1)])],
                               base: base, w: 2, h: 2)
        XCTAssertEqual(base, [Float](repeating: 0.5, count: 4))

        let soft = StrokeLayer.replay(
            strokes: [BrushStroke(mode: .restore, radiusPx: 10, softness: 1,
                                  points: [StrokePoint(x: 10, y: 0), StrokePoint(x: 10, y: 0)])],
            base: [Float](repeating: 0, count: 21), w: 21, h: 1)
        XCTAssertEqual(soft[10], 1)
        XCTAssertGreaterThan(soft[10], soft[5])
        XCTAssertGreaterThan(soft[5], 0)
    }

    // MARK: - BackgroundComposer

    func testCompose_alphaEndpointsAndBlend() {
        let pixels: [UInt8] = [255, 0, 0, 255]
        let blue = (r: 0x43 as UInt8, g: 0x8E as UInt8, b: 0xDB as UInt8)
        XCTAssertEqual(Array(BackgroundComposer.composeOnColor(pixels: pixels, alpha: [1], bgColor: blue)[0..<4]), [255, 0, 0, 255])
        XCTAssertEqual(Array(BackgroundComposer.composeOnColor(pixels: pixels, alpha: [0], bgColor: blue)[0..<4]), [0x43, 0x8E, 0xDB, 255])
        let half = BackgroundComposer.composeOnColor(pixels: pixels, alpha: [0.5], bgColor: blue)
        XCTAssertEqual(Array(half[0..<4]), [161, 71, 110, 255])
    }
}
