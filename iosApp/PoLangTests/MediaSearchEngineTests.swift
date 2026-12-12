import XCTest
@testable import PoLang

/// 相册搜索引擎编排层测试（contracts.md §2 全流程 + §4.2 交集策略 + §2.5 LRU 缓存）。
final class MediaSearchEngineTests: XCTestCase {

    // MARK: - 测试基建

    private func makeDb() -> TagDatabase {
        let tmp = NSTemporaryDirectory() + "engine_test_\(UUID().uuidString).db"
        return TagDatabase(dbPath: tmp)
    }

    @discardableResult
    private func makeMedia(_ db: TagDatabase, lid: String, captureDateMs: Int64,
                           fileName: String = "IMG.jpg", labels: String? = nil,
                           labelsEn: String? = nil, labelsZh: String? = nil,
                           ocrText: String? = nil, locationName: String? = nil,
                           hasFace: Bool = false) -> Int64 {
        let id = db.getOrCreateMedia(localIdentifier: lid, type: "IMAGE",
                                     captureDateMs: captureDateMs, fileName: fileName)
        func q(_ v: String?) -> String { v.map { "'\($0.replacingOccurrences(of: "'", with: "''"))'" } ?? "NULL" }
        db.exec("""
            UPDATE media_assets SET labels=\(q(labels)), labelsEn=\(q(labelsEn)), labelsZh=\(q(labelsZh)),
                ocrText=\(q(ocrText)), locationName=\(q(locationName)), hasFace=\(hasFace ? 1 : 0)
            WHERE id=\(id);
            """)
        return id
    }

    private func makeRow(id: Int64, captureDate: Int64, fileName: String = "IMG.jpg",
                         labels: String? = nil) -> SearchMediaRow {
        SearchMediaRow(
            id: id, localIdentifier: "L\(id)", type: "IMAGE", captureDate: captureDate,
            fileName: fileName, duration: nil, hasFace: false, faceId: nil,
            labels: labels, labelsEn: nil, labelsZh: nil, ocrText: nil,
            latitude: nil, longitude: nil, locationName: nil, city: nil,
            indexedAt: nil, faceFocusY: nil, aestheticScore: nil, faceQualityScore: nil,
            semanticEmbedding: nil)
    }

    private func linkFace(_ db: TagDatabase, mediaId: Int64, personId: Int64) {
        db.exec("""
            INSERT INTO face_embeddings (media_id, person_id, embedding, created_at)
            VALUES (\(mediaId), \(personId), X'00', 1);
            """)
    }

    private final class StubSemanticEngine: SemanticSearching {
        var calls: [(query: String, limitToIds: Set<Int64>?, topK: Int)] = []
        var results: [(mediaId: Int64, score: Float)] = []
        func searchByText(_ query: String, limitToIds: Set<Int64>?, topK: Int) async
            -> [(mediaId: Int64, score: Float)] {
            calls.append((query, limitToIds, topK))
            return results
        }
    }

    private func makeEngine(db: TagDatabase,
                            semantic: StubSemanticEngine? = nil,
                            pipeline: ExplicitFirstSearchPipeline? = nil,
                            feedback: MediaFeedbackUseCase? = nil,
                            personResolver: ((String, String) -> [Int64])? = nil,
                            lang: String = "zh") -> MediaSearchEngine {
        MediaSearchEngine(
            db: db,
            tagTranslator: TagTranslator(vocab: .empty()),
            explicitFirstPipeline: pipeline,
            semanticEngine: semantic,
            feedbackScoring: feedback,
            personIdsResolver: personResolver,
            langProvider: { lang })
    }

    private func makePersonFixture(_ db: TagDatabase) -> (p1: Int64, p2: Int64, x: Int64, y: Int64) {
        let x = makeMedia(db, lid: "X", captureDateMs: 200, hasFace: true)
        let y = makeMedia(db, lid: "Y", captureDateMs: 100, hasFace: true)
        let p1 = db.insertPerson(name: "阿明", coverMediaId: nil, faceCount: 2, isSelf: false)
        let p2 = db.insertPerson(name: "阿红", coverMediaId: nil, faceCount: 1, isSelf: false)
        linkFace(db, mediaId: x, personId: p1)
        linkFace(db, mediaId: x, personId: p2)
        linkFace(db, mediaId: y, personId: p1)
        return (p1, p2, x, y)
    }

    // MARK: - 回归：labelsEn 命中

    func testSearchHitsLabelsEnWhenLabelsNull() async {
        let db = makeDb()
        let engine = makeEngine(db: db, lang: "en")
        let id = makeMedia(db, lid: "L1", captureDateMs: 100, labelsEn: #"["woman","dress"]"#)
        let rows = await engine.search(query: "woman", lang: "en")
        XCTAssertTrue(rows.contains { $0.id == id })
    }

    // MARK: - §2.4 mergeAndRank 权重合成与反馈叠加

    func testMergeAndRankAndFeedbackScoring() {
        let db = makeDb()
        let engine = makeEngine(db: db)
        let day = MediaSearchEngine.msPerDay
        let now: Int64 = 1_800_000_000_000

        let rowA = makeRow(id: 9001, captureDate: now - 10 * day)
        let rowB = makeRow(id: 9002, captureDate: now - 100 * day)
        let idC = makeMedia(db, lid: "C", captureDateMs: now - 400 * day)
        let scored = engine.mergeAndRankWithScores(
            sqlResults: [rowA, rowB],
            semanticResults: [(mediaId: 9002, score: 0.5), (mediaId: idC, score: 0.8)],
            query: "猫", nowMs: now)
        XCTAssertEqual(scored.map { $0.media.id }, [idC, 9002, 9001])
        XCTAssertEqual(scored[2].score, Float(0.28), accuracy: 0.001)
        XCTAssertEqual(scored[1].score, Float(0.5066667), accuracy: 0.001)
        XCTAssertEqual(scored[0].score, Float(0.52), accuracy: 0.001)

        // 同分保持插入序
        let id1 = makeMedia(db, lid: "S1", captureDateMs: now - 400 * day)
        let id2 = makeMedia(db, lid: "S2", captureDateMs: now - 400 * day)
        let tied = engine.mergeAndRankWithScores(
            sqlResults: [], semanticResults: [(mediaId: id1, score: 0.5), (mediaId: id2, score: 0.5)],
            query: "q", nowMs: now)
        XCTAssertEqual(tied.map { $0.media.id }, [id1, id2])

        // 反馈精确匹配 + 未注入时跳过
        let idD = makeMedia(db, lid: "D", captureDateMs: now - 10 * day)
        db.insertMediaFeedback(mediaId: String(idD), feedbackType: "like", queryText: "猫", sessionId: "")
        let rowD = makeRow(id: idD, captureDate: now - 10 * day)

        let withFeedback = makeEngine(db: db, feedback: MediaFeedbackUseCase(db: db))
        let hit = withFeedback.mergeAndRankWithScores(sqlResults: [rowD], semanticResults: [], query: "猫", nowMs: now)
        let miss = withFeedback.mergeAndRankWithScores(sqlResults: [rowD], semanticResults: [], query: "猫咪", nowMs: now)
        let noUseCase = engine.mergeAndRankWithScores(sqlResults: [rowD], semanticResults: [], query: "猫", nowMs: now)
        XCTAssertEqual(miss[0].score, Float(0.28), accuracy: 0.001)
        XCTAssertEqual(hit[0].score - miss[0].score, Float(0.15), accuracy: 0.001)
        XCTAssertEqual(noUseCase[0].score, Float(0.28), accuracy: 0.001)
    }

    // MARK: - §2.6 executeFilter 交集与维度内并集

    func testExecuteFilterDimensions() {
        let db = makeDb()
        let engine = makeEngine(db: db)
        let in1 = makeMedia(db, lid: "IN1", captureDateMs: 1000, labels: "[\"猫\"]", locationName: "上海市徐汇区")
        let in2 = makeMedia(db, lid: "IN2", captureDateMs: 2000, fileName: "狗_01.jpg", locationName: "北京市朝阳区")
        _ = makeMedia(db, lid: "OUT", captureDateMs: 9999, labels: "[\"猫\"]")

        XCTAssertEqual(
            engine.executeFilter(SearchFilter(timeRange: SearchTimeRange(startMs: 500, endMs: 3000), keywords: ["猫"]),
                                 rawQuery: "猫", lang: "zh").map { $0.id },
            [in1])
        XCTAssertTrue(
            engine.executeFilter(SearchFilter(timeRange: SearchTimeRange(startMs: 5000, endMs: 6000), keywords: ["猫"]),
                                 rawQuery: "猫", lang: "zh").isEmpty)
        XCTAssertEqual(
            Set(engine.executeFilter(SearchFilter(keywords: ["猫", "狗"]), rawQuery: "猫 狗", lang: "zh").map { $0.id }),
            Set([in1, in2]))
        XCTAssertEqual(
            engine.executeFilter(SearchFilter(locationKeywords: ["上海"]), rawQuery: "上海", lang: "zh").map { $0.id },
            [in1])
    }

    // MARK: - §2.2 Layer 0.5 短路、回落与兜底

    func testLayer0ShortCircuitAndFallback() async {
        // 1. TIME 短路跳过语义
        let db1 = makeDb()
        let lastYear = QueryParser.parseTimeRange("去年", now: Date())!
        let mid = (lastYear.startMs + lastYear.endMs) / 2
        let inYear = makeMedia(db1, lid: "LY", captureDateMs: mid)
        _ = makeMedia(db1, lid: "TY", captureDateMs: Int64(Date().timeIntervalSince1970 * 1000))
        let stub1 = StubSemanticEngine()
        let eng1 = makeEngine(db: db1, semantic: stub1,
                              pipeline: ExplicitFirstSearchPipeline(db: db1, tagTranslator: TagTranslator(vocab: .empty())))
        let r1 = await eng1.search(query: "去年的照片", lang: "zh")
        XCTAssertEqual(r1.map { $0.id }, [inYear])
        XCTAssertTrue(stub1.calls.isEmpty)

        // 2. 纯人物不短路，走语义
        let db2 = makeDb()
        let a = makeMedia(db2, lid: "A", captureDateMs: 100, labels: "[\"小孩\"]", hasFace: true)
        db2.exec("UPDATE media_assets SET semanticEmbedding='stub' WHERE id=\(a);")
        let stub2 = StubSemanticEngine()
        let eng2 = makeEngine(db: db2, semantic: stub2,
                              pipeline: ExplicitFirstSearchPipeline(db: db2, tagTranslator: TagTranslator(vocab: .empty())))
        let r2 = await eng2.search(query: "小孩", lang: "zh")
        XCTAssertEqual(r2.map { $0.id }, [a])
        XCTAssertEqual(stub2.calls.count, 1)
        XCTAssertEqual(stub2.calls[0].topK, 50)
        XCTAssertEqual(stub2.calls[0].limitToIds, [a])

        // 3. pipeline 空交集回落 Layer 1
        let db3 = makeDb()
        let m1 = makeMedia(db3, lid: "M1", captureDateMs: mid)
        let tagId = db3.upsertTag(name: "猫", category: "animal")
        db3.insertMediaTag(mediaId: m1, tagId: tagId)
        _ = makeMedia(db3, lid: "M2", captureDateMs: Int64(Date().timeIntervalSince1970 * 1000), labels: "[\"猫\"]")
        let stub3 = StubSemanticEngine()
        let eng3 = makeEngine(db: db3, semantic: stub3,
                              pipeline: ExplicitFirstSearchPipeline(db: db3, tagTranslator: TagTranslator(vocab: .empty())))
        let r3 = await eng3.search(query: "去年猫", lang: "zh")
        XCTAssertEqual(r3.map { $0.id }, [m1])
        XCTAssertEqual(stub3.calls.count, 1)

        // 4. 兜底路径 searchAll + 语义
        let db4 = makeDb()
        let now = Int64(Date().timeIntervalSince1970 * 1000)
        let fa = makeMedia(db4, lid: "A", captureDateMs: now, fileName: "我的照片001.jpg")
        let fb = makeMedia(db4, lid: "B", captureDateMs: now)
        let stub4 = StubSemanticEngine()
        stub4.results = [(mediaId: fb, score: 0.9)]
        let r4 = await makeEngine(db: db4, semantic: stub4).search(query: "的照片", lang: "zh")
        XCTAssertEqual(r4.map { $0.id }, [fb, fa])
        XCTAssertEqual(stub4.calls.count, 1)
        XCTAssertNil(stub4.calls[0].limitToIds)
    }

    // MARK: - §2.7 人物三分支与 §2.3 filter 入口

    func testPersonCollectionAndFilterEntry() async {
        let db = makeDb()
        let f = makePersonFixture(db)

        // ≥2 共现 / =1 单人 / =0 LIKE 兜底 / resolver nil
        XCTAssertEqual(
            makeEngine(db: db, personResolver: { _, _ in [f.p1, f.p2] })
                .executeFilter(SearchFilter(keywords: ["无关词"]), rawQuery: "阿明和阿红", lang: "zh").map { $0.id },
            [f.x])
        XCTAssertEqual(
            makeEngine(db: db, personResolver: { _, _ in [f.p1] })
                .executeFilter(SearchFilter(keywords: ["无关词"]), rawQuery: "阿明", lang: "zh").map { $0.id },
            [f.x, f.y])
        XCTAssertEqual(
            makeEngine(db: db, personResolver: { _, _ in [] })
                .executeFilter(SearchFilter(keywords: ["阿明"]), rawQuery: "阿明", lang: "zh").map { $0.id },
            [f.x, f.y])
        XCTAssertEqual(
            makeEngine(db: db)
                .executeFilter(SearchFilter(personName: "阿红"), rawQuery: "阿红", lang: "zh").map { $0.id },
            [f.x])

        // filter 含 personName 关闭语义；无 personName 恢复语义
        // 关键词 filter 的对照组媒体（带 embedding 使语义候选基础集非空）
        let z = makeMedia(db, lid: "Z", captureDateMs: 300, labels: "[\"猫\"]")
        db.exec("UPDATE media_assets SET semanticEmbedding='stub' WHERE id=\(z);")
        let stub = StubSemanticEngine()
        let engine = makeEngine(db: db, semantic: stub)

        let pRows = await engine.search(filter: SearchFilter(personName: "阿明"))
        XCTAssertEqual(pRows.map { $0.id }, [f.x, f.y])
        XCTAssertTrue(stub.calls.isEmpty,
                      "personName 是精确约束：filter 含 personName 时关闭语义召回")

        let kRows = await engine.search(filter: SearchFilter(keywords: ["猫"]))
        XCTAssertEqual(stub.calls.count, 1, "无 personName 的 filter 恢复语义召回")
        XCTAssertEqual(kRows.map { $0.id }, [z])

        // limitToIds：每层返回前应用（refine in-set）
        let z2 = makeMedia(db, lid: "Z2", captureDateMs: 350, labels: "[\"猫\"]")
        let limited = await engine.search(query: "猫", lang: "zh", limitToIds: [z])
        XCTAssertEqual(limited.map { $0.id }, [z], "每层返回前应用 limitToIdsFilter（refine in-set）")
        XCTAssertFalse(limited.contains { $0.id == z2 })
    }

    // MARK: - §2.5 LRU 翻译缓存

    func testTranslationCacheLruAndExpand() {
        let cache = SearchTranslationCache(translator: TagTranslator(vocab: .empty()))
        for i in 0..<SearchTranslationCache.maxCacheSize {
            _ = cache.expand(query: "q\(i)", lang: "zh")
        }
        XCTAssertEqual(cache.cachedCount, 64)
        XCTAssertNotNil(cache.peek(query: "q0", lang: "zh"))
        _ = cache.expand(query: "q0", lang: "zh")
        _ = cache.expand(query: "q64", lang: "zh")
        XCTAssertEqual(cache.cachedCount, 64)
        XCTAssertNil(cache.peek(query: "q1", lang: "zh"))
        XCTAssertNotNil(cache.peek(query: "q0", lang: "zh"))
        XCTAssertNotNil(cache.peek(query: "q64", lang: "zh"))
        _ = cache.expand(query: "q0", lang: "en")
        XCTAssertNotNil(cache.peek(query: "q0", lang: "en"))

        let vocabData = """
            {"zh_to_en": {"猫": "cat"}, "en_to_zh": {}, "en_synonyms": {}}
            """.data(using: .utf8)!
        let cache2 = SearchTranslationCache(translator: TagTranslator(vocab: BilingualVocab.parse(jsonData: vocabData)!))
        XCTAssertEqual(cache2.expand(query: "女性", lang: "zh"), ["女", "女性"])
        XCTAssertEqual(cache2.expand(query: "猫", lang: "zh"), ["猫", "cat"])
    }
}
