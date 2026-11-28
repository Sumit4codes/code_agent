package com.koda.dev.core.terminal.browser

import kotlinx.serialization.json.JsonPrimitive

/**
 * Injected JavaScript snippets for extracting structured DOM snapshots with stable
 * `data-koda-ref` handles and dispatching React/Vue-safe DOM interactions.
 */
object DomSnapshotScript {

    fun buildSnapshotJs(includeHtml: Boolean, maxTextChars: Int = 12_000, maxRefs: Int = 80): String {
        val htmlExpr = if (includeHtml) {
            "(document.documentElement ? document.documentElement.outerHTML.slice(0, 12000) : '')"
        } else {
            "null"
        }
        return """
            (function() {
                try {
                    const selector = 'a, button, input, textarea, select, [role="button"], [role="link"], [role="checkbox"], [role="tab"], [contenteditable="true"]';
                    const nodes = Array.from(document.querySelectorAll(selector));
                    const elements = [];
                    let refIndex = 1;
                    for (const el of nodes) {
                        if (elements.length >= $maxRefs) break;
                        const rect = el.getBoundingClientRect();
                        const style = window.getComputedStyle(el);
                        if (style.display === 'none' || style.visibility === 'hidden' || (rect.width === 0 && rect.height === 0)) {
                            continue;
                        }
                        const ref = 'e' + (refIndex++);
                        el.setAttribute('data-koda-ref', ref);
                        const tag = (el.tagName || '').toLowerCase();
                        const type = (el.getAttribute('type') || '').toLowerCase();
                        const rawLabel = (el.innerText || el.getAttribute('aria-label') || el.getAttribute('placeholder') || el.getAttribute('title') || el.getAttribute('name') || '').replace(/\s+/g, ' ').trim();
                        const val = (typeof el.value === 'string') ? el.value : '';
                        const href = (tag === 'a' && el.href) ? el.href : '';
                        elements.push({
                            ref: ref,
                            tag: tag,
                            type: type,
                            label: rawLabel.slice(0, 120),
                            value: val.slice(0, 120),
                            href: href.slice(0, 200),
                            disabled: !!el.disabled
                        });
                    }
                    const bodyText = (document.body && document.body.innerText) ? document.body.innerText.replace(/\n{3,}/g, '\n\n').trim() : '';
                    return JSON.stringify({
                        ok: true,
                        url: window.location.href || '',
                        title: document.title || '',
                        text: bodyText.slice(0, $maxTextChars),
                        elements: elements,
                        html: $htmlExpr
                    });
                } catch (err) {
                    return JSON.stringify({ ok: false, error: String(err && err.message ? err.message : err) });
                }
            })();
        """.trimIndent()
    }

    fun buildActJs(
        action: String,
        ref: String?,
        selector: String?,
        text: String?,
        direction: String?
    ): String {
        val actionJson = JsonPrimitive(action.lowercase().trim()).toString()
        val refJson = if (ref.isNullOrBlank()) "null" else JsonPrimitive(ref.trim()).toString()
        val selJson = if (selector.isNullOrBlank()) "null" else JsonPrimitive(selector.trim()).toString()
        val textJson = if (text == null) "null" else JsonPrimitive(text).toString()
        val dirJson = if (direction.isNullOrBlank()) "null" else JsonPrimitive(direction.lowercase().trim()).toString()

        return """
            (function() {
                try {
                    const action = $actionJson;
                    const ref = $refJson;
                    const selector = $selJson;
                    const text = $textJson;
                    const direction = $dirJson;

                    if (action === 'scroll') {
                        const amount = Math.round((window.innerHeight || 700) * 0.75);
                        if (direction === 'top') window.scrollTo(0, 0);
                        else if (direction === 'bottom') window.scrollTo(0, document.body.scrollHeight || 0);
                        else if (direction === 'up') window.scrollBy(0, -amount);
                        else window.scrollBy(0, amount);
                        return JSON.stringify({ ok: true, summary: 'Scrolled ' + (direction || 'down'), url: window.location.href || '', title: document.title || '' });
                    }

                    let target = null;
                    if (ref) {
                        target = document.querySelector('[data-koda-ref="' + ref.replace(/"/g, '\\"') + '"]');
                    } else if (selector) {
                        target = document.querySelector(selector);
                    }
                    if (!target) {
                        return JSON.stringify({ ok: false, error: 'Element not found for ' + (ref ? ('ref=' + ref) : ('selector=' + selector)) + '. Run browser_snapshot to refresh element refs.' });
                    }

                    target.scrollIntoView({ behavior: 'instant', block: 'center', inline: 'center' });

                    if (action === 'click') {
                        target.focus && target.focus();
                        target.click();
                        return JSON.stringify({ ok: true, summary: 'Clicked ' + (ref || selector), url: window.location.href || '', title: document.title || '' });
                    }

                    if (action === 'type') {
                        const valStr = text !== null ? text : '';
                        target.focus && target.focus();
                        const tag = (target.tagName || '').toLowerCase();
                        if (tag === 'input' || tag === 'textarea') {
                            const proto = tag === 'textarea' ? window.HTMLTextAreaElement.prototype : window.HTMLInputElement.prototype;
                            const setter = Object.getOwnPropertyDescriptor(proto, 'value')?.set;
                            if (setter) setter.call(target, valStr);
                            else target.value = valStr;
                            target.dispatchEvent(new Event('input', { bubbles: true }));
                            target.dispatchEvent(new Event('change', { bubbles: true }));
                        } else if (target.isContentEditable) {
                            target.textContent = valStr;
                            target.dispatchEvent(new Event('input', { bubbles: true }));
                        } else {
                            return JSON.stringify({ ok: false, error: 'Target element <' + tag + '> is not text-editable.' });
                        }
                        return JSON.stringify({ ok: true, summary: 'Typed into ' + (ref || selector), url: window.location.href || '', title: document.title || '' });
                    }

                    if (action === 'select') {
                        const valStr = text !== null ? text : '';
                        const tag = (target.tagName || '').toLowerCase();
                        if (tag !== 'select') {
                            return JSON.stringify({ ok: false, error: 'Target element <' + tag + '> is not a <select> dropdown.' });
                        }
                        let matched = false;
                        for (const opt of target.options) {
                            if (opt.value === valStr || (opt.text || '').trim() === valStr) {
                                target.value = opt.value;
                                matched = true;
                                break;
                            }
                        }
                        if (!matched) target.value = valStr;
                        target.dispatchEvent(new Event('change', { bubbles: true }));
                        return JSON.stringify({ ok: true, summary: 'Selected "' + valStr + '" on ' + (ref || selector), url: window.location.href || '', title: document.title || '' });
                    }

                    return JSON.stringify({ ok: false, error: 'Unsupported browser_act action: ' + action });
                } catch (err) {
                    return JSON.stringify({ ok: false, error: String(err && err.message ? err.message : err) });
                }
            })();
        """.trimIndent()
    }
}
