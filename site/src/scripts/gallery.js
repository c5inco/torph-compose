const byId = id => document.getElementById(id);
const root = document.documentElement;
const gallery = document.querySelector('main');
const samples = new Map();
const reduced = matchMedia('(prefers-reduced-motion: reduce)');
const systemLight = matchMedia('(prefers-color-scheme: light)');
const dialog = document.querySelector('dialog');
const form = dialog.querySelector('form');

const readStoredTheme = () => {
    try {
        return localStorage.getItem('starlight-theme');
    } catch {
        return null;
    }
};

let editing, slow = false;
const applyTheme = nextLight => {
    light = nextLight;
    root.classList.toggle('light', light);
    document.body.classList.toggle('light', light);
    byId('theme')?.setAttribute('aria-pressed', String(light));
};

const storedTheme = readStoredTheme();
let light = storedTheme === 'light' || (!storedTheme && systemLight.matches);
applyTheme(light);

if (window.__torphGalleryTimedOut) {
    root.classList.remove('loading');
    gallery.inert = false;
} else {
    gallery.inert = true;
}

systemLight.addEventListener('change', event => {
    const currentStored = readStoredTheme();
    if (currentStored === 'light' || currentStored === 'dark') return;
    applyTheme(event.matches);
    for (const { owner } of pool) if (owner && isOnScreen(owner)) render(owner);
});

for (const article of document.querySelectorAll('article')) {
    const name = article.id;
    const title = article.dataset.title || `${name}()`;
    const text = article.textContent;
    article.replaceChildren(byId('tile').content.cloneNode(true));
    article.querySelector('h2').textContent = title;
    const preview = article.querySelector('.preview');
    const fallback = preview.querySelector('.fallback');
    const sample = { name, title, article, preview, fallback, to: text };
    samples.set(name, sample);
    fallback.textContent = text;
    // Match previewStyle's 48px measurement and 72px cap before Wasm loads.
    // The widest preset line can be much longer than the visible one (e.g. Pop!).
    const measure = fallback.cloneNode();
    measure.removeAttribute('id');
    measure.setAttribute('aria-hidden', 'true');
    measure.classList.add('measure');
    measure.textContent = article.dataset.fit || '';
    preview.append(measure);
    const fit = () => {
        const width = Math.max(fallback.offsetWidth, measure.offsetWidth);
        if (!width || !fallback.offsetHeight) return;
        const ratio = Math.min(1.5, preview.clientWidth * .88 / width,
            preview.clientHeight * .87 / fallback.offsetHeight);
        fallback.style.transform = `scale(${ratio})`;
    };
    const size = new ResizeObserver(fit);
    size.observe(preview);
    size.observe(fallback);
    size.observe(measure);
    for (const [selector, label, action] of [
        ['.again', 'Replay', () => render(sample, true)],
        ['.next', 'Next', () => advance(sample)],
        ['.edit', 'Edit', event => edit(sample, event.currentTarget)],
    ]) {
        const button = article.querySelector(selector);
        button.setAttribute('aria-label', `${label} ${name}`);
        button.onclick = action;
    }
    preview.onclick = () => edit(sample, preview);
}

// A viewport owns its WebGL context for the page lifetime. Android Chrome caps
// active WebGL contexts at 8 per page (16 on desktop), so keep mobile/Android
// pools within 8 and recycle the oldest offscreen slot only on demand.
const limit = /Android/i.test(navigator.userAgent) || matchMedia('(pointer: coarse)').matches ? 8 : 10;
const pool = [];
const pending = new Set();
let clock = 0;
let flushScheduled = false;

function detach(sample) {
    const slot = sample.slot;
    if (!slot) return;
    sample.preview.classList.remove('ready');
    slot.host.remove();
    slot.draw('', '', '', 0, false, false, false, false, () => {});
    slot.owner = sample.slot = null;
}

function acquire(sample, force = false) {
    sample.lastSeen = ++clock;
    if (sample.slot) return sample.slot;
    let slot = pool.find(item => !item.owner);
    if (!slot && pool.length === limit) {
        const incomingOnScreen = isOnScreen(sample);
        slot = pool.reduce((best, item) => {
            if (!best) return item;
            const bestOnScreen = Boolean(best.owner && isOnScreen(best.owner));
            const itemOnScreen = Boolean(item.owner && isOnScreen(item.owner));
            if (bestOnScreen !== itemOnScreen) return itemOnScreen ? best : item;
            const bestVis = Boolean(best.owner?.visible);
            const itemVis = Boolean(item.owner?.visible);
            if (bestVis !== itemVis) return itemVis ? best : item;
            return (item.owner?.lastSeen ?? 0) < (best.owner?.lastSeen ?? 0) ? item : best;
        }, null);
        // Defer prewarming a near-fold tile if it would evict an actually on-screen tile.
        if (!force && !incomingOnScreen && slot?.owner && isOnScreen(slot.owner)) {
            return null;
        }
        const previous = slot.owner;
        if (previous) {
            previous.preview.classList.remove('ready');
            previous.slot = null;
        }
        sample.preview.append(slot.host);
    } else if (!slot) {
        const host = document.createElement('span');
        host.className = 'surface';
        host.inert = true;
        sample.preview.append(host);
        slot = { host, draw: mount(host), light };
        pool.push(slot);
    } else {
        sample.preview.append(slot.host);
    }
    slot.owner = sample;
    sample.slot = slot;
    return slot;
}

function render(sample, play = false, rewind = play, force = play) {
    const { name, from, to, duration, preview, fallback, article } = sample;
    fallback.textContent = to;
    preview.setAttribute('aria-label', `Edit ${name}: ${to}`);
    article.querySelector('.duration').textContent = `${duration} ms`;
    if (!sample.slot && !play && !force) return;
    const slot = acquire(sample, force);
    if (!slot) return;
    slot.light = light;
    slot.draw(name, from, to, duration, slow, light, play && !reduced.matches, rewind, () => {
        if (slot.owner !== sample) return;
        // Compose creates its shadow DOM asynchronously. Context loss stays inside it.
        if (!slot.canvas) {
            slot.canvas = slot.host.querySelector('div > div')?.shadowRoot?.querySelector('canvas');
            slot.canvas?.addEventListener('webglcontextlost', unavailable);
        }
        preview.classList.add('ready');
        revealIfReady();
    });
}

function advance(sample) {
    const wasReady = Boolean(sample.slot && sample.preview.classList.contains('ready'));
    sample.from = sample.to;
    sample.index = (sample.index + 1) % sample.values.length;
    sample.to = sample.values[sample.index];
    render(sample, true, !wasReady);
}

function isOnScreen(sample) {
    const rect = sample.article.getBoundingClientRect();
    return rect.bottom > 68 && rect.top < innerHeight;
}

function scheduleFlush() {
    if (flushScheduled) return;
    flushScheduled = true;
    requestAnimationFrame(() => {
        flushScheduled = false;
        if (!mount) return;
        const ordered = [...pending].sort((a, b) => Number(isOnScreen(b)) - Number(isOnScreen(a)));
        let mounted = 0;
        for (const sample of ordered) {
            pending.delete(sample);
            if (!sample.visible || sample.slot) continue;
            if (!acquire(sample, false)) continue;
            render(sample);
            if (++mounted >= 2) break;
        }
        if (pending.size) scheduleFlush();
    });
}

// Exclude the 68px sticky header and pre-warm 40px below the fold once live.
const observer = new IntersectionObserver(entries => {
    for (const entry of entries) {
        const sample = samples.get(entry.target.id);
        sample.visible = entry.isIntersecting;
        if (!entry.isIntersecting) {
            pending.delete(sample);
            continue;
        }
        sample.lastSeen = ++clock;
        if (sample.slot) {
            if (sample.slot.light !== light) render(sample);
        } else if (root.classList.contains('loading')) {
            if (isOnScreen(sample) && pool.length < limit) {
                acquire(sample);
                render(sample);
            } else if (pool.length < limit) {
                pending.add(sample);
            }
        } else {
            pending.add(sample);
            scheduleFlush();
        }
    }
    revealIfReady();
}, { rootMargin: '-68px 0px 40px' });

function fill(from, to, duration) {
    form.elements.start.value = from;
    form.elements.end.value = to;
    form.elements.duration.value = duration;
}

function edit(sample, opener) {
    editing = sample;
    byId('title').textContent = sample.title;
    dialog.querySelector('p').textContent = sample.blurb;
    dialog.querySelector('pre').textContent = sample.code;
    dialog.querySelector('details').open = false;
    byId('copy').textContent = 'Copy Kotlin';
    fill(sample.from, sample.to, sample.duration);
    // WebKit doesn't focus a clicked button, so the dialog has no return target.
    opener.focus({ preventScroll: true });
    dialog.showModal();
}
byId('close').onclick = () => dialog.close();
byId('reset').onclick = () => fill(editing.values[0], editing.values[1], editing.defaultDuration);
byId('copy').onclick = async () => {
    try {
        await navigator.clipboard.writeText(editing.code);
        byId('copy').textContent = 'Copied';
    } catch {
        byId('copy').textContent = 'Select the code to copy manually';
    }
};
form.onsubmit = event => {
    event.preventDefault();
    window.torph.play(editing.name, form.elements.start.value, form.elements.end.value,
        form.elements.duration.valueAsNumber);
    dialog.close();
};

byId('theme').onclick = () => {
    applyTheme(!light);
    try {
        localStorage.setItem('starlight-theme', light ? 'light' : 'dark');
    } catch {}
    for (const { owner } of pool) if (owner && isOnScreen(owner)) render(owner);
};
byId('speed').onclick = () => {
    slow = !slow;
    byId('speed').setAttribute('aria-pressed', String(slow));
    byId('speed').textContent = slow ? '0.5×' : '1×';
};
byId('all').onclick = () => {
    for (const { owner } of pool) if (owner && isOnScreen(owner)) render(owner, true, true);
};

let mount;
const timeout = setTimeout(unavailable, 30000);
// Disarm the inline bootstrap watchdog only after setup completes and the runtime timeout is armed.
window.__torphGalleryReady = true;
if (window.__torphGalleryBootstrapTimer) {
    clearTimeout(window.__torphGalleryBootstrapTimer);
}
function redrawVisible() {
    if (!root.classList.contains('live') || document.hidden) return;
    for (const { owner } of pool) if (owner && isOnScreen(owner)) render(owner);
}
document.addEventListener('visibilitychange', redrawVisible);

function revealIfReady() {
    if (!root.classList.contains('loading') || !pool.length) return;
    if (pool.some(slot => slot.owner && !slot.owner.preview.classList.contains('ready'))) return;
    clearTimeout(timeout);
    root.classList.replace('loading', 'live');
    gallery.inert = false;
    byId('status').textContent = '';
    for (const button of document.querySelectorAll('header button, article button')) button.disabled = false;
    // The first WebGL frame may have been discarded while the loader covered it.
    requestAnimationFrame(redrawVisible);
    if (pending.size) scheduleFlush();
}
function unavailable() {
    if (!root.classList.contains('loading') && !root.classList.contains('live')) return;
    clearTimeout(timeout);
    observer.disconnect();
    pending.clear();
    mount = null;
    dialog.close();
    for (const { owner } of pool) if (owner) detach(owner);
    for (const button of document.querySelectorAll('header button:not(#theme), article button')) button.disabled = true;
    root.classList.remove('loading', 'live');
    gallery.inert = false;
    byId('status').textContent = 'Static previews · animations unavailable';
}

window.__torphWasmBase = '/wasm/';
window.torph = {
    play(name, from, to, duration) {
        const sample = samples.get(name);
        if (!mount || !sample || ![from, to].every(value => typeof value === 'string' && value.length > 0 && value.length <= 240)
            || !Number.isInteger(duration) || duration < 50 || duration > 5000) return false;
        Object.assign(sample, { from, to, duration, index: sample.values.indexOf(to) });
        render(sample, Boolean(sample.visible), true);
        return true;
    },
    register(name, values, duration, blurb, code) {
        const sample = samples.get(name);
        if (!sample) return;
        Object.assign(sample, { values, index: 1, from: values[0], to: values[1], duration,
            defaultDuration: duration, blurb, code });
        render(sample);
    },
    connect(factory) {
        if (!root.classList.contains('loading')) return;
        mount = factory;
        for (const sample of samples.values()) observer.observe(sample.article);
    },
    unavailable,
};
function hasWebGL() {
    try {
        const canvas = document.createElement('canvas');
        const gl = canvas.getContext('webgl2') || canvas.getContext('webgl');
        if (!gl) return false;
        gl.getExtension('WEBGL_lose_context')?.loseContext();
        return true;
    } catch {
        return false;
    }
}

if (window.__torphGalleryTimedOut) {
    unavailable();
} else if (window.WebAssembly && window.Intl?.Segmenter && hasWebGL()) {
    const script = document.createElement('script');
    script.src = '/wasm/gallery.js';
    script.onerror = unavailable;
    window.addEventListener('unhandledrejection', () => { if (!mount) unavailable(); });
    document.head.append(script);
} else unavailable();
