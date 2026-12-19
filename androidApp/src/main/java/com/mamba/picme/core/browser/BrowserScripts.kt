package com.mamba.picme.core.browser

import org.json.JSONTokener
import org.json.JSONObject

/**
 * 内置浏览器动作使用的固定 JS 片段与坐标工具（纯 Kotlin，JVM 可测）。
 *
 * 安全边界：引擎不执行调用方给的任意 JS——所有求值片段都在这里拼装，用户文本/选择器只经
 * [quote]（JSON 字符串字面量）注入，参数只允许标量。
 */
internal object BrowserScripts {
    const val ELEMENT_SELECTOR = "a, button, input, select, textarea, [role=\"button\"]"
    const val ELEMENT_ATTR = "data-polang-el"
    const val TEXT_CANDIDATE_SELECTOR = "a, button, [role=\"button\"], label, span, div, li, option, summary"

    /** takeover 特殊键白名单（其余键名拒绝，防注入）。 */
    val KEY_WHITELIST = setOf("Enter", "Tab", "Escape")

    /** JSON 字符串字面量（含引号），用户文本唯一注入面。 */
    fun quote(value: String): String = JSONObject.quote(value)

    /** 正文（截断）+ 可交互元素清单：清理旧标记后给前 [maxElements] 个元素打 `data-polang-el=i`。 */
    fun extractJs(maxElements: Int, maxChars: Int): String = """
(function() {
  var sel = ${quote(ELEMENT_SELECTOR)};
  var attr = ${quote(ELEMENT_ATTR)};
  var old = document.querySelectorAll('[' + attr + ']');
  for (var i = 0; i < old.length; i++) old[i].removeAttribute(attr);
  var nodes = document.querySelectorAll(sel);
  var out = [];
  var n = Math.min(nodes.length, $maxElements);
  for (var j = 0; j < n; j++) {
    var el = nodes[j];
    el.setAttribute(attr, String(j));
    var text = (el.innerText || el.value || el.getAttribute('placeholder') || el.getAttribute('aria-label') || '').trim().slice(0, 80);
    var item = { index: j, tag: el.tagName.toLowerCase(), text: text };
    var href = el.getAttribute('href'); if (href) item.href = href;
    var type = el.getAttribute('type'); if (type) item.type = type;
    out.push(item);
  }
  var body = document.body ? (document.body.innerText || '') : '';
  return JSON.stringify({ text: body.slice(0, $maxChars), elements: out });
})()
""".trimIndent()

    private fun findElementBody(index: Int?, text: String?, selector: String?): String = when {
        index != null -> "var el = document.querySelector('[$ELEMENT_ATTR=\"$index\"]');"
        !text.isNullOrEmpty() -> """
var nodes = document.querySelectorAll(${quote(TEXT_CANDIDATE_SELECTOR)});
var el = null;
for (var i = 0; i < nodes.length; i++) {
  var n = nodes[i];
  if (n.offsetParent === null) continue;
  var t = (n.innerText || '').trim();
  if (t && t.indexOf(${quote(text)}) !== -1) { el = n; break; }
}
""".trimIndent()
        !selector.isNullOrEmpty() -> "var el = document.querySelector(${quote(selector)});"
        else -> "throw new Error('missing_target');"
    }

    /** 滚动目标进视口并返回其中心（CSS 像素）与是否落在链接上；无布局盒返回 null。 */
    fun locateJs(index: Int?, text: String?, selector: String?): String = """
(function() {
  ${findElementBody(index, text, selector)}
  if (!el) return null;
  el.scrollIntoView({ block: 'center', inline: 'center' });
  var r = el.getBoundingClientRect();
  if (!r || r.width === 0 || r.height === 0) return null;
  var a = el.closest ? el.closest('a[href]') : null;
  return JSON.stringify({ x: r.left + r.width / 2, y: r.top + r.height / 2, isLink: !!a });
})()
""".trimIndent()

    /** 隐藏控件兜底：直接派发 DOM click。 */
    fun jsClickJs(index: Int?, text: String?, selector: String?): String = """
(function() {
  ${findElementBody(index, text, selector)}
  if (!el) return false;
  el.click();
  return true;
})()
""".trimIndent()

    /** 聚焦并清空可编辑元素（input 全选；contenteditable 选中全部子节点），随后 execCommand('delete')。 */
    fun focusClearJs(index: Int?, text: String?, selector: String?): String = """
(function() {
  ${findElementBody(index, text, selector)}
  if (!el) return false;
  el.focus();
  if (typeof el.select === 'function' && typeof el.value === 'string') { el.select(); }
  else if (window.getSelection && document.createRange) {
    var range = document.createRange(); range.selectNodeContents(el);
    var s = window.getSelection(); s.removeAllRanges(); s.addRange(range);
  }
  try { document.execCommand('delete'); } catch (e) {}
  return true;
})()
""".trimIndent()

    /** 向当前聚焦的可编辑元素插入文本（触发 input/change 事件）。 */
    fun insertTextJs(text: String): String = "document.execCommand('insertText', false, ${quote(text)})"

    /** 页面滚动（像素增量，CSS 像素）。 */
    fun scrollByJs(dx: Double, dy: Double): String = "window.scrollBy($dx, $dy)"

    const val VIEWPORT_JS = "JSON.stringify({url: location.href, title: document.title, w: innerWidth, h: innerHeight})"
    const val READY_STATE_JS = "document.readyState"

    /**
     * 帧像素 → CSS 像素。直播卡帧按 [frameW] 宽输出，页面视口为 [cssW] CSS 像素；
     * 布局固定 1280×720 时二者相等（恒等映射），位图缩放时按比例换算。
     */
    fun frameToCss(x: Double, y: Double, cssW: Int, frameW: Int): Pair<Double, Double> {
        if (frameW > 0 && cssW > 0 && frameW != cssW) {
            val scale = cssW.toDouble() / frameW
            return x * scale to y * scale
        }
        return x to y
    }

    /**
     * `evaluateJavascript` 回调值解包：回调给的是 JSON 编码字面量——字符串结果为 JSON 字符串字面量
     * （`"{\"x\":1}"`），`null` 为 "null"，布尔为 "true"/"false"。用 JSONTokener 还原为 String/Boolean/Number。
     */
    fun unwrapEvaluate(raw: String?): Any? {
        if (raw == null || raw == "null") return null
        return JSONTokener(raw).nextValue()
    }
}
