// Run before first paint. Only explicit choices override the system preference.
(() => {
    'use strict';
    const root = document.documentElement;
    const key = 'novel.appearance';
    const system = matchMedia('(prefers-color-scheme: dark)');
    const get = name => {
        try { return localStorage.getItem(name); } catch (_) { return null; }
    };
    const save = (name, value) => {
        try { localStorage.setItem(name, value); } catch (_) { /* Session-only in private mode. */ }
    };
    const cookie = document.cookie.match(/(?:^|;\s*)light=(yes|no|huyan)(?:;|$)/)?.[1];
    let choice = get(key);
    if (!choice && (get('colorNum') === '6' || cookie === 'yes')) {
        choice = 'dark';
        save(key, choice);
    }
    const isNight = () => choice ? choice === 'dark' : system.matches;
    root.classList.toggle('novel-night', isNight());

    document.addEventListener('DOMContentLoaded', () => {
        const lamp = document.getElementById('lightdiv');
        const desktop = document.body.classList.contains('read_style_1') ||
            document.querySelector('#setup_color_night');
        let eye = document.getElementById('huyandiv');
        const saved = get('colorNum');
        let paper = /^[1-5]$/.test(saved) ? saved : get('novel.paper') || '1';
        const savedEye = get('novel.eyeCare');
        let eyeCare = savedEye == null ? (desktop ? paper === '2' : cookie === 'huyan') : savedEye === 'true';
        // Migrate the old green swatch without losing the last non-green paper.
        if (desktop && paper === '2') paper = '1';
        const button = document.createElement('button');
        button.id = 'novel-mode';
        button.type = 'button';
        button.setAttribute('translate','no');
        const tools = document.getElementById('novel-tools');
        if (desktop && tools && !eye) {
            eye = document.createElement('button');
            eye.id = 'huyandiv';
            eye.type = 'button';
            eye.setAttribute('translate', 'no');
            eye.innerHTML = '<svg width="17" height="17" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.7" aria-hidden="true"><path d="M2 12Q12-3 22 12Q12 27 2 12Z"/><circle cx="12" cy="12" r="3.5"/></svg>' +
                (root.lang === 'en' ? 'Eye care' : root.lang === 'zh-TW' ? '護眼' : '护眼');
            tools.prepend(eye);
        }
        if (tools) tools.prepend(button);
        else {
            button.classList.add('novel-corner');
            document.body.append(button);
        }

        function render() {
            const night = isNight();
            root.classList.toggle('novel-night', night);
            const labels = {
                'zh-CN': ['切换到夜间模式', '切换到日间模式'],
                'zh-TW': ['切換至夜間模式', '切換至日間模式'],
                en: ['Switch to dark mode', 'Switch to light mode']
            };
            button.title = (labels[root.lang] || labels['zh-CN'])[Number(night)];
            button.setAttribute('aria-label', button.title);
            button.setAttribute('aria-pressed', String(night));
            const icon = night
                ? '<circle cx="12" cy="12" r="4"/><path d="M12 2v2m0 16v2M2 12h2m16 0h2M5 5l1.5 1.5m11 11L19 19M5 19l1.5-1.5m11-11L19 5"/>'
                : '<path d="M21 13a9 9 0 1 1-10-10A7.5 7.5 0 0 0 21 13Z"/>';
            button.innerHTML = '<svg viewBox="0 0 24 24" width="18" height="18" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true">' + icon + '</svg>';
            if (desktop) {
                // Change only the displayed style. Do not overwrite the last light paper with 6.
                const color = night ? '6' : eyeCare ? '2' : paper;
                for (let i = 1; i <= 6; i++) document.body.classList.toggle('read_style_' + i, String(i) === color);
                document.querySelectorAll('[id^="setup_color_"]').forEach((swatch, i) =>
                    swatch.classList.toggle('current', i + 1 === Number(color)));
                const src = document.getElementById(night ? 'logoDark' : 'logo')?.value;
                const logo = document.querySelector('.logo img');
                if (logo && src) logo.setAttribute('src', src);
            }
            root.classList.toggle('novel-eye', !!eye && eyeCare);
            eye?.setAttribute('aria-pressed', String(eyeCare));
            if (lamp && typeof window.set === 'function') {
                window.set('light', night ? 'yes' : eyeCare ? 'huyan' : 'no');
                eye?.classList.toggle('huyanoff', eyeCare);
                eye?.classList.toggle('huyanon', !eyeCare);
            }
        }

        function choose(night) {
            choice = night ? 'dark' : 'light';
            save(key, choice);
            rememberReader();
            render();
        }

        function rememberReader() {
            if (!eye) return;
            save('novel.eyeCare', String(eyeCare));
            if (desktop) {
                save('novel.paper', paper);
                save('colorNum', isNight() ? '6' : paper);
                return;
            }
            document.cookie = 'light=' + (isNight() ? 'yes' : eyeCare ? 'huyan' : 'no') + ';path=/;SameSite=Lax';
        }

        // The legacy inline handler sets a light background even in the dark.
        if (eye) {
            eye.removeAttribute('onclick');
            eye.setAttribute('role', 'button');
            eye.tabIndex = 0;
            eye.addEventListener('click', () => {
                eyeCare = !eyeCare;
                rememberReader();
                render();
            });
            if (lamp) eye.addEventListener('keydown', event => {
                if (event.key === 'Enter' || event.key === ' ') {
                    event.preventDefault();
                    eye.click();
                }
            });
        }

        button.addEventListener('click', () => choose(!isNight()));
        // Original reader controls update classes in their inline click handlers first.
        document.addEventListener('click', e => {
            const target = e.target.closest('[id^="setup_color_"],#lightdiv');
            if (!target) return;
            if (target === lamp) choose(lamp.classList.contains('lighton'));
            else {
                const color = document.body.className.match(/\bread_style_([1-6])\b/)?.[1];
                if (!color) return;
                if (color !== '6') {
                    eyeCare = color === '2';
                    if (!eyeCare) paper = color;
                }
                choose(color === '6');
            }
        });
        const refresh = () => {
            choice = get(key);
            paper = get('novel.paper') || paper;
            if (get('novel.eyeCare') !== null) eyeCare = get('novel.eyeCare') === 'true';
            render();
        };
        window.addEventListener('storage', e => {
            if ([key, 'novel.paper', 'novel.eyeCare', null].includes(e.key)) refresh();
        });
        window.addEventListener('pageshow', e => { if (e.persisted) refresh(); });
        system.addEventListener('change', () => { if (!choice) render(); });
        render();
        // Keep the legacy element for read.js and as a fallback if the toolbar fails to mount.
        if (lamp && tools?.contains(button) && button.getClientRects().length) {
            lamp.style.setProperty('display', 'none', 'important');
        }
    }, {once:true});
})();
