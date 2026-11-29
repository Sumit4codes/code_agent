package com.koda.dev.core.terminal.browser

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DomSnapshotScriptTest {

    @Test
    fun `snapshot and act scripts avoid trusted types unsafe HTML sinks`() {
        val snapshotJs = DomSnapshotScript.buildSnapshotJs(includeHtml = true)
        val actTypeJs = DomSnapshotScript.buildActJs("type", "e1", null, "hello", null)
        val settleJs = DomSnapshotScript.buildStartSettleObserverJs("tok-1")
        val combined = snapshotJs + "\n" + actTypeJs + "\n" + settleJs + "\n" + DomSnapshotScript.DOCUMENT_START_SPA_HOOK_JS

        assertFalse("Must not assign innerHTML", Regex("""\.innerHTML\s*=""").containsMatchIn(combined))
        assertFalse("Must not assign outerHTML", Regex("""\.outerHTML\s*=""").containsMatchIn(combined))
        assertFalse("Must not call insertAdjacentHTML", combined.contains("insertAdjacentHTML"))
        assertFalse("Must not use document.write", combined.contains("document.write"))
        assertFalse("Must not invoke eval()", Regex("""\beval\s*\(""").containsMatchIn(combined))
    }

    @Test
    fun `snapshot script pierces shadow dom and same-origin iframes with coordinates`() {
        val js = DomSnapshotScript.buildSnapshotJs(includeHtml = false)
        assertTrue(js.contains("shadowRoot"))
        assertTrue(js.contains("contentDocument"))
        assertTrue(js.contains("deepElementFromPoint"))
        assertTrue(js.contains("window.__kodaRefs"))
        assertTrue(js.contains("[contenteditable]"))
        assertTrue(js.contains("normX"))
        assertTrue(js.contains("normY"))
        assertTrue(js.contains("inViewport"))
        assertTrue(js.contains("disallowed_useragent"))
        assertTrue(js.contains("challenges.cloudflare.com"))
    }

    @Test
    fun `act script supports ProseMirror execCommand insertText and deep queries`() {
        val typeJs = DomSnapshotScript.buildActJs("type", "e3", null, "Prompt message", null)
        assertTrue(typeJs.contains("execCommand('insertText'"))
        assertTrue(typeJs.contains("beforeinput"))
        assertTrue(typeJs.contains("HTMLInputElement.prototype"))
        assertTrue(typeJs.contains("deepQuerySelector"))
        assertTrue(typeJs.contains("pointerdown"))
        assertTrue(typeJs.contains("findBestScrollContainer"))
    }

    @Test
    fun `spa hook and settle observer emit valid instrumentation`() {
        assertTrue(DomSnapshotScript.DOCUMENT_START_SPA_HOOK_JS.contains("history.pushState"))
        assertTrue(DomSnapshotScript.DOCUMENT_START_SPA_HOOK_JS.contains("kodaBrowserBridge"))
        val startJs = DomSnapshotScript.buildStartSettleObserverJs("abc", quietMs = 300, maxWaitMs = 3500)
        assertTrue(startJs.contains("MutationObserver"))
        assertTrue(startJs.contains("300"))
        assertTrue(startJs.contains("3500"))
        val pollJs = DomSnapshotScript.buildPollSettleJs("abc")
        assertTrue(pollJs.contains("__kodaSettleState"))
    }
}
