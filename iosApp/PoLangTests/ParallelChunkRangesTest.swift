import XCTest
@testable import PoLang

/// 校验 `ParallelFileDownloader.computeChunkRanges`：把文件总长切成并发下载区段，
/// 恰好连续覆盖 [0, totalSize-1]，无重叠无空隙。
/// （对齐 Android `ParallelFileDownloaderTest` 的用例集）
final class ParallelChunkRangesTest: XCTestCase {

    /// 断言区段从 0 起、到 totalSize-1 止，且首尾相接无重叠无空隙。
    private func assertContiguous(_ ranges: [ChunkRange], totalSize: Int64,
                                  file: StaticString = #filePath, line: UInt = #line) {
        XCTAssertEqual(0, ranges.first?.start, file: file, line: line)
        XCTAssertEqual(totalSize - 1, ranges.last?.end, file: file, line: line)
        var prevEnd: Int64 = -1
        for r in ranges {
            XCTAssertEqual(prevEnd + 1, r.start, file: file, line: line)
            prevEnd = r.end
        }
        XCTAssertEqual(totalSize - 1, prevEnd, file: file, line: line)
        XCTAssertEqual(totalSize, ranges.reduce(Int64(0)) { $0 + $1.length }, file: file, line: line)
    }

    /// T1/T2/T8：totalSize <= 0 → 空；低于 minChunkSize、单段或单字节 → 单区段
    func testEmptyForNonPositiveSizeAndSingleRangeForSmallInputs() {
        XCTAssertTrue(ParallelFileDownloader.computeChunkRanges(totalSize: 0, chunkCount: 4, minChunkSize: 8).isEmpty)
        XCTAssertTrue(ParallelFileDownloader.computeChunkRanges(totalSize: -1, chunkCount: 4, minChunkSize: 8).isEmpty)
        XCTAssertEqual([ChunkRange(start: 0, end: 49)],
                       ParallelFileDownloader.computeChunkRanges(totalSize: 50, chunkCount: 4, minChunkSize: 100))
        XCTAssertEqual([ChunkRange(start: 0, end: 99)],
                       ParallelFileDownloader.computeChunkRanges(totalSize: 100, chunkCount: 1, minChunkSize: 10))
        XCTAssertEqual([ChunkRange(start: 0, end: 0)],
                       ParallelFileDownloader.computeChunkRanges(totalSize: 1))
    }

    /// T3/T5/T6/T7：均分 / 大区段 / 默认参数 / threshold 边界——区段连续且完整覆盖
    func testRangesAreContiguousAndComplete() {
        let even = ParallelFileDownloader.computeChunkRanges(totalSize: 100, chunkCount: 4, minChunkSize: 10)
        XCTAssertEqual([ChunkRange(start: 0, end: 24), ChunkRange(start: 25, end: 49),
                        ChunkRange(start: 50, end: 74), ChunkRange(start: 75, end: 99)], even)

        // 1.4GB 大文件按默认参数（4 段 / 8MB）切分
        let large: Int64 = 1_475_225_454  // qwen3_vl_2b llm.mnn.weight 实际大小
        let defaultRanges = ParallelFileDownloader.computeChunkRanges(totalSize: large)
        XCTAssertEqual(4, defaultRanges.count)
        assertContiguous(defaultRanges, totalSize: large)

        // 1MB / 6 段
        let medium: Int64 = 1_000_000
        assertContiguous(ParallelFileDownloader.computeChunkRanges(totalSize: medium, chunkCount: 6, minChunkSize: 10_000),
                         totalSize: medium)

        // 恰好 32MB 也切分（调用方以 > threshold 判定，这里验证函数本身）
        XCTAssertEqual(4, ParallelFileDownloader.computeChunkRanges(totalSize: ParallelFileDownloader.parallelThreshold).count)
    }

    /// T4：totalSize < chunkCount × minChunkSize → 减少段数，每段 ≥ minChunkSize
    func testFewerChunksWhenTotalBelowChunkCountTimesMinChunk() {
        // 100 / minChunk(30) = 3 → 即便要 8 段，也只切 3 段（每段 ≥30）
        let ranges = ParallelFileDownloader.computeChunkRanges(totalSize: 100, chunkCount: 8, minChunkSize: 30)
        XCTAssertEqual(3, ranges.count)
        for r in ranges {
            XCTAssertGreaterThanOrEqual(r.length, 30, "段长 \(r.length) 应 ≥ 30")
        }
    }
}

/// ChunkRange 测试别名（struct 是 internal，测试内可见）
private typealias ChunkRange = ParallelFileDownloader.ChunkRange
