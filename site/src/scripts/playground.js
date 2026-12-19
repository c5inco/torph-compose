// Interactive Web Composer for Torph (/playground/).
// Runs on a single ComposeViewport WebGL canvas so mobile and desktop stay well within
// WebGL context limits, while generating authentic Kotlin snippets via ComposerSettings.kt.

const reduced = matchMedia('(prefers-reduced-motion: reduce)');
const dataNode = document.getElementById('playground-data');
const bootstrap = dataNode ? JSON.parse(dataNode.textContent || '{}') : { demos: [], plugins: [] };

const demosById = new Map((bootstrap.demos || []).map((d) => [d.id, d]));
const pluginsById = new Map((bootstrap.plugins || []).map((p) => [p.id, p]));

const PRESET_SIZING = {
  'auto-size': 'step',
  'type-scale': 'material-display',
};

const STYLE_LADDER_SNIPPETS = {
  'material-display': [
    'TextStyle(fontSize = 45.sp, lineHeight = 52.sp, fontWeight = FontWeight.Bold, letterSpacing = (-0.25).sp),',
    'TextStyle(fontSize = 32.sp, lineHeight = 40.sp, fontWeight = FontWeight.Bold),',
    'TextStyle(fontSize = 24.sp, lineHeight = 32.sp, fontWeight = FontWeight.SemiBold),',
    'TextStyle(fontSize = 16.sp, lineHeight = 24.sp, fontWeight = FontWeight.Medium, letterSpacing = 0.15.sp),',
    'TextStyle(fontSize = 14.sp, lineHeight = 20.sp, fontWeight = FontWeight.Normal, letterSpacing = 0.25.sp),',
  ],
  'material-card': [
    'TextStyle(fontSize = 28.sp, lineHeight = 36.sp, fontWeight = FontWeight.Bold),',
    'TextStyle(fontSize = 22.sp, lineHeight = 28.sp, fontWeight = FontWeight.SemiBold),',
    'TextStyle(fontSize = 16.sp, lineHeight = 24.sp, fontWeight = FontWeight.Medium, letterSpacing = 0.15.sp),',
    'TextStyle(fontSize = 14.sp, lineHeight = 20.sp, fontWeight = FontWeight.Normal, letterSpacing = 0.25.sp),',
  ],
  editorial: [
    'TextStyle(fontSize = 36.sp, lineHeight = 42.sp, fontWeight = FontWeight.Bold, letterSpacing = (-0.5).sp),',
    'TextStyle(fontSize = 24.sp, lineHeight = 30.sp, fontWeight = FontWeight.SemiBold, letterSpacing = (-0.25).sp),',
    'TextStyle(fontSize = 18.sp, lineHeight = 24.sp, fontWeight = FontWeight.Medium),',
    'TextStyle(fontSize = 14.sp, lineHeight = 20.sp, fontWeight = FontWeight.Normal),',
  ],
};

const VALID_CURVES = new Set([
  'Default',
  'EaseOutQuint',
  'EaseInOutCubic',
  'EaseOutBack',
  'Material',
  'Linear',
]);

const VALID_SIZINGS = new Set([
  'none',
  'step',
  'presets',
  'material-display',
  'material-card',
  'editorial',
]);

const VALID_FONTS = new Set(['geist', 'mono', 'digits']);

const dom = {
  stageCard: document.getElementById('playground-card'),
  preview: document.getElementById('playground-preview'),
  fallback: document.getElementById('playground-fallback'),
  boundsGuide: document.getElementById('playground-bounds'),
  status: document.getElementById('playground-status'),
  announce: document.getElementById('playground-announce'),
  presetSelect: document.getElementById('pg-preset'),
  fromInput: document.getElementById('pg-from'),
  toInput: document.getElementById('pg-to'),
  morphBtn: document.getElementById('pg-morph'),
  replayBtn: document.getElementById('pg-replay'),
  slowBtn: document.getElementById('pg-slow'),
  loopBtn: document.getElementById('pg-loop'),
  pluginSelect: document.getElementById('pg-add-plugin'),
  addPluginBtn: document.getElementById('pg-add-plugin-btn'),
  stackList: document.getElementById('pg-stack-list'),
  guidance: document.getElementById('pg-guidance'),
  easeModeCurve: document.getElementById('pg-mode-curve'),
  easeModeSpring: document.getElementById('pg-mode-spring'),
  curveSection: document.getElementById('pg-curve-controls'),
  springSection: document.getElementById('pg-spring-controls'),
  curveSelect: document.getElementById('pg-curve'),
  durationInput: document.getElementById('pg-duration'),
  durationVal: document.getElementById('pg-duration-val'),
  stiffnessInput: document.getElementById('pg-stiffness'),
  stiffnessVal: document.getElementById('pg-stiffness-val'),
  dampingInput: document.getElementById('pg-damping'),
  dampingVal: document.getElementById('pg-damping-val'),
  springPresetBtns: [...document.querySelectorAll('[data-spring-preset]')],
  sizingBtns: [...document.querySelectorAll('[data-sizing]')],
  fontBtns: [...document.querySelectorAll('[data-font]')],
  codeOutput: document.getElementById('pg-code'),
  copyCodeBtn: document.getElementById('pg-copy-code'),
  copyLinkBtn: document.getElementById('pg-copy-link'),
  themeBtn: document.getElementById('pg-theme'),
};

const state = {
  from: '$1,250.00',
  to: '$4,892.50',
  plugins: ['odometer'],
  easeMode: 'curve',
  curve: 'Default',
  durationMs: 700,
  stiffness: 300,
  damping: 20,
  sizing: 'none',
  font: 'mono',
  locale: 'en-US',
  slow: false,
  loop: false,
  showingEnd: true,
};

let composerDraw = null;
let kotlinSnippet = null;
let kotlinGuidance = null;
let surfaceHost = null;
let canvasEl = null;
let booting = false;
let failed = false;
let bootTimer = null;
let frameTimer = null;
let loopTimer = null;
let renderGen = 0;
let editDebounce = null;
let activePresetId = null;
let activePresetValues = null;
let activePresetIndex = 1;

const isLightTheme = () => document.documentElement.dataset.theme === 'light';

function setStatus(text) {
  if (dom.status) dom.status.textContent = text;
}

function canLoop() {
  if (activePresetValues && activePresetValues.length > 2) return true;
  return state.from !== state.to;
}

function setStageControlsEnabled(enabled) {
  if (dom.preview) dom.preview.disabled = !enabled;
  if (dom.morphBtn) dom.morphBtn.disabled = !enabled;
  if (dom.replayBtn) dom.replayBtn.disabled = !enabled;
  if (dom.slowBtn) dom.slowBtn.disabled = !enabled;
  if (dom.loopBtn) dom.loopBtn.disabled = !enabled || !canLoop();
}

function easeSpec() {
  if (state.easeMode === 'spring') {
    return `Spring:${state.stiffness}:${state.damping}`;
  }
  return state.curve;
}

function activePair() {
  return state.showingEnd
    ? { from: state.from, to: state.to }
    : { from: state.to, to: state.from };
}

function setupFallbackFit() {
  if (!dom.preview || !dom.fallback) return () => {};
  const measure = dom.fallback.cloneNode();
  measure.removeAttribute('id');
  measure.setAttribute('aria-hidden', 'true');
  measure.classList.add('measure');
  dom.preview.append(measure);

  const fit = () => {
    const a = state.from || ' ';
    const b = state.to || ' ';
    measure.textContent = a.length >= b.length ? a : b;
    const width = Math.max(dom.fallback.offsetWidth, measure.offsetWidth);
    const height = Math.max(dom.fallback.offsetHeight, measure.offsetHeight);
    if (!width || !height) return;
    const maxW = state.sizing !== 'none' ? Math.min(dom.preview.clientWidth * 0.88, 240) : dom.preview.clientWidth * 0.88;
    const maxH = dom.preview.clientHeight * 0.82;
    const ratio = Math.min(1.5, maxW / width, maxH / height);
    dom.fallback.style.transform = `scale(${ratio})`;
  };

  const ro = new ResizeObserver(fit);
  ro.observe(dom.preview);
  ro.observe(dom.fallback);
  ro.observe(measure);
  return fit;
}

const fitFallback = setupFallbackFit();

function kotlinLiteral(value) {
  let out = '"';
  for (const ch of String(value)) {
    const code = ch.codePointAt(0);
    if (ch === '"' || ch === '\\' || ch === '$') {
      out += `\\${ch}`;
    } else if (ch === '\n') {
      out += '\\n';
    } else if (ch === '\r') {
      out += '\\r';
    } else if (ch === '\t') {
      out += '\\t';
    } else if (
      code < 0x20 ||
      (code >= 0x7f && code <= 0x9f) ||
      (code >= 0x2028 && code <= 0x202e) ||
      (code >= 0x2066 && code <= 0x2069)
    ) {
      out += `\\u${code.toString(16).padStart(4, '0')}`;
    } else {
      out += ch;
    }
  }
  return `${out}"`;
}

function fallbackKotlinSnippet() {
  const quote = kotlinLiteral;
  const singleLine = !state.from.includes('\n') && !state.to.includes('\n');
  const lines = [
    `val start = ${quote(state.from)}`,
    `val end = ${quote(state.to)}`,
    'var text by remember { mutableStateOf(start) }',
    'LaunchedEffect(Unit) {',
    '    withFrameNanos { }',
    '    text = end',
    '}',
    'TextMorph(',
    '    text = text,',
  ];
  if (state.sizing === 'step') {
    lines.push('    modifier = Modifier.widthIn(max = 240.dp),');
    if (singleLine) lines.push('    maxLines = 1,');
    lines.push(
      '    autoSize = MorphAutoSize.StepBased(',
      '        minFontSize = 10.sp,',
      '        maxFontSize = 72.sp,',
      '        stepSize = 1.sp,',
      '    ),',
    );
  } else if (state.sizing === 'presets') {
    lines.push('    modifier = Modifier.widthIn(max = 240.dp),');
    if (singleLine) lines.push('    maxLines = 1,');
    lines.push('    autoSize = MorphAutoSize.Presets(listOf(14.sp, 20.sp, 28.sp, 40.sp, 56.sp)),');
  } else if (STYLE_LADDER_SNIPPETS[state.sizing]) {
    const lineCount = singleLine
      ? 1
      : Math.max(state.from.split('\n').length, state.to.split('\n').length);
    lines.push(
      '    modifier = Modifier.widthIn(max = 240.dp).heightIn(max = 88.dp),',
      `    maxLines = ${lineCount},`,
      '    autoSize = MorphAutoSize.Styles(',
      '        listOf(',
      ...STYLE_LADDER_SNIPPETS[state.sizing].map((rung) => `            ${rung}`),
      '        ),',
      '    ),',
    );
  }
  if (state.locale) {
    lines.push(`    locale = androidx.compose.ui.text.intl.Locale(${quote(state.locale)}),`);
  }
  if (state.easeMode === 'spring') {
    lines.push(
      '    ease = MorphEase.Spring(',
      `        stiffness = ${state.stiffness}.0f,`,
      `        damping = ${state.damping}.0f,`,
      '        mass = 1.0f,',
      '    ),',
    );
  } else {
    lines.push(`    duration = ${state.durationMs}.milliseconds,`);
    const hasPluginEase = state.plugins.includes('wave') || state.plugins.includes('blur');
    if (!(state.curve === 'Default' && hasPluginEase)) {
      lines.push(`    ease = MorphEase.Curve(MorphEasings.${state.curve}),`);
    }
  }
  if (state.plugins.length === 0) {
    lines.push('    plugins = emptyList(),');
  } else {
    lines.push('    plugins = listOf(');
    for (const id of state.plugins) {
      const expr =
        id === 'rows'
          ? "rows { it.substringBefore(' ') }"
          : id === 'lookalike'
            ? 'lookalike(rate = 80.milliseconds)'
            : `${id}()`;
      lines.push(`        ${expr},`);
    }
    lines.push('    ),');
  }
  lines.push(')');
  return lines.join('\n');
}

function updateCodeAndGuidance() {
  const csv = state.plugins.join(',');
  if (dom.codeOutput) {
    dom.codeOutput.textContent = kotlinSnippet
      ? kotlinSnippet(
          state.from,
          state.to,
          csv,
          state.durationMs,
          easeSpec(),
          state.sizing,
          state.font,
          state.locale || '',
        )
      : fallbackKotlinSnippet();
  }
  if (dom.guidance) {
    dom.guidance.textContent = '';
    if (kotlinGuidance) {
      const multiline = state.from.includes('\n') || state.to.includes('\n');
      const raw = kotlinGuidance(csv, multiline);
      for (const note of raw ? raw.split('\n').filter(Boolean) : []) {
        const p = document.createElement('p');
        p.className = 'pg-guidance-item';
        p.textContent = note;
        dom.guidance.append(p);
      }
    }
  }
}

function renderPluginStack(focusTarget = null) {
  if (!dom.stackList) return;
  dom.stackList.textContent = '';
  if (state.plugins.length === 0) {
    const empty = document.createElement('p');
    empty.className = 'pg-help';
    empty.textContent = 'No plugins active. TextMorph uses its base crossfade.';
    dom.stackList.append(empty);
  } else {
    state.plugins.forEach((id, index) => {
      const meta = pluginsById.get(id);
      const row = document.createElement('div');
      row.className = 'pg-stack-item';
      row.dataset.pluginRow = id;

      const nameWrap = document.createElement('div');
      nameWrap.className = 'pg-stack-name';
      const idx = document.createElement('span');
      idx.className = 'pg-stack-idx';
      idx.textContent = String(index + 1);
      const label = document.createElement('span');
      label.className = 'pg-stack-label';
      label.textContent = `${id}()`;
      const role = document.createElement('span');
      role.className = 'pg-stack-role';
      role.textContent = meta?.category || '';
      nameWrap.append(idx, label, role);

      const btns = document.createElement('div');
      btns.className = 'pg-stack-btns';
      if (state.plugins.length > 1) {
        const up = document.createElement('button');
        up.type = 'button';
        up.className = 'pg-mini-btn';
        up.dataset.stackAction = 'up';
        up.textContent = '↑';
        up.disabled = index === 0;
        up.setAttribute('aria-label', `Move ${id} up`);
        up.addEventListener('click', () => {
          const next = [...state.plugins];
          [next[index - 1], next[index]] = [next[index], next[index - 1]];
          state.plugins = next;
          syncControlsAndRender(true, true, { pluginId: id, action: 'up' });
        });

        const down = document.createElement('button');
        down.type = 'button';
        down.className = 'pg-mini-btn';
        down.dataset.stackAction = 'down';
        down.textContent = '↓';
        down.disabled = index === state.plugins.length - 1;
        down.setAttribute('aria-label', `Move ${id} down`);
        down.addEventListener('click', () => {
          const next = [...state.plugins];
          [next[index], next[index + 1]] = [next[index + 1], next[index]];
          state.plugins = next;
          syncControlsAndRender(true, true, { pluginId: id, action: 'down' });
        });
        btns.append(up, down);
      }

      const remove = document.createElement('button');
      remove.type = 'button';
      remove.className = 'pg-mini-btn';
      remove.dataset.stackAction = 'remove';
      remove.textContent = '×';
      remove.setAttribute('aria-label', `Remove ${id}`);
      remove.addEventListener('click', () => {
        const remaining = state.plugins.filter((p) => p !== id);
        const nextId = remaining[Math.min(index, remaining.length - 1)] || null;
        state.plugins = remaining;
        syncControlsAndRender(true, true, nextId ? { pluginId: nextId, action: 'remove' } : { fallbackAdd: true });
      });
      btns.append(remove);

      row.append(nameWrap, btns);
      dom.stackList.append(row);
    });
  }

  // Refresh the "add plugin" select so already-added plugins are disabled.
  if (dom.pluginSelect) {
    const active = new Set(state.plugins);
    let firstAvailable = '';
    for (const opt of dom.pluginSelect.options) {
      opt.disabled = active.has(opt.value);
      if (!opt.disabled && !firstAvailable) firstAvailable = opt.value;
    }
    if (dom.pluginSelect.selectedOptions[0]?.disabled && firstAvailable) {
      dom.pluginSelect.value = firstAvailable;
    }
    if (dom.addPluginBtn) dom.addPluginBtn.disabled = !firstAvailable;
  }

  // Restore keyboard focus cleanly after reordering or removing a plugin row.
  if (focusTarget?.pluginId) {
    const row = dom.stackList.querySelector(`[data-plugin-row="${CSS.escape(focusTarget.pluginId)}"]`);
    const preferred =
      row?.querySelector(`button[data-stack-action="${focusTarget.action}"]:not(:disabled)`) ||
      row?.querySelector('button:not(:disabled)');
    preferred?.focus();
  } else if (focusTarget?.fallbackAdd) {
    dom.pluginSelect?.focus();
  }
}

function syncVisualStageChrome() {
  if (dom.stageCard) {
    dom.stageCard.classList.remove('mono', 'digits');
    if (state.font === 'mono' || state.font === 'digits') {
      dom.stageCard.classList.add(state.font);
    }
  }
  if (dom.boundsGuide) {
    const active = state.sizing !== 'none';
    const heightBounded =
      state.sizing === 'material-display' ||
      state.sizing === 'material-card' ||
      state.sizing === 'editorial';
    dom.boundsGuide.classList.toggle('visible', active);
    dom.boundsGuide.classList.toggle('height-bounded', heightBounded);
    dom.boundsGuide.dataset.label = heightBounded ? '240.dp × 88.dp' : '240.dp max width';
  }
  for (const btn of dom.sizingBtns) {
    btn.setAttribute('aria-pressed', String(btn.dataset.sizing === state.sizing));
  }
  for (const btn of dom.fontBtns) {
    btn.setAttribute('aria-pressed', String(btn.dataset.font === state.font));
  }
  if (dom.easeModeCurve) dom.easeModeCurve.setAttribute('aria-pressed', String(state.easeMode === 'curve'));
  if (dom.easeModeSpring) dom.easeModeSpring.setAttribute('aria-pressed', String(state.easeMode === 'spring'));
  dom.curveSection?.classList.toggle('pg-hidden', state.easeMode !== 'curve');
  dom.springSection?.classList.toggle('pg-hidden', state.easeMode !== 'spring');
  if (dom.curveSelect) dom.curveSelect.value = state.curve;
  if (dom.durationInput) dom.durationInput.value = String(state.durationMs);
  if (dom.durationVal) dom.durationVal.textContent = `${state.durationMs} ms`;
  if (dom.stiffnessInput) dom.stiffnessInput.value = String(state.stiffness);
  if (dom.stiffnessVal) dom.stiffnessVal.textContent = String(state.stiffness);
  if (dom.dampingInput) dom.dampingInput.value = String(state.damping);
  if (dom.dampingVal) dom.dampingVal.textContent = String(state.damping);
  if (dom.slowBtn) dom.slowBtn.setAttribute('aria-pressed', String(state.slow));
  if (!canLoop() && state.loop) {
    state.loop = false;
    stopLoop();
  }
  if (dom.loopBtn) {
    dom.loopBtn.setAttribute('aria-pressed', String(state.loop));
    if (composerDraw && !failed && !reduced.matches) {
      dom.loopBtn.disabled = !canLoop();
    }
  }
}

function renderStage(play = true, rewind = play, announce = false) {
  const pair = activePair();
  if (dom.fallback) dom.fallback.textContent = pair.to || ' ';
  fitFallback();
  if (dom.preview) {
    dom.preview.setAttribute('aria-label', `Morph preview: ${pair.to}`);
  }
  if (announce && dom.announce) {
    dom.announce.textContent = `Preview showing ${pair.to}`;
  }
  updateCodeAndGuidance();
  stopLoop();

  if (!composerDraw || failed || reduced.matches) return;

  const gen = ++renderGen;
  const light = isLightTheme();
  if (frameTimer) {
    clearTimeout(frameTimer);
    frameTimer = null;
  }
  if (!dom.preview?.classList.contains('ready')) {
    frameTimer = setTimeout(() => {
      if (dom.preview?.classList.contains('ready') || reduced.matches) return;
      markUnavailable();
    }, 15000);
  }

  composerDraw(
    pair.from,
    pair.to,
    state.plugins.join(','),
    state.durationMs,
    easeSpec(),
    state.sizing,
    state.font,
    state.locale || '',
    state.slow,
    light,
    play && !reduced.matches,
    rewind,
    () => {
      if (gen !== renderGen || reduced.matches || failed) return;
      if (frameTimer) {
        clearTimeout(frameTimer);
        frameTimer = null;
      }
      if (!canvasEl && surfaceHost) {
        canvasEl = surfaceHost.querySelector('div > div')?.shadowRoot?.querySelector('canvas');
        canvasEl?.addEventListener('webglcontextlost', markUnavailable);
      }
      dom.preview?.classList.add('ready');
      setStatus('Live Wasm · 1 WebGL canvas');
      setStageControlsEnabled(true);
    },
    () => {
      if (gen !== renderGen || !state.loop || reduced.matches || failed || document.hidden) return;
      stopLoop();
      loopTimer = setTimeout(() => {
        if (gen !== renderGen || !state.loop || reduced.matches || failed || document.hidden) return;
        triggerSwap(false);
      }, 750);
    },
  );
}

function syncControlsAndRender(play = true, rewind = play, focusTarget = null) {
  syncVisualStageChrome();
  renderPluginStack(focusTarget);
  renderStage(play, rewind, false);
}

function stopLoop() {
  if (loopTimer) {
    clearTimeout(loopTimer);
    loopTimer = null;
  }
}

function startLoopIfNeeded() {
  stopLoop();
  if (!state.loop || reduced.matches || failed || !composerDraw) return;
  const gen = renderGen;
  loopTimer = setTimeout(() => {
    if (gen !== renderGen || !state.loop || reduced.matches || failed || document.hidden) return;
    triggerSwap(false);
  }, 750);
}

function triggerSwap(announce = true) {
  if (activePresetValues && activePresetValues.length > 2) {
    const prev = activePresetValues[activePresetIndex % activePresetValues.length];
    activePresetIndex = (activePresetIndex + 1) % activePresetValues.length;
    const next = activePresetValues[activePresetIndex];
    state.from = prev;
    state.to = next;
    state.showingEnd = true;
    if (dom.fromInput) dom.fromInput.value = state.from;
    if (dom.toInput) dom.toInput.value = state.to;
    renderStage(true, false, announce);
  } else {
    state.showingEnd = !state.showingEnd;
    renderStage(true, false, announce);
  }
}

function loadDemoPreset(id, play = true) {
  const demo = demosById.get(id);
  if (!demo) return;
  activePresetId = id;
  activePresetValues = demo.values;
  activePresetIndex = demo.values.length > 1 ? 1 : 0;
  state.from = demo.values[0] ?? '';
  state.to = demo.values[1] ?? demo.values[0] ?? '';
  state.showingEnd = true;
  state.plugins = Array.isArray(demo.plugins) && demo.plugins.length > 0 ? [...demo.plugins] : [id];
  state.sizing = PRESET_SIZING[id] || 'none';
  state.durationMs = demo.durationMs;
  state.easeMode = 'curve';
  state.curve = 'Default';
  state.font = demo.variant === 'mono' ? 'mono' : demo.variant === 'digits' ? 'digits' : 'geist';
  state.locale = demo.locale || '';

  if (dom.presetSelect) dom.presetSelect.value = id;
  if (dom.fromInput) dom.fromInput.value = state.from;
  if (dom.toInput) dom.toInput.value = state.to;
  syncControlsAndRender(play, true);
}

function applyUrlParams() {
  const params = new URLSearchParams(location.search);
  const demoId = params.get('demo');
  if (demoId && demosById.has(demoId)) {
    loadDemoPreset(demoId, false);
  } else {
    loadDemoPreset('odometer', false);
  }

  let customTextOverride = false;
  let customPluginOverride = false;
  if (params.has('from')) {
    state.from = params.get('from') ?? state.from;
    customTextOverride = true;
  }
  if (params.has('to')) {
    state.to = params.get('to') ?? state.to;
    customTextOverride = true;
  }
  if (!customTextOverride && activePresetValues && params.has('step')) {
    const step = Number.parseInt(params.get('step') || '', 10);
    if (Number.isFinite(step) && step >= 0 && step < activePresetValues.length) {
      if (activePresetValues.length === 2) {
        activePresetIndex = 1;
        state.from = activePresetValues[0];
        state.to = activePresetValues[1];
        state.showingEnd = step === 1;
      } else {
        activePresetIndex = step;
        const prevIdx = (step - 1 + activePresetValues.length) % activePresetValues.length;
        state.from = activePresetValues[prevIdx];
        state.to = activePresetValues[step];
        state.showingEnd = true;
      }
    }
  }
  if (params.has('plugins')) {
    const raw = (params.get('plugins') || '')
      .split(',')
      .map((s) => s.trim())
      .filter((s) => pluginsById.has(s));
    state.plugins = [...new Set(raw)];
    customPluginOverride = true;
  }
  if (params.has('duration')) {
    const d = Number.parseInt(params.get('duration') || '', 10);
    if (Number.isFinite(d)) state.durationMs = Math.min(2500, Math.max(150, d));
  }
  if (params.has('ease')) {
    const e = params.get('ease') || '';
    if (e.startsWith('Spring:')) {
      const [, s, d] = e.split(':');
      state.easeMode = 'spring';
      state.stiffness = Math.min(900, Math.max(80, Number.parseInt(s, 10) || 300));
      state.damping = Math.min(60, Math.max(8, Number.parseInt(d, 10) || 20));
    } else if (VALID_CURVES.has(e)) {
      state.easeMode = 'curve';
      state.curve = e;
    }
  }
  if (params.has('sizing') && VALID_SIZINGS.has(params.get('sizing') || '')) {
    state.sizing = params.get('sizing');
  }
  if (params.has('font') && VALID_FONTS.has(params.get('font') || '')) {
    state.font = params.get('font');
  }
  if (params.has('locale')) {
    const rawLocale = (params.get('locale') || '').trim();
    state.locale = /^[A-Za-z]{2,3}(?:-[A-Za-z0-9]{2,8})*$/.test(rawLocale) ? rawLocale : '';
  } else if ((customTextOverride || customPluginOverride) && !demoId) {
    state.locale = '';
  }
  if (customTextOverride || (!demoId && customPluginOverride)) {
    activePresetId = null;
    activePresetValues = null;
    if (dom.presetSelect) dom.presetSelect.value = '';
  }
  if (dom.fromInput) dom.fromInput.value = state.from;
  if (dom.toInput) dom.toInput.value = state.to;
  syncVisualStageChrome();
  renderPluginStack();
  renderStage(false, false, false);
}

function buildShareUrl() {
  const url = new URL(location.href);
  url.search = '';
  if (activePresetId && activePresetValues) {
    url.searchParams.set('demo', activePresetId);
    const step = activePresetValues.length === 2 ? (state.showingEnd ? 1 : 0) : activePresetIndex;
    url.searchParams.set('step', String(step));
  } else {
    url.searchParams.set('from', state.from);
    url.searchParams.set('to', state.to);
  }
  url.searchParams.set('plugins', state.plugins.join(','));
  url.searchParams.set('duration', String(state.durationMs));
  url.searchParams.set('ease', easeSpec());
  url.searchParams.set('sizing', state.sizing);
  url.searchParams.set('font', state.font);
  if (state.locale) url.searchParams.set('locale', state.locale);
  return url.toString();
}

function markUnavailable() {
  if (failed) return;
  failed = true;
  clearTimeout(bootTimer);
  clearTimeout(frameTimer);
  stopLoop();
  composerDraw = null;
  if (surfaceHost) {
    surfaceHost.remove();
    surfaceHost = null;
  }
  dom.preview?.classList.remove('ready');
  setStageControlsEnabled(false);
  setStatus('Static preview · Wasm unavailable');
}

function onReducedMotionChange() {
  if (failed) return;
  if (reduced.matches) {
    stopLoop();
    clearTimeout(frameTimer);
    frameTimer = null;
    renderGen++;
    if (composerDraw) {
      composerDraw('', '', '', 0, 'Default', 'none', 'geist', '', false, false, false, false, () => {}, () => {});
    }
    dom.preview?.classList.remove('ready');
    setStageControlsEnabled(false);
    setStatus('Reduced motion · static');
    return;
  }
  if (!composerDraw && !booting) {
    bootRuntime();
  } else if (composerDraw) {
    renderStage(true, true, false);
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
  if (booting || composerDraw || failed) return;
  if (reduced.matches) {
    setStatus('Reduced motion · static');
    return;
  }
  if (!window.WebAssembly || !window.Intl?.Segmenter || !hasWebGL()) {
    markUnavailable();
    return;
  }
  booting = true;
  setStatus('Loading Wasm…');
  window.__torphWasmBase = '/wasm/';
  window.torph = {
    register() {},
    connect() {},
    connectComposer(factory, snippetFn, guidanceFn) {
      if (failed) return;
      clearTimeout(bootTimer);
      kotlinSnippet = snippetFn;
      kotlinGuidance = guidanceFn;
      surfaceHost = document.createElement('span');
      surfaceHost.className = 'surface';
      surfaceHost.inert = true;
      dom.preview?.append(surfaceHost);
      composerDraw = factory(surfaceHost);
      if (reduced.matches) {
        updateCodeAndGuidance();
        setStatus('Reduced motion · static');
        return;
      }
      renderStage(true, true, false);
    },
    unavailable: markUnavailable,
  };

  bootTimer = setTimeout(() => {
    if (!composerDraw) markUnavailable();
  }, 30000);

  const script = document.createElement('script');
  script.src = '/wasm/gallery.js';
  script.onerror = markUnavailable;
  window.addEventListener('unhandledrejection', () => {
    if (!composerDraw) markUnavailable();
  });
  document.head.append(script);
}

// Wire controls
dom.presetSelect?.addEventListener('change', () => {
  if (dom.presetSelect.value) {
    loadDemoPreset(dom.presetSelect.value, true);
  } else {
    activePresetId = null;
    activePresetValues = null;
    syncVisualStageChrome();
  }
});

const onTextEdit = () => {
  activePresetId = null;
  activePresetValues = null;
  if (dom.presetSelect) dom.presetSelect.value = '';
  state.from = dom.fromInput?.value ?? '';
  state.to = dom.toInput?.value ?? '';
  state.showingEnd = true;
  syncVisualStageChrome();
  updateCodeAndGuidance();
  clearTimeout(editDebounce);
  editDebounce = setTimeout(() => renderStage(true, true, false), 180);
};
dom.fromInput?.addEventListener('input', onTextEdit);
dom.toInput?.addEventListener('input', onTextEdit);

dom.preview?.addEventListener('click', () => triggerSwap(true));
dom.morphBtn?.addEventListener('click', () => triggerSwap(true));
dom.replayBtn?.addEventListener('click', () => renderStage(true, true, true));

dom.slowBtn?.addEventListener('click', () => {
  state.slow = !state.slow;
  syncVisualStageChrome();
  renderStage(true, true, false);
});

dom.loopBtn?.addEventListener('click', () => {
  state.loop = !state.loop;
  syncVisualStageChrome();
  if (state.loop) {
    triggerSwap(false);
  } else {
    stopLoop();
  }
});

dom.addPluginBtn?.addEventListener('click', () => {
  const id = dom.pluginSelect?.value;
  if (!id || state.plugins.includes(id)) return;
  state.plugins = [...state.plugins, id];
  syncControlsAndRender(true);
});

dom.easeModeCurve?.addEventListener('click', () => {
  state.easeMode = 'curve';
  syncControlsAndRender(true);
});

dom.easeModeSpring?.addEventListener('click', () => {
  state.easeMode = 'spring';
  syncControlsAndRender(true);
});

dom.curveSelect?.addEventListener('change', () => {
  state.curve = dom.curveSelect.value;
  syncControlsAndRender(true);
});

dom.durationInput?.addEventListener('input', () => {
  state.durationMs = Number.parseInt(dom.durationInput.value, 10) || 700;
  if (dom.durationVal) dom.durationVal.textContent = `${state.durationMs} ms`;
  updateCodeAndGuidance();
});
dom.durationInput?.addEventListener('change', () => {
  renderStage(true, true, false);
});

dom.stiffnessInput?.addEventListener('input', () => {
  state.stiffness = Number.parseInt(dom.stiffnessInput.value, 10) || 300;
  if (dom.stiffnessVal) dom.stiffnessVal.textContent = String(state.stiffness);
  updateCodeAndGuidance();
});
dom.stiffnessInput?.addEventListener('change', () => renderStage(true, true, false));

dom.dampingInput?.addEventListener('input', () => {
  state.damping = Number.parseInt(dom.dampingInput.value, 10) || 20;
  if (dom.dampingVal) dom.dampingVal.textContent = String(state.damping);
  updateCodeAndGuidance();
});
dom.dampingInput?.addEventListener('change', () => renderStage(true, true, false));

for (const btn of dom.springPresetBtns) {
  btn.addEventListener('click', () => {
    const [s, d] = (btn.dataset.springPreset || '300:20').split(':').map((n) => Number.parseInt(n, 10));
    state.easeMode = 'spring';
    state.stiffness = s;
    state.damping = d;
    syncControlsAndRender(true);
  });
}

for (const btn of dom.sizingBtns) {
  btn.addEventListener('click', () => {
    state.sizing = btn.dataset.sizing || 'none';
    syncControlsAndRender(true);
  });
}

for (const btn of dom.fontBtns) {
  btn.addEventListener('click', () => {
    state.font = btn.dataset.font || 'geist';
    syncControlsAndRender(true);
  });
}

async function copyTextWithFeedback(btn, text, successLabel) {
  const original = (btn.dataset.originalLabel ??= btn.textContent);
  const token = (btn._copyToken = (btn._copyToken || 0) + 1);
  clearTimeout(btn._copyTimer);
  try {
    await navigator.clipboard.writeText(text);
    if (btn._copyToken !== token) return;
    btn.textContent = successLabel;
  } catch {
    if (btn._copyToken !== token) return;
    btn.textContent = 'Copy failed';
  }
  btn._copyTimer = setTimeout(() => {
    if (btn._copyToken !== token) return;
    btn.textContent = original;
  }, 1500);
}

dom.copyCodeBtn?.addEventListener('click', () => {
  if (dom.codeOutput?.textContent) {
    copyTextWithFeedback(dom.copyCodeBtn, dom.codeOutput.textContent, 'Copied Kotlin');
  }
});

dom.copyLinkBtn?.addEventListener('click', () => {
  const shareUrl = buildShareUrl();
  history.replaceState(null, '', shareUrl);
  copyTextWithFeedback(dom.copyLinkBtn, shareUrl, 'Copied link');
});

// Theme toggle synced with Starlight's starlight-theme key
const syncThemeBtn = () => {
  dom.themeBtn?.setAttribute('aria-pressed', String(isLightTheme()));
};
syncThemeBtn();
dom.themeBtn?.addEventListener('click', () => {
  const next = isLightTheme() ? 'dark' : 'light';
  document.documentElement.dataset.theme = next;
  try {
    localStorage.setItem('starlight-theme', next);
  } catch {}
  syncThemeBtn();
  renderStage(false, false, false);
  startLoopIfNeeded();
});

reduced.addEventListener('change', onReducedMotionChange);
document.addEventListener('visibilitychange', () => {
  if (document.hidden) {
    stopLoop();
    return;
  }
  if (composerDraw && !failed && !reduced.matches) {
    renderStage(false, false, false);
    startLoopIfNeeded();
  }
});

applyUrlParams();
bootRuntime();
