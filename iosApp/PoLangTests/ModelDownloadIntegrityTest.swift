import XCTest
import CryptoKit
@testable import PoLang

/// 校验 `ModelDownloadManager.verifyDownloadedFile`（单流下载转正前终检，
/// 对齐 Android `verifyDownloadedFile`）：size + SHA256 任一不符 → 删除文件 + 返回 false。
/// 网络路径不可注入，按纯函数形态直测（临时目录 + 写假文件 + 篡改 size/hash）。
final class ModelDownloadIntegrityTest: XCTestCase {

    private var tempDir: URL!

    override func setUp() {
        super.setUp()
        tempDir = FileManager.default.temporaryDirectory
            .appendingPathComponent("integrity-\(UUID().uuidString)")
        try? FileManager.default.createDirectory(at: tempDir, withIntermediateDirectories: true)
    }

    override func tearDown() {
        try? FileManager.default.removeItem(at: tempDir)
        tempDir = nil
        super.tearDown()
    }

    // MARK: - Helpers

    private func writeTempFile(_ data: Data, name: String = "fake_model.bin") -> URL {
        let url = tempDir.appendingPathComponent(name)
        FileManager.default.createFile(atPath: url.path, contents: data)
        return url
    }

    private func sha256Hex(_ data: Data) -> String {
        SHA256.hash(data: data).map { String(format: "%02x", $0) }.joined()
    }

    private func fileExists(_ url: URL) -> Bool {
        FileManager.default.fileExists(atPath: url.path)
    }

    // MARK: - Cases

    /// T1/T4/T5：校验通过 → true 且文件保留（size+SHA 全符 / 无清单 / SHA 为空只校验 size）
    func testPassesAndKeepsFileWhenChecksSatisfied() {
        let matched = Data("hello polang integrity".utf8)
        let matchedFile = writeTempFile(matched, name: "matched.bin")
        XCTAssertTrue(ModelDownloadManager.verifyDownloadedFile(
            matchedFile,
            info: ModelFileInfo(name: "fake_model.bin", size: Int64(matched.count), sha256: sha256Hex(matched))))
        XCTAssertTrue(fileExists(matchedFile), "校验通过不应删文件")

        // API 无文件清单（info=nil）→ 无从校验，存在即完整（对齐既有语义）
        let noManifest = writeTempFile(Data("any bytes".utf8), name: "no_manifest.bin")
        XCTAssertTrue(ModelDownloadManager.verifyDownloadedFile(noManifest, info: nil))
        XCTAssertTrue(fileExists(noManifest), "无清单信息不应删文件")

        // SHA256 期望为空串 → 只校验 size
        let sizeOnly = Data("size only".utf8)
        let sizeOnlyFile = writeTempFile(sizeOnly, name: "size_only.bin")
        XCTAssertTrue(ModelDownloadManager.verifyDownloadedFile(
            sizeOnlyFile,
            info: ModelFileInfo(name: "fake_model.bin", size: Int64(sizeOnly.count), sha256: "")))
        XCTAssertTrue(fileExists(sizeOnlyFile))
    }

    /// T2/T3/T6：校验失败 → false 且文件被删（size 不符 / SHA 不符 / 空文件）
    func testFailsAndDeletesFileWhenChecksFail() {
        // size 不符（单流下载标 FAILED 的判定源）
        let sized = Data((0..<2048).map { byte in UInt8(byte % 251) })
        let sizedFile = writeTempFile(sized, name: "sized.bin")
        XCTAssertFalse(ModelDownloadManager.verifyDownloadedFile(
            sizedFile,
            info: ModelFileInfo(name: "fake_model.bin", size: Int64(sized.count) + 1, sha256: sha256Hex(sized))))
        XCTAssertFalse(fileExists(sizedFile), "size 不符应删除已下载文件")

        // SHA256 不符（size 恰好相符）
        let corrupt = Data("corrupt me".utf8)
        let corruptFile = writeTempFile(corrupt, name: "corrupt.bin")
        XCTAssertFalse(ModelDownloadManager.verifyDownloadedFile(
            corruptFile,
            info: ModelFileInfo(name: "fake_model.bin", size: Int64(corrupt.count),
                                sha256: String(repeating: "0", count: 64))))
        XCTAssertFalse(fileExists(corruptFile), "SHA256 不符应删除已下载文件")

        // 空文件（0 字节，如下载中断残留）
        let emptyFile = writeTempFile(Data(), name: "empty.bin")
        XCTAssertFalse(ModelDownloadManager.verifyDownloadedFile(
            emptyFile,
            info: ModelFileInfo(name: "fake_model.bin", size: 0, sha256: "")))
        XCTAssertFalse(fileExists(emptyFile), "空文件应删除")
    }
}
