// A slot is null while it is rendering. Only consume contiguous results, even
// when a later (shorter) sentence finishes before the current one.
export function speechBuffer(url, lines, sampleRate, ready, fail, encode, initialLimit, autoMax = 0) {
    const slots = new Map();
    let rendered = 0, elapsed = 0, samples = 0;
    function store(index, pcm) {
        slots.set(index, {duration:pcm.length / sampleRate, audio:encode(pcm, sampleRate)});
    }
    const workers = new Set();
    let limit = initialLimit;
    let measured = 0, trial, windowStart, audioSeconds = 0, completed = 0;
    // Measure total audio produced per wall-clock second under sustained load.
    // Skip model startup, pauses and the partially occupied end of a chapter.
    function resetWindow() {
        windowStart = undefined;
        audioSeconds = completed = 0;
    }
    function tune(rate) {
        if (completed < Math.max(4, 2 * limit)) return;
        const elapsedMs = performance.now() - windowStart;
        if (elapsedMs < 1000) return;
        measured = audioSeconds * 1000 / elapsedMs;
        resetWindow();
        if (!autoMax) return;
        const target = rate / 0.85;
        if (trial && measured < trial.speed * 1.05 && measured < target) {
            // Extra workers did not help. Avoid repeatedly trying the same level.
            limit = autoMax = trial.limit;
            measured = trial.speed;
            trimIdle();
        } else if (measured < target && limit < autoMax) {
            trial = {limit, speed:measured};
            limit = Math.min(autoMax, limit + Math.ceil(limit / 3));
            return;
        } else if (limit > 1 && measured * (limit - 1) / limit > target * 1.3) {
            limit--;
            measured *= limit / (limit + 1);
            trimIdle();
        }
        trial = null;
    }
    function backOff() {
        limit = Math.min(limit, workers.size);
        autoMax = measured = 0;
        trial = null;
        resetWindow();
    }
    // Limit concurrent model loads, including next-chapter prefetch.
    const loaded = () => [...workers].filter(job => job.loaded).length;
    const capacity = () => Math.min(limit, loaded() + 4);
    const speed = () => measured || (elapsed ? Math.min(limit, loaded()) * rendered / elapsed : 0);
    let disposed = false, ahead, idleTimer, nextIndex = 0;
    function setLimit(value, maximum = 0) {
        if (disposed || (value === limit && maximum === autoMax)) return;
        limit = value;
        autoMax = maximum;
        measured = 0;
        trial = null;
        resetWindow();
        rendered = elapsed = samples = 0;
        trimIdle();
        ready();
    }
    // Drain in-flight sentences when scaling down. Never reassign a running index.
    function trimIdle() {
        for (const job of workers) {
            if (workers.size <= limit) break;
            if (job.index === null) retire(job);
        }
    }
    function restore(items) {
        if (disposed) return;
        for (const {index, pcm} of items) {
            if (!slots.has(index)) store(index, pcm);
        }
    }
    function setAhead(chapter) {
        ahead = chapter;
        nextIndex = 0;
    }
    // Base the initial lead on playable time, not the number of sentences.
    const warmSeconds = 30;
    function canStart(from, rate) {
        const count = available(from);
        const remaining = lines.length - from;
        if (count === remaining) return true;
        if (rate > 1 || !count) return false;
        const duration = seconds(from);
        const lead = duration / rate;
        if (lead < warmSeconds) return false;
        if (samples < 3 || !elapsed) return true;
        // Estimated wall time for the unsynthesized tail, with headroom for competing CPU use.
        const throughput = 0.85 * speed();
        const tail = duration / count * (remaining - count);
        return lead + tail / rate >= tail / throughput;
    }
    function retire(job) {
        workers.delete(job);
        clearTimeout(job.timer);
        job.worker.terminate();
    }
    function spawn() {
        const worker = new Worker(url);
        const job = {worker, index:null};
        workers.add(job);
        function failed(reason) {
            if (!workers.has(job)) return;
            if (job.chapter) {
                if (ahead === job.chapter) setAhead(null);
                limit = Math.min(limit, Math.max(1, workers.size - 1));
                retire(job);
                ready();
                return;
            }
            slots.delete(job.index);
            retire(job);
            // Retry the missing sentence with fewer workers if memory is tight.
            backOff();
            if (limit) ready();
            else fail(reason);
        }
        worker.onerror = () => failed();
        worker.onmessage = ({data}) => {
            if (!workers.has(job)) return;
            clearTimeout(job.timer);
            if (data.error || !data.pcm?.length) return failed(data.error);
            job.loaded = true;
            if (!job.chapter) {
                if (slots.has(job.index)) store(job.index, data.pcm);
                rendered += data.pcm.length / sampleRate;
                elapsed += (performance.now() - job.started) / 1000;
                samples++;
                if (windowStart !== undefined) {
                    audioSeconds += data.pcm.length / sampleRate;
                    completed++;
                }
            } else if (job.chapter === ahead) ahead.save(job.index, data.pcm);
            job.chapter = null;
            job.index = null;
            trimIdle();
            ready();
        };
        job.run = (i, chapter) => {
            job.index = i;
            job.started = performance.now();
            job.chapter = chapter;
            if (!chapter) slots.set(i, null);
            job.timer = setTimeout(failed, 120000);
            worker.postMessage({action:'render', text:(chapter ? chapter.lines : lines)[i]});
        };
        return job;
    }
    function fill(from, paused, rate = 1) {
        if (disposed) return;
        tune(rate);
        // A hard PCM cutoff would deadlock whole-chapter playback. Keep WAV blobs
        // instead of Float32 arrays and release each one as soon as it is consumed.
        for (let i = from; i < lines.length; i++) {
            if (slots.has(i)) continue;
            let job = Array.from(workers).find(w => w.index === null);
            if (!job) {
                if (workers.size >= capacity()) break;
                try { job = spawn(); }
                catch (_) {
                    backOff();
                    if (!limit) fail();
                    break;
                }
            }
            job.run(i);
        }
        const saturated = workers.size === limit &&
            [...workers].every(job => job.loaded && !job.chapter && job.index !== null);
        if (!saturated) resetWindow();
        else if (windowStart === undefined) windowStart = performance.now();
        if (from + available(from) < lines.length) return;
        if (paused) return releaseIdle();
        // Allow the next chapter request time to arrive, then free unused models.
        if (!ahead || nextIndex >= ahead.lines.length) {
            if (workers.size && !idleTimer) idleTimer = setTimeout(releaseIdle, 10000);
            return;
        }
        clearTimeout(idleTimer);
        idleTimer = null;
        // A completely cached chapter may not have needed any workers yet.
        while (workers.size < Math.min(capacity(), ahead.lines.length - nextIndex)) {
            try { spawn(); } catch (_) { limit = Math.max(1, workers.size); break; }
        }
        // Reuse idle sessions only after every remaining sentence is ready.
        for (const job of workers) {
            if (job.index === null && nextIndex < ahead.lines.length) job.run(nextIndex++, ahead);
        }
    }
    function available(from) {
        let count = 0;
        while (slots.get(from + count)) count++;
        return count;
    }
    function seconds(from) {
        let duration = 0;
        while (slots.get(from)) duration += slots.get(from++).duration;
        return duration;
    }
    function take(index) {
        const slot = slots.get(index);
        slots.delete(index);
        return slot.audio;
    }
    function releaseIdle() {
        clearTimeout(idleTimer);
        idleTimer = null;
        resetWindow();
        for (const job of workers) {
            if (job.index === null) retire(job);
        }
    }
    function dispose() {
        disposed = true;
        clearTimeout(idleTimer);
        for (const job of workers) retire(job);
        slots.clear();
    }
    return {
        discard: index => slots.delete(index),
        fill, available, seconds, canStart, take, dispose, restore, setAhead, setLimit, warmSeconds,
        get limit() { return limit; },
        get speed() { return speed(); },
        get active() { return [...workers].filter(job => job.index !== null).length; }
    };
}
