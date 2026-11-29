import XCTest
import SharedKit
@testable import PoLang

final class CloudTurnRunnerTests: XCTestCase {

    private struct TurnOutput {
        var events: [String] = []
        var toolRequests: [(requestId: String, tool: String, args: [String: String])] = []
    }

    private func describe(_ event: CloudTurnEvent) -> String {
        switch event {
        case let e as CloudTurnEventAssistantText: return "text:\(e.text)"
        case let e as CloudTurnEventToolCall: return "tool:\(e.tool)"
        case let e as CloudTurnEventStepStarted: return "start:\(e.stepId):\(e.tool)"
        case let e as CloudTurnEventStepFinished: return "finish:\(e.stepId):\(e.ok)"
        case let e as CloudTurnEventHtmlCard: return "html:\(e.summary)"
        case let e as CloudTurnEventError: return "error:\(e.message)"
        case let e as CloudTurnEventOpenUiCard: return "card:\(e.program):\(e.fallbackSummary)"
        case let e as CloudTurnEventOpenUiCardDelta: return "delta:\(e.program)"
        case let e as CloudTurnEventDone:
            return "done:\(e.promptTokens?.int64Value ?? -1):\(e.completionTokens?.int64Value ?? -1):\(e.elapsedMs?.int64Value ?? -1):\(e.langVersion?.int32Value ?? -1)"
        default: return "unknown"
        }
    }

    private func translate(_ blocks: [String]) -> TurnOutput {
        let translator = AgUiCloudTurnTranslator()
        var output = TurnOutput()
        for block in blocks {
            guard let frame = AgUiSseParser.shared.parseBlock(block: block) else { continue }
            translator.onFrame(
                frame: frame,
                onEvent: { output.events.append(self.describe($0)) },
                onToolRequest: { request in
                    output.toolRequests.append(
                        (request.requestId, request.tool, CloudDeviceToolArgs.decode(request.argsJson))
                    )
                }
            )
        }
        return output
    }

    private func textBlock(_ messageId: String, _ role: String, _ chunks: [String]) -> [String] {
        var blocks = [#"data: {"type":"TEXT_MESSAGE_START","messageId":"\#(messageId)","role":"\#(role)"}"#]
        for chunk in chunks {
            let escaped = chunk
                .replacingOccurrences(of: "\\", with: "\\\\")
                .replacingOccurrences(of: "\"", with: "\\\"")
                .replacingOccurrences(of: "\n", with: "\\n")
            blocks.append(#"data: {"type":"TEXT_MESSAGE_CONTENT","messageId":"\#(messageId)","delta":"\#(escaped)"}"#)
        }
        blocks.append(#"data: {"type":"TEXT_MESSAGE_END","messageId":"\#(messageId)"}"#)
        return blocks
    }

    private let runFinished = #"data: {"type":"RUN_FINISHED","threadId":"s_1","runId":"run-abc"}"#

    func testAssistantTextBlockAggregates() {
        let out = translate(textBlock("m1", "assistant", ["你有 42 张照片"]) + [runFinished])
        XCTAssertEqual(out.events, ["text:你有 42 张照片", "done:-1:-1:-1:-1"])
        XCTAssertTrue(out.toolRequests.isEmpty)
    }

    func testUserRoleBlockSkipped() {
        let out = translate(textBlock("u1", "user", ["hi"]) + [runFinished])
        XCTAssertEqual(out.events, ["done:-1:-1:-1:-1"])
    }

    func testStreamedProgramChunksEmitDeltaThenCard() {
        let program = "// summary: 统计\nroot = Card([Text(\"hi\")])"
        let out = translate(
            textBlock("stream-1", "assistant", ["// summary: 统计\nroot = Card([", "Text(\"hi\")])"])
                + [runFinished]
        )
        XCTAssertEqual(out.events, ["delta:\(program)", "card:\(program):统计", "done:-1:-1:-1:-1"])
    }

    func testSingleChunkProgramEmitsCardWithoutDelta() {
        let program = "// summary: 统计\nroot = Card([Text(\"hi\")])"
        let out = translate(textBlock("m1", "assistant", [program]) + [runFinished])
        XCTAssertEqual(out.events, ["card:\(program):统计", "done:-1:-1:-1:-1"])
    }

    func testMultiChunkPlainTextDoesNotEmitProgramDelta() {
        let out = translate(textBlock("m1", "assistant", ["你好，", "这是回答。"]) + [runFinished])
        XCTAssertEqual(out.events, ["text:你好，这是回答。", "done:-1:-1:-1:-1"])
    }

    func testRenderUiOpenUiToolArgsEmitCard() {
        let out = translate([
            #"data: {"type":"TOOL_CALL_START","toolCallId":"act-4","toolCallName":"render_ui_openui"}"#,
            #"data: {"type":"TOOL_CALL_ARGS","toolCallId":"act-4","delta":"{\"program\":\"root = Card([])\",\"fallbackSummary\":\"327 张\"}"}"#,
            #"data: {"type":"TOOL_CALL_END","toolCallId":"act-4"}"#,
            runFinished,
        ])
        XCTAssertEqual(out.events, ["start:4:render_ui_openui", "card:root = Card([]):327 张", "done:-1:-1:-1:-1"])
    }

    func testMalformedToolArgsTolerated() {
        let out = translate([
            #"data: {"type":"TOOL_CALL_START","toolCallId":"act-5","toolCallName":"render_ui_openui"}"#,
            #"data: {"type":"TOOL_CALL_ARGS","toolCallId":"act-5","delta":"not-json"}"#,
            #"data: {"type":"TOOL_CALL_END","toolCallId":"act-5"}"#,
            runFinished,
        ])
        XCTAssertEqual(out.events, ["start:5:render_ui_openui", "done:-1:-1:-1:-1"])
    }

    func testToolCallResultProducesStepFinished() {
        let out = translate([
            #"data: {"type":"TOOL_CALL_RESULT","messageId":"act-11-result","toolCallId":"act-11","content":"找到 3 张"}"#,
            runFinished,
        ])
        XCTAssertEqual(out.events, ["finish:11:true", "done:-1:-1:-1:-1"])
    }

    func testDeviceToolRequestCustomFrameRoutedToBridge() {
        let out = translate([
            #"data: {"type":"CUSTOM","name":"device_tool_request","value":{"request_id":"tr_1","tool":"search_media","args":{"query":"猫","limit":5,"favorite":true,"nested":{"x":1}},"timeout_ms":120000}}"#,
            runFinished,
        ])
        XCTAssertEqual(out.events, ["tool:search_media", "done:-1:-1:-1:-1"])
        XCTAssertEqual(out.toolRequests.count, 1)
        XCTAssertEqual(out.toolRequests.first?.requestId, "tr_1")
        XCTAssertEqual(out.toolRequests.first?.args["query"], "猫")
        XCTAssertEqual(out.toolRequests.first?.args["limit"], "5")
        XCTAssertEqual(out.toolRequests.first?.args["favorite"], "true")
        XCTAssertEqual(out.toolRequests.first?.args["nested"], "{\"x\":1}")
    }

    func testUnknownCustomNameIgnored() {
        let out = translate([
            #"data: {"type":"CUSTOM","name":"future_custom","value":{"x":1}}"#,
            runFinished,
        ])
        XCTAssertTrue(out.toolRequests.isEmpty)
    }

    func testRunFinishedMetadataMapsToDone() {
        let out = translate([
            #"data: {"type":"RUN_FINISHED","threadId":"s_1","runId":"run-abc","metadata":{"prompt_tokens":1280,"completion_tokens":96,"elapsed_ms":8432,"openui_lang_version":2}}"#,
        ])
        XCTAssertEqual(out.events, ["done:1280:96:8432:2"])
    }

    func testRunErrorMapsToErrorEvent() {
        let out = translate([
            #"data: {"type":"RUN_ERROR","message":"quota exhausted","code":"internal_error"}"#,
        ])
        XCTAssertEqual(out.events, ["error:quota exhausted"])
    }

    func testUnknownTypeTolerated() {
        let out = translate([
            #"data: {"type":"STEP_STARTED","name":"future"}"#,
            runFinished,
        ])
        XCTAssertEqual(out.events, ["done:-1:-1:-1:-1"])
    }

    func testRewrittenStreamBlockReplacedByEvtFinalBlockSingleCard() {
        let streamed = "// summary: 统计\nroot = Card([Text(\"hi\")])"
        let normalized = "// summary: 统计\nroot = Card([Text(\"hi\"), Text(\"v2\")])"
        let out = translate(
            textBlock("stream-1", "assistant", ["// summary: 统计\nroot = Card([", "Text(\"hi\")])"])
                + textBlock("evt-7", "assistant", [normalized]) + [runFinished]
        )
        XCTAssertEqual(out.events, ["delta:\(streamed)", "card:\(normalized):统计", "done:-1:-1:-1:-1"])
    }

    func testStreamTextCandidateFlushesBeforeToolCallFrames() {
        let out = translate(
            textBlock("stream-1", "assistant", ["我先搜一下"])
                + [
                    #"data: {"type":"TOOL_CALL_START","toolCallId":"act-11","toolCallName":"search_media"}"#,
                    #"data: {"type":"TOOL_CALL_ARGS","toolCallId":"act-11","delta":"{\"query\":\"猫\"}"}"#,
                    #"data: {"type":"TOOL_CALL_END","toolCallId":"act-11"}"#,
                    runFinished,
                ]
        )
        XCTAssertEqual(out.events, ["text:我先搜一下", "start:11:search_media", "done:-1:-1:-1:-1"])
    }

    func testEvtBlockWithoutStreamEmitsDirectly() {
        let out = translate(textBlock("evt-9", "assistant", ["直接答复"]) + [runFinished])
        XCTAssertEqual(out.events, ["text:直接答复", "done:-1:-1:-1:-1"])
    }

    func testSharedReducerProjectsFinalMessages() {
        let reducer = CloudTurnReducerFactory.make()
        _ = reducer.onEvent(event: CloudTurnEventAssistantText(text: "导语"))
        _ = reducer.onEvent(event: CloudTurnEventOpenUiCard(program: "root = Card([])", fallbackSummary: "统计"))
        _ = reducer.onEvent(event: CloudTurnEventAssistantText(text: "尾随"))
        _ = reducer.onEvent(event: CloudTurnEventDone(
            promptTokens: 100, completionTokens: 50, elapsedMs: 2000, langVersion: 2))

        let finals = reducer.state.persistedMessages(includeTrailingText: true)
        XCTAssertEqual(finals.count, 3)
        XCTAssertNotNil(finals[0].performance)
        XCTAssertNil(finals[1].performance)
        XCTAssertNil(finals[2].performance)
        let message = finals[1].toChatMessage(id: "m1", timestamp: 1234)
        XCTAssertEqual(message.id, "m1")
        XCTAssertEqual(message.type, .openuiCard)
        XCTAssertEqual(message.parts.count, 1)
        XCTAssertEqual(message.parts.first?.partId, "p0")
    }

    func testSharedReducerPerformanceMapping() {
        let reducer = CloudTurnReducerFactory.make()
        _ = reducer.onEvent(event: CloudTurnEventAssistantText(text: "回答"))
        _ = reducer.onEvent(event: CloudTurnEventDone(
            promptTokens: 100, completionTokens: 50, elapsedMs: 2000, langVersion: nil))
        let perf = reducer.state.persistedMessages(includeTrailingText: true).first?.performance
        XCTAssertEqual(perf?.promptLen, 100)
        XCTAssertEqual(perf?.decodeLen, 50)
        XCTAssertEqual(perf?.decodeTimeMs, 2000)
        XCTAssertEqual(perf?.decodeSpeed ?? 0, 25, accuracy: 0.001)

        let empty = CloudTurnReducerFactory.make()
        _ = empty.onEvent(event: CloudTurnEventAssistantText(text: "回答"))
        _ = empty.onEvent(event: CloudTurnEventDone(
            promptTokens: 0, completionTokens: 0, elapsedMs: 1200, langVersion: nil))
        XCTAssertNil(empty.state.persistedMessages(includeTrailingText: true).first?.performance)
    }

    func testCloudStepsUseLocalizedProductLabels() {
        let reducer = CloudTurnReducerFactory.make()
        reducer.onEvent(event: CloudTurnEventStepStarted(stepId: 1, tool: "search_media"))
        reducer.onEvent(event: CloudTurnEventStepStarted(stepId: 2, tool: "run_gallery_script"))
        reducer.onEvent(event: CloudTurnEventStepStarted(stepId: 3, tool: "server_time"))
        reducer.onEvent(event: CloudTurnEventStepStarted(stepId: 4, tool: "unknown_future_tool"))

        XCTAssertEqual(reducer.state.steps.map(\.label), [
            L("cloud_agent_step_search_media"),
            L("cloud_agent_step_run_script"),
        ])
    }

    func testCloudStepFinishesWithoutLeakingRawToolError() {
        let reducer = CloudTurnReducerFactory.make()
        reducer.onEvent(event: CloudTurnEventStepStarted(stepId: 11, tool: "search_media"))
        reducer.onEvent(event: CloudTurnEventStepFinished(stepId: 11, ok: false))

        let step = reducer.state.steps.first
        XCTAssertEqual(step?.status, .failed)
        XCTAssertEqual(step?.label, L("cloud_agent_step_search_media"))
        XCTAssertFalse(step?.label.contains("error:") ?? true)
    }
}
