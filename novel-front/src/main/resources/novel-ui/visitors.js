// Only visible pages report activity. No IP, URL, book title or account ID in the payload.
(() => {
    'use strict';
    const path = location.pathname.replace(/^\/(?:en|zh-tw|zh-cn)(?=\/)/, '');
    if (navigator.webdriver || document.getElementById('novel-visits')) return;
    const chapter = path.match(/^\/book\/(\d+\/\d+)\.html$/);
    const readable = chapter && !document.getElementById('showBooking') &&
        document.querySelector('#chaptercontent,#showReading')?.textContent.trim();
    const footer = !chapter && /^\/(?:index(?:\.html)?|book\/[^/]+\.html)?$/.test(path)
        ? document.querySelector('#footer,.footer') : null;
    const lang = document.documentElement.lang;
    const en = lang === 'en';
    const labels = en ? ['Online', 'Today', 'Visits', 'Reads'] : lang === 'zh-TW'
        ? ['在線', '今日訪客', '累計人次', '今日閱讀'] : ['在线', '今日访客', '累计人次', '今日阅读'];
    const panel = document.createElement('div');
    panel.id = 'novel-visits';
    panel.setAttribute('translate', 'no');
    panel.title = en ? 'Active in 5 min · Daily visitors · Sum of daily visitors · Chapters read today'
        : lang === 'zh-TW' ? '近 5 分鐘活躍 · 今天去重訪客 · 每日訪客之和 · 每人每章每日計一次'
        : '近 5 分钟活跃 · 今天去重访客 · 每日访客之和 · 每人每章每日计一次';
    const numbers = labels.map(label => {
        const item = document.createElement('span');
        const value = document.createElement('b');
        item.append(label + ' ', value);
        panel.append(item);
        return value;
    });
    const format = new Intl.NumberFormat(lang || 'zh-CN');
    function display(data) {
        // The site's Jackson configuration serializes Java long values as decimal strings.
        const counts = [data?.online, data?.today, data?.total, data?.reads].map(value =>
            typeof value === 'string' && /^[0-9]+$/.test(value) ? Number(value) : value);
        if (!counts.every(n => Number.isSafeInteger(n) && n >= 0)) return;
        counts.forEach((n, i) => numbers[i].textContent = format.format(n));
        if (!panel.isConnected) {
            if (footer.matches('.layui-footer')) {
                panel.className = 'mobile-visits';
                const spacer = footer.previousElementSibling;
                const anchor = footer.id === 'footer' && spacer?.style.height === '50px' ? spacer : footer;
                anchor.before(panel);
                if ('IntersectionObserver' in window) {
                    new IntersectionObserver(([entry]) => {
                        document.getElementById('novel-jump')?.classList.toggle('above-visits', entry.isIntersecting);
                    }).observe(panel);
                }
            }
            else (footer.querySelector('.copyright') || footer).append(panel);
        }
    }

    function makeId() {
        return Array.from(crypto.getRandomValues(new Uint8Array(16)), b => b.toString(16).padStart(2, '0')).join('');
    }
    let device;
    try {
        const key = 'novel.visitor';
        const stored = localStorage.getItem(key);
        device = /^[a-f0-9]{32}$/.test(stored) ? stored : makeId();
        if (device !== stored) localStorage.setItem(key, device);
    } catch (_) {
        // Don't manufacture a new visitor on every navigation when storage is disabled.
        return;
    }

    let active = Date.now(), sent = 0, pending = false;
    async function send() {
        const now = Date.now();
        const idle = now - active >= 60000;
        if (document.hidden || pending || now - sent < 55000 || (idle && !footer)) return;
        pending = true;
        sent = now;
        const abort = new AbortController();
        const timeout = setTimeout(() => abort.abort(), 8000);
        try {
            const response = await fetch('/site/visit', {
                method:'POST', credentials:'same-origin', signal:abort.signal,
                headers:{'Content-Type':'application/json'},
                body:JSON.stringify({device, chapter:readable ? chapter[1] : null, show:!!footer, idle})
            });
            if (footer && response.status === 200) display(await response.json());
        } catch (_) { /* Never interrupt the page for a statistics failure. */ }
        finally { clearTimeout(timeout); pending = false; }
    }
    function activity() {
        const idle = Date.now() - active >= 60000;
        active = Date.now();
        if (idle) { sent = 0; send(); }
    }
    for (const type of ['pointerdown','scroll','keydown']) window.addEventListener(type, activity, {passive:true});
    document.addEventListener('visibilitychange', () => { if (!document.hidden) { activity(); send(); } });
    window.addEventListener('pageshow', () => { activity(); send(); });
    setInterval(send, 60000);
    send();
})();
