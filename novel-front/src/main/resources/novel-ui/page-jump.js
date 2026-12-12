// Navigation for long pages, shared by built-in and external themes.
(() => {
    'use strict';
    const root = document.documentElement;
    const path = location.pathname.replace(/^\/(?:zh-cn|zh-tw|en)(?=\/)/, '');
    if (document.getElementById('novel-jump') || /^\/(?:author\/|pay\/|user\/(?:login|register|reg|forget))/.test(path)) return;

    const reader = path.match(/^\/book\/(\d+)\/(\d+)\.html$/);
    const catalog = path.match(/^\/book\/indexList-(\d+)\.html$/i);
    const list = catalog && document.querySelector('.dirList,.indexP');
    const key = 'novel.lastChapter.';
    // Keep snowflake IDs as strings, and don't replace a readable chapter with a paywall.
    if (reader && !document.querySelector('#showBooking') &&
        document.querySelector('#showReading,#chaptercontent')?.textContent.trim()) {
        try { localStorage.setItem(key + reader[1], reader[2]); } catch (_) {}
    }

    const labels = root.lang === 'en' ? ['Back to top', 'Last chapter read', 'Go to bottom']
        : root.lang === 'zh-TW' ? ['回到頂部', '定位上次閱讀章節', '直達底部']
        : ['回到顶部', '定位上次阅读章节', '直达底部'];
    const nav = document.createElement('div');
    nav.id = 'novel-jump';
    nav.hidden = true;
    nav.setAttribute('translate', 'no');
    if (reader) nav.classList.add('reading');
    const behavior = () => matchMedia('(prefers-reduced-motion: reduce)').matches ? 'instant' : 'smooth';
    function add(i, drawing, action) {
        const b = document.createElement('button');
        b.type = 'button';
        b.title = labels[i];
        b.setAttribute('aria-label', labels[i]);
        b.innerHTML = '<svg aria-hidden="true" width="22" height="22" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.9" stroke-linecap="round" stroke-linejoin="round">' + drawing + '</svg>';
        b.addEventListener('click', action);
        nav.append(b);
        return b;
    }
    const up = add(0, '<path d="M5 4h14M6 13l6-6 6 6M12 7v13"/>',
        () => window.scrollTo({top:0, behavior:behavior()}));
    let last, locate;
    function findChapter() {
        if (!list) return;
        let id;
        try { id = localStorage.getItem(key + catalog[1]); } catch (_) {}
        last = /^\d+$/.test(id) ? list.querySelector('a[href$="/book/' + catalog[1] + '/' + id + '.html"]') : null;
        locate.hidden = !last;
    }
    if (list) {
        locate = add(1, '<circle cx="12" cy="12" r="7"/><circle cx="12" cy="12" r="2"/><path d="M12 2v3m0 14v3M2 12h3m14 0h3"/>', () => {
            if (!last) return;
            last.focus({preventScroll:true});
            last.scrollIntoView({block:'center', behavior:behavior()});
            const target = last;
            target.classList.add('novel-last-chapter');
            setTimeout(() => target.classList.remove('novel-last-chapter'), 3500);
        });
        findChapter();
        window.addEventListener('storage', e => {
            if (e.key === null || e.key === key + catalog[1]) findChapter();
        });
    }
    const down = add(2, '<path d="M5 20h14M6 11l6 6 6-6M12 17V4"/>',
        () => window.scrollTo({top:document.scrollingElement.scrollHeight, behavior:behavior()}));
    document.body.append(nav);
    // Keep the original links as a no-script fallback.
    document.querySelectorAll('.footer a[href="#top"]').forEach(link => link.classList.add('novel-jump-replaced'));
    if (list) {
        const oldLink = document.querySelector('a[href="#buttom"]');
        if (oldLink) {
            const row = oldLink.parentElement;
            const legacy = row.matches('p') && row.children.length === 1 ? row : oldLink;
            legacy.style.display = 'none';
        }
    }
    let timer, frame;
    function wake() {
        nav.classList.remove('idle');
        clearTimeout(timer);
        timer = setTimeout(() => nav.classList.add('idle'), 3000);
    }
    function update() {
        frame = 0;
        const page = document.scrollingElement;
        const max = page.scrollHeight - page.clientHeight;
        nav.hidden = max <= 150;
        up.hidden = scrollY <= 2;
        down.hidden = scrollY >= max - 2;

        if (!nav.hidden) wake();
    }
    const schedule = () => { if (!frame) frame = requestAnimationFrame(update); };
    window.addEventListener('scroll', schedule, {passive:true});
    window.addEventListener('resize', schedule);
    window.addEventListener('pageshow', () => { findChapter(); schedule(); });
    if (reader) {
        document.addEventListener('pointerdown', wake, {passive:true});
        document.addEventListener('pointermove', () => {
            if (nav.classList.contains('idle')) wake();
        }, {passive:true});
    }
    nav.addEventListener('pointerenter', wake);
    nav.addEventListener('focusin', wake);
    if (window.ResizeObserver) new ResizeObserver(schedule).observe(document.body);
    update();
})();
