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
    private let done = "done:-1:-1:-1:-1"

    // MARK: - 文本消息块 → 助手文本事件

    func testTextBlocksTranslateToAssistantTextEvents() {
        let searchToolFrames = [
            #"data: {"type":"TOOL_CALL_START","toolCallId":"act-11","toolCallName":"search_media"}"#,
            #"data: {"type":"TOOL_CALL_ARGS","toolCallId":"act-11","delta":"{\"query\":\"猫\"}"}"#,
            #"data: {"type":"TOOL_CALL_END","toolCallId":"act-11"}"#,
        ]
        let cases: [([String], [String])] = [
            // 单块聚合；不产生 device tool 请求
            (textBlock("m1", "assistant", ["你有 42 张照片"]) + [runFinished], ["text:你有 42 张照片", done]),
            // user 角色块跳过
            (textBlock("u1", "user", ["hi"]) + [runFinished], [done]),
            // 多块纯文本不产程序 delta
            (textBlock("m1", "assistant", ["你好，", "这是回答。"]) + [runFinished], ["text:你好，这是回答。", done]),
            // 无 stream 的 evt 块直接产出
            (textBlock("evt-9", "assistant", ["直接答复"]) + [runFinished], ["text:直接答复", done]),
            // 文本候选在工具调用帧之前 flush
            (textBlock("stream-1", "assistant", ["我先搜一下"]) + searchToolFrames + [runFinished],
             ["text:我先搜一下", "start:11:search_media", done]),
        ]
        for (blocks, expected) in cases {
            let out = translate(blocks)
            XCTAssertEqual(out.events, expected, "blocks=\(blocks.count)")
            XCTAssertTrue(out.toolRequests.isEmpty)
        }
    }

    // MARK: - 程序块 → delta + 单张卡

    func testProgramBlocksEmitDeltaThenSingleCard() {
        let streamed = "// summary: 统计\nroot = Card([Text(\"hi\")])"
        let normalized = "// summary: 统计\nroot = Card([Text(\"hi\"), Text(\"v2\")])"
        let cases: [([String], [String])] = [
            // 流式分块：先 delta 再 card
            (textBlock("stream-1", "assistant", ["// summary: 统计\nroot = Card([", "Text(\"hi\")])"]) + [runFinished],
             ["delta:\(streamed)", "card:\(streamed):统计", done]),
            // 单块程序：无 delta 直接 card
            (textBlock("m1", "assistant", [streamed]) + [runFinished], ["card:\(streamed):统计", done]),
            // 重写流：evt 终块替换流式候选，只出一张卡
            (textBlock("stream-1", "assistant", ["// summary: 统计\nroot = Card([", "Text(\"hi\")])"])
                + textBlock("evt-7", "assistant", [normalized]) + [runFinished],
             ["delta:\(streamed)", "card:\(normalized):统计", done]),
        ]
        for (blocks, expected) in cases {
            XCTAssertEqual(translate(blocks).events, expected, "blocks=\(blocks.count)")
        }
    }

    // MARK: - 工具调用帧

    func testToolCallFramesEmitStepsAndCards() {
        let cases: [([String], [String])] = [
            // render_ui_openui 参数 → 步骤开始 + 卡
            ([#"data: {"type":"TOOL_CALL_START","toolCallId":"act-4","toolCallName":"render_ui_openui"}"#,
              #"data: {"type":"TOOL_CALL_ARGS","toolCallId":"act-4","delta":"{\"program\":\"root = Card([])\",\"fallbackSummary\":\"327 张\"}"}"#,
              #"data: {"type":"TOOL_CALL_END","toolCallId":"act-4"}"#,
              runFinished],
             ["start:4:render_ui_openui", "card:root = Card([]):327 张", done]),
            // 非法参数容忍：不出卡也不崩
            ([#"data: {"type":"TOOL_CALL_START","toolCallId":"act-5","toolCallName":"render_ui_openui"}"#,
              #"data: {"type":"TOOL_CALL_ARGS","toolCallId":"act-5","delta":"not-json"}"#,
              #"data: {"type":"TOOL_CALL_END","toolCallId":"act-5"}"#,
              runFinished],
             ["start:5:render_ui_openui", done]),
            // 工具结果 → 步骤成功
            ([#"data: {"type":"TOOL_CALL_RESULT","messageId":"act-11-result","toolCallId":"act-11","content":"找到 3 张"}"#,
              runFinished],
             ["finish:11:true", done]),
        ]
        for (blocks, expected) in cases {
            XCTAssertEqual(translate(blocks).events, expected, "blocks=\(blocks.count)")
        }
    }

    // MARK: - Run 生命周期与未知帧

    func testRunLifecycleAndUnknownFramesTolerated() {
        XCTAssertEqual(
            translate([#"data: {"type":"RUN_FINISHED","threadId":"s_1","runId":"run-abc","metadata":{"prompt_tokens":1280,"completion_tokens":96,"elapsed_ms":8432,"openui_lang_version":2}}"#]).events,
            ["done:1280:96:8432:2"])
        XCTAssertEqual(
            translate([#"data: {"type":"RUN_ERROR","message":"quota exhausted","code":"internal_error"}"#]).events,
            ["error:quota exhausted"])
        XCTAssertEqual(
            translate([#"data: {"type":"STEP_STARTED","name":"future"}"#, runFinished]).events,
            [done])
        let unknownCustom = translate([#"data: {"type":"CUSTOM","name":"future_custom","value":{"x":1}}"#, runFinished])
        XCTAssertEqual(unknownCustom.events, [done])
        XCTAssertTrue(unknownCustom.toolRequests.isEmpty, "未知 custom name 不得路由到 bridge")
    }

    func testDeviceToolRequestCustomFrameRoutedToBridge() {
        let out = translate([
            #"data: {"type":"CUSTOM","name":"device_tool_request","value":{"request_id":"tr_1","tool":"search_media","args":{"query":"猫","limit":5,"favorite":true,"nested":{"x":1}},"timeout_ms":120000}}"#,
            runFinished,
        ])
        XCTAssertEqual(out.events, ["tool:search_media", done])
        XCTAssertEqual(out.toolRequests.count, 1)
        let request = out.toolRequests[0]
        XCTAssertEqual(request.requestId, "tr_1")
        XCTAssertEqual(request.args["query"], "猫")
        XCTAssertEqual(request.args["limit"], "5")
        XCTAssertEqual(request.args["favorite"], "true")
        XCTAssertEqual(request.args["nested"], "{\"x\":1}")
    }

    // MARK: - 共享 Reducer

    func testSharedReducerProjectsFinalMessagesAndPerformance() {
        let reducer = CloudTurnReducerFactory.make()
        _ = reducer.onEvent(event: CloudTurnEventAssistantText(text: "导语"))
        _ = reducer.onEvent(event: CloudTurnEventOpenUiCard(program: "root = Card([])", fallbackSummary: "统计"))
        _ = reducer.onEvent(event: CloudTurnEventAssistantText(text: "尾随"))
        _ = reducer.onEvent(event: CloudTurnEventDone(
            promptTokens: 100, completionTokens: 50, elapsedMs: 2000, langVersion: 2))

        let projected = reducer.state.projectTurn(context: cloudContext(), includeTrailingText: true, hybridLocalSteps: nil)
        XCTAssertEqual(projected.presentation.parts.count, 3)
        XCTAssertEqual(projected.drafts.count, 1)
        XCTAssertEqual(projected.presentation.messageId, "agent_turn-cloud")
        XCTAssertEqual(projected.presentation.performance?.promptLen, 100)
        XCTAssertEqual(projected.presentation.performance?.decodeLen, 50)
        XCTAssertEqual(projected.presentation.performance?.decodeTimeMs, 2000)
        XCTAssertEqual(projected.presentation.performance?.decodeSpeed ?? 0, 25, accuracy: 0.001)
        XCTAssertEqual((projected.drafts[0].content as? ArtifactContentText)?.value, "root = Card([])")

        let empty = CloudTurnReducerFactory.make()
        _ = empty.onEvent(event: CloudTurnEventAssistantText(text: "回答"))
        _ = empty.onEvent(event: CloudTurnEventDone(
            promptTokens: 0, completionTokens: 0, elapsedMs: 1200, langVersion: nil))
        XCTAssertNil(empty.state.projectTurn(
            context: cloudContext(), includeTrailingText: true, hybridLocalSteps: nil).presentation.performance)
    }

    func testCloudStepsUseLocalizedLabelsWithoutLeakingToolErrors() {
        let reducer = CloudTurnReducerFactory.make()
        reducer.onEvent(event: CloudTurnEventStepStarted(stepId: 1, tool: "search_media"))
        reducer.onEvent(event: CloudTurnEventStepStarted(stepId: 2, tool: "run_gallery_script"))
        reducer.onEvent(event: CloudTurnEventStepStarted(stepId: 3, tool: "server_time"))
        reducer.onEvent(event: CloudTurnEventStepStarted(stepId: 4, tool: "unknown_future_tool"))
        XCTAssertEqual(reducer.state.steps.map(\.label), [
            L("cloud_agent_step_search_media"),
            L("cloud_agent_step_run_script"),
        ])

        let failed = CloudTurnReducerFactory.make()
        failed.onEvent(event: CloudTurnEventStepStarted(stepId: 11, tool: "search_media"))
        failed.onEvent(event: CloudTurnEventStepFinished(stepId: 11, ok: false))
        let step = failed.state.steps.first
        XCTAssertEqual(step?.status, .failed)
        XCTAssertEqual(step?.label, L("cloud_agent_step_search_media"))
        XCTAssertFalse(step?.label.contains("error:") ?? true, "步骤标签不得泄漏原始工具错误")
    }

    private func cloudContext() -> TurnContext {
        TurnContext(
            turnId: "turn-cloud", sessionId: "session-1", origin: .text,
            intent: .openQa, runtimeOwner: .cloud, traceId: nil, replyLanguage: .simplifiedChinese)
    }
}
