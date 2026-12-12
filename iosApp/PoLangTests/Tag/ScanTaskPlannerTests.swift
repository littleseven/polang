import XCTest
@testable import PoLang

final class ScanTaskPlannerTests: XCTestCase {
    /// (全部图片 id, 已覆盖, 模式, 期望计划)：增量跳过已覆盖且保序；全量扫全部；全覆盖时为空。
    func testPass1TaskIds() {
        let cases: [([Int64], Set<Int64>, ScanMode, [Int64])] = [
            ([1, 2, 3, 4], Set([2, 4]), .incremental, [1, 3]),
            ([1, 2, 3], Set([1, 2]), .full, [1, 2, 3]),
            ([1, 2], Set([1, 2]), .incremental, []),
            ([5, 3, 1, 4], Set([3]), .incremental, [5, 1, 4]),
        ]
        for (all, covered, mode, expected) in cases {
            XCTAssertEqual(ScanTaskPlanner.pass1TaskIds(allImageMediaIds: all, pass1CoveredMediaIds: covered, mode: mode),
                           expected, "mode=\(mode) all=\(all) covered=\(covered)")
        }
    }
}
