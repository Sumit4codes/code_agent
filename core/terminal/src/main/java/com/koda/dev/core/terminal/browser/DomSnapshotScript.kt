package com.koda.dev.core.terminal.browser

import kotlinx.serialization.json.JsonPrimitive

/**
 * Injected JavaScript snippets for shadow-piercing / iframe-aware DOM extraction,
 * framework-safe editing (React controlled inputs & ProseMirror contenteditable),
 * strict Trusted-Types safety (zero HTML string sinks), and MutationObserver DOM settling.
 */
object DomSnapshotScript {

    /**
     * Document-start script that observes SPA client-side route transitions (`pushState`,
     * `replaceState`, `popstate`) without mutating page semantics.
     */
    const val DOCUMENT_START_SPA_HOOK_JS: String = """
        (function() {
            if (window.__kodaSpaHooked) return;
            window.__kodaSpaHooked = true;
            const notify = function(kind) {
                try {
                    const payload = JSON.stringify({
                        type: 'koda_spa_nav',
                        kind: kind,
                        url: window.location ? window.location.href : '',
                        title: document ? (document.title || '') : ''
                    });
                    if (window.kodaBrowserBridge && typeof window.kodaBrowserBridge.postMessage === 'function') {
                        window.kodaBrowserBridge.postMessage(payload);
                    }
                } catch (_) {}
            };
            try {
                const origPush = history.pushState;
                history.pushState = function() {
                    const res = origPush.apply(this, arguments);
                    setTimeout(function() { notify('pushState'); }, 0);
                    return res;
                };
                const origReplace = history.replaceState;
                history.replaceState = function() {
                    const res = origReplace.apply(this, arguments);
                    setTimeout(function() { notify('replaceState'); }, 0);
                    return res;
                };
                window.addEventListener('popstate', function() {
                    setTimeout(function() { notify('popstate'); }, 0);
                }, true);
            } catch (_) {}
        })();
    """

    /**
     * Starts an in-page MutationObserver that flips `window.__kodaSettleState.done = true` once
     * no structural/visibility DOM mutations occur for [quietMs] or once [maxWaitMs] elapses.
     */
    fun buildStartSettleObserverJs(token: String, quietMs: Long = 300L, maxWaitMs: Long = 3500L): String {
        val tokenJson = JsonPrimitive(token).toString()
        return """
            (function() {
                try {
                    if (window.__kodaSettleCleanup) {
                        try { window.__kodaSettleCleanup(); } catch (_) {}
                    }
                    const state = { token: $tokenJson, done: false };
                    window.__kodaSettleState = state;
                    const start = Date.now();
                    let quietTimer = null;
                    let maxTimer = null;
                    let observer = null;
                    const finish = function() {
                        if (state.done) return;
                        state.done = true;
                        if (quietTimer) clearTimeout(quietTimer);
                        if (maxTimer) clearTimeout(maxTimer);
                        if (observer) try { observer.disconnect(); } catch (_) {}
                    };
                    window.__kodaSettleCleanup = finish;
                    const scheduleQuiet = function() {
                        if (quietTimer) clearTimeout(quietTimer);
                        if (Date.now() - start >= $maxWaitMs) {
                            finish();
                            return;
                        }
                        quietTimer = setTimeout(function() {
                            if (!document || document.readyState !== 'loading') {
                                finish();
                            } else {
                                scheduleQuiet();
                            }
                        }, $quietMs);
                    };
                    if (typeof MutationObserver === 'function' && (document.body || document.documentElement)) {
                        observer = new MutationObserver(function() {
                            scheduleQuiet();
                        });
                        observer.observe(document.body || document.documentElement, {
                            childList: true,
                            subtree: true,
                            attributes: true,
                            attributeFilter: ['class', 'style', 'hidden', 'disabled', 'aria-hidden', 'aria-expanded']
                        });
                    }
                    maxTimer = setTimeout(finish, $maxWaitMs);
                    scheduleQuiet();
                    return 'ok';
                } catch (_) {
                    return 'err';
                }
            })();
        """.trimIndent()
    }

    fun buildPollSettleJs(token: String): String {
        val tokenJson = JsonPrimitive(token).toString()
        return """
            (function() {
                const s = window.__kodaSettleState;
                if (!s || s.token !== $tokenJson) return 'done';
                return s.done ? 'done' : 'waiting';
            })();
        """.trimIndent()
    }

    fun buildSnapshotJs(includeHtml: Boolean, maxTextChars: Int = 14_000, maxRefs: Int = 100): String {
        val htmlExpr = if (includeHtml) {
            "(document.documentElement ? document.documentElement.outerHTML.slice(0, 12000) : '')"
        } else {
            "null"
        }
        return """
            (function() {
                try {
                    const selector = 'a[href], button, input, textarea, select, summary, video, [contenteditable], [role="button"], [role="link"], [role="checkbox"], [role="radio"], [role="switch"], [role="tab"], [role="menuitem"], [role="menuitemcheckbox"], [role="menuitemradio"], [role="option"], [role="combobox"], [role="listbox"], [role="searchbox"], [role="textbox"], [role="slider"], [tabindex]:not([tabindex="-1"])';
                    const vw = window.innerWidth || document.documentElement.clientWidth || 1080;
                    const vh = window.innerHeight || document.documentElement.clientHeight || 1920;

                    const isRelatedIncludingShadow = function(a, b) {
                        if (!a || !b) return false;
                        if (a === b || (a.contains && a.contains(b)) || (b.contains && b.contains(a))) return true;
                        let cur = b;
                        let hops = 0;
                        while (cur && hops++ < 20) {
                            if (cur === a || (a.contains && a.contains(cur))) return true;
                            const root = cur.getRootNode ? cur.getRootNode() : null;
                            if (root && root.host) {
                                cur = root.host;
                            } else {
                                cur = cur.parentElement;
                            }
                        }
                        cur = a;
                        hops = 0;
                        while (cur && hops++ < 20) {
                            if (cur === b || (b.contains && b.contains(cur))) return true;
                            const root = cur.getRootNode ? cur.getRootNode() : null;
                            if (root && root.host) {
                                cur = root.host;
                            } else {
                                cur = cur.parentElement;
                            }
                        }
                        return false;
                    };

                    const deepElementFromPoint = function(doc, x, y) {
                        try {
                            let hit = doc.elementFromPoint(x, y);
                            let guard = 0;
                            while (hit && hit.shadowRoot && guard++ < 12) {
                                const inner = hit.shadowRoot.elementFromPoint(x, y);
                                if (!inner || inner === hit) break;
                                hit = inner;
                            }
                            return hit;
                        } catch (_) {
                            return null;
                        }
                    };

                    const candidates = [];
                    const seen = new Set();

                    const inspectNode = function(el, ownerDoc) {
                        if (!el || el.nodeType !== 1 || seen.has(el)) return;
                        seen.add(el);

                        let isCandidate = false;
                        try {
                            if (el.isContentEditable) {
                                isCandidate = true;
                            } else if (el.matches && el.matches(selector)) {
                                if (el.getAttribute('contenteditable') !== 'false') {
                                    isCandidate = true;
                                }
                            }
                        } catch (_) {}

                        const win = ownerDoc.defaultView || window;
                        let style = null;
                        let rect = null;
                        if (!isCandidate) {
                            try {
                                style = win.getComputedStyle(el);
                                if (style && (style.cursor === 'pointer' || typeof el.onclick === 'function')) {
                                    rect = el.getBoundingClientRect();
                                    const txt = (el.innerText || el.getAttribute('aria-label') || '').trim();
                                    if (txt.length > 0 && txt.length <= 120 && (rect.width < vw * 0.95 || rect.height < vh * 0.5)) {
                                        isCandidate = true;
                                    }
                                }
                            } catch (_) {}
                        }

                        if (isCandidate) {
                            try {
                                if (!style) style = win.getComputedStyle(el);
                                if (!rect) rect = el.getBoundingClientRect();
                                if (
                                    style &&
                                    style.display !== 'none' &&
                                    style.visibility !== 'hidden' &&
                                    parseFloat(style.opacity || '1') > 0 &&
                                    rect.width >= 2 &&
                                    rect.height >= 2
                                ) {
                                    const inViewport = rect.bottom > 0 && rect.right > 0 && rect.top < vh && rect.left < vw;
                                    let occluded = false;
                                    const cx = Math.min(Math.max(rect.left + rect.width / 2, 1), Math.max(vw - 1, 1));
                                    const cy = Math.min(Math.max(rect.top + rect.height / 2, 1), Math.max(vh - 1, 1));
                                    if (inViewport && ownerDoc === document) {
                                        const hit = deepElementFromPoint(document, cx, cy);
                                        if (hit && !isRelatedIncludingShadow(el, hit)) {
                                            occluded = true;
                                        }
                                    }
                                    if (!occluded) {
                                        candidates.push({ el: el, rect: rect, inViewport: inViewport, cx: cx, cy: cy });
                                    }
                                }
                            } catch (_) {}
                        }

                        if (el.shadowRoot) {
                            walkContainer(el.shadowRoot, ownerDoc);
                        }
                        if (el.tagName === 'IFRAME') {
                            try {
                                const childDoc = el.contentDocument;
                                if (childDoc && childDoc.documentElement) {
                                    walkContainer(childDoc.documentElement, childDoc);
                                }
                            } catch (_) {}
                        }
                    };

                    const walkContainer = function(root, ownerDoc) {
                        if (!root || candidates.length >= 600) return;
                        const kids = root.children || [];
                        for (let i = 0; i < kids.length; i++) {
                            inspectNode(kids[i], ownerDoc);
                            if (candidates.length >= 600) break;
                            walkContainer(kids[i], ownerDoc);
                        }
                    };

                    if (document.documentElement) {
                        walkContainer(document.documentElement, document);
                    }

                    // Prioritize viewport-visible interactive nodes before offscreen nodes so headers/sidebars don't starve page actions
                    const inView = [];
                    const offView = [];
                    for (const c of candidates) {
                        if (c.inViewport) inView.push(c); else offView.push(c);
                    }
                    const ordered = inView.concat(offView);

                    const refMap = new Map();
                    window.__kodaRefs = refMap;

                    const elements = [];
                    let refIndex = 1;
                    for (const item of ordered) {
                        if (elements.length >= $maxRefs) break;
                        const el = item.el;
                        const rect = item.rect;
                        const ref = 'e' + (refIndex++);
                        refMap.set(ref, el);
                        try { el.setAttribute('data-koda-ref', ref); } catch (_) {}

                        const tag = (el.tagName || '').toLowerCase();
                        const role = (el.getAttribute('role') || (el.isContentEditable ? 'textbox' : '') || '').toLowerCase();
                        const type = (el.getAttribute('type') || '').toLowerCase();
                        const rawLabel = (
                            el.getAttribute('aria-label') ||
                            el.innerText ||
                            el.getAttribute('placeholder') ||
                            el.getAttribute('title') ||
                            el.getAttribute('name') ||
                            ''
                        ).replace(/\s+/g, ' ').trim();
                        let val = '';
                        if (typeof el.value === 'string') {
                            val = el.value;
                        } else if (el.isContentEditable) {
                            val = (el.innerText || el.textContent || '').replace(/\s+/g, ' ').trim();
                        }
                        const href = (tag === 'a' && el.href) ? el.href : '';
                        const normX = Math.max(0, Math.min(1000, Math.round((item.cx / Math.max(vw, 1)) * 1000)));
                        const normY = Math.max(0, Math.min(1000, Math.round((item.cy / Math.max(vh, 1)) * 1000)));
                        elements.push({
                            ref: ref,
                            tag: tag,
                            role: role,
                            type: type,
                            label: rawLabel.slice(0, 120),
                            value: val.slice(0, 120),
                            href: href.slice(0, 200),
                            disabled: !!(el.disabled || el.getAttribute('aria-disabled') === 'true'),
                            inViewport: item.inViewport,
                            normX: normX,
                            normY: normY
                        });
                    }

                    const bodyText = (document.body && document.body.innerText) ? document.body.innerText.replace(/\n{3,}/g, '\n\n').trim() : '';
                    const lowerText = bodyText.toLowerCase();
                    const hrefNow = (window.location.href || '').toLowerCase();
                    const titleLower = (document.title || '').toLowerCase();
                    let challengeReason = '';
                    if (hrefNow.includes('accounts.google.com') && (lowerText.includes('disallowed_useragent') || lowerText.includes("couldn't sign you in") || lowerText.includes('this browser or app may not be secure'))) {
                        challengeReason = 'Google Sign-In blocks embedded WebViews (disallowed_useragent). Open Web Preview or sign in using email/password or another browser.';
                    } else if (
                        titleLower.includes('just a moment') ||
                        !!document.querySelector('[name="cf-turnstile-response"], iframe[src*="challenges.cloudflare.com"]') ||
                        (lowerText.includes('verify you are human') && lowerText.includes('cloudflare'))
                    ) {
                        challengeReason = 'Anti-bot / Cloudflare verification challenge detected. Open Web Preview (Watch) so the user can complete verification manually.';
                    }

                    return JSON.stringify({
                        ok: true,
                        url: window.location.href || '',
                        title: document.title || '',
                        text: bodyText.slice(0, $maxTextChars),
                        elements: elements,
                        html: $htmlExpr,
                        challenge: challengeReason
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

                    const deepQuerySelector = function(root, sel) {
                        if (!root || !sel) return null;
                        try {
                            const direct = root.querySelector(sel);
                            if (direct) return direct;
                        } catch (_) {}
                        const all = root.querySelectorAll ? root.querySelectorAll('*') : [];
                        for (let i = 0; i < all.length; i++) {
                            const node = all[i];
                            if (node.shadowRoot) {
                                const found = deepQuerySelector(node.shadowRoot, sel);
                                if (found) return found;
                            }
                            if (node.tagName === 'IFRAME') {
                                try {
                                    if (node.contentDocument) {
                                        const found = deepQuerySelector(node.contentDocument, sel);
                                        if (found) return found;
                                    }
                                } catch (_) {}
                            }
                        }
                        return null;
                    };

                    const findBestScrollContainer = function() {
                        const docEl = document.scrollingElement || document.documentElement || document.body;
                        if (docEl && docEl.scrollHeight > (window.innerHeight || 700) + 40) {
                            return null; // Window itself scrolls cleanly
                        }
                        const all = document.querySelectorAll('*');
                        let best = null;
                        let bestSpan = 0;
                        for (let i = 0; i < all.length && i < 800; i++) {
                            const el = all[i];
                            if (el.clientHeight > 120 && el.scrollHeight > el.clientHeight + 40) {
                                const ov = window.getComputedStyle(el).overflowY;
                                if (ov === 'auto' || ov === 'scroll' || ov === 'overlay') {
                                    const span = el.scrollHeight - el.clientHeight;
                                    if (span > bestSpan) {
                                        bestSpan = span;
                                        best = el;
                                    }
                                }
                            }
                        }
                        return best;
                    };

                    if (action === 'scroll') {
                        const amount = Math.round((window.innerHeight || 700) * 0.75);
                        const container = findBestScrollContainer();
                        if (container) {
                            if (direction === 'top') container.scrollTo(0, 0);
                            else if (direction === 'bottom') container.scrollTo(0, container.scrollHeight || 0);
                            else if (direction === 'up') container.scrollBy(0, -amount);
                            else container.scrollBy(0, amount);
                        } else {
                            if (direction === 'top') window.scrollTo(0, 0);
                            else if (direction === 'bottom') window.scrollTo(0, (document.scrollingElement || document.body).scrollHeight || 0);
                            else if (direction === 'up') window.scrollBy(0, -amount);
                            else window.scrollBy(0, amount);
                        }
                        return JSON.stringify({ ok: true, summary: 'Scrolled ' + (direction || 'down'), url: window.location.href || '', title: document.title || '' });
                    }

                    let target = null;
                    if (ref) {
                        if (window.__kodaRefs && typeof window.__kodaRefs.get === 'function') {
                            target = window.__kodaRefs.get(ref);
                            if (target && !target.isConnected) target = null;
                        }
                        if (!target) {
                            target = deepQuerySelector(document, '[data-koda-ref="' + ref.replace(/"/g, '\\"') + '"]');
                        }
                    } else if (selector) {
                        target = deepQuerySelector(document, selector);
                    }
                    if (!target) {
                        return JSON.stringify({ ok: false, error: 'Element not found for ' + (ref ? ('ref=' + ref) : ('selector=' + selector)) + '. Run browser_snapshot to refresh element refs.' });
                    }

                    target.scrollIntoView({ behavior: 'instant', block: 'center', inline: 'center' });

                    const computeNormCenter = function(el) {
                        const r = el.getBoundingClientRect();
                        const vw = Math.max(window.innerWidth || 1080, 1);
                        const vh = Math.max(window.innerHeight || 1920, 1);
                        return {
                            x: Math.max(1, Math.min(999, Math.round(((r.left + r.width / 2) / vw) * 1000))),
                            y: Math.max(1, Math.min(999, Math.round(((r.top + r.height / 2) / vh) * 1000)))
                        };
                    };

                    if (action === 'focus') {
                        target.focus && target.focus();
                        return JSON.stringify({ ok: true, summary: 'Focused ' + (ref || selector), url: window.location.href || '', title: document.title || '' });
                    }

                    if (action === 'click') {
                        target.focus && target.focus();
                        const rect = target.getBoundingClientRect();
                        const cx = rect.left + rect.width / 2;
                        const cy = rect.top + rect.height / 2;
                        try {
                            if (typeof PointerEvent === 'function') {
                                target.dispatchEvent(new PointerEvent('pointerdown', { bubbles: true, cancelable: true, clientX: cx, clientY: cy, pointerId: 1, isPrimary: true }));
                            }
                            target.dispatchEvent(new MouseEvent('mousedown', { bubbles: true, cancelable: true, clientX: cx, clientY: cy }));
                            if (typeof PointerEvent === 'function') {
                                target.dispatchEvent(new PointerEvent('pointerup', { bubbles: true, cancelable: true, clientX: cx, clientY: cy, pointerId: 1, isPrimary: true }));
                            }
                            target.dispatchEvent(new MouseEvent('mouseup', { bubbles: true, cancelable: true, clientX: cx, clientY: cy }));
                        } catch (_) {}
                        target.click();
                        const pt = computeNormCenter(target);
                        return JSON.stringify({ ok: true, summary: 'Clicked ' + (ref || selector), normX: pt.x, normY: pt.y, url: window.location.href || '', title: document.title || '' });
                    }

                    if (action === 'clear' || action === 'type') {
                        const valStr = action === 'clear' ? '' : (text !== null ? text : '');
                        target.focus && target.focus();
                        const tag = (target.tagName || '').toLowerCase();
                        if (tag === 'input' || tag === 'textarea') {
                            const proto = tag === 'textarea' ? window.HTMLTextAreaElement.prototype : window.HTMLInputElement.prototype;
                            const setter = Object.getOwnPropertyDescriptor(proto, 'value')?.set;
                            if (setter) setter.call(target, valStr);
                            else target.value = valStr;
                            try {
                                target.dispatchEvent(new InputEvent('input', { bubbles: true, cancelable: false, inputType: action === 'clear' ? 'deleteContentBackward' : 'insertText', data: valStr }));
                            } catch (_) {
                                target.dispatchEvent(new Event('input', { bubbles: true }));
                            }
                            target.dispatchEvent(new Event('change', { bubbles: true }));
                        } else if (target.isContentEditable) {
                            const win = (target.ownerDocument && target.ownerDocument.defaultView) || window;
                            const doc = target.ownerDocument || document;
                            try {
                                const sel = win.getSelection();
                                const range = doc.createRange();
                                range.selectNodeContents(target);
                                sel.removeAllRanges();
                                sel.addRange(range);
                                target.dispatchEvent(new InputEvent('beforeinput', {
                                    bubbles: true,
                                    cancelable: true,
                                    inputType: action === 'clear' ? 'deleteContentBackward' : 'insertText',
                                    data: valStr
                                }));
                            } catch (_) {}
                            let inserted = false;
                            if (typeof doc.execCommand === 'function') {
                                try {
                                    if (action === 'clear') {
                                        inserted = doc.execCommand('delete', false);
                                    } else {
                                        inserted = doc.execCommand('insertText', false, valStr);
                                    }
                                } catch (_) {}
                            }
                            const currentTxt = (target.innerText || target.textContent || '').trim();
                            if (!inserted || (action === 'type' && valStr.trim().length > 0 && currentTxt.length === 0)) {
                                target.textContent = valStr;
                            }
                            try {
                                target.dispatchEvent(new InputEvent('input', {
                                    bubbles: true,
                                    cancelable: false,
                                    inputType: action === 'clear' ? 'deleteContentBackward' : 'insertText',
                                    data: valStr
                                }));
                            } catch (_) {
                                target.dispatchEvent(new Event('input', { bubbles: true }));
                            }
                        } else {
                            return JSON.stringify({ ok: false, error: 'Target element <' + tag + '> is not text-editable.' });
                        }
                        const pt = computeNormCenter(target);
                        const verb = action === 'clear' ? 'Cleared ' : 'Typed into ';
                        return JSON.stringify({ ok: true, summary: verb + (ref || selector), normX: pt.x, normY: pt.y, url: window.location.href || '', title: document.title || '' });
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
                        target.dispatchEvent(new Event('input', { bubbles: true }));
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
