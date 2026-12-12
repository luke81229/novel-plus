import {prepareChapter, restoreChapter} from './speech-ahead.js?v=1';
import {speechBuffer} from './speech-buffer.js?v=8';
import {setupModels, workerUrl} from './speech-models.js?v=3';

// One short utterance at a time. Some mobile engines cancel instead of pausing.
(() => {
    'use strict';
    const bar = document.querySelector('#read .Readpage');
    const menu = document.querySelector('.read_menu .menu_left ul');
    if ((!bar && !menu) || document.getElementById('novel-speech')) return;
    const lang = document.documentElement.lang || 'zh-CN';
    const english = lang.startsWith('en');
    const locale = english ? 'en-US' : lang;
    const labels = english
        ? ['Read', 'Pause', 'Resume', 'Read aloud is unavailable in this browser.', 'No chapter text to read.', 'Playback failed. Tap Resume or check your device voices.', 'Wait for translation to finish.']
        : lang === 'zh-TW'
        ? ['朗讀', '暫停', '繼續', '目前瀏覽器不支援朗讀。', '沒有可朗讀的章節正文。', '播放失敗，請點「繼續」或檢查裝置語音包。', '請等待翻譯完成後再朗讀。']
        : ['朗读', '暂停', '继续', '当前浏览器不支持朗读。', '没有可朗读的章节正文。', '播放失败，请点「继续」或检查设备语音包。', '请等待翻译完成后再朗读。'];
    const [settings, voiceLabel, auto, speedLabel, pitchLabel, nextLabel, closeLabel, stopLabel, shortLabel] = english
        ? ['Read aloud settings','Voice','Automatic','Speed','Pitch','Read next chapter automatically','Done','Stop','Settings']
        : lang === 'zh-TW'
        ? ['朗讀設定','朗讀音色','自動選擇','語速','音調','自動朗讀下一章','完成','停止','朗讀設定']
        : ['朗读设置','朗读音色','自动选择','语速','音调','自动朗读下一章','完成','停止','朗读设置'];
    const synth = window.speechSynthesis;
    const group = document.createElement(bar ? 'span' : 'li');
    group.id = 'speech-tools';
    group.setAttribute('translate', 'no');
    group.innerHTML = '<button type="button" id="novel-speech"></button>' +
        '<button type="button" id="speech-options" aria-haspopup="dialog" aria-controls="speech-dialog">' +
        '<svg width="20" height="20" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" aria-hidden="true"><path d="M3 7h4m5 0h9M3 17h10m5 0h3"/><circle cx="9.5" cy="7" r="2.5"/><circle cx="15.5" cy="17" r="2.5"/></svg>' +
        (bar ? '' : shortLabel) + '</button>';
    if (bar) bar.append(group);
    else menu.insertBefore(group, menu.querySelector('.ico_comment')?.closest('li') || null);
    const button = group.firstElementChild;
    const options = group.lastElementChild;
    options.title = settings;
    options.setAttribute('aria-label', settings);
    const notice = document.createElement('div');
    notice.id = 'speech-notice';
    notice.setAttribute('role', 'status');
    notice.setAttribute('translate', 'no');
    if (bar) bar.after(notice);
    else document.body.append(notice);

    const dialog = document.createElement('dialog');
    dialog.id = 'speech-dialog';
    dialog.setAttribute('translate','no');
    dialog.setAttribute('aria-labelledby','speech-heading');
    const advanced = english ? 'Advanced settings' : lang === 'zh-TW' ? '進階設定' : '高级设置';
    const [listen, sample, pending, playing, finished, failed, missing] = english
        ? ['Preview', 'A gentle breeze stirred the leaves by the window.', 'Loading', 'Playing', 'Preview finished', 'Voice failed. Try a device voice.', 'Selected voice unavailable']
        : lang === 'zh-TW'
        ? ['試聽', '窗外微風拂過，樹葉沙沙作響。', '載入中', '播放中', '試聽結束', '播放失敗，請試試裝置語音。', '所選音色不可用']
        : ['试听', '窗外微风拂过，树叶沙沙作响。', '加载中', '播放中', '试听结束', '播放失败，请试试设备语音。', '所选音色不可用'];
    dialog.innerHTML = '<h3 id="speech-heading">' + settings + '</h3>' +
        '<label for="speech-voice">' + voiceLabel + '</label>' +
        '<div id="speech-picker"><select id="speech-voice"></select><button type="button" id="speech-preview">' + listen + '</button></div>' +
        '<p id="speech-feedback" role="status"></p>' +
        '<label>' + speedLabel + '<output></output><input type="range" id="speech-rate" min="0.5" max="5" step="0.05" value="1"></label>' +
        '<div id="speech-speeds" role="group" aria-label="' + speedLabel + '"></div>' +
        '<label><input type="checkbox" id="speech-next">' + nextLabel + '</label>' +
        '<details><summary>' + advanced + '</summary>' +
        '<label>' + pitchLabel + '<output></output><input type="range" id="speech-pitch" min="0.5" max="1.5" step="0.05" value="1"></label>' +
        '<div id="speech-pitches" role="group" aria-label="' + pitchLabel + '"></div>' +
        '</details>' +
        '<div><button type="button" id="speech-stop">' + stopLabel + '</button><button type="button" id="speech-done">' + closeLabel + '</button></div>';
    // The PC reader uses the same arrow keys to change chapters.
    dialog.addEventListener('keydown', event => event.stopPropagation());
    document.body.append(dialog);
    const voice = dialog.querySelector('select');
    const feedback = dialog.querySelector('#speech-feedback');
    const preview = dialog.querySelector('#speech-preview');
    const rate = dialog.querySelector('#speech-rate');
    const pitch = dialog.querySelector('#speech-pitch');
    const next = dialog.querySelector('#speech-next');
    const read = key => { try { return localStorage.getItem('novel.speech.' + key); } catch (_) { return null; } };
    const save = (key, value) => { try { localStorage.setItem('novel.speech.' + key, value); } catch (_) {} };
    const voiceKey = 'voice.' + locale;
    let selected = read(voiceKey) || '';
    let voices = [], localOnly = false, fallbackReason = '';
    const natural = v => /natural|neural|enhanced|premium|自然|增强|增強|優質|高质量|高品質/i.test(v.name);
    const sameLocale = v => v.lang.replaceAll('_','-').toLowerCase() === locale.toLowerCase();
    function priority(v) {
        if (!sameLocale(v)) return 10;
        if (!natural(v)) return 5;
        if (locale === 'zh-CN' && /xiaoxiao|晓晓/i.test(v.name)) return 0;
        if (locale === 'zh-CN' && /yunxi|云希/i.test(v.name)) return 1;
        return v.localService ? 2 : 3;
    }
    // Web Speech exposes no gender field. Label only known Microsoft voices.
    const tw = lang === 'zh-TW';
    const [male, female, local, online] = english ? ['Male', 'Female', 'Device', 'Online']
        : tw ? ['男聲', '女聲', '本機', '線上'] : ['男声', '女声', '本地', '在线'];
    function voiceName(v) {
        if (!v) return locale;
        if (!/^Microsoft /i.test(v.name)) return v.name;
        const name = v.name.replace(/^Microsoft /i, '').split(' - ')[0];
        const gender = /^(Kangkang|Yunxi)\b/i.test(name) ? male :
            /^(Huihui|Yaoyao|Xiaoxiao)\b/i.test(name) ? female : '';
        return gender ? gender + ' · ' + name : name;
    }
    function errorText(reason) {
        const hints = {
            network: ['Network request failed', '網路請求失敗', '网络请求失败'],
            timeout: ['Voice timed out', '語音回應逾時', '语音响应超时'],
            'not-allowed': ['Playback blocked', '瀏覽器阻止播放', '浏览器阻止播放'],
            'synthesis-failed': ['Synthesis failed', '語音合成失敗', '语音合成失败'],
            'voice-unavailable': ['Voice unavailable', '音色不可用', '音色不可用'],
            'audio-hardware': ['Audio output unavailable', '音訊裝置不可用', '音频设备不可用']
        };
        const hint = hints[reason]?.[english ? 0 : tw ? 1 : 2];
        return (hint || failed) + ' (' + reason + ')';
    }
    function showAutomaticVoice() {
        const v = chooseVoice(true);
        const fallback = english ? 'Device fallback' : lang === 'zh-TW' ? '已切換裝置語音' : '已切换设备语音';
        voice.options[0].text = (localOnly ? fallback + ' (' + fallbackReason + ')' : auto) +
            (v ? ' · ' + voiceName(v) : '');
    }
    let ai = null, position = 0;
    const {models, primary, preload, missing:markMissing} = setupModels({
        dialog, english, tw, read, save, onChange: packChanged
    });
    // deviceMemory is unavailable on LAN HTTP and in some browsers.
    const cores = navigator.hardwareConcurrency || 2;
    const memory = navigator.deviceMemory;
    const mobile = navigator.userAgentData?.mobile || /Mobile|Android|iPad/i.test(navigator.userAgent) ||
        (navigator.platform === 'MacIntel' && navigator.maxTouchPoints > 1);
    const ceiling = Math.max(1, Math.min(mobile ? 2 : 32, Math.floor(cores / 2),
        memory ? Math.floor(memory * 0.75) : mobile ? 2 : 6));
    const initial = Math.min(4, ceiling, Math.max(1, Math.floor(Math.min(cores, memory || cores) / 2)));
    const parallel = document.createElement('select');
    const activity = document.createElement('output');
    const concurrency = () => Math.min(ceiling, Number(parallel.value) || initial);
    const autoLimit = () => parallel.value === 'auto' ? ceiling : 0;
    function showActivity() {
        const busy = ai?.buffer.active || 0;
        const limit = ai?.buffer.limit ?? concurrency();
        const speed = ai?.buffer.speed;
        activity.textContent = busy > limit ? '合成中 ' + busy + ' → ' + limit + ' 路'
            : (busy ? '合成中 ' : tw ? '閒置 ' : '空闲 ') + busy + '/' + limit;
        if (busy && speed && busy <= limit) activity.textContent += ' · ≈' + speed.toFixed(1) + '×';
    }
    if (!english) {
        const label = document.createElement('label');
        parallel.id = 'speech-parallel';
        parallel.add(new Option((tw ? '自動調整（最高 ' : '自动调整（最高 ') + ceiling + ' 路）', 'auto'));
        parallel.add(new Option(tw ? '節能模式（1 路）' : '节能模式（1 路）', '1'));
        for (const n of [2, 3, 4, 6, 8, 12, 16, 24, 32]) {
            if (n > ceiling) continue;
            const risk = n < 16 ? '' : tw ? '（高記憶體用量）' : '（高内存占用）';
            parallel.add(new Option(n + ' 路' + risk, String(n)));
        }
        parallel.value = read('parallelism') || 'auto';
        if (!parallel.value) parallel.value = 'auto';
        parallel.onchange = () => {
            save('parallelism', parallel.value);
            ai?.buffer.setLimit(concurrency(), autoLimit());
            showActivity();
        };
        label.append(tw ? 'AI 合成路數' : 'AI 合成路数', activity, parallel);
        dialog.querySelector('summary').after(label);
        showActivity();
    }
    const modelOf = id => models.find(m => Object.hasOwn(m.voices, id));
    const usesAI = () => !english && !!modelOf(selected)?.installed;
    if (!english && primary.installed && read(voiceKey) === null) selected = primary.firstVoice;
    if (modelOf(selected) && !usesAI()) selected = '';

    function packChanged(model, manual) {
        if (english) return;
        // An empty preference is an explicit choice of browser speech.
        const idle = !current && !between && !ai && !sampleSpeech && !chunks.length;
        const useDefault = model === primary && read(voiceKey) === null;
        if (model.installed && idle && (manual || useDefault)) {
            selected = model.firstVoice;
            localOnly = false;
            if (manual) {
                save(voiceKey, selected);
                feedback.textContent = (tw ? '已啟用 ' : '已启用 ') + model.name + ' · ' + model.voices[selected];
            }
        } else if (!model.installed && modelOf(selected) === model) {
            reset();
            selected = '';
            save(voiceKey, '');
        }
        listVoices();
        if (dialog.open) preloadSample();
    }

    function releaseAI() {
        const old = ai;
        ai = null;
        if (!old) return;
        old.cancelBridge();
        old.cancelAhead();
        old.buffer.dispose();
        showActivity();
        old.audio.pause();
        old.audio.removeAttribute('src');
        if (old.url) URL.revokeObjectURL(old.url);
        updateControls();
    }
    function wave(pcm, sampleRate) {
        const size = pcm.length * 2;
        const data = new DataView(new ArrayBuffer(44 + size));
        const tag = (at, s) => [...s].forEach((c,i) => data.setUint8(at+i, c.charCodeAt(0)));
        tag(0,'RIFF'); tag(8,'WAVEfmt '); tag(36,'data');
        for (const [i,n] of [[4,36+size],[16,16],[24,sampleRate],[28,2*sampleRate],[40,size]]) data.setUint32(i,n,true);
        for (const [i,n] of [[20,1],[22,1],[32,2],[34,16]]) data.setUint16(i,n,true);
        for (let i=0;i<pcm.length;i++) data.setInt16(44+i*2, Math.max(-1,Math.min(1,pcm[i]))*32767,true);
        return new Blob([data.buffer],{type:'audio/wav'});
    }
    function chapterLines(text) {
        return splitText(text)
            .flatMap(s => s.text.match(/.{1,24}(?:[，、；：,]|$)|.{1,24}/gu) || [])
            .filter(s => /[\u3400-\u9fffA-Za-z0-9]/.test(s));
    }
    function playAI() {
        releaseAI();
        const model = modelOf(selected);
        const aiName = model.voices[selected];
        const lines = chapterLines((content.novelSourceText || content.innerText).trim());
        if (!lines.length) {
            display(0, labels[4]);
            return;
        }
        if (position >= lines.length) position = 0;
        let cursor = position;
        const fail = reason => {
            const paused = ai?.paused;
            releaseAI();
            if (reason === 'missing') {
                markMissing(model);
                save(voiceKey,'');
            }
            selected = '';
            localOnly = true;
            fallbackReason = tw ? 'AI 暫不可用' : 'AI 暂不可用';
            listVoices();
            const message = tw ? '本機 AI 合成失敗，已切換瀏覽器朗讀。' : '本地 AI 合成失败，已切换浏览器朗读。';
            if (synth && window.SpeechSynthesisUtterance) {
                chunks = lines.map(text => ({text,pause:100}));
                index = cursor;
                offset = position = 0;
                if (paused) display(2);
                else play();
                notice.textContent = message;
            } else display(0, message);
            feedback.textContent = message;
        };
        const audio = new Audio();
        const buffer = speechBuffer(workerUrl(selected), lines, model.rate, pump, fail, wave, concurrency(), autoLimit());
        const state = ai = {buffer, audio, paused:false};
        let buffering = true, restoring = true, aheadTimer, request;
        let effectiveRate = null, waitingForSpeed = false;
        state.refresh = pump;
        state.cancelAhead = () => {
            clearTimeout(aheadTimer);
            aheadTimer = null;
            request?.abort();
            request = null;
            buffer.setAhead(null);
        };
        state.scheduleAhead = () => {
            if (request || aheadTimer || !next.checked || state.paused || !state.url) return;
            const path = nextPath();
            if (!path) return;
            aheadTimer = setTimeout(async () => {
                aheadTimer = null;
                if (ai !== state || state.paused || !next.checked) return;
                const controller = request = new AbortController();
                try {
                    const chapter = await prepareChapter(path, selected, chapterLines, controller.signal);
                    if (chapter && request === controller && ai === state && next.checked) {
                        buffer.setAhead(chapter);
                        pump();
                    }
                } catch (_) { /* Prefetch is optional and must never interrupt the current chapter. */ }
            }, 1500);
        };
        // Use a local device voice while AI catches up. Advance only on a confirmed end.
        let bridge, bridgeTimer, bridgeFailed = false, bridged = false;
        state.cancelBridge = () => {
            if (!bridge) return;
            clearTimeout(bridgeTimer);
            bridge = null;
            synth.cancel();
        };
        function speakWhileWaiting(speaker, speed) {
            const u = bridge = new SpeechSynthesisUtterance(lines[cursor]);
            if (speaker.voiceURI) u.voice = speaker;
            u.lang = speaker.lang;
            u.rate = speed;
            u.pitch = Number(pitch.value);
            display(1, tw ? '裝置朗讀中 · AI 緩衝中' : '设备朗读中 · AI 缓冲中');
            u.onend = () => {
                if (bridge !== u || ai !== state) return;
                clearTimeout(bridgeTimer);
                bridge = null;
                bridged = true;
                buffer.discard(cursor);
                advance();
            };
            u.onerror = () => {
                if (bridge !== u || ai !== state) return;
                bridgeFailed = true;
                state.cancelBridge();
                pump();
            };
            bridgeTimer = setTimeout(u.onerror, 30000);
            try { synth.speak(u); } catch (_) { u.onerror(); }
        }
        function pump() {
            if (ai !== state || restoring) return;
            const from = cursor + (state.url ? 1 : 0);
            const count = buffer.available(from);
            const complete = from + count === lines.length;
            const wanted = Number(rate.value);
            if (state.paused) {
                // Keep the current chapter ready without starting audio or prefetching the next.
                buffer.fill(from, true, wanted);
                if (ai !== state) return;
                if (!sampleSpeech) {
                    feedback.textContent = complete ? (tw ? '本章已緩衝完成' : '本章已缓冲完成')
                        : (tw ? '已暫停播放 · 緩衝中 ' : '已暂停播放 · 缓冲中 ') + (from + count) + '/' + lines.length;
                }
                return showActivity();
            }
            const pendingSpeed = wanted > 1 && !complete;
            if (!pendingSpeed) {
                if (state.url) audio.playbackRate = wanted;
                if (effectiveRate !== null) effectiveRate = wanted;
            }
            if (!sampleSpeech) {
                const progress = (from + count) + '/' + lines.length;
                if (pendingSpeed) {
                    const msg = wanted + '× · ' + (tw ? '整章合成後啟用 ' : '整章合成后启用 ') + progress;
                    if (effectiveRate === null) display(1, msg);
                    else feedback.textContent = msg;
                } else if (waitingForSpeed && state.url) {
                    feedback.textContent = playing + ' · ' + aiName + ' · ' + wanted + '×';
                }
                waitingForSpeed = pendingSpeed;
            }
            if (!state.url && !bridge) {
                const speed = pendingSpeed && effectiveRate !== null ? effectiveRate : wanted;
                const speaker = !bridgeFailed && !pendingSpeed && synth?.speak && window.SpeechSynthesisUtterance &&
                    (synth.getVoices().find(v => sameLocale(v) && v.localService) || {lang:locale});
                if (count && (!buffering || (speaker && !bridged) || buffer.canStart(cursor, speed))) {
                    buffering = false;
                    effectiveRate = speed;
                    start();
                } else if (speaker) {
                    speakWhileWaiting(speaker, speed);
                    if (!bridge) return;
                } else if (!pendingSpeed || effectiveRate !== null) {
                    const seconds = Math.floor(buffer.seconds(cursor) / speed);
                    const hint = seconds >= buffer.warmSeconds
                        ? (tw ? '防卡頓，繼續緩衝 ' : '防卡顿，继续缓冲 ')
                        : (tw ? '正在緩衝 ' : '正在缓冲 ');
                    display(1, hint + seconds + ' 秒 · ' +
                        (cursor + count) + '/' + lines.length + '…');
                }
            }
            buffer.fill(cursor + (state.url || bridge ? 1 : 0), state.paused, wanted);
            showActivity();
        }
        function start() {
            bridged = false;
            state.url = URL.createObjectURL(buffer.take(cursor));
            audio.src = state.url;
            audio.playbackRate = effectiveRate;
            audio.play().catch(() => {
                if (ai !== state || state.paused) return;
                state.paused = true;
                display(2, tw ? '請點擊繼續播放' : '请点击继续播放');
            });
        }
        audio.onerror = () => { if (ai === state) fail(); };
        audio.onplaying = () => {
            if (ai !== state) return;
            if (state.paused) return;
            display(1);
            if (waitingForSpeed) pump();
            else feedback.textContent = playing + ' · ' + aiName;
            state.scheduleAhead();
        };
        audio.onended = () => {
            if (ai !== state) return;
            URL.revokeObjectURL(state.url);
            state.url = null;
            advance();
        };
        function advance() {
            position = ++cursor;
            if (cursor === lines.length) {
                releaseAI();
                position = 0;
                display(0);
                continueBook();
            } else {
                // On underrun rebuild a short lead rather than restarting after each sentence.
                buffering = bridged || !buffer.available(cursor);
                pump();
            }
        }
        state.resume = () => {
            state.paused = false;
            if (state.url) audio.play().catch(() => { if (ai === state && !state.paused) fail(); });
            pump();
        };
        updateControls();
        function begin(items) {
            if (ai !== state || !restoring) return;
            restoring = false;
            buffer.restore(items);
            pump();
        }
        // Storage may be unavailable or blocked. Do not hold playback hostage.
        restoreChapter(selected, lines).then(begin);
        setTimeout(() => begin([]), 750);
    }
    function toggleAI() {
        if (locked || !content.innerText.trim()) return display(0, labels[4]);
        if (!ai) return playAI();
        if (ai.paused) return ai.resume();
        ai.paused = true;
        ai.cancelBridge();
        ai.audio.pause();
        display(2);
        ai.refresh();
    }
    function listVoices() {
        voices = (synth?.getVoices() || []).filter(v => (english ? /^en\b/i : /^(zh|cmn|yue)\b/i).test(v.lang.replaceAll('_','-')));
        voices.sort((a,b) => priority(a) - priority(b));
        voice.replaceChildren(new Option(auto, ''));
        for (const model of models) {
            if (english || !model.installed) continue;
            const group = document.createElement('optgroup');
            group.label = model.name + (tw ? ' · 離線 AI' : ' · 离线 AI');
            for (const [id, name] of Object.entries(model.voices)) group.append(new Option(name, id));
            voice.append(group);
        }
        pitch.disabled = usesAI();
        dialog.querySelector('#speech-pitches').hidden = usesAI();
        pitch.parentElement.hidden = usesAI();

        const groups = new Map();
        for (const v of voices) {
            const label = v.lang + ' · ' + (v.localService ? local : online);
            if (!groups.has(label)) {
                const group = document.createElement('optgroup');
                group.label = label;
                groups.set(label, group);
                voice.append(group);
            }
            groups.get(label).append(new Option(voiceName(v), v.voiceURI));
        }
        showAutomaticVoice();
        if (selected && !usesAI() && !voices.some(v => v.voiceURI === selected)) {
            voice.add(new Option(missing, selected));
        }
        voice.value = selected;
    }
    function chooseVoice(automatic = false) {
        const manual = !automatic && voices.find(v => selected && v.voiceURI === selected);
        if (manual) return manual;
        const matches = voices.filter(v => sameLocale(v) && (!localOnly || v.localService));
        return matches.find(natural) || matches.find(v => v.default) || matches[0];
    }
    synth?.addEventListener?.('voiceschanged', listVoices);
    voice.onchange = () => {
        cancelPreview();
        feedback.textContent = '';
        const wasAI = usesAI();
        const wasPlaying = !!(current || between || (ai && !ai.paused));
        const wanted = voice.value;
        if (wasAI || modelOf(wanted)) reset();
        selected = wanted;
        localOnly = false;
        save(voiceKey, selected);
        preloadSample();
        if (wasAI || usesAI()) {
            listVoices();
            if (wasPlaying) button.click();
            return;
        }
        showAutomaticVoice();
        if (current) { stop(); play(); }
    };
    for (const input of [rate, pitch]) {
        const isRate = input === rate;
        const presets = dialog.querySelector(isRate ? '#speech-speeds' : '#speech-pitches');
        const property = isRate ? 'rate' : 'pitch';
        // Commit on release so dragging does not repeatedly cancel the same sentence.
        function apply() {
            if (ai && isRate) ai.refresh();
            if (clip && isRate) clip.playbackRate = Number(rate.value);
            if (current && current[property] !== Number(input.value)) {
                stop();
                play();
            }
        }
        input.onchange = apply;
        for (const n of isRate ? [1, 1.5, 2] : [0.5, 1, 1.5]) {
            const button = document.createElement('button');
            button.type = 'button';
            button.value = String(n);
            button.textContent = n + '×';
            button.onclick = () => {
                input.value = button.value;
                input.dispatchEvent(new Event('input'));
                apply();
            };
            presets.append(button);
        }
        const value = read(input.id);
        if (value) input.value = value;
        const update = () => {
            input.previousElementSibling.textContent = Number(input.value).toFixed(2) + '×';
            for (const preset of presets.children) {
                preset.setAttribute('aria-pressed', String(preset.value === input.value));
            }
        };
        update();
        input.oninput = () => { update(); save(input.id, input.value); };
    }
    next.checked = read('next') === 'true';
    next.onchange = () => {
        save('next', next.checked);
        if (next.checked) ai?.scheduleAhead();
        else ai?.cancelAhead();
    };
    const stopButton = dialog.querySelector('#speech-stop');
    const stopListen = english ? 'Stop preview' : tw ? '停止試聽' : '停止试听';
    function updateControls() {
        preview.textContent = sampleSpeech ? stopListen : listen;
        stopButton.disabled = !ai && !sampleSpeech && !chunks.length;
    }
    options.onclick = () => {
        listVoices();
        updateControls();
        dialog.showModal();
        preloadSample();
    };
    dialog.querySelector('details').addEventListener('toggle', event => {
        if (event.target.open) dialog.scrollTop = dialog.scrollHeight;
        else dialog.scrollTop = 0;
    });
    dialog.querySelector('#speech-done').onclick = () => dialog.close();
    stopButton.onclick = () => {
        if (sampleSpeech) return cancelPreview();
        reset();
        dialog.close();
    };

    let chunks = [], index = 0, offset = 0, current = null, timer;
    const icons = [
        '<path d="M11 4 5.5 9H2v6h3.5l5.5 5zM15 8a6 6 0 0 1 0 8M18 5a10 10 0 0 1 0 14"/>',
        '<path d="M8 5v14M16 5v14" stroke-width="3.5"/>',
        '<path d="M6 4v16l13-8z" fill="currentColor"/>'
    ];
    function display(state, message = '') {
        button.title = labels[state];
        button.setAttribute('aria-label', labels[state]);
        button.innerHTML = '<svg width="19" height="19" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linejoin="round" stroke-linecap="round" style="vertical-align:middle" aria-hidden="true">' + icons[state] + '</svg>';
        if (menu && !bar) button.append(labels[state]);
        button.classList.toggle('playing', state === 1);
        updateControls();
        notice.textContent = message;
        feedback.textContent = message;
    }
    // One reusable sample for the selected pack voice, independent of chapter inference.
    let sampleSpeech, sampleTimer, clip, clipVoice;
    function preloadSample() {
        const id = usesAI() ? selected : null;
        if (id === clipVoice && !clip?.error) return;
        if (clip) {
            clip.removeAttribute('src');
            clip.load();
        }
        clipVoice = id;
        clip = id ? new Audio('/novel-ui/previews/' + id + '.wav?v=1') : null;
        if (clip) clip.preload = 'auto';
    }
    function cancelPreview() {
        if (!sampleSpeech) return;
        const active = sampleSpeech;
        sampleSpeech = null;
        clearTimeout(sampleTimer);
        if (active === clip) {
            clip.onended = clip.onerror = clip.onplaying = null;
            clip.pause();
        } else synth.cancel();
        feedback.textContent = '';
        updateControls();
    }
    function playSample() {
        if (ai && !ai.paused) toggleAI();
        preloadSample();
        const audio = clip;
        const name = modelOf(selected).voices[selected];
        const finish = reason => {
            if (sampleSpeech !== audio || audio.onended !== done) return;
            cancelPreview();
            feedback.textContent = (reason ? errorText(reason) : finished) + ' · ' + name;
        };
        const done = () => finish();
        sampleSpeech = audio;
        updateControls();
        feedback.textContent = pending + ' · ' + name;
        audio.onended = done;
        audio.onerror = () => finish('network');
        audio.onplaying = () => { feedback.textContent = playing + ' · ' + name; };
        audio.currentTime = 0;
        audio.playbackRate = Number(rate.value);
        sampleTimer = setTimeout(() => finish('timeout'), 15000);
        audio.play().catch(e => finish(e.name === 'NotAllowedError' ? 'not-allowed' : 'network'));
    }
    dialog.addEventListener('close', cancelPreview);
    preview.onclick = () => {
        if (sampleSpeech) return cancelPreview();
        if (usesAI()) return playSample();
        if (!synth || !window.SpeechSynthesisUtterance) {
            feedback.textContent = labels[3];
            return;
        }
        listVoices();
        const speaker = chooseVoice();
        if (selected && !speaker) {
            feedback.textContent = missing;
            return;
        }
        if (current || between) {
            between = false;
            stop();
            display(2);
        }
        const u = new SpeechSynthesisUtterance(sample);
        sampleSpeech = u;
        updateControls();
        if (speaker) u.voice = speaker;
        u.lang = speaker?.lang || locale;
        u.rate = Number(rate.value);
        u.pitch = Number(pitch.value);
        const name = voiceName(speaker);
        feedback.textContent = pending + ' · ' + name;
        const finish = reason => {
            if (sampleSpeech !== u) return;
            clearTimeout(sampleTimer);
            sampleSpeech = null;
            updateControls();
            const device = reason && speaker?.localService === false &&
                voices.find(v => sameLocale(v) && v.localService);
            const tip = device ? (english ? ' · Try ' : tw ? ' · 可試用本機音色 ' : ' · 可试用本地音色 ') + voiceName(device) : '';
            feedback.textContent = (reason ? errorText(reason) : finished) + ' · ' + name + tip;
        };
        u.onstart = () => {
            if (sampleSpeech === u) feedback.textContent = playing + ' · ' + name;
        };
        u.onend = () => finish();
        u.onerror = e => finish(e.error || 'error');
        sampleTimer = setTimeout(() => {
            if (sampleSpeech !== u) return;
            finish('timeout');
            synth.cancel();
        }, 15000);
        try { synth.speak(u); } catch (e) { finish(e.name); }
    };
    function stop() {
        clearTimeout(timer);
        if (current) {
            current = null;
            synth.cancel();
        }
    }
    // Keep closing quotes with the dialogue and give paragraph breaks a longer pause.
    function splitText(text) {
        const result = [];
        const segmenter = typeof Intl.Segmenter === 'function'
            ? new Intl.Segmenter(locale, {granularity:'sentence'}) : null;
        for (const line of text.split(/\n+/)) {
            if (!line.trim()) continue;
            const sentences = segmenter ? Array.from(segmenter.segment(line), s => s.segment)
                : line.match(/[^。！？.!?]*[。！？.!?]+[”’」』"']*|[^。！？.!?]+$/gu);
            for (const sentence of sentences || []) {
                const parts = sentence.trim().match(/.{1,100}(?:\s|[,，、；;：:]|$)|.{1,100}/gu) || [];
                for (const part of parts) {
                    if (part.trim()) result.push({text:part.trim(), pause:0});
                }
                if (result.length) result[result.length - 1].pause = /[”’」』"']$/.test(sentence.trim()) ? 160 : 80;
            }
            if (result.length) result[result.length - 1].pause = 260;
        }
        return result;
    }
    let between = false;
    function play() {
        between = false;
        if (index >= chunks.length) {
            chunks = [];
            display(0);
            continueBook();
            return;
        }
        const part = chunks[index].text.slice(offset);
        const utterance = new SpeechSynthesisUtterance(part);
        current = utterance;
        utterance.lang = locale;
        utterance.rate = Number(rate.value);
        utterance.pitch = Number(pitch.value);
        const speaker = chooseVoice();
        if (selected && !speaker) {
            current = null;
            display(2, missing);
            return;
        }
        if (speaker) {
            utterance.lang = speaker.lang;
            utterance.voice = speaker;
        }
        const start = offset;
        utterance.onboundary = event => {
            if (current === utterance && event.charIndex < part.length) offset = start + event.charIndex;
        };
        utterance.onend = () => {
            if (current !== utterance) return;
            clearTimeout(timer);
            current = null;
            const pause = chunks[index++].pause;
            offset = 0;
            if (index === chunks.length) return play();
            between = true;
            timer = setTimeout(play, pause / utterance.rate);
        };
        const fail = event => {
            if (current !== utterance) return;
            stop();
            const reason = event?.error || 'timeout';
            const detail = errorText(reason) + ' · ' + voiceName(speaker);
            if (!selected && !localOnly && speaker?.localService === false) {
                localOnly = true;
                fallbackReason = reason;
                showAutomaticVoice();
                return play();
            }
            display(2, detail);
        };
        utterance.onerror = fail;
        utterance.onstart = () => {
            if (current !== utterance) return;
            clearTimeout(timer);
            feedback.textContent = playing + ' · ' + voiceName(speaker);
        };
        display(1);
        feedback.textContent = pending + ' · ' + voiceName(speaker);
        timer = setTimeout(fail, 12000);
        try {
            synth.speak(utterance);
        } catch (error) { fail({error:error.name}); }
    }

    // Only a completed chapter can arm the immediately following page in this tab.
    const pendingKey = 'novel.speech.pending';
    function nextPath() {
        const here = location.pathname.match(/^\/(?:(en|zh-tw|zh-cn)\/)?book\/(\d+)\/(\d+)\.html$/);
        if (!here || !next.checked) return;
        const href = document.querySelector('.nextPageBox a.next, .indexDiv a:last-of-type')?.getAttribute('href') || '';
        const match = href.match(/^javascript:enterNextIndexPage\('(\d+)',\s*'(\d+)'\);?$/) ||
            href.match(/^\/(?:(?:en|zh-tw|zh-cn)\/)?book\/(\d+)\/(\d+)\.html$/);
        if (!match || match[1] !== here[2] || match[2] === '0' || match[2] === here[3]) return;
        return location.pathname.replace(/\d+\.html$/, match[2] + '.html');
    }
    function continueBook() {
        const path = nextPath();
        if (!path) return;
        try {
            sessionStorage.setItem(pendingKey, JSON.stringify({path, expires:Date.now() + 60000}));
            location.assign(path);
        } catch (_) { /* Disabled session storage: do not leave the current page. */ }
    }

    const content = document.querySelector('#chaptercontent,#showReading');
    const locked = !content || document.getElementById('showBooking');
    function translating() {
        return english && /[\u3400-\u9fff]/.test(content.innerText) &&
            document.getElementById('novel-translation-status')?.textContent;
    }
    let waiting;
    function reset() {
        releaseAI();
        position = 0;
        cancelPreview();
        clearTimeout(waiting);
        stop();
        chunks = [];
        between = false;
        display(0);
    }
    button.addEventListener('click', () => {
        clearTimeout(waiting);
        if (usesAI()) return toggleAI();
        if (!synth || !window.SpeechSynthesisUtterance) return display(0, labels[3]);
        if (current || between) {
            between = false;
            stop();
            display(2);
            return;
        }
        if (!chunks.length) {
            const text = !locked && content.innerText.trim();
            if (!text) return display(0, labels[4]);
            if (translating()) return display(0, labels[6]);
            localOnly = false;
            chunks = splitText(text);
            if (!chunks.length) return display(0, labels[4]);
            index = offset = 0;
        }
        listVoices();
        play();
    });
    function schedulePreload() {
        if (locked || !content.textContent.trim()) return;
        if (window.requestIdleCallback) window.requestIdleCallback(preload, {timeout:5000});
        else setTimeout(preload, 1500);
    }
    if (document.readyState === 'complete') schedulePreload();
    else window.addEventListener('load', schedulePreload, {once:true});
    window.addEventListener('pagehide', reset);
    display(0);
    try {
        const pending = JSON.parse(sessionStorage.getItem(pendingKey) || 'null');
        sessionStorage.removeItem(pendingKey);
        if (pending?.path === location.pathname && next.checked && !locked) {
            const start = () => {
                if (!next.checked) return;
                if (Date.now() >= pending.expires) return display(0, labels[6]);
                if (translating() && !document.querySelector('#novel-translation-status button')) {
                    waiting = setTimeout(start, 400);
                } else button.click();
            };
            start();
        }
    } catch (_) { /* Manual playback remains available. */ }
})();
