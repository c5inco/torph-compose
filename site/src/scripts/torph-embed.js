// Shared lazy Compose Wasm preview runtime for landing and documentation pages.
// Auto-loads /wasm/gallery.js on scroll (IntersectionObserver) on desktop and mobile,
// stays strictly static under prefers-reduced-motion, and enforces a strict doc-page
// WebGL slot cap (2 on Android/touch, 4 on desktop).

const reduced = matchMedia('(prefers-reduced-motion: reduce)');
const isMobile = /Android/i.test(navigator.userAgent) || matchMedia('(pointer: coarse)').matches;
const limit = isMobile ? 2 : 4;

const widgets = new Set();
const registry = new Map();
const pool = [];
const pending = new Set();

let clock = 0;
let mount = null;
let booting = false;
let failed = false;
let timeoutId = null;
let flushScheduled = false;

const isLightTheme = () => document.documentElement.dataset.theme === 'light';

function isOnScreen(widget) {
  const rect = widget.root.getBoundingClientRect();
  return rect.bottom > 0 && rect.top < innerHeight;
}

function updateAccessibleValue(widget, announce = false) {
  const value = widget.to ?? widget.fallback.textContent ?? '';
  const baseLabel = widget.baseAriaLabel || 'Advance preview';
  widget.preview.setAttribute('aria-label', `${baseLabel}: ${value}`);
  if (announce && widget.announceEl) {
    widget.announceEl.textContent = `${widget.demoId}: ${value}`;
  }
}

function setupFallbackFit(widget) {
  const { preview, fallback, measure } = widget;
  const fit = () => {
    const width = Math.max(fallback.offsetWidth, measure.offsetWidth);
    if (!width || !fallback.offsetHeight) return;
    const ratio = Math.min(
      1.5,
      (preview.clientWidth * 0.88) / width,
      (preview.clientHeight * 0.84) / fallback.offsetHeight,
    );
    fallback.style.transform = `scale(${ratio})`;
  };
  const ro = new ResizeObserver(fit);
  ro.observe(preview);
  ro.observe(fallback);
  ro.observe(measure);
  widget.fit = fit;
}

function setWidgetStatus(widget, text) {
  if (widget.statusEl) widget.statusEl.textContent = text;
}

function setControlsEnabled(widget, enabled) {
  widget.preview.disabled = !enabled;
  for (const btn of widget.controls) btn.disabled = !enabled;
}

function detach(widget) {
  const slot = widget.slot;
  if (!slot) return;
  if (slot.frameTimer) {
    clearTimeout(slot.frameTimer);
    slot.frameTimer = null;
  }
  widget.preview.classList.remove('ready');
  slot.host.remove();
  slot.draw('', '', '', 0, false, false, false, false, () => {});
  slot.owner = null;
  widget.slot = null;
}

function acquire(widget, force = false) {
  widget.lastSeen = ++clock;
  if (widget.slot) return widget.slot;
  let slot = pool.find((item) => !item.owner);
  if (!slot && pool.length === limit) {
    const incomingOnScreen = isOnScreen(widget);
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
    // Never let a prewarmed off-screen widget evict a widget currently on screen.
    if (!force && !incomingOnScreen && slot?.owner && isOnScreen(slot.owner)) {
      return null;
    }
    const previous = slot.owner;
    if (previous) {
      previous.preview.classList.remove('ready');
      previous.slot = null;
      setWidgetStatus(previous, 'Static preview');
    }
    widget.preview.append(slot.host);
  } else if (!slot) {
    const host = document.createElement('span');
    host.className = 'surface';
    host.inert = true;
    widget.preview.append(host);
    slot = { host, draw: mount(host), light: isLightTheme() };
    pool.push(slot);
  } else {
    widget.preview.append(slot.host);
  }
  slot.owner = widget;
  widget.slot = slot;
  return slot;
}

function render(widget, play = false, rewind = play, announce = false, force = false) {
  const preset = registry.get(widget.demoId);
  if (!preset) return;

  if (!widget.initialized) {
    widget.from = preset.values[0];
    widget.to = preset.values[1] ?? preset.values[0];
    widget.index = preset.values.length > 1 ? 1 : 0;
    widget.duration = preset.duration;
    widget.initialized = true;
  }

  widget.fallback.textContent = widget.to;
  updateAccessibleValue(widget, announce);
  if (widget.durationEl) widget.durationEl.textContent = `${widget.duration * (widget.slow ? 2 : 1)} ms`;
  if (widget.valuesEl) {
    const compact = (v) => String(v ?? '').replace(/\n/g, ' ↵ ');
    widget.valuesEl.textContent = `${compact(widget.from)} → ${compact(widget.to)}`;
  }
  if (!mount || failed || reduced.matches) return;
  if (!widget.slot && !widget.visible && !play) return;

  const slot = acquire(widget, force);
  if (!slot) return;
  const light = isLightTheme();
  slot.light = light;
  if (slot.frameTimer) clearTimeout(slot.frameTimer);
  if (!widget.preview.classList.contains('ready')) {
    slot.frameTimer = setTimeout(() => {
      if (slot.owner !== widget || widget.preview.classList.contains('ready')) return;
      detach(widget);
      setControlsEnabled(widget, false);
      setWidgetStatus(widget, 'Static preview');
    }, 15000);
  }
  slot.draw(
    widget.demoId,
    widget.from,
    widget.to,
    widget.duration,
    Boolean(widget.slow),
    light,
    play && !reduced.matches,
    rewind,
    () => {
      if (slot.owner !== widget) return;
      if (slot.frameTimer) {
        clearTimeout(slot.frameTimer);
        slot.frameTimer = null;
      }
      if (!slot.canvas) {
        slot.canvas = slot.host.querySelector('div > div')?.shadowRoot?.querySelector('canvas');
        slot.canvas?.addEventListener('webglcontextlost', markUnavailable);
      }
      widget.preview.classList.add('ready');
      setWidgetStatus(widget, 'Live Wasm');
      setControlsEnabled(widget, true);
    },
  );
}

function advance(widget) {
  const preset = registry.get(widget.demoId);
  if (!preset || !mount || failed) return;
  const wasReady = Boolean(widget.slot && widget.preview.classList.contains('ready'));
  widget.from = widget.to;
  widget.index = (widget.index + 1) % preset.values.length;
  widget.to = preset.values[widget.index];
  render(widget, true, !wasReady, true, true);
}

function switchDemo(widget, nextDemoId, nextVariant, nextFallback, nextFit, nextCode) {
  widget.demoId = nextDemoId;
  widget.initialized = false;
  widget.root.classList.remove('mono', 'digits');
  if (nextVariant === 'mono' || nextVariant === 'digits') {
    widget.root.classList.add(nextVariant);
  }
  widget.fallback.textContent = nextFallback;
  widget.measure.textContent = nextFit || '';
  widget.fit?.();
  if (widget.codeEl && nextCode) widget.codeEl.textContent = nextCode;

  const preset = registry.get(nextDemoId);
  if (preset) {
    widget.from = preset.values[0];
    widget.to = preset.values[1] ?? preset.values[0];
    widget.index = preset.values.length > 1 ? 1 : 0;
    widget.duration = preset.duration;
    widget.initialized = true;
    render(widget, true, true, true, true);
  } else {
    widget.to = nextFallback;
    updateAccessibleValue(widget, true);
  }
}

function requeueVisibleUnslotted() {
  if (!mount || failed || reduced.matches) return;
  let queued = false;
  for (const widget of widgets) {
    if (widget.visible && !widget.slot && isOnScreen(widget)) {
      pending.add(widget);
      queued = true;
    }
  }
  if (queued) scheduleFlush();
}

function scheduleFlush() {
  if (flushScheduled) return;
  flushScheduled = true;
  requestAnimationFrame(() => {
    flushScheduled = false;
    if (!mount || failed || reduced.matches) {
      pending.clear();
      return;
    }
    // Mount actually on-screen widgets before prewarmed off-screen widgets.
    const ordered = [...pending].sort((a, b) => Number(isOnScreen(b)) - Number(isOnScreen(a)));
    let mounted = 0;
    for (const widget of ordered) {
      pending.delete(widget);
      if (!widget.visible || widget.slot) continue;
      render(widget, true, true);
      if (++mounted >= 2) break;
    }
    if (pending.size) scheduleFlush();
  });
}

function markUnavailable() {
  if (failed) return;
  failed = true;
  clearTimeout(timeoutId);
  pending.clear();
  observer?.disconnect();
  viewportObserver?.disconnect();
  themeObserver?.disconnect();
  reduced.removeEventListener('change', onReducedMotionChange);
  mount = null;
  for (const widget of widgets) {
    detach(widget);
    setControlsEnabled(widget, false);
    setWidgetStatus(widget, 'Static preview');
  }
}

function onReducedMotionChange() {
  if (failed) return;
  if (reduced.matches) {
    pending.clear();
    for (const widget of widgets) {
      detach(widget);
      setControlsEnabled(widget, false);
      setWidgetStatus(widget, 'Reduced motion');
    }
    return;
  }
  for (const widget of widgets) {
    if (!widget.visible) {
      setWidgetStatus(widget, 'Static preview');
      continue;
    }
    if (!mount && !booting) {
      bootRuntime();
    } else if (mount) {
      pending.add(widget);
      scheduleFlush();
    }
  }
}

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

function bootRuntime() {
  if (booting || mount || failed || reduced.matches) return;
  if (!window.WebAssembly || !window.Intl?.Segmenter || !hasWebGL()) {
    markUnavailable();
    return;
  }
  booting = true;
  for (const widget of widgets) {
    if (widget.visible) setWidgetStatus(widget, 'Loading Wasm…');
  }

  window.__torphWasmBase = '/wasm/';
  window.torph = {
    play(name, from, to, duration) {
      if (!mount || failed || reduced.matches) return false;
      let played = false;
      for (const widget of widgets) {
        if (widget.demoId !== name) continue;
        widget.from = from;
        widget.to = to;
        widget.duration = duration;
        widget.initialized = true;
        render(widget, Boolean(widget.visible), true);
        played = true;
      }
      return played;
    },
    register(name, values, duration, blurb, code) {
      registry.set(name, { values, duration, blurb, code });
    },
    connect(factory) {
      if (failed) return;
      clearTimeout(timeoutId);
      mount = factory;
      if (reduced.matches) return;
      for (const widget of widgets) {
        if (widget.visible) {
          pending.add(widget);
        }
      }
      if (pending.size) scheduleFlush();
    },
    unavailable: markUnavailable,
  };

  timeoutId = setTimeout(() => {
    if (!mount) markUnavailable();
  }, 30000);

  const script = document.createElement('script');
  script.src = '/wasm/gallery.js';
  script.onerror = markUnavailable;
  window.addEventListener('unhandledrejection', () => {
    if (!mount) markUnavailable();
  });
  document.head.append(script);
}

const observer = new IntersectionObserver(
  (entries) => {
    for (const entry of entries) {
      const widget = entry.target.__torphWidget;
      if (!widget) continue;
      widget.visible = entry.isIntersecting;
      if (!entry.isIntersecting) {
        pending.delete(widget);
        if (widget.slot) requeueVisibleUnslotted();
        continue;
      }
      widget.lastSeen = ++clock;
      if (reduced.matches) {
        setWidgetStatus(widget, 'Reduced motion');
        continue;
      }
      if (!mount && !booting && !failed) {
        bootRuntime();
      } else if (widget.slot) {
        if (widget.slot.light !== isLightTheme()) render(widget, false, false);
      } else if (mount && !failed) {
        pending.add(widget);
        scheduleFlush();
      }
    }
  },
  { rootMargin: '200px 0px' },
);

// Zero-margin viewport observer ensures deferred prewarmed widgets retry as soon as they
// cross the real viewport boundary or a slotted widget actually leaves the screen.
const viewportObserver = new IntersectionObserver(
  (entries) => {
    if (!mount || failed || reduced.matches) return;
    let shouldRequeue = false;
    for (const entry of entries) {
      const widget = entry.target.__torphWidget;
      if (!widget) continue;
      if (entry.isIntersecting && !widget.slot) {
        pending.add(widget);
        shouldRequeue = true;
      } else if (!entry.isIntersecting && widget.slot) {
        shouldRequeue = true;
      }
    }
    if (shouldRequeue) requeueVisibleUnslotted();
  },
  { rootMargin: '0px' },
);

for (const el of document.querySelectorAll('[data-torph-demo]')) {
  const preview = el.querySelector('.embed-preview');
  const fallback = el.querySelector('.fallback');
  if (!preview || !fallback) continue;

  const measure = fallback.cloneNode();
  measure.removeAttribute('id');
  measure.setAttribute('aria-hidden', 'true');
  measure.classList.add('measure');
  measure.textContent = el.dataset.fit || '';
  preview.append(measure);

  const controls = [...el.querySelectorAll('[data-torph-action]')];
  const initialAria = preview.getAttribute('aria-label') || 'Advance preview';
  const baseAriaLabel = initialAria.split(':')[0].trim();
  const widget = {
    root: el,
    demoId: el.dataset.torphDemo,
    preview,
    fallback,
    measure,
    controls,
    baseAriaLabel,
    statusEl: el.querySelector('[data-torph-status]'),
    durationEl: el.querySelector('[data-torph-duration]'),
    valuesEl: el.querySelector('[data-torph-values]'),
    codeEl: el.querySelector('[data-torph-code]'),
    announceEl: el.querySelector('[data-torph-announce]'),
    visible: false,
    initialized: false,
    slow: false,
    slot: null,
    lastSeen: 0,
  };

  el.__torphWidget = widget;
  widgets.add(widget);
  setupFallbackFit(widget);

  if (reduced.matches) {
    setWidgetStatus(widget, 'Reduced motion');
  }

  for (const btn of controls) {
    const action = btn.dataset.torphAction;
    if (action === 'replay') {
      btn.addEventListener('click', () => render(widget, true, true, true, true));
    } else if (action === 'next') {
      btn.addEventListener('click', () => advance(widget));
    } else if (action === 'slow') {
      btn.addEventListener('click', () => {
        widget.slow = !widget.slow;
        btn.setAttribute('aria-pressed', String(widget.slow));
        render(widget, true, true, true, true);
      });
    }
  }

  preview.addEventListener('click', () => {
    if (mount && !failed && !reduced.matches) advance(widget);
  });

  // Preset tab switching (used by the Hero stage; reuses the exact same WebGL slot).
  for (const tab of el.querySelectorAll('[data-torph-preset]')) {
    tab.addEventListener('click', () => {
      for (const other of el.querySelectorAll('[data-torph-preset]')) {
        other.setAttribute('aria-pressed', String(other === tab));
      }
      switchDemo(
        widget,
        tab.dataset.torphPreset,
        tab.dataset.variant || 'sans',
        tab.dataset.fallback || '',
        tab.dataset.fit || '',
        tab.dataset.code || '',
      );
    });
  }

  observer.observe(el);
  viewportObserver.observe(el);
}

// Re-render visible slots whenever the site theme toggles between dark and light.
const themeObserver = new MutationObserver(() => {
  if (!mount || failed || reduced.matches) return;
  for (const { owner } of pool) {
    if (owner && owner.visible) render(owner, false, false);
  }
});
themeObserver.observe(document.documentElement, {
  attributes: true,
  attributeFilter: ['data-theme'],
});

reduced.addEventListener('change', onReducedMotionChange);

document.addEventListener('visibilitychange', () => {
  if (document.hidden || !mount || failed || reduced.matches) return;
  for (const { owner } of pool) {
    if (owner && owner.visible) render(owner, false, false);
  }
});
