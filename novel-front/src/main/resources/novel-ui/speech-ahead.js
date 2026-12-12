// One bounded, short-lived handoff between chapter pages. Never execute the next page's scripts.
const marker = 'novel.speech.ahead';
const maxBytes = 32 * 1024 * 1024;

function openCache() {
    return new Promise((resolve, reject) => {
        const req = indexedDB.open('novel-speech-ahead', 1);
        req.onupgradeneeded = () => req.result.createObjectStore('audio');
        req.onerror = () => reject(req.error);
        req.onsuccess = () => resolve(req.result);
    });
}

export async function restoreChapter(voice, lines) {
    let db;
    try {
        const info = JSON.parse(sessionStorage.getItem(marker) || 'null');
        if (!info || info.path !== location.pathname || info.voice !== voice) return [];
        sessionStorage.removeItem(marker);
        db = await openCache();
        const store = db.transaction('audio', 'readwrite').objectStore('audio');
        const range = IDBKeyRange.bound([info.id, 0], [info.id, Number.MAX_SAFE_INTEGER]);
        const req = store.getAll(range);
        store.delete(range);
        const items = await new Promise((resolve, reject) => {
            req.onsuccess = () => resolve(req.result);
            req.onerror = () => reject(req.error);
        });
        if (Date.now() > info.expires) return [];
        return items.filter(item => item.text === lines[item.index] && item.pcm instanceof Float32Array);
    } catch (_) { return []; }
    finally { db?.close(); }
}

export async function prepareChapter(path, voice, split, signal) {
    const result = await fetch(path, {signal, mode:'same-origin', redirect:'error', priority:'low'});
    if (!result.ok) return;
    const template = document.createElement('template');
    template.innerHTML = await result.text();
    const doc = template.content;
    const chapter = doc.querySelector('#chaptercontent,#showReading');
    if (!chapter || doc.querySelector('#showBooking')) return;
    chapter.querySelectorAll('br').forEach(br => br.replaceWith('\n'));
    chapter.querySelectorAll('p,div').forEach(block => block.append('\n'));
    const lines = split(chapter.textContent.trim());
    if (!lines.length || signal.aborted) return;
    const db = await openCache();
    if (signal.aborted) { db.close(); return; }
    signal.addEventListener('abort', () => db.close(), {once:true});
    const id = crypto.getRandomValues(new Uint32Array(3)).join('-');
    const info = {path, voice, id, expires:Date.now() + 30 * 60 * 1000};
    sessionStorage.setItem(marker, JSON.stringify(info));
    db.transaction('audio', 'readwrite').objectStore('audio').clear();
    let size = 0;
    return {
        lines,
        save(index, pcm) {
            if (signal.aborted) return;
            size += pcm.byteLength;
            if (size > maxBytes) { lines.length = 0; return; }
            try {
                const tx = db.transaction('audio', 'readwrite');
                tx.onabort = () => { lines.length = 0; };
                tx.objectStore('audio').put({index, text:lines[index], pcm}, [id, index]);
            } catch (_) { lines.length = 0; }
        }
    };
}
