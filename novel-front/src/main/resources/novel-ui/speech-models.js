// Offline packs share the same storage and worker across themes and languages.
export const workerUrl = voice => '/novel-ui/melo-v1/worker.js?v=6&voice=' + encodeURIComponent(voice);

export function setupModels({dialog, english, tw, read, save, onChange}) {
    const label = (cn, traditional, en) => english ? en : tw ? traditional : cn;
    const supported = typeof Worker !== 'undefined' && typeof WebAssembly !== 'undefined' &&
        typeof BigInt64Array !== 'undefined' && 'indexedDB' in window;
    const voices = {};
    for (const [id, name, traditional] of [
        ['zf_xiaoxiao','晓晓','曉曉'], ['zf_xiaobei','晓贝','曉貝'], ['zf_xiaoni','晓妮','曉妮'], ['zf_xiaoyi','晓伊','曉伊'],
        ['zm_yunxi','云希','雲希'], ['zm_yunjian','云健','雲健'], ['zm_yunyang','云扬','雲揚'], ['zm_yunxia','云夏','雲夏']
    ]) {
        const gender = id.startsWith('zf_') ? '女' : '男';
        voices[id] = (tw ? traditional : name) + ' · ' + gender + (tw ? '聲' : '声');
    }
    const meloVoice = label('普通话女声','普通話女聲','Female');
    const models = [
        {name:'Kokoro', key:'kokoro', id:'kokoro-v1', rate:24000, mb:110, voices,
            description:label('4 女声 · 4 男声','4 女聲 · 4 男聲','4 female · 4 male')},
        {name:'MeloTTS', key:'model', id:'melo-v1', rate:44100, mb:67,
            description:meloVoice, voices:{'melo-v1':'Melo · ' + meloVoice}}
    ];
    const [primary] = models;
    const panel = document.createElement('section');
    panel.id = 'speech-install';
    panel.innerHTML = '<strong>' + label('离线 AI 语音','離線 AI 語音','Offline Mandarin voices') +
        '</strong><p>' + label('点击「下载」安装模型，未安装时使用浏览器朗读。','點擊「下載」安裝模型，未安裝時使用瀏覽器朗讀。',
        'Select Download to install a Mandarin voice pack. English uses browser voices.') + '</p>';
    dialog.querySelector('summary').after(panel);
    let transfer;
    function render() {
        for (const model of models) {
            const active = transfer?.model === model;
            const action = model.installed ? label('移除','移除','Remove') : label('下载','下載','Download');
            model.button.textContent = !active ? action : model.installed ? label('移除中','移除中','Removing') : label('取消','取消','Cancel');
            model.button.disabled = !supported || (!!transfer && (!active || model.installed));
            const state = model.installed ? label('已下载','已下載','Installed') : model.size;
            model.info.textContent = model.status || (supported ? model.description + ' · ' + state :
                label('浏览器不支持','瀏覽器不支援','Unsupported browser'));
        }
    }
    function cancel() {
        if (!transfer) return;
        transfer.worker.terminate();
        transfer.model.status = '';
        transfer = null;
        render();
    }
    function manage(model) {
        if (transfer) return cancel();
        const removing = model.installed;
        if (removing && !confirm(label('移除本浏览器中已下载的 ' + model.name + ' 语音模型？',
            '移除已下載的 ' + model.name + ' 語音模型？','Remove ' + model.name + ' from this browser?'))) return;
        let worker;
        function finish(ok) {
            if (worker && transfer?.worker !== worker) return;
            cancel();
            if (ok) {
                model.installed = !removing;
                save(model.key, removing ? '' : model.id);
                onChange(model, true);
            } else {
                model.status = label('操作失败，请检查网络与存储空间','操作失敗，請檢查網路與儲存空間','Check your network and storage.');
            }
            render();
        }
        try {
            worker = new Worker(workerUrl(model.firstVoice));
            transfer = {worker, model};
            model.status = removing ? label('正在移除…','正在移除…','Removing…') : label('准备下载…','準備下載…','Preparing…');
            render();
            worker.onmessage = ({data}) => {
                if (transfer?.worker !== worker) return;
                if (data.progress == null) return finish(data.done);
                model.info.textContent = data.progress + '% · ' + model.size;
            };
            worker.onerror = () => finish(false);
            worker.postMessage({action:removing ? 'remove' : 'install'});
        } catch (_) { finish(false); }
    }
    for (const model of models) {
        model.installed = supported && read(model.key) === model.id;
        model.firstVoice = Object.keys(model.voices)[0];
        model.size = label('约 ','約 ','') + model.mb + ' MB';
        const row = document.createElement('div');
        row.innerHTML = '<section><strong>' + model.name + '</strong><p role="status"></p></section><button type="button"></button>';
        model.info = row.querySelector('p');
        model.button = row.querySelector('button');
        model.button.onclick = () => manage(model);
        panel.append(row);
    }
    render();
    function sync() {
        for (const model of models) {
            const installed = supported && read(model.key) === model.id;
            if (installed === model.installed) continue;
            model.installed = installed;
            model.status = '';
            onChange(model, false);
            render();
        }
    }
    window.addEventListener('storage', event => {
        if (!event.key || models.some(m => event.key === 'novel.speech.' + m.key)) sync();
    });
    window.addEventListener('pageshow', sync);
    window.addEventListener('pagehide', cancel);
    function missing(model) {
        model.installed = false;
        save(model.key,'');
        model.status = tw ? '模型快取已清理，請重新下載。' : '模型缓存已清理，请重新下载。';
        render();
    }
    return {models, primary, missing};
}
