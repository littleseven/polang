import XCTest
@testable import PoLang

/// 相册搜索数据层测试（contracts.md §4/§5.5/§8）。
final class SearchDatabaseTests: XCTestCase {

    func makeDb() -> TagDatabase {
        let tmp = NSTemporaryDirectory() + "search_test_\(UUID().uuidString).db"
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

    private func linkFace(_ db: TagDatabase, mediaId: Int64, personId: Int64) {
        db.insertEmbeddings(mediaId: mediaId, embeddings: [Data(repeating: 1, count: 2048)])
        db.assignEmbeddingsByMediaIds([mediaId], personId: personId)
    }

    // MARK: - §4.3 media_assets LIKE 与字段检索

    func testMediaAssetsLikeAndFieldQueries() {
        let db = makeDb()
        let a = makeMedia(db, lid: "A", captureDateMs: 100, fileName: "IMG_0001.JPG",
                          labels: "{\"tags\":[\"Cat\",\"park\"]}", labelsEn: "[\"beach\"]",
                          ocrText: "发票号码 12345", locationName: "上海市徐汇区")
        let b = makeMedia(db, lid: "B", captureDateMs: 200, labels: "{\"tags\":[\"dog\"]}", labelsZh: "[\"海滩\"]")
        let c = makeMedia(db, lid: "C", captureDateMs: 300, labels: "{\"tags\":[\"wildcat\",\"beach\"]}")

        // LIKE 子串 + ASCII 大小写不敏感 + captureDate 降序
        XCTAssertEqual(db.searchByLabel("cat").map { $0.id }, [c, a])
        XCTAssertEqual(db.searchByLabel("CAT").map { $0.id }, [c, a])
        // R8：% 通配符不转义
        XCTAssertEqual(Set(db.searchByLabel("%").map { $0.id }), Set([a, b, c]))
        // 空结果与空 ids
        XCTAssertTrue(db.searchByLabel("zebra").isEmpty)
        XCTAssertTrue(db.searchByOcrText("nothing").isEmpty)
        XCTAssertTrue(db.searchAll("nothing").isEmpty)
        XCTAssertTrue(db.getMediaByIds([]).isEmpty)
        // 多语言标签 + OCR / 地点 / 文件名
        XCTAssertEqual(Set(db.searchByLabelAllFields("beach").map { $0.id }), Set([a, c]))
        XCTAssertEqual(db.searchByLabelAllFields("海滩").map { $0.id }, [b])
        XCTAssertEqual(db.searchByOcrText("发票").map { $0.id }, [a])
        XCTAssertEqual(db.searchByLocation("上海").map { $0.id }, [a])
        XCTAssertEqual(db.searchByFileName("0001").map { $0.id }, [a])
        XCTAssertEqual(db.searchByFileName("img_").map { $0.id }, [a])
    }

    func testTimeRangeSearchAllHasFaceAndBatching() {
        let db = makeDb()
        let a = makeMedia(db, lid: "A", captureDateMs: 100, fileName: "cat.jpg",
                          labels: "[\"beach\",\"cat\"]", labelsEn: "[\"cat\"]", ocrText: "hello", hasFace: true)
        let b = makeMedia(db, lid: "B", captureDateMs: 200, fileName: "dog.jpg",
                          labels: "[\"dog\"]", labelsEn: "[\"dog\"]", ocrText: "beach ticket hello")
        let c = makeMedia(db, lid: "C", captureDateMs: 300, locationName: "beach city", hasFace: true)
        let d = makeMedia(db, lid: "D", captureDateMs: 400, fileName: "beach_01.jpg")

        // BETWEEN 双端含
        XCTAssertEqual(db.searchByTimeRange(100, 300).map { $0.id }, [c, b, a])
        XCTAssertEqual(db.getMediaIdsByTimeRange(100, 200).sorted(), [a, b].sorted())
        XCTAssertTrue(db.searchByTimeRange(401, 500).isEmpty)

        // searchAll 四字段 OR 降序
        XCTAssertEqual(db.searchAll("beach").map { $0.id }, [d, c, b, a])

        // hasFace
        XCTAssertEqual(db.getHasFaceIds(), [c, a])
        XCTAssertEqual(Set(db.getMediaIdsByHasFace()), Set([a, c]))

        // searchInIds 变体
        XCTAssertEqual(db.searchLabelsInIds([a, b], keyword: "cat").map { $0.id }, [a])
        XCTAssertEqual(db.searchLabelsAllFieldsInIds([a, b], keyword: "dog").map { $0.id }, [b])
        XCTAssertEqual(Set(db.searchOcrInIds([a, b], keyword: "hello").map { $0.id }), Set([a, b]))
        XCTAssertEqual(db.searchFileNameInIds([a, b], keyword: "cat").map { $0.id }, [a])
        XCTAssertTrue(db.searchLabelsInIds([], keyword: "cat").isEmpty)

        // IN 分批（600 条 > 单批 500）
        let batchDb = makeDb()
        var ids: [Int64] = []
        for i in 0..<600 {
            ids.append(makeMedia(batchDb, lid: "L-\(i)", captureDateMs: Int64(i)))
        }
        XCTAssertEqual(Set(batchDb.getMediaByIds(ids).map { $0.id }), Set(ids))
        let subset = Array(ids.prefix(3))
        XCTAssertEqual(Set(batchDb.getMediaByIds(subset).map { $0.id }), Set(subset))
    }

    // MARK: - §4.4 辅助表：Tag / OCR / Location

    func testAuxiliaryIndicesRoundTrip() {
        let db = makeDb()
        let a = makeMedia(db, lid: "A", captureDateMs: 100)
        let b = makeMedia(db, lid: "B", captureDateMs: 200)

        // Tag 索引
        let tagId = db.upsertTag(name: "海滩", category: "scene")
        XCTAssertGreaterThan(tagId, 0)
        XCTAssertEqual(db.upsertTag(name: "海滩", category: "scene"), tagId)
        db.insertMediaTag(mediaId: a, tagId: tagId)
        db.insertMediaTag(mediaId: b, tagId: tagId)
        db.insertMediaTag(mediaId: b, tagId: tagId, confidence: 0.9)
        XCTAssertEqual(db.searchByExactTag("海滩").map { $0.id }, [b, a])
        XCTAssertEqual(db.searchByTagName("海").map { $0.id }, [b, a])
        XCTAssertTrue(db.searchByExactTag("海").isEmpty)
        db.clearTagsForMedia(a)
        XCTAssertEqual(db.searchByExactTag("海滩").map { $0.id }, [b])

        // OCR 索引
        let w1 = db.upsertOcrWord(word: "发票", normalizedWord: "发票")
        let w2 = db.upsertOcrWord(word: "Invoice", normalizedWord: "invoice")
        db.insertOcrOccurrence(wordId: w1, mediaId: a)
        db.insertOcrOccurrence(wordId: w2, mediaId: b)
        XCTAssertEqual(db.searchByExactWord("发票").map { $0.id }, [a])
        XCTAssertEqual(db.searchByExactWord("invoice").map { $0.id }, [b])
        XCTAssertEqual(db.searchByWordPrefix("inv").map { $0.id }, [b])
        XCTAssertTrue(db.searchByWordPrefix("票").isEmpty)
        db.clearOcrWordsForMedia(a)
        XCTAssertTrue(db.searchByExactWord("发票").isEmpty)

        // Location 索引 + 坐标容差去重
        let locId = db.upsertLocation(country: "中国", province: "上海市", city: "上海市",
                                      district: "徐汇区", poi: "徐家汇公园",
                                      latitude: 31.1885, longitude: 121.4365)
        XCTAssertGreaterThan(locId, 0)
        let dup = db.upsertLocation(country: "中国", province: "上海市", city: "上海市",
                                    district: "徐汇区", poi: nil,
                                    latitude: 31.18851, longitude: 121.43651)
        XCTAssertEqual(dup, locId)
        db.insertMediaLocation(mediaId: a, locationId: locId)
        db.insertMediaLocation(mediaId: b, locationId: locId)
        XCTAssertEqual(db.searchByPlace("徐汇").map { $0.id }, [b, a])
        XCTAssertEqual(db.searchByPlace("徐家汇").map { $0.id }, [b, a])
        XCTAssertEqual(db.searchByPlace("上海").map { $0.id }, [b, a])
        XCTAssertTrue(db.searchByPlace("北京").isEmpty)
        db.clearLocationsForMedia(a)
        XCTAssertEqual(db.searchByPlace("徐汇").map { $0.id }, [b])
    }

    // MARK: - §4.5 / §7 人物与关系查询

    func testPersonAndRelationQueries() {
        let db = makeDb()
        let a = makeMedia(db, lid: "A", captureDateMs: 100)
        let b = makeMedia(db, lid: "B", captureDateMs: 200)
        let c = makeMedia(db, lid: "C", captureDateMs: 300)

        // 同名查找 / 本人
        let p1 = db.insertPerson(name: "甲", coverMediaId: nil, faceCount: 0, isSelf: false)
        let p2 = db.insertPerson(name: "乙", coverMediaId: nil, faceCount: 0, isSelf: false)
        let selfPid = db.insertPerson(name: nil, coverMediaId: nil, faceCount: 1, isSelf: true)
        XCTAssertEqual(db.findPersonByName("甲")?.name, "甲")
        XCTAssertNil(db.findPersonByName("不存在"))
        XCTAssertEqual(db.getSelfPersonRow()?.personId, selfPid)
        XCTAssertEqual(db.selfPersonId(), selfPid)

        linkFace(db, mediaId: a, personId: p1)
        db.insertEmbeddings(mediaId: b, embeddings: [Data(repeating: 1, count: 2048), Data(repeating: 2, count: 2048)])
        let bFaces = db.getUnassignedEmbeddings().filter { $0.mediaId == b }
        XCTAssertEqual(bFaces.count, 2)
        db.reassignEmbedding(embeddingId: bFaces[0].embeddingId, toPersonId: p1)
        db.reassignEmbedding(embeddingId: bFaces[1].embeddingId, toPersonId: p2)
        linkFace(db, mediaId: c, personId: p2)

        XCTAssertEqual(db.getMediaByPerson(p1).map { $0.id }, [b, a])
        XCTAssertEqual(Set(db.getMediaIdsByPerson(p2)), Set([b, c]))
        XCTAssertEqual(db.getMediaByPersonsCooccurrence([p1, p2], personCount: 2).map { $0.id }, [b])
        XCTAssertTrue(db.getMediaByPersonsCooccurrence([], personCount: 0).isEmpty)

        // 关系查询
        let child = db.insertPerson(name: "小宝", coverMediaId: nil, faceCount: 1, isSelf: false)
        let spouse = db.insertPerson(name: "爱人", coverMediaId: nil, faceCount: 1, isSelf: false)
        XCTAssertTrue(db.upsertRelationToSelf(subjectPersonId: child, predicate: "CHILD", source: "USER_NAMED", customLabel: "女儿"))
        XCTAssertTrue(db.upsertRelationToSelf(subjectPersonId: spouse, predicate: "SPOUSE", source: "USER_NAMED", customLabel: nil))
        XCTAssertEqual(Set(db.relationSubjectIds(objectPersonId: selfPid, predicates: ["SON", "DAUGHTER", "CHILD"])), Set([child]))
        XCTAssertEqual(db.relationSubjectIds(objectPersonId: selfPid, predicates: ["SPOUSE"]), [spouse])
        XCTAssertTrue(db.relationSubjectIds(objectPersonId: selfPid, predicates: []).isEmpty)
    }

    func testPersonNameLookupAndMediaIdsUnion() {
        let db = makeDb()
        _ = db.insertPerson(name: "张三", coverMediaId: nil, faceCount: 1, isSelf: false)
        _ = db.insertPerson(name: "李四", coverMediaId: nil, faceCount: 1, isSelf: false)
        let selfPid = db.insertPerson(name: nil, coverMediaId: nil, faceCount: 1, isSelf: true)
        XCTAssertEqual(db.findPersonByName("张")?.name, "张三", "模糊 LIKE LIMIT 1")
        XCTAssertNil(db.findPersonByName("李四"))
        XCTAssertEqual(db.getSelfPersonRow()?.personId, selfPid)
        XCTAssertEqual(db.selfPersonId(), selfPid)

        // 聚类 ∪ 三字段标签提及（contracts.md:702-708）
        let a = makeMedia(db, lid: "A", captureDateMs: 100)
        let b = makeMedia(db, lid: "B", captureDateMs: 200, labelsEn: "[\"portrait of 甲\"]")
        let p = db.insertPerson(name: "甲", coverMediaId: nil, faceCount: 0, isSelf: false)
        linkFace(db, mediaId: a, personId: p)
        XCTAssertEqual(Set(db.getPersonMediaIds(p, name: "甲")), Set([a, b]))
        // name 空串 → 仅聚类
        XCTAssertEqual(db.getPersonMediaIds(p, name: ""), [a])
    }

    // MARK: - §8 media_feedback（R10 精确匹配）

    func testFeedbackCountsExactQueryMatch() {
        let db = makeDb()
        db.insertMediaFeedback(mediaId: "42", feedbackType: "like", queryText: "猫", sessionId: "s1")
        db.insertMediaFeedback(mediaId: "42", feedbackType: "like", queryText: "猫", sessionId: "s2")
        db.insertMediaFeedback(mediaId: "42", feedbackType: "dislike", queryText: "猫", sessionId: "s3")
        db.insertMediaFeedback(mediaId: "7", feedbackType: "dislike", queryText: "猫咪", sessionId: "s1")

        let counts = db.feedbackLikeDislikeCounts(queryText: "猫")
        XCTAssertEqual(counts["42"]?.likeCount, 2)
        XCTAssertEqual(counts["42"]?.dislikeCount, 1)
        XCTAssertNil(counts["7"])
        XCTAssertEqual(db.feedbackLikeDislikeCounts(queryText: "猫咪")["7"]?.dislikeCount, 1)
    }

    // MARK: - §5.5 / R6 semanticEmbedding codec 与落库

    func testSemanticEmbeddingCodecAndColumn() {
        var vec = [Float](repeating: 0, count: 512)
        for i in 0..<512 { vec[i] = Float(i) * 0.001 - 0.25 }
        vec[0] = 1.0
        vec[511] = -0.0
        let encoded = SemanticEmbeddingCodec.encode(vec)
        let decoded = SemanticEmbeddingCodec.decode(encoded)
        XCTAssertEqual(decoded?.count, 512)
        XCTAssertEqual(decoded?[0], 1.0)
        XCTAssertEqual(decoded?[100], vec[100])
        XCTAssertEqual(decoded?[511].bitPattern, (-0.0 as Float).bitPattern)

        // 大端字节序对拍
        var known = [Float](repeating: 0, count: 512)
        known[0] = 1.0; known[1] = 0.5; known[2] = -2.5
        let knownEnc = SemanticEmbeddingCodec.encode(known)!
        var expected = Data([0x3F, 0x80, 0x00, 0x00, 0x3F, 0x00, 0x00, 0x00, 0xC0, 0x20, 0x00, 0x00])
        expected.append(Data(count: 2048 - 12))
        XCTAssertEqual(knownEnc, expected.base64EncodedString())
        XCTAssertFalse(knownEnc.contains("\n"))
        XCTAssertEqual(knownEnc.count, 2732)

        // 非法输入拒绝
        for bad in [nil, "", "   ", "!!!not-base64!!!",
                    Data([1, 2, 3]).base64EncodedString(),
                    Data([0x3F, 0x80, 0, 0]).base64EncodedString(),
                    Data(count: 2052).base64EncodedString()] as [String?] {
            XCTAssertNil(SemanticEmbeddingCodec.decode(bad))
        }
        XCTAssertNil(SemanticEmbeddingCodec.encode([1.0, 2.0]))
        XCTAssertNil(SemanticEmbeddingCodec.encode([]))

        // 数据库列往返与空串哨兵排除
        let db = makeDb()
        let a = makeMedia(db, lid: "A", captureDateMs: 100)
        let b = makeMedia(db, lid: "B", captureDateMs: 200)
        let halfEnc = SemanticEmbeddingCodec.encode([Float](repeating: 0.5, count: 512))!
        db.updateSemanticEmbedding(a, embedding: halfEnc)
        db.exec("UPDATE media_assets SET semanticEmbedding='' WHERE id=\(b);")
        XCTAssertEqual(db.getSemanticEmbedding(a), halfEnc)
        XCTAssertEqual(SemanticEmbeddingCodec.decode(db.getSemanticEmbedding(a))?.first, 0.5)
        XCTAssertEqual(db.getMediaWithSemanticEmbeddingIds(), [a])
        db.updateSemanticEmbedding(a, embedding: nil)
        XCTAssertTrue(db.getMediaWithSemanticEmbeddingIds().isEmpty)
    }
}
