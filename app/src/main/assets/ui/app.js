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
  media: null,
  queue: [],
  presets: []
};

function bindVal(id, value) {
  const el = document.getElementById(id);
  if (el) el.textContent = value;
}

function escapeHtml(str) {
  return String(str || '')
    .replace(/&/g, '&amp;')
    .replace(/</g, '&lt;')
    .replace(/>/g, '&gt;')
    .replace(/"/g, '&quot;');
}

function formatTime(ms) {
  const safe = Math.max(0, Number(ms) || 0);
  const totalSec = safe / 1000;
  const mins = Math.floor(totalSec / 60);
  const secs = Math.floor(totalSec % 60);
  const cs = Math.floor((safe % 1000) / 10);
  return String(mins).padStart(2, '0') + ':' + String(secs).padStart(2, '0') + '.' + String(cs).padStart(2, '0');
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

function syncNativeViewport() {
  if (!window.MotionBridge || !window.MotionBridge.updateViewportRect) return;
  const stage = document.getElementById('viewport-stage');
  const visible = !AppState.overlay && !!AppState.media && !!stage;
  if (!visible) {
    window.MotionBridge.updateViewportRect(0, 0, 0, 0, false);
    return;
  }
  const rect = stage.getBoundingClientRect();
  window.MotionBridge.updateViewportRect(rect.left, rect.top, rect.width, rect.height, true);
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
  refreshPresetsForTab(tab);
  requestAnimationFrame(syncNativeViewport);
}

function openOverlay(name) {
  if (AppState.overlay === name) {
    closeOverlays();
    return;
  }
  AppState.overlay = name;
  if (AppState.playing) togglePlay();
  document.getElementById('shared-viewport').classList.add('hidden');
  document.getElementById('shared-export-drawer').classList.add('hidden');
  document.querySelectorAll('.panel-view').forEach(v => v.classList.remove('active'));
  document.getElementById('view-' + name).classList.add('active');

  document.getElementById('btn-queue').classList.toggle('active', name === 'queue');
  document.getElementById('btn-settings').classList.toggle('active', name === 'settings');

  syncNativeViewport();
  if (name === 'settings') refreshDiagnostics();
  if (name === 'queue') refreshQueueFromNative();
}

function closeOverlays() {
  switchTab(AppState.activeTab);
}

/* Native Callbacks */
window.onMediaLoaded = function(info) {
  AppState.media = info;
  AppState.playing = false;
  AppState.trimIn = 0;
  AppState.trimOut = null;

  document.getElementById('btn-play').textContent = 'Play';
  document.getElementById('viewport-empty').classList.add('hidden');
  document.getElementById('viewport-stage').classList.add('has-media');
  document.getElementById('btn-change-media').classList.remove('hidden');

  const resStr = (info.width && info.height) ? (info.width + 'x' + info.height) : 'Loaded';
  const fpsStr = info.isImage ? 'Photo' : (Math.round(info.fps * 10) / 10 + 'fps');
  const colStr = (info.colorSpace && info.colorSpace !== 'unknown') ? (' · ' + info.colorSpace.toUpperCase()) : '';
  document.getElementById('media-meta-pill').textContent = resStr + ' · ' + fpsStr + colStr;

  document.getElementById('timeline-scrub').value = 0;
  document.getElementById('timecode').textContent = '00:00.00 / ' + formatTime(info.durationMs);
  document.getElementById('trim-in-lbl').textContent = 'In: 00:00.00';
  document.getElementById('trim-out-lbl').textContent = 'Out: ' + formatTime(info.durationMs);

  requestAnimationFrame(syncNativeViewport);
};

window.onPlaybackTick = function(currentMs, durationMs, isPlaying) {
  AppState.playing = !!isPlaying;
  document.getElementById('btn-play').textContent = AppState.playing ? 'Pause' : 'Play';
  const dur = Math.max(1, Number(durationMs) || 1);
  const norm = Math.round((Math.min(dur, Math.max(0, Number(currentMs) || 0)) / dur) * 1000);
  document.getElementById('timeline-scrub').value = norm;
  document.getElementById('timecode').textContent = formatTime(currentMs) + ' / ' + formatTime(dur);
};

window.onQueueUpdated = function(jobs) {
  AppState.queue = Array.isArray(jobs) ? jobs : [];
  renderQueue();
};

window.onPermissionUpdated = function(status) {
  const el = document.getElementById('perm-status-text');
  const btn = document.getElementById('btn-grant-storage');
  if (!el || !btn) return;
  if (status && status.allFiles) {
    el.textContent = 'Granted';
    el.className = 'mono ok';
    btn.classList.add('hidden');
  } else {
    el.textContent = 'Needed for /MotionVault/';
    el.className = 'mono err';
    btn.classList.remove('hidden');
  }
};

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
  if (!AppState.media || AppState.media.isImage) return;
  AppState.playing = !AppState.playing;
  document.getElementById('btn-play').textContent = AppState.playing ? 'Pause' : 'Play';
  if (window.MotionBridge && window.MotionBridge.setPlayback) {
    window.MotionBridge.setPlayback(AppState.playing);
  }
}

function stepFrame(delta) {
  if (!AppState.media || AppState.media.isImage) return;
  if (window.MotionBridge && window.MotionBridge.stepFrame) {
    window.MotionBridge.stepFrame(delta);
  }
}

function onScrub(val) {
  if (!AppState.media || AppState.media.isImage) return;
  if (window.MotionBridge && window.MotionBridge.seekNormalized) {
    window.MotionBridge.seekNormalized(Number(val) / 1000.0);
  }
}

function setTrimPoint(which) {
  if (!AppState.media || AppState.media.isImage) return;
  const cur = Number(document.getElementById('timeline-scrub').value);
  const dur = Math.max(1, AppState.media.durationMs || 1);
  if (which === 'in') {
    AppState.trimIn = cur;
    const inMs = Math.round((cur / 1000) * dur);
    document.getElementById('trim-in-lbl').textContent = 'In: ' + formatTime(inMs);
  } else {
    AppState.trimOut = cur;
    const outMs = Math.round((cur / 1000) * dur);
    document.getElementById('trim-out-lbl').textContent = 'Out: ' + formatTime(outMs);
  }
  if (window.MotionBridge && window.MotionBridge.setTrimPoints) {
    const inMs = Math.round((AppState.trimIn / 1000) * dur);
    const outMs = AppState.trimOut !== null ? Math.round((AppState.trimOut / 1000) * dur) : dur;
    window.MotionBridge.setTrimPoints(inMs, outMs);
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

function applyToolConfig(tool, p, exp) {
  if (p) {
    if (tool === 'cutout') {
      if (p.model) document.getElementById('cutout-model').value = p.model;
      if (p.confidence !== undefined) { document.getElementById('cut-conf').value = p.confidence; bindVal('val-cut-conf', p.confidence); }
      if (p.edgeShift !== undefined) { document.getElementById('cut-shift').value = p.edgeShift; bindVal('val-cut-shift', p.edgeShift); }
      if (p.feather !== undefined) { document.getElementById('cut-feather').value = p.feather; bindVal('val-cut-feather', p.feather); }
      if (p.guidedFilter !== undefined) document.getElementById('cut-guided').checked = !!p.guidedFilter;
      if (p.temporalSmooth !== undefined) document.getElementById('cut-temporal').checked = !!p.temporalSmooth;
      if (p.spillSuppress !== undefined) document.getElementById('cut-spill').checked = !!p.spillSuppress;
      if (p.bgMode) { document.getElementById('cut-bg-mode').value = p.bgMode; onCutBgModeChange(); }
      if (p.chromaHex) setChromaColor(p.chromaHex, null);
    } else if (tool === 'stabilizer') {
      if (p.model) document.getElementById('stab-model').value = p.model;
      if (p.tracker) document.getElementById('stab-tracker').value = p.tracker;
      if (p.solver) document.getElementById('stab-solver').value = p.solver;
      if (p.maskMode) { document.getElementById('stab-mask-mode').value = p.maskMode; onStabMaskModeChange(); }
      if (p.smoothXY !== undefined) { document.getElementById('stab-xy').value = p.smoothXY; bindVal('val-stab-xy', p.smoothXY + '%'); }
      if (p.smoothRZ !== undefined) { document.getElementById('stab-rz').value = p.smoothRZ; bindVal('val-stab-rz', p.smoothRZ + '%'); }
      if (p.horizonDeg !== undefined) { document.getElementById('stab-horizon').value = p.horizonDeg; bindVal('val-stab-horizon', p.horizonDeg + '°'); }
      if (p.borderMode) { document.getElementById('stab-border').value = p.borderMode; onStabBorderChange(); }
      if (p.maxCropPct !== undefined) { document.getElementById('stab-crop').value = p.maxCropPct; bindVal('val-stab-crop', p.maxCropPct + '%'); }
    } else if (tool === 'motionblur') {
      if (p.flowEngine) document.getElementById('mb-flow').value = p.flowEngine;
      if (p.shutterAngle !== undefined) { document.getElementById('mb-angle').value = p.shutterAngle; bindVal('val-mb-angle', p.shutterAngle + '°'); }
      if (p.samples !== undefined) { document.getElementById('mb-samples').value = p.samples; bindVal('val-mb-samples', p.samples); }
      if (p.velocityClamp !== undefined) { document.getElementById('mb-clamp').value = p.velocityClamp; bindVal('val-mb-clamp', p.velocityClamp); }
    }
  }
  if (exp) {
    if (exp.container) document.getElementById('exp-container').value = exp.container;
    if (exp.encoder) document.getElementById('exp-encoder').value = exp.encoder;
    if (exp.resolution) document.getElementById('exp-res').value = exp.resolution;
    if (exp.crf !== undefined) { document.getElementById('exp-crf').value = exp.crf; bindVal('val-exp-crf', exp.crf); }
    if (exp.colorSpace) document.getElementById('exp-color').value = exp.colorSpace;
    if (exp.audio) document.getElementById('exp-audio').value = exp.audio;
  }
}

function enqueueJob(tool) {
  if (!AppState.media) {
    alert('Select a video or photo first.');
    return;
  }
  const payload = JSON.stringify({
    tool: tool,
    params: collectToolConfig(tool),
    exportConfig: collectExportConfig()
  });
  if (window.MotionBridge && window.MotionBridge.enqueueJob) {
    const res = JSON.parse(window.MotionBridge.enqueueJob(payload));
    if (res.ok) {
      openOverlay('queue');
    } else {
      alert(res.error || 'Could not queue job');
    }
  }
}

/* Queue UI */
function refreshQueueFromNative() {
  if (window.MotionBridge && window.MotionBridge.getQueueJobs) {
    AppState.queue = JSON.parse(window.MotionBridge.getQueueJobs());
    renderQueue();
  }
}

function renderQueue() {
  const activeCount = AppState.queue.filter(j => j.status === 'queued' || j.status === 'running').length;
  const badge = document.getElementById('queue-badge');
  if (badge) {
    badge.textContent = String(activeCount);
    badge.style.display = activeCount > 0 ? 'inline-flex' : 'none';
  }

  const listEl = document.getElementById('queue-list');
  if (!listEl) return;
  if (AppState.queue.length === 0) {
    listEl.innerHTML = '<div class="muted">No active or completed jobs.</div>';
    return;
  }

  listEl.innerHTML = AppState.queue.map(j => {
    const toolName = j.tool === 'cutout' ? 'Cutout' : (j.tool === 'motionblur' ? 'Motion Blur' : 'Stabilizer');
    const fileName = (j.media && j.media.fileName) ? j.media.fileName : 'Media';
    const pct = Math.max(0, Math.min(100, Number(j.progress) || 0));
    const statusCls = j.status === 'completed' ? 'ok' : (j.status === 'failed' ? 'err' : '');
    const metaLine = j.status === 'running'
      ? (escapeHtml(j.phase || 'Encoding') + ' · ' + pct + '% · ' + escapeHtml(j.fps || '0.0') + ' fps · ' + escapeHtml(j.speed || '0x') + ' · ETA ' + (j.etaSec || 0) + 's')
      : (j.outputPath ? escapeHtml(j.outputPath) : escapeHtml(j.message || j.status));

    const actions = (j.status === 'running' || j.status === 'queued')
      ? '<button class="btn btn-sm" onclick="cancelQueueJob(\'' + escapeHtml(j.id) + '\')">Cancel</button>'
      : '<button class="btn btn-sm" onclick="deleteQueueJob(\'' + escapeHtml(j.id) + '\')">Delete</button>';

    return '<div class="queue-item">' +
      '<div class="queue-head">' +
        '<div><strong>' + toolName + '</strong> <span class="muted">· ' + escapeHtml(fileName) + '</span></div>' +
        '<span class="mono ' + statusCls + '">' + escapeHtml(String(j.status || '').toUpperCase()) + '</span>' +
      '</div>' +
      '<div class="progress-track"><div class="progress-fill" style="width:' + pct + '%"></div></div>' +
      '<div class="queue-foot">' +
        '<span class="mono muted" style="font-size:11px;overflow:hidden;text-overflow:ellipsis">' + metaLine + '</span>' +
        actions +
      '</div>' +
    '</div>';
  }).join('');
}

function cancelQueueJob(jobId) {
  if (window.MotionBridge && window.MotionBridge.cancelJob) {
    AppState.queue = JSON.parse(window.MotionBridge.cancelJob(jobId));
    renderQueue();
  }
}

function deleteQueueJob(jobId) {
  if (!confirm('Remove this job from the queue list?')) return;
  if (window.MotionBridge && window.MotionBridge.deleteJob) {
    AppState.queue = JSON.parse(window.MotionBridge.deleteJob(jobId));
    renderQueue();
  }
}

function clearCompletedQueue() {
  if (!confirm('Clear all completed, failed, and cancelled jobs?')) return;
  if (window.MotionBridge && window.MotionBridge.clearCompletedJobs) {
    AppState.queue = JSON.parse(window.MotionBridge.clearCompletedJobs());
    renderQueue();
  }
}

/* JSON Presets */
function saveCurrentPreset(tool) {
  const name = prompt('Preset name:', tool + '_preset');
  if (!name || !name.trim()) return;
  const payload = JSON.stringify({ tool: tool, params: collectToolConfig(tool), exportConfig: collectExportConfig() });
  if (window.MotionBridge && window.MotionBridge.savePreset) {
    const res = JSON.parse(window.MotionBridge.savePreset(tool, name.trim(), payload));
    if (res.ok) {
      refreshPresetsForTab(tool);
    } else {
      alert(res.error || 'Could not save preset');
    }
  }
}

function refreshPresetsForTab(tool) {
  const sel = document.getElementById('preset-select-' + tool);
  if (!sel || !window.MotionBridge || !window.MotionBridge.listPresets) return;
  const list = JSON.parse(window.MotionBridge.listPresets(tool));
  sel.innerHTML = '<option value="">Load saved preset...</option>' +
    list.map(p => '<option value="' + escapeHtml(p.fileName) + '">' + escapeHtml(p.presetName) + '</option>').join('');
}

function onLoadPreset(tool, fileName) {
  if (!fileName || !window.MotionBridge || !window.MotionBridge.loadPreset) return;
  const raw = JSON.parse(window.MotionBridge.loadPreset(fileName));
  applyToolConfig(tool, raw.params, raw.exportConfig);
}

function deleteSelectedPreset(tool) {
  const sel = document.getElementById('preset-select-' + tool);
  if (!sel || !sel.value) return;
  if (!confirm('Delete preset "' + sel.options[sel.selectedIndex].text + '"?')) return;
  if (window.MotionBridge && window.MotionBridge.deletePreset) {
    window.MotionBridge.deletePreset(sel.value);
    refreshPresetsForTab(tool);
  }
}

/* Settings & Real Native Diagnostics */
function saveSetting(key, val) {
  if (window.MotionBridge && window.MotionBridge.setAppState) {
    window.MotionBridge.setAppState(key, String(val));
  }
}

function requestStorageAccess() {
  if (window.MotionBridge && window.MotionBridge.requestStorageAccess) {
    window.MotionBridge.requestStorageAccess();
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

  if (window.MotionBridge.getPermissionStatus) {
    window.onPermissionUpdated(JSON.parse(window.MotionBridge.getPermissionStatus()));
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
    kv('HW Encoders (H.264 / HEVC)', (hw.hw_h264_encoder ? 'H.264 ' : '') + (hw.hw_hevc_encoder ? 'HEVC' : ''), 'ok') +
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
  const ws = document.querySelector('.workspace');
  if (ws) {
    ws.addEventListener('scroll', () => requestAnimationFrame(syncNativeViewport), { passive: true });
  }
  window.addEventListener('resize', () => requestAnimationFrame(syncNativeViewport));
  refreshPresetsForTab('cutout');
  refreshQueueFromNative();
});
