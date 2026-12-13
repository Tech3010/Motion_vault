const AppState = {
  activeTab: 'cutout',
  overlay: null,
  promptMode: 'keep',
  invertMask: false,
  trackOverlay: false,
  chromaHex: '#00FF00',
  playing: false,
  trimIn: 0,
  trimOut: null,
  mediaPath: null
};

function bindVal(id, value) {
  const el = document.getElementById(id);
  if (el) el.textContent = value;
}

function setTheme(theme) {
  document.documentElement.setAttribute('data-theme', theme);
  if (window.MotionBridge && window.MotionBridge.setTheme) {
    window.MotionBridge.setTheme(theme);
  }
  syncThemeButtons();
}

function syncThemeButtons() {
  const cur = document.documentElement.getAttribute('data-theme') || 'dark';
  document.querySelectorAll('[data-set-theme]').forEach(btn => {
    btn.classList.toggle('btn-primary', btn.getAttribute('data-set-theme') === cur);
  });
}

function switchTab(tab) {
  AppState.activeTab = tab;
  AppState.overlay = null;
  document.getElementById('btn-queue').classList.remove('active');
  document.getElementById('btn-settings').classList.remove('active');
  document.getElementById('shared-viewport').classList.remove('hidden');
  document.getElementById('shared-export-drawer').classList.remove('hidden');

  document.querySelectorAll('.panel-view').forEach(v => v.classList.remove('active'));
  document.getElementById('view-' + tab).classList.add('active');

  document.querySelectorAll('.nav-tab').forEach(b => {
    b.classList.toggle('active', b.getAttribute('data-tab') === tab);
  });

  const labels = { cutout: 'Cutout', stabilizer: 'Stabilizer', motionblur: 'Motion Blur' };
  document.getElementById('engine-mode-pill').textContent = labels[tab] || tab;
}

function openOverlay(name) {
  if (AppState.overlay === name) {
    closeOverlays();
    return;
  }
  AppState.overlay = name;
  document.getElementById('shared-viewport').classList.add('hidden');
  document.getElementById('shared-export-drawer').classList.add('hidden');
  document.querySelectorAll('.panel-view').forEach(v => v.classList.remove('active'));
  document.getElementById('view-' + name).classList.add('active');

  document.getElementById('btn-queue').classList.toggle('active', name === 'queue');
  document.getElementById('btn-settings').classList.toggle('active', name === 'settings');

  if (name === 'settings') refreshDiagnostics();
}

function closeOverlays() {
  switchTab(AppState.activeTab);
}

/* Cutout Controls */
function setPromptMode(mode) {
  AppState.promptMode = mode;
  document.querySelectorAll('[data-prompt-mode]').forEach(b => {
    b.classList.toggle('btn-gold', b.getAttribute('data-prompt-mode') === mode);
  });
}

function toggleInvertMask() {
  AppState.invertMask = !AppState.invertMask;
  const btn = document.getElementById('btn-invert-mask');
  btn.classList.toggle('btn-gold', AppState.invertMask);
}

function addCutoutObject() {
  if (window.MotionBridge && window.MotionBridge.addCutoutObject) {
    window.MotionBridge.addCutoutObject();
  }
}

function propagateMask(direction) {
  if (window.MotionBridge && window.MotionBridge.propagateMask) {
    window.MotionBridge.propagateMask(direction);
  }
}

function onCutBgModeChange() {
  const mode = document.getElementById('cut-bg-mode').value;
  document.getElementById('chroma-color-block').classList.toggle('hidden', mode !== 'chroma_mp4');
}

function setChromaColor(hex, swatchEl) {
  const clean = /^#[0-9A-Fa-f]{6}$/.test(hex) ? hex.toUpperCase() : '#00FF00';
  AppState.chromaHex = clean;
  document.getElementById('val-chroma-hex').textContent = clean;
  document.getElementById('chroma-hex-input').value = clean;
  document.querySelectorAll('.swatch').forEach(s => s.classList.remove('active'));
  if (swatchEl) swatchEl.classList.add('active');
}

/* Stabilizer Controls */
function onStabMaskModeChange() {
  const mode = document.getElementById('stab-mask-mode').value;
  document.getElementById('drawer-soft-follow').classList.toggle('hidden', mode !== 'soft_follow');
}

function onStabBorderChange() {
  const mode = document.getElementById('stab-border').value;
  const showMirror = (mode === 'mirror_only' || mode === 'temporal_mirror');
  document.getElementById('mirror-controls-block').classList.toggle('hidden', !showMirror);
}

function toggleTrackOverlay() {
  AppState.trackOverlay = !AppState.trackOverlay;
  const btn = document.getElementById('btn-track-overlay');
  btn.textContent = 'Track Overlay: ' + (AppState.trackOverlay ? 'On' : 'Off');
  btn.classList.toggle('btn-gold', AppState.trackOverlay);
}

function startTwoPointHorizon() {
  if (window.MotionBridge && window.MotionBridge.startHorizonPicker) {
    window.MotionBridge.startHorizonPicker();
  }
}

/* Shared Viewport / Timeline Hooks */
function pickMedia() {
  if (window.MotionBridge && window.MotionBridge.pickMedia) {
    window.MotionBridge.pickMedia(AppState.activeTab);
  }
}

function togglePlay() {
  AppState.playing = !AppState.playing;
  document.getElementById('btn-play').textContent = AppState.playing ? 'Pause' : 'Play';
  if (window.MotionBridge && window.MotionBridge.setPlayback) {
    window.MotionBridge.setPlayback(AppState.playing);
  }
}

function stepFrame(delta) {
  if (window.MotionBridge && window.MotionBridge.stepFrame) {
    window.MotionBridge.stepFrame(delta);
  }
}

function onScrub(val) {
  if (window.MotionBridge && window.MotionBridge.seekNormalized) {
    window.MotionBridge.seekNormalized(Number(val) / 1000.0);
  }
}

function setTrimPoint(which) {
  const cur = Number(document.getElementById('timeline-scrub').value);
  if (which === 'in') {
    AppState.trimIn = cur;
    document.getElementById('trim-in-lbl').textContent = 'In: ' + cur;
  } else {
    AppState.trimOut = cur;
    document.getElementById('trim-out-lbl').textContent = 'Out: ' + cur;
  }
}

/* Export & Preset Serialization */
function collectExportConfig() {
  return {
    container: document.getElementById('exp-container').value,
    encoder: document.getElementById('exp-encoder').value,
    resolution: document.getElementById('exp-res').value,
    crf: Number(document.getElementById('exp-crf').value),
    colorSpace: document.getElementById('exp-color').value,
    audio: document.getElementById('exp-audio').value,
    trimIn: AppState.trimIn,
    trimOut: AppState.trimOut
  };
}

function collectToolConfig(tool) {
  if (tool === 'cutout') {
    return {
      model: document.getElementById('cutout-model').value,
      invertMask: AppState.invertMask,
      confidence: Number(document.getElementById('cut-conf').value),
      edgeShift: Number(document.getElementById('cut-shift').value),
      feather: Number(document.getElementById('cut-feather').value),
      guidedFilter: document.getElementById('cut-guided').checked,
      temporalSmooth: document.getElementById('cut-temporal').checked,
      spillSuppress: document.getElementById('cut-spill').checked,
      bgMode: document.getElementById('cut-bg-mode').value,
      chromaHex: AppState.chromaHex
    };
  }
  if (tool === 'stabilizer') {
    return {
      model: document.getElementById('stab-model').value,
      tracker: document.getElementById('stab-tracker').value,
      solver: document.getElementById('stab-solver').value,
      maskMode: document.getElementById('stab-mask-mode').value,
      softFollowDamp: Number(document.getElementById('sf-damp').value),
      softFollowCap: Number(document.getElementById('sf-cap').value),
      softFollowRot: document.getElementById('sf-rot').checked,
      softFollowScale: document.getElementById('sf-scale').checked,
      smoothXY: Number(document.getElementById('stab-xy').value),
      smoothRZ: Number(document.getElementById('stab-rz').value),
      rigidity: Number(document.getElementById('stab-rigid').value),
      horizonDeg: Number(document.getElementById('stab-horizon').value),
      wobbleSuppress: document.getElementById('stab-wobble').checked,
      temporalDeblur: Number(document.getElementById('stab-deblur').value),
      borderMode: document.getElementById('stab-border').value,
      mirrorBlur: Number(document.getElementById('mir-blur').value),
      mirrorFeather: Number(document.getElementById('mir-feather').value),
      mirrorDim: Number(document.getElementById('mir-dim').value),
      maxCropPct: Number(document.getElementById('stab-crop').value)
    };
  }
  return {
    flowEngine: document.getElementById('mb-flow').value,
    shutterAngle: Number(document.getElementById('mb-angle').value),
    shutterPhase: Number(document.getElementById('mb-phase').value),
    samples: Number(document.getElementById('mb-samples').value),
    velocityClamp: Number(document.getElementById('mb-clamp').value),
    sceneCutDetect: document.getElementById('mb-scenecut').checked,
    duplicateGuard: document.getElementById('mb-dupguard').checked,
    fbConsistency: document.getElementById('mb-fbcheck').checked,
    autoSubjectSep: document.getElementById('mb-autosep').checked,
    bgBlurPct: Number(document.getElementById('mb-bg').value),
    fgBlurPct: Number(document.getElementById('mb-fg').value),
    holeDilatePx: Number(document.getElementById('mb-dilate').value)
  };
}

function enqueueJob(tool) {
  const payload = JSON.stringify({
    tool: tool,
    params: collectToolConfig(tool),
    exportConfig: collectExportConfig()
  });
  if (window.MotionBridge && window.MotionBridge.enqueueJob) {
    window.MotionBridge.enqueueJob(payload);
    openOverlay('queue');
  }
}

function saveCurrentPreset(tool) {
  const payload = JSON.stringify({ tool: tool, params: collectToolConfig(tool), exportConfig: collectExportConfig() });
  if (window.MotionBridge && window.MotionBridge.savePreset) {
    window.MotionBridge.savePreset(tool, payload);
  }
}

/* Settings & Real Native Diagnostics (Zero Hardcoded Values) */
function saveSetting(key, val) {
  if (window.MotionBridge && window.MotionBridge.setAppState) {
    window.MotionBridge.setAppState(key, String(val));
  }
}

function confirmCleanTemp() {
  if (!confirm('Delete all temporary files in /MotionVault/Temp/?')) return;
  if (window.MotionBridge && window.MotionBridge.cleanTempFolder) {
    window.MotionBridge.cleanTempFolder();
  }
}

function kv(label, value, cls) {
  return '<div class="kv-row"><span>' + label + '</span><span class="mono ' + (cls || '') + '">' + value + '</span></div>';
}

function refreshDiagnostics() {
  const diagEl = document.getElementById('diag-list');
  const modelsEl = document.getElementById('models-list');
  const pathEl = document.getElementById('set-vault-path');

  if (!window.MotionBridge || !window.MotionBridge.getSystemDiagnostics) {
    diagEl.innerHTML = kv('Native Bridge', 'Unavailable', 'err');
    modelsEl.textContent = 'Unavailable outside Android';
    return;
  }

  const d = JSON.parse(window.MotionBridge.getSystemDiagnostics());
  const nc = d.native_core || {};
  const ff = d.ffmpeg || {};
  const ort = d.onnx_runtime || {};
  const hw = d.hardware || {};

  if (window.MotionBridge.ensureStorageFolders) {
    const st = JSON.parse(window.MotionBridge.ensureStorageFolders());
    pathEl.textContent = st.root || '—';
  }

  diagEl.innerHTML =
    kv('OpenCV + Contrib', nc.opencv_version || nc.error || '—', nc.opencv_version ? 'ok' : 'err') +
    kv('videostab (Inpaint/Wobble/Deblur)', nc.videostab_ready ? 'READY' : 'OFF', nc.videostab_ready ? 'ok' : 'err') +
    kv('Guided Filter (Edge Snap)', nc.guided_filter_ready ? 'READY' : 'OFF', nc.guided_filter_ready ? 'ok' : 'err') +
    kv('Eigen 3', nc.eigen_ready ? ('v' + nc.eigen_version) : 'OFF', nc.eigen_ready ? 'ok' : 'err') +
    kv('FFmpegKit Full-GPL 16KB', ff.ready ? ff.version : 'OFF', ff.ready ? 'ok' : 'err') +
    kv('ONNX Runtime', ort.ready ? ('v' + ort.version) : 'OFF', ort.ready ? 'ok' : 'err') +
    kv('OpenGL ES', hw.gles_version || '—', 'ok') +
    kv('Device / API / ABI', (hw.model || '—') + ' · API ' + (hw.android_api || '—') + ' · ' + (hw.abi || '—')) +
    kv('RAM Available', (hw.ram_avail_mb || '—') + ' / ' + (hw.ram_total_mb || '—') + ' MB');

  const ext = d.external_models || [];
  if (ext.length === 0) {
    modelsEl.textContent = 'No external .onnx files found in /MotionVault/Models/';
  } else {
    modelsEl.innerHTML = ext.map(m => kv(m.name, m.size_mb + ' MB', 'ok')).join('');
  }
}

document.addEventListener('DOMContentLoaded', () => {
  syncThemeButtons();
  onCutBgModeChange();
  onStabMaskModeChange();
  onStabBorderChange();
  if (window.MotionBridge && window.MotionBridge.getAppState) {
    document.getElementById('set-ask-model').checked = window.MotionBridge.getAppState('ask_model') === 'true';
  }
});
