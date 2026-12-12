// Shared by the bundled templates and all external themes. Source text stays in the database.
(() => {
    'use strict';
    const root = document.documentElement;
    if (root.dataset.novelTheme) return;
    root.dataset.novelTheme = document.currentScript.dataset.theme;
    const languages = {'zh-cn': '简体', 'zh-tw': '繁體', en: 'English'};
    const prefix = /^\/(en|zh-tw|zh-cn)(?=\/|$)/;
    const page = /^\/(?:index|(?:[\w-]+\/){0,2}[\w-]+\.html)?$/;
    const path = location.pathname.replace(prefix, '') || '/';
    if (!page.test(path)) return;
    const publicPage = /^\/(?:index(?:\.html)?|(?:book|about)\/[\w/-]+\.html)?$/;
    const key = 'novel.language';
    let lang = location.pathname.match(prefix)?.[1];
    try {
        lang = lang || localStorage.getItem(key);
        if (!Object.hasOwn(languages, lang)) lang = 'zh-cn';
        localStorage.setItem(key, lang);
    } catch (_) { lang = lang || 'zh-cn'; }
    const locale = {'zh-cn': 'zh-CN', 'zh-tw': 'zh-TW', en: 'en'};
    root.lang = locale[lang];
    const localPath = (code, url) => (code === 'zh-cn' ? '' : '/' + code) + url;
    // Older next/previous buttons navigate with location.href. Restore the selected URL without reloading.
    if (publicPage.test(path) && !prefix.test(location.pathname) && lang !== 'zh-cn') {
        history.replaceState(history.state, '', localPath(lang, path) + location.search + location.hash);
    }

    const reader = document.querySelector('#showReading, .Readpage, #chaptercontent');
    if (reader) root.classList.add('novel-reader');
    // Keep the source pronunciation for Mandarin before converting the displayed text.
    if (lang === 'zh-tw' && !document.getElementById('showBooking')) {
        const chapter = document.querySelector('#showReading,#chaptercontent');
        if (chapter) chapter.novelSourceText = chapter.innerText;
    }
    const tools = document.createElement('span');
    tools.id = 'novel-tools';
    tools.setAttribute('translate', 'no');
    const nav = document.createElement('label');
    nav.id = 'novel-language';
    nav.setAttribute('translate', 'no');
    const select = document.createElement('select');
    select.setAttribute('aria-label', lang === 'en' ? 'Language' : lang === 'zh-tw' ? '語言' : '语言');
    select.setAttribute('lay-ignore', '');
    for (const [code, label] of Object.entries(languages)) {
        const option = new Option(label, code, code === lang, code === lang);
        option.lang = locale[code];
        select.add(option);
    }
    const refreshTranslation = history.state?.novelRetranslate === true;
    if (refreshTranslation) {
        const {novelRetranslate, ...rest} = history.state;
        history.replaceState(rest, '');
    }
    if (lang === 'en' && publicPage.test(path)) {
        select.add(new Option('Retranslate', 'retranslate'));
    }
    select.title = '简体 / 繁體 / English · English uses Microsoft or on-device translation';
    select.addEventListener('change', () => {
        const code = select.value;
        if (code === 'retranslate') {
            select.value = lang;
            history.replaceState({...history.state, novelRetranslate: true}, '');
            location.reload();
            return;
        }
        try { localStorage.setItem(key, code); } catch (_) {}
        location.assign((publicPage.test(path) ? localPath(code, path) : path) + location.search + location.hash);
    });
    window.addEventListener('pageshow', e => {
        select.value = lang;
        if (e.persisted) {
            try { localStorage.setItem(key, lang); } catch (_) {}
        }
    });
    nav.append(select);
    tools.append(nav);
    const status = document.createElement('span');
    status.id = 'novel-translation-status';
    status.setAttribute('role', 'status');
    Object.assign(status.style, {width: 'max-content', maxWidth: 'calc(100vw - 48px)', whiteSpace: 'normal'});
    status.setAttribute('translate', 'no');
    document.body.append(status);
    // Use the current theme's existing row; never add a second navigation strip.
    const mobileHeader = document.querySelector('.layui-header.header-doc');
    const crumb = document.querySelector('.readWrap .bookNav');
    const desktopHeader = document.querySelector('.topMain .box_center, .header > .inner');
    const mobileUser = document.querySelector('body > div > .user_link');
    const search = document.querySelector('input#title.layui-input')?.closest('.layui-row');
    const titleRow = document.querySelector('.header .mainNav .box_center');
    if (mobileHeader) {
        mobileHeader.classList.add('novel-reader-header');
        mobileHeader.append(tools);
    } else if (crumb) {
        crumb.prepend(tools);
    } else if (desktopHeader) {
        desktopHeader.classList.add('novel-desktop-header');
        const actions = desktopHeader.querySelector(':scope > .bookShelf, :scope > .other');
        desktopHeader.insertBefore(tools, actions);
    } else if (mobileUser) {
        mobileUser.parentElement.classList.add('novel-home-header');
        mobileUser.before(tools);
    } else if (search) {
        search.classList.add('novel-search-row');
        search.append(tools);
    } else if (titleRow) {
        titleRow.classList.add('novel-title-row');
        titleRow.append(tools);
    } else {
        tools.classList.add('novel-corner');
        document.body.append(tools);
    }
    function route(a) {
        if (lang === 'zh-cn' || !a.matches('a[href]') || a.closest('#novel-language,[download]')) return;
        const chapter = a.getAttribute('href').match(/^javascript:enter(?:Next|Pre)IndexPage\('(\d+)',\s*'(\d+)'\);?$/);
        if (chapter) {
            const [,book,id] = chapter;
            const target = id === '0' ? '/book/indexList-' + book + '.html' : '/book/' + book + '/' + id + '.html';
            a.setAttribute('href', localPath(lang,target));
            return;
        }
        if (!a.getAttribute('href').startsWith('/')) return;
        if (a.origin === location.origin && publicPage.test(a.pathname) && !prefix.test(a.pathname)) {
            a.setAttribute('href', localPath(lang, a.pathname) + a.search + a.hash);
        }
    }
    if (lang === 'zh-cn') return;

    // Translate controls locally. Never translate a form value or forward private account pages.
    const labels = {
        '首页':'Home','网站首页':'Home','书库':'Library','全部作品':'Library','排行':'Charts','排行榜':'Rankings',
        '我的书架':'My shelf','书架':'Shelf','最近阅读':'Recent','阅读记录':'History','评论':'Reviews','登录':'Sign in','注册':'Sign up',
        '退出':'Sign out','充值':'Top up','作家专区':'Authors','搜索':'Search','分类':'Genres','手机版':'Mobile',
        '书名、作者、关键字':'Title, author or keyword','请输入书名·作者':'Title or author','最新更新':'Latest updates',
        '上一章':'Previous','下一章':'Next','目录':'Contents','书页':'Book','设置':'Settings','加入书架':'Add to shelf',
        '加书架':'Save','已收藏':'Saved','返回书页':'Book details','返回顶部':'Top','阅读设置':'Reading settings',
        '关灯':'Night','开灯':'Day','护眼':'Eye care','字体：':'Size','大':'L','中':'M','小':'S','夜间':'Night',
        '确定':'OK','取消':'Cancel','关闭':'Close','保存':'Save','个人中心':'Account','阅读历史':'History','我的收藏':'Favorites','退出登录':'Sign out',
        '登录密码':'Password','确认密码':'Confirm password','验证码':'Verification code','忘记密码':'Forgot password',
        '立即登录':'Sign in','立即注册':'Register','手机号码':'Phone','邮箱':'Email','昵称':'Nickname','反馈留言':'Feedback','开始阅读':'Read',
        '免费阅读':'Read free','继续阅读':'Continue','购买':'Buy','用户名':'Username','密码':'Password',
        '上一页':'Previous','下一页':'Next','下一页 >':'Next >','上一页 <':'< Previous','正文':'Text',
        '本章节正在手打中，请稍后再来阅读。':'This chapter is not yet available. Please check back later.'
    };
    const privateArea = 'form,#headerUserInfo,#headerUserHistory,.user_link,.book_record,.layui-layer,' +
        '[class*="comment" i],[id*="comment" i],.screen_toolbar,.screen_bullet,[class*="user" i],#showBooking';
    const skip = 'script,style,svg,textarea,code,pre,noscript,iframe,[contenteditable],[translate="no"],.notranslate';
    const chinese = /[\u3400-\u9fff]/;
    const queue = new Map();
    let converter;
    let busy = false;
    let failed = false;

    function load(file) {
        return new Promise((resolve,reject) => {
            const script = document.createElement('script');
            script.onload = resolve;
            script.onerror = reject;
            script.src = '/novel-ui/vendor/' + file;
            document.head.append(script);
        });
    }

    function reportFailure() {
        failed = true;
        status.textContent = lang === 'en' ? 'Translation unavailable · ' : '轉換失敗 · ';
        if (offerDownload) {
            const local = document.createElement('button');
            local.type = 'button';
            local.textContent = 'Use browser translation (may download a language pack)';
            local.onclick = enableLocalTranslation;
            status.append(local, ' · ');
        }
        const retry = document.createElement('button');
        retry.type = 'button';
        retry.textContent = lang === 'en' ? 'Retry' : '重試';
        retry.onclick = () => {
            offerDownload = false;
            if (!queue.size) return location.reload();
            failed = false;
            flush();
        };
        status.append(retry);
    }

    function request(texts) {
        return new Promise((resolve, reject) => {
            const timeout = setTimeout(reject, 20000);
            window.translate.request.translateText({from:'chinese_simplified', to:'english', texts}, data => {
                clearTimeout(timeout);
                if (data?.result === 1 && data.text?.length === texts.length && data.text.every(t => typeof t === 'string' && t.trim())) {
                    resolve(data.text);
                } else reject();
            }, () => { clearTimeout(timeout); reject(); });
        });
    }

    // Only public text that passed the privacy checks in translateText reaches this cache.
    const storeName = 'edge-cn-en-v1';
    const maxAge = 30 * 86400000;
    let database;
    function openCache() {
        return new Promise(resolve => {
            const req = indexedDB.open('novel.translations', 1);
            req.onupgradeneeded = () => {
                req.result.createObjectStore(storeName).createIndex('saved', 'saved');
            };
            req.onsuccess = () => {
                const db = req.result;
                db.onversionchange = () => db.close();
                resolve(db);
            };
            req.onerror = req.onblocked = () => resolve(null);
        });
    }

    // Storage may be blocked, full or slow. Never make it a prerequisite for reading.
    async function cachedTexts(texts) {
        const hits = new Map();
        try {
            database ??= openCache();
            const db = await database;
            if (!db) return hits;
            const store = db.transaction(storeName, refreshTranslation ? 'readwrite' : 'readonly').objectStore(storeName);
            // Scope repeated phrases to this page. Old unversioned text keys are never reused.
            const sources = ['edge', 'browser'];
            if (refreshTranslation) {
                for (const text of texts) {
                    for (const source of sources) store.delete([path, source, text]);
                }
                return hits;
            }
            const now = Date.now();
            await Promise.all(texts.flatMap(text => sources.map(source => new Promise(resolve => {
                const req = store.get([path, source, text]);
                req.onsuccess = () => {
                    const row = req.result;
                    const ttl = source === 'edge' ? maxAge : 86400000;
                    if (!hits.has(text) && row?.saved > now - ttl && typeof row.value === 'string' && row.value.trim()) {
                        hits.set(text, row.value);
                    }
                    resolve();
                };
                req.onerror = () => resolve();
            }))));
        } catch (_) { /* Private browsing or storage disabled. */ }
        return hits;
    }

    async function saveTexts(texts, results, source) {
        try {
            const db = await database;
            if (!db) return;
            const store = db.transaction(storeName, 'readwrite').objectStore(storeName);
            const saved = Date.now();
            texts.forEach((text, i) => {
                if (text !== results[i]) store.put({saved, value: results[i]}, [path, source, text]);
            });
            const count = store.count();
            count.onsuccess = () => {
                let excess = count.result - 10000;
                if (excess <= 0) return;
                const oldest = store.index('saved').openCursor();
                oldest.onsuccess = () => {
                    const cursor = oldest.result;
                    if (!cursor) return;
                    cursor.delete();
                    if (--excess > 0) cursor.continue();
                };
            };
        } catch (_) { /* Keep displaying the translated text even if saving fails. */ }
    }

    const pause = ms => new Promise(resolve => setTimeout(resolve, ms));
    async function requestWithRetry(texts) {
        for (let attempt = 0; ; attempt++) {
            try {
                return await request(texts);
            } catch (error) {
                if (attempt >= 2 || !navigator.onLine) throw error;
                status.textContent = 'Retrying translation (' + (attempt + 1) + '/2)…';
                await pause(1000 * 2 ** attempt + Math.random() * 400);
            }
        }
    }

    const languagePair = {sourceLanguage: 'zh', targetLanguage: 'en'};
    let localTranslator;
    let offerDownload = false;

    async function enableLocalTranslation() {
        // Call create directly in the click handler to preserve user activation.
        offerDownload = false;
        status.textContent = 'Preparing browser translation…';
        try {
            localTranslator = await window.Translator.create(languagePair);
            failed = false;
            flush();
        } catch (_) {
            reportFailure();
        }
    }

    async function translateBatch(texts) {
        if (!localTranslator) {
            try {
                return await requestWithRetry(texts);
            } catch (error) {
                if (!window.Translator?.availability) throw error;
                const state = await window.Translator.availability(languagePair);
                if (state !== 'available') {
                    offerDownload = state === 'downloadable' || state === 'downloading';
                    throw error;
                }
                localTranslator = await window.Translator.create(languagePair);
            }
        }

        // Once switched, keep using the same translator for the rest of the page.
        status.textContent = 'Translating on this device…';
        const results = [];
        try {
            for (const text of texts) {
                const value = await localTranslator.translate(text);
                if (typeof value !== 'string' || !value.trim()) throw new Error('Empty translation');
                results.push(value);
            }
            return results;
        } catch (error) {
            localTranslator.destroy?.();
            localTranslator = null;
            throw error;
        }
    }

    function complete(text, value) {
        const callbacks = queue.get(text);
        queue.delete(text);
        for (const callback of callbacks) callback(value);
    }

    // Apply all cached paragraphs first, even when an earlier paragraph needs the network.
    async function flush() {
        if (busy || failed || !queue.size) return;
        busy = true;
        status.textContent = 'Translating…';
        try {
            while (queue.size) {
                const pending = Array.from(queue.keys());
                const hits = await Promise.race([cachedTexts(pending), pause(1000)]);
                const missing = [];
                for (const text of pending) {
                    if (hits?.has(text)) complete(text, hits.get(text));
                    else missing.push(text);
                }
                for (let i = 0; i < missing.length;) {
                    const texts = [];
                    let length = 0;
                    while (i < missing.length && texts.length < 24 && length + missing[i].length <= 1600) {
                        length += missing[i].length;
                        texts.push(missing[i++]);
                    }
                    status.textContent = 'Translating…';
                    const results = await translateBatch(texts);
                    saveTexts(texts, results, localTranslator ? 'browser' : 'edge');
                    texts.forEach((text, j) => complete(text, results[j]));
                }
            }
            status.textContent = '';
        } catch (_) {
            reportFailure();
        } finally { busy = false; }
    }

    function translateText(node, attr) {
        const el = attr ? node : node.parentElement;
        if (!el || el.closest(skip)) return;
        const read = () => attr ? el.getAttribute(attr) : node.data;
        const original = read();
        if (!original || !chinese.test(original)) return;
        const text = original.trim();
        const apply = result => {
            if (!node.isConnected || read() !== original || result === text) return;
            const value = original.replace(text, () => result);
            if (attr) el.setAttribute(attr, value);
            else node.data = value;
        };
        if (converter) return apply(converter(text));
        if (!el.closest('#chaptercontent,#showReading') && Object.hasOwn(labels, text)) return apply(labels[text]);
        if (!publicPage.test(path) || el.closest(privateArea) || el.closest('input,textarea') || el.hidden) return;
        const parts = text.match(/[\s\S]{1,700}(?:[。！？\n]|$)|[\s\S]{1,700}/gu);
        let left = parts.length;
        parts.forEach((part, i) => {
            if (!queue.has(part)) queue.set(part, []);
            queue.get(part).push(value => {
                parts[i] = value;
                if (--left === 0) apply(parts.join(' '));
            });
        });
    }

    function scan(node) {
        if (node.nodeType === Node.TEXT_NODE) return translateText(node);
        if (node.nodeType !== Node.ELEMENT_NODE || node.closest(skip)) return;
        const walker = document.createTreeWalker(node, NodeFilter.SHOW_TEXT);
        while (walker.nextNode()) translateText(walker.currentNode);
        for (const el of [node, ...node.querySelectorAll('a[href],[title],[placeholder]')]) {
            route(el);
            if (el.hasAttribute('title')) translateText(el, 'title');
            if (el.hasAttribute('placeholder')) translateText(el, 'placeholder');
        }
    }

    async function start() {
        if (lang === 'zh-tw') {
            await load('opencc/cn2t.js');
            converter = window.OpenCC.Converter({from:'cn', to:'tw'});
        } else if (publicPage.test(path)) {
            status.textContent = 'Translating…';
            await load('translate/translate.js');
            window.translate.service.use('client.edge');
            // translate.js 4.0 parses an empty JSON array as a string. Validate only
            // Edge replies before the vendor adapter reads translations[0].text.
            const api = window.translate.request;
            const send = api.send;
            api.send = function (url, body, meta, success, ...options) {
                if (!String(url).startsWith('https://edge.microsoft.com/translate/translatetext?')) {
                    return send.apply(this, arguments);
                }
                const onError = options[3];
                return send.call(this, url, body, meta, function (rows, ...args) {
                    if (!Array.isArray(rows) || !rows.length ||
                        !rows.every(row => row?.translations?.[0]?.text?.trim?.())) {
                        return onError?.(args[1]);
                    }
                    return success.call(this, rows, ...args);
                }, ...options);
            };
            // Keep vendor hash entries in memory. Only validated results go into IndexedDB.
            const cache = new Map();
            const storage = window.translate.storage;
            const read = storage.get.bind(storage);
            const write = storage.set.bind(storage);
            storage.get = key => key.startsWith('hash_') ? cache.get(key) : read(key);
            storage.set = (key,value) => key.startsWith('hash_') ? cache.set(key,value) : write(key,value);
            window.translate.language.setLocal('chinese_simplified');
        }
        status.textContent = '';
        scan(document.body);
        if (document.querySelector('title')) scan(document.querySelector('title'));
        flush();
        new MutationObserver(records => {
            for (const change of records) {
                if (change.target.parentElement?.closest('#novel-language')) continue;
                if (change.type === 'childList') change.addedNodes.forEach(scan);
                else if (change.type === 'attributes') route(change.target);
                else if (change.target.parentElement?.closest('#lightdiv,#huyandiv')) scan(change.target);
            }
            flush();
        }).observe(document.body, {childList:true, subtree:true, characterData:true, attributes:true, attributeFilter:['href']});
    }
    start().catch(reportFailure);
})();

