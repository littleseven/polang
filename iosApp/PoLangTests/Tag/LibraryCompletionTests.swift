import XCTest
@testable import PoLang

final class LibraryCompletionTests: XCTestCase {

    // MARK: tagPassProgress 入参 clamp

    func testInputClamping() {
        // total 为负 → 全部钳到 0
        let negative = tagPassProgress(total: -5, remaining: 10)
        XCTAssertEqual(negative.total, 0)
        XCTAssertEqual(negative.remaining, 0)
        XCTAssertEqual(negative.processed, 0)
        XCTAssertEqual(negative.fraction, 0)
        XCTAssertTrue(negative.isEmpty)
        XCTAssertFalse(negative.isComplete)

        // remaining > total → 钳到 total
        let overflow = tagPassProgress(total: 10, remaining: 15)
        XCTAssertEqual(overflow.remaining, 10)
        XCTAssertEqual(overflow.processed, 0)
        XCTAssertFalse(overflow.isComplete)

        // remaining 为负 → 钳到 0（全部处理完）
        let negativeRemaining = tagPassProgress(total: 10, remaining: -3)
        XCTAssertEqual(negativeRemaining.remaining, 0)
        XCTAssertEqual(negativeRemaining.processed, 10)
        XCTAssertEqual(negativeRemaining.fraction, 1)
        XCTAssertTrue(negativeRemaining.isComplete)
    }

    // MARK: fraction / isComplete / isEmpty / percentRounded（Double 精确路径）

    func testFractionFlagsAndPercentRounded() {
        let p = tagPassProgress(total: 200, remaining: 50)
        XCTAssertEqual(p.processed, 150)
        XCTAssertEqual(p.fraction, 0.75, accuracy: 0.0001)
        XCTAssertFalse(p.isComplete)
        XCTAssertFalse(p.isEmpty)

        // 1/3：Float 路径 33.333→33，Double 精确路径同为 33；用 2/3 验证四舍五入 67
        let percents: [(Int, Int, Int)] = [
            (3, 1, 67),
            (3, 2, 33),
            (8, 7, 13),   // 12.5 → 13（half away from zero，对齐 Kotlin roundToInt）
            (0, 0, 0),
            (100, 0, 100),
        ]
        for (total, remaining, expected) in percents {
            XCTAssertEqual(tagPassProgress(total: total, remaining: remaining).percentRounded(), expected,
                           "total=\(total) remaining=\(remaining)")
        }
    }

    // MARK: LibraryCompletion

    func testLibraryCompletionDelegation() {
        let c = LibraryCompletion(totalMedia: 1000, remainingPass3: 250)
        XCTAssertEqual(c.progress.processed, 750)
        XCTAssertEqual(c.fraction, 0.75, accuracy: 0.0001)
        XCTAssertEqual(c.percentRounded(), 75)

        let empty = LibraryCompletion(totalMedia: 0, remainingPass3: 0)
        XCTAssertEqual(empty.percentRounded(), 0)
        XCTAssertEqual(empty.fraction, 0)
        XCTAssertTrue(empty.progress.isEmpty)
    }
}
