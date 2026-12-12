import XCTest
@testable import PoLang

final class ScanEtaEstimatorTests: XCTestCase {
    func testColdStartDefault() {
        let eta = ScanEtaEstimator(pass: .faceDetection, samples: [])
        XCTAssertEqual(eta.estimateMillis(remaining: 10), 8_000)
    }

    /// (samples, 期望单条耗时)：中位数窗口 / 奇数偶数 / 异常值过滤 / 窗口上限 20。
    func testPerItemMillisUsesMedianWindowWithAnomalyFilter() {
        let cases: [([Int], Int)] = [
            ([100, 200, 300, 400, 10_000], 300),   // 中位数抗离群值
            ([200, 300, 1_900_000], 250),          // 异常值过滤后取两中值均值
            ([100, 200, 300, 400], 250),           // 偶数个样本 = 两中值平均
            (Array(repeating: 500, count: 30) + [9_000], 500), // 窗口只保留最近 20 个
        ]
        for (samples, expected) in cases {
            XCTAssertEqual(ScanEtaEstimator(pass: .faceDetection, samples: samples).perItemMillis(), expected,
                           "samples=\(samples)")
        }
        XCTAssertEqual(ScanEtaEstimator(pass: .faceDetection, samples: [100, 200, 300, 400, 10_000])
            .estimateMillis(remaining: 4), 1_200)
    }
}
