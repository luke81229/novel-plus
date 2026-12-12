'use strict';
// MeloTTS Chinese+English INT8, MyShell.ai (MIT), ONNX Runtime Web 1.22.0 (MIT).
// See adjacent license files and SOURCES.txt. Only model data is persisted.
// Model weights stay off the application server. Check the same hash on every mirror.
const hub = 'https://huggingface.co/';
const kokoroRepo = hub + 'onnx-community/Kokoro-82M-v1.0-ONNX/resolve/1939ad2a8e416c0acfeecc08a694d14ef25f2231/';
const runtime = ['https://cdn.jsdelivr.net/npm/onnxruntime-web@1.22.0/dist/ort-wasm-simd-threaded.wasm',11210254,'71aef04959c5c1b6de461b6538e2058e306610034a85aad2742d0c7fd4533fe4'];
const meloFiles = [
    [hub + 'csukuangfj/vits-melo-tts-zh_en/resolve/a0d5c6a264c0ef92d70d8661d8cc502d79627cd6/model.int8.onnx', 53517430, 'f085f5079e05f039b800aeb542f5253c26a303211b0c6465d0d9387977855a63'],
    runtime,
    ['lexicon.txt', 2023149, '93c4230b384c4becf324b4de149284d6c5a487c6d57a2cf084effc51a2612d52']
];
const tokens = {"_":0,"AA":1,"E":2,"EE":3,"En":4,"N":5,"OO":6,"V":7,"a":8,"a:":9,"aa":10,"ae":11,"ah":12,"ai":13,"an":14,"ang":15,"ao":16,"aw":17,"ay":18,"b":19,"by":20,"c":21,"ch":22,"d":23,"dh":24,"dy":25,"e":26,"e:":27,"eh":28,"ei":29,"en":30,"eng":31,"er":32,"ey":33,"f":34,"g":35,"gy":36,"h":37,"hh":38,"hy":39,"i":40,"i0":41,"i:":42,"ia":43,"ian":44,"iang":45,"iao":46,"ie":47,"ih":48,"in":49,"ing":50,"iong":51,"ir":52,"iu":53,"iy":54,"j":55,"jh":56,"k":57,"ky":58,"l":59,"m":60,"my":61,"n":62,"ng":63,"ny":64,"o":65,"o:":66,"ong":67,"ou":68,"ow":69,"oy":70,"p":71,"py":72,"q":73,"r":74,"ry":75,"s":76,"sh":77,"t":78,"th":79,"ts":80,"ty":81,"u":82,"u:":83,"ua":84,"uai":85,"uan":86,"uang":87,"uh":88,"ui":89,"un":90,"uo":91,"uw":92,"v":93,"van":94,"ve":95,"vn":96,"w":97,"x":98,"y":99,"z":100,"zh":101,"zy":102,"!":103,"?":104,"…":105,",":106,".":107,"'":108,"-":109,"SP":110,"UNK":111};
// Kokoro v1.0 (Apache-2.0). Chinese lexicon is independent of the MeloTTS vocabulary.
const kokoroFiles = [
    [kokoroRepo + 'onnx/model_quantized.onnx', 92361116, 'fbae9257e1e05ffc727e951ef9b9c98418e6d79f1c9b6b13bd59f5c9028a1478'],
    runtime,
    [hub + 'csukuangfj/kokoro-multi-lang-v1_0/resolve/f7b96bb6bef5c5da4d3aa4f4e0498fbbf62dc78b/lexicon-zh.txt', 2365182, '902bc2d20ac7c449c5ecbbbb23c89d12119c03ed5b8ed27f114f0260c9e35229'],
    [kokoroRepo + 'voices/zf_xiaobei.bin', 522240, '5dde6e1c9c4f12c8b327bc29c0cee361a23b52b952c04636858ba637ec66e640'],
    [kokoroRepo + 'voices/zf_xiaoni.bin', 522240, '08892b62a39af0a615cd0581238db7e19e44c578e8fa0bfd0e586e93327d9cba'],
    [kokoroRepo + 'voices/zf_xiaoxiao.bin', 522240, '03adb5d5e3ddd88b047954e974e651cb0a4b524c985057e5d872e962c7be1169'],
    [kokoroRepo + 'voices/zf_xiaoyi.bin', 522240, 'bc1555c5c486099196ac254bae5e0bb543c121952a3092f50b7d8724f1bc36b3'],
    [kokoroRepo + 'voices/zm_yunjian.bin', 522240, 'de48a00bdbf3649f07162269a2b6e0513604389bfac8a2e6c75cb34b323ad6fa'],
    [kokoroRepo + 'voices/zm_yunxi.bin', 522240, '7243892fb4e560d47014090ddf010f8b8b790f3c6b029ff82b2ac06aa4e27c8b'],
    [kokoroRepo + 'voices/zm_yunxia.bin', 522240, '6b2b8fc15b3df19a368daebe5c581c7fabf433ee5b8a17ffd6b3d723cff8936d'],
    [kokoroRepo + 'voices/zm_yunyang.bin', 522240, '261e2c89470534dbbcb8fd98b8fdc495ec94063d9bb6c8277f7be43cccba3f42']
];
const kokoroVocab = {";":1,":":2,",":3,".":4,"!":5,"?":6,"—":9,"…":10,"\"":11,"(":12,")":13,"“":14,"”":15," ":16,"̃":17,"ʣ":18,"ʥ":19,"ʦ":20,"ʨ":21,"ᵝ":22,"ꭧ":23,"A":24,"I":25,"O":31,"Q":33,"S":35,"T":36,"W":39,"Y":41,"ᵊ":42,"a":43,"b":44,"c":45,"d":46,"e":47,"f":48,"h":50,"i":51,"j":52,"k":53,"l":54,"m":55,"n":56,"o":57,"p":58,"q":59,"r":60,"s":61,"t":62,"u":63,"v":64,"w":65,"x":66,"y":67,"z":68,"ɑ":69,"ɐ":70,"ɒ":71,"æ":72,"β":75,"ɔ":76,"ɕ":77,"ç":78,"ɖ":80,"ð":81,"ʤ":82,"ə":83,"ɚ":85,"ɛ":86,"ɜ":87,"ɟ":90,"ɡ":92,"ɥ":99,"ɨ":101,"ɪ":102,"ʝ":103,"ɯ":110,"ɰ":111,"ŋ":112,"ɳ":113,"ɲ":114,"ɴ":115,"ø":116,"ɸ":118,"θ":119,"œ":120,"ɹ":123,"ɾ":125,"ɻ":126,"ʁ":128,"ɽ":129,"ʂ":130,"ʃ":131,"ʈ":132,"ʧ":133,"ʊ":135,"ʋ":136,"ʌ":138,"ɣ":139,"ɤ":140,"χ":142,"ʎ":143,"ʒ":147,"ʔ":148,"ˈ":156,"ˌ":157,"ː":158,"ʰ":162,"ʲ":164,"↓":169,"→":171,"↗":172,"↘":173,"ᵻ":177};
const speaker = new URL(self.location.href).searchParams.get('voice');
const styleIndex = kokoroFiles.findIndex(([path]) => path.endsWith('/' + speaker + '.bin'));
const kokoro = styleIndex >= 3;
const packageKey = kokoro ? 'kokoro-v1' : 'melo-v1';
let styles;

function phonemes(text) {
    const words = [];
    const normalized = text.normalize('NFKC').replace(/[、；;]/g, ',').replace(/。/g, '.')
        .replace(/\d/g, n => '零一二三四五六七八九'[Number(n)]);
    const tokenizer = typeof Intl.Segmenter === 'function' ?
        new Intl.Segmenter('zh-CN', {granularity:'word'}) : null;
    const parts = tokenizer ? Array.from(tokenizer.segment(normalized), t => t.segment) : Array.from(normalized);
    for (const word of parts) {
        const phones = lex.get(word) || Array.from(word, c => lex.get(c) || c).join('');
        if (/^[.,!?:…，”]$/.test(word) && words.length) words[words.length-1] += word;
        else if (phones.trim()) words.push(phones.replaceAll(' ', ''));
    }
    const tokens = [];
    for (const char of words.join(' ').replace(/↓ (?=[^↓↘↗→ ]*↓)/g, '↗ ')) {
        const id = kokoroVocab[char];
        if (id) tokens.push(id);
    }
    if (!tokens.length || tokens.length > 509) throw Error('unsupported-text');
    return tokens;
}
async function generateKokoro(text) {
    const ids = phonemes(text);
    const start = ids.length * 256;
    const result = await session.run({
        input_ids: new ort.Tensor('int64', BigInt64Array.from([0,...ids,0], BigInt), [1,ids.length+2]),
        style: new ort.Tensor('float32', styles.slice(start, start+256), [1,256]),
        speed: new ort.Tensor('float32', Float32Array.of(1), [1])
    });
    return result.waveform.data;
}
const files = kokoro ? kokoroFiles : meloFiles;
let lex, session;
function database() {
    return new Promise((resolve, reject) => {
        const request = indexedDB.open('novel-tts', 1);
        request.onupgradeneeded = () => request.result.createObjectStore('assets');
        request.onerror = () => reject(request.error);
        request.onsuccess = () => resolve(request.result);
    });
}
async function assets(mode, value) {
    const db = await database();
    try {
        return await new Promise((resolve, reject) => {
            const tx = db.transaction('assets', mode === 'load' || mode === 'exists' ? 'readonly' : 'readwrite');
            const store = tx.objectStore('assets');
            const request = mode === 'exists' ? store.count(packageKey) :
                mode === 'load' ? store.get(packageKey) :
                mode === 'remove' ? store.delete(packageKey) : store.put(value, packageKey);
            tx.oncomplete = () => resolve(request.result);
            tx.onabort = () => reject(tx.error);
        });
    } finally { db.close(); }
}
async function install() {
    // Recheck under the lock without reading a full model into memory.
    if (await assets('exists')) return;
    const data = [];
    let loaded = 0, progress = 0;
    const total = files.reduce((sum, f) => sum + f[1], 0);
    const failedHosts = new Set();
    for (const [file, size, hash] of files) {
        const urls = sources(file);
        const available = urls.filter(url => !failedHosts.has(new URL(url, location.href).host));
        let bytes;
        for (const url of available.length ? available : urls) {
            try {
                bytes = await download(url, size, hash, offset => {
                    const pct = Math.min(99, Math.floor((loaded + offset) * 100 / total));
                    if (pct > progress) postMessage({progress:progress = pct});
                });
                break;
            } catch (error) {
                if (error.name === 'AbortError' || error.name === 'TypeError') {
                    failedHosts.add(new URL(url, location.href).host);
                }
            }
        }
        if (!bytes) throw Error('download');
        data.push(bytes);
        loaded += size;
    }
    await assets('save',data);
}

function sources(file) {
    const urls = [file];
    if (file === runtime[0]) {
        urls.push('https://registry.npmmirror.com/onnxruntime-web/1.22.0/files/dist/ort-wasm-simd-threaded.wasm',
            'https://unpkg.com/onnxruntime-web@1.22.0/dist/ort-wasm-simd-threaded.wasm');
    } else if (file.startsWith(kokoroRepo)) {
        urls.push('https://modelscope.cn/models/onnx-community/Kokoro-82M-v1.0-ONNX/resolve/master/' + file.slice(kokoroRepo.length));
    } else if (file.endsWith('/lexicon-zh.txt')) {
        urls.push('../kokoro-v1/lexicon-zh.txt');
    }
    return urls;
}

async function download(url, size, hash, report) {
    const controller = new AbortController();
    const abort = () => controller.abort();
    let timer = setTimeout(abort, 10000);
    try {
        const response = await fetch(url, {
            credentials:'omit', referrerPolicy:'no-referrer', priority:'low', signal:controller.signal
        });
        if (!response.ok) throw Error('download');
        const bytes = new Uint8Array(size);
        const reader = response.body.getReader();
        let offset = 0;
        while (true) {
            const {done, value} = await reader.read();
            if (done) break;
            clearTimeout(timer);
            timer = setTimeout(abort, 20000);
            bytes.set(value, offset);
            offset += value.length;
            report(offset);
        }
        if (offset !== size) throw Error('incomplete');
        if (self.crypto.subtle) {
            const digest = await crypto.subtle.digest('SHA-256', bytes);
            const actual = Array.from(new Uint8Array(digest), b => b.toString(16).padStart(2, '0')).join('');
            if (actual !== hash) throw Error('checksum');
        }
        return bytes;
    } finally {
        clearTimeout(timer);
        abort();
    }
}
async function init() {
    if (session) return;
    const data = await assets('load');
    if (!data) throw Error('missing');
    if (kokoro) styles = new Float32Array(data[styleIndex].buffer, data[styleIndex].byteOffset, data[styleIndex].byteLength/4);
    importScripts('ort.wasm.min.js');
    ort.env.wasm.numThreads = 1;
    ort.env.wasm.wasmBinary = data[1];
    ort.env.wasm.wasmPaths = {mjs:new URL('runtime.js', location.href).href};
    lex = new Map();
    for (const line of new TextDecoder().decode(data[2]).split('\n')) {
        const pos = line.indexOf(' ');
        lex.set(line.slice(0,pos), line.slice(pos+1).trim());
    }
    session = await ort.InferenceSession.create(data[0], {executionProviders:['wasm']});
}
function encode(text) {
    const x = [0], tones = [0];
    const add = (id, tone) => { x.push(id, 0); tones.push(tone, 0); };
    const digits = '零一二三四五六七八九';
    function number(s) {
        if (s.length > 4 || s.startsWith('0')) return [...s].map(n => digits[n]).join('');
        let out = '', zero = false;
        for (let i = 0; i < s.length; i++) {
            const n = Number(s[i]);
            if (!n) { zero = true; continue; }
            if (zero) out += '零';
            zero = false;
            if (!(n === 1 && i === 0 && s.length === 2)) out += digits[n];
            out += ['', '十', '百', '千'][s.length-i-1];
        }
        return out;
    }
    text = text.normalize('NFKC').replace(/\d+/g, number).replace(/[、:;，\n]/g, ',')
        .replace(/。/g,'.').replace(/[“”「」‘’《》]/g,'').toLowerCase();
    for (let i = 0; i < text.length;) {
        const c = text[i];
        if ('!?,.-…'.includes(c)) { add(tokens[c], 0); i++; continue; }
        let size = Math.min(7, text.length-i);
        while (size > 1 && !lex.has(text.slice(i,i+size))) size--;
        const entry = lex.get(text.slice(i,i+size));
        i += size;
        if (!entry) continue;
        const parts = entry.split(' '), half = parts.length/2;
        for (let j=0; j<half; j++) add(tokens[parts[j]], Number(parts[j+half]));
    }
    if (x.length < 3) throw Error('empty');
    // Third-tone sandhi for adjacent Mandarin syllables.
    for (let i=1; i+6<tones.length; i+=2) {
        if (tones[i]===3 && tones[i+2]===3 && tones[i+4]===3 && tones[i+6]===3) {
            tones[i]=tones[i+2]=2;
            i+=2;
        }
    }
    return {x, tones};
}
async function generate(text) {
    const {x, tones}=encode(text);
    const ints = (data, dims) => new ort.Tensor('int64', BigInt64Array.from(data, BigInt), dims);
    const scalar = n => new ort.Tensor('float32', Float32Array.of(n), [1]);
    const result = await session.run({
        x:ints(x,[1,x.length]), tones:ints(tones,[1,x.length]), x_lengths:ints([x.length],[1]),
        sid:ints([1],[1]), noise_scale:scalar(.55), length_scale:scalar(1.05), noise_scale_w:scalar(.65)
    });
    return result.y.data;
}
self.onmessage = async ({data}) => {
    try {
        if (data.action === 'install' || data.action === 'remove') {
            const update = data.action === 'install' ? install : () => assets('remove');
            if (navigator.locks) await navigator.locks.request('novel-tts-' + packageKey, update);
            else await update();
        }
        if (data.action === 'render') {
            await init();
            const pcm = kokoro ? await generateKokoro(data.text) : await generate(data.text);
            postMessage({pcm}, [pcm.buffer]);
        } else postMessage({done:true});
    } catch (e) {
        postMessage({error:e.message || 'failed'});
    }
};

