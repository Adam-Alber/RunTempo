/* RunTempo · Sample-Accurate Web Audio API Cadence Metronome */
(() => {
  "use strict";

  const STORAGE_KEY = "runtempo_metronome_v1";
  const VALID_SOUNDS = new Set(["woodblock", "tick", "kick"]);
  const VALID_ACCENTS = new Set([0, 2, 4]);
  const LOOKAHEAD_MS = 25;
  const SCHEDULE_AHEAD_SEC = 0.10;

  function clamp(val, min, max) {
    return Math.max(min, Math.min(max, val));
  }

  function loadPrefs() {
    try {
      const raw = window.localStorage.getItem(STORAGE_KEY);
      if (!raw) return {};
      const parsed = JSON.parse(raw);
      return parsed && typeof parsed === "object" ? parsed : {};
    } catch {
      return {};
    }
  }

  function savePrefs(prefs) {
    try {
      window.localStorage.setItem(STORAGE_KEY, JSON.stringify(prefs));
    } catch {
      // Ignore storage failures on restricted file:// origins
    }
  }

  class RunTempoMetronome {
    constructor(options = {}) {
      const prefs = loadPrefs();
      this._onBeat = typeof options.onBeat === "function" ? options.onBeat : null;
      this._onStateChange =
        typeof options.onStateChange === "function" ? options.onStateChange : null;

      this.enabled = false; // Always start muted on app launch
      this.bpm = 180;
      this.sound = VALID_SOUNDS.has(prefs.sound) ? prefs.sound : "woodblock";
      this.accent = VALID_ACCENTS.has(Number(prefs.accent)) ? Number(prefs.accent) : 2;
      this.volume = typeof prefs.volume === "number" ? clamp(Math.round(prefs.volume), 0, 100) : 70;
      this.followPlayback = !!prefs.followPlayback;
      this.musicPlaying = false;

      this._ctx = null;
      this._masterGain = null;
      this._noiseBuffer = null;
      this._schedulerId = 0;
      this._worker = null;
      this._workerUrl = null;
      this._nextNoteTime = 0;
      this._beatIndex = 0;
      this._visualTimers = new Set();
      this._beatCount = 0;
    }

    _createWorkerTimer() {
      if (this._worker || typeof Worker === "undefined" || typeof Blob === "undefined") {
        return this._worker;
      }
      try {
        const src =
          "let tid=0;self.onmessage=(e)=>{if(e.data==='start'){if(!tid)tid=setInterval(()=>self.postMessage('tick')," +
          LOOKAHEAD_MS +
          ");}else if(e.data==='stop'){if(tid){clearInterval(tid);tid=0;}}};";
        const blob = new Blob([src], { type: "application/javascript" });
        this._workerUrl = URL.createObjectURL(blob);
        const w = new Worker(this._workerUrl);
        w.onmessage = () => this._schedulerTick();
        w.onerror = () => {
          // Fall back gracefully to window.setInterval if Worker fails
          this._destroyWorker();
          if (this.isRunning() && !this._schedulerId) {
            this._schedulerId = window.setInterval(() => this._schedulerTick(), LOOKAHEAD_MS);
          }
        };
        this._worker = w;
        return w;
      } catch {
        return null;
      }
    }

    _destroyWorker() {
      if (this._worker) {
        try {
          this._worker.postMessage("stop");
          this._worker.terminate();
        } catch {
          // ignore
        }
        this._worker = null;
      }
      if (this._workerUrl) {
        try {
          URL.revokeObjectURL(this._workerUrl);
        } catch {
          // ignore
        }
        this._workerUrl = null;
      }
    }

    _persist() {
      savePrefs({
        sound: this.sound,
        accent: this.accent,
        volume: this.volume,
        followPlayback: this.followPlayback,
      });
    }

    _emitState() {
      if (this._onStateChange) {
        this._onStateChange(this.getConfig());
      }
    }

    _ensureContext() {
      if (!this._ctx) {
        const AudioCtx = window.AudioContext || window.webkitAudioContext;
        if (!AudioCtx) return null;
        this._ctx = new AudioCtx();
        this._masterGain = this._ctx.createGain();
        this._masterGain.connect(this._ctx.destination);
        this._applyMasterGain();
        this._noiseBuffer = this._createNoiseBuffer(this._ctx);
      }
      if (this._ctx.state === "suspended") {
        const p = this._ctx.resume();
        if (p && typeof p.catch === "function") p.catch(() => {});
      }
      return this._ctx;
    }

    _createNoiseBuffer(ctx) {
      const length = Math.max(1, Math.floor(ctx.sampleRate * 0.018));
      const buffer = ctx.createBuffer(1, length, ctx.sampleRate);
      const data = buffer.getChannelData(0);
      for (let i = 0; i < length; i++) {
        data[i] = (Math.random() * 2 - 1) * Math.exp(-i / (length * 0.25));
      }
      return buffer;
    }

    _applyMasterGain() {
      if (!this._masterGain || !this._ctx) return;
      const gainVal = Math.pow(this.volume / 100, 1.5) * 0.9;
      this._masterGain.gain.setTargetAtTime(gainVal, this._ctx.currentTime, 0.012);
    }

    isRunning() {
      return this.enabled && (!this.followPlayback || this.musicPlaying);
    }

    getConfig() {
      return {
        enabled: this.enabled,
        running: this.isRunning(),
        bpm: this.bpm,
        sound: this.sound,
        accent: this.accent,
        volume: this.volume,
        followPlayback: this.followPlayback,
        musicPlaying: this.musicPlaying,
        beatCount: this._beatCount,
      };
    }

    _syncScheduler() {
      if (this.isRunning()) {
        this._startScheduler();
      } else {
        this._stopScheduler();
      }
      this._emitState();
    }

    _startScheduler() {
      if (this._schedulerId || (this._worker && this._workerRunning)) return;
      const ctx = this._ensureContext();
      if (!ctx) return;
      this._beatIndex = 0;
      this._nextNoteTime = ctx.currentTime + 0.03;
      const w = this._createWorkerTimer();
      if (w) {
        this._workerRunning = true;
        w.postMessage("start");
      } else {
        this._schedulerId = window.setInterval(() => this._schedulerTick(), LOOKAHEAD_MS);
      }
      this._schedulerTick();
    }

    _stopScheduler() {
      if (this._worker && this._workerRunning) {
        this._workerRunning = false;
        try {
          this._worker.postMessage("stop");
        } catch {
          // ignore
        }
      }
      if (this._schedulerId) {
        window.clearInterval(this._schedulerId);
        this._schedulerId = 0;
      }
      for (const tid of this._visualTimers) {
        window.clearTimeout(tid);
      }
      this._visualTimers.clear();
    }

    _schedulerTick() {
      const ctx = this._ctx;
      if (!ctx || !this.isRunning()) return;
      // Guard against clock drift (e.g., tab/window stall or resume)
      if (this._nextNoteTime < ctx.currentTime - 0.08) {
        this._nextNoteTime = ctx.currentTime + 0.025;
      }
      while (this._nextNoteTime < ctx.currentTime + SCHEDULE_AHEAD_SEC) {
        const beatInBar = this.accent > 0 ? this._beatIndex % this.accent : 0;
        const isAccent = this.accent > 0 && beatInBar === 0;
        this._scheduleBeat(ctx, this._nextNoteTime, beatInBar, isAccent);
        const secondsPerBeat = 60.0 / Math.max(40, this.bpm);
        this._nextNoteTime += secondsPerBeat;
        this._beatIndex += 1;
      }
    }

    _scheduleBeat(ctx, time, beatInBar, isAccent) {
      if (this.volume > 0) {
        if (this.sound === "tick") {
          this._playTick(ctx, time, isAccent);
        } else if (this.sound === "kick") {
          this._playKick(ctx, time, isAccent);
        } else {
          this._playWoodblock(ctx, time, isAccent);
        }
      }
      this._beatCount += 1;

      if (this._onBeat) {
        const delayMs = Math.max(0, (time - ctx.currentTime) * 1000);
        const tid = window.setTimeout(() => {
          this._visualTimers.delete(tid);
          if (this.isRunning() && this._onBeat) {
            this._onBeat(beatInBar, isAccent);
          }
        }, delayMs);
        this._visualTimers.add(tid);
      }
    }

    _playWoodblock(ctx, time, isAccent) {
      const base = isAccent ? 1180 : 840;
      const decay = isAccent ? 0.038 : 0.032;
      const peak = isAccent ? 0.88 : 0.56;

      // Primary tone
      const osc1 = ctx.createOscillator();
      const g1 = ctx.createGain();
      osc1.type = "triangle";
      osc1.frequency.setValueAtTime(base, time);
      osc1.frequency.exponentialRampToValueAtTime(base * 0.82, time + decay);
      g1.gain.setValueAtTime(0.0001, time);
      g1.gain.linearRampToValueAtTime(peak, time + 0.0018);
      g1.gain.exponentialRampToValueAtTime(0.0001, time + decay);
      osc1.connect(g1).connect(this._masterGain);
      osc1.start(time);
      osc1.stop(time + decay + 0.008);

      // Upper wooden overtone
      const osc2 = ctx.createOscillator();
      const g2 = ctx.createGain();
      osc2.type = "sine";
      osc2.frequency.setValueAtTime(base * 2, time);
      g2.gain.setValueAtTime(0.0001, time);
      g2.gain.linearRampToValueAtTime(peak * 0.34, time + 0.0012);
      g2.gain.exponentialRampToValueAtTime(0.0001, time + decay * 0.65);
      osc2.connect(g2).connect(this._masterGain);
      osc2.start(time);
      osc2.stop(time + decay + 0.005);

      // Crisp 5ms bandpassed noise transient
      if (this._noiseBuffer) {
        const src = ctx.createBufferSource();
        src.buffer = this._noiseBuffer;
        const bp = ctx.createBiquadFilter();
        bp.type = "bandpass";
        bp.frequency.setValueAtTime(isAccent ? 2800 : 2100, time);
        bp.Q.setValueAtTime(2.6, time);
        const ng = ctx.createGain();
        ng.gain.setValueAtTime(0.0001, time);
        ng.gain.linearRampToValueAtTime(isAccent ? 0.32 : 0.20, time + 0.0008);
        ng.gain.exponentialRampToValueAtTime(0.0001, time + 0.008);
        src.connect(bp).connect(ng).connect(this._masterGain);
        src.start(time);
        src.stop(time + 0.012);
      }
    }

    _playTick(ctx, time, isAccent) {
      const freq = isAccent ? 1560 : 1040;
      const decay = isAccent ? 0.028 : 0.022;
      const peak = isAccent ? 0.78 : 0.48;

      const osc = ctx.createOscillator();
      const g = ctx.createGain();
      osc.type = "sine";
      osc.frequency.setValueAtTime(freq, time);
      g.gain.setValueAtTime(0.0001, time);
      g.gain.linearRampToValueAtTime(peak, time + 0.0015);
      g.gain.exponentialRampToValueAtTime(0.0001, time + decay);
      osc.connect(g).connect(this._masterGain);
      osc.start(time);
      osc.stop(time + decay + 0.006);
    }

    _playKick(ctx, time, isAccent) {
      const startF = isAccent ? 155 : 125;
      const endF = isAccent ? 58 : 48;
      const decay = isAccent ? 0.095 : 0.075;
      const peak = isAccent ? 0.95 : 0.68;

      const osc = ctx.createOscillator();
      const g = ctx.createGain();
      osc.type = "sine";
      osc.frequency.setValueAtTime(startF, time);
      osc.frequency.exponentialRampToValueAtTime(endF, time + decay * 0.72);
      g.gain.setValueAtTime(0.0001, time);
      g.gain.linearRampToValueAtTime(peak, time + 0.002);
      g.gain.exponentialRampToValueAtTime(0.0001, time + decay);
      osc.connect(g).connect(this._masterGain);
      osc.start(time);
      osc.stop(time + decay + 0.01);

      if (isAccent) {
        const click = ctx.createOscillator();
        const cg = ctx.createGain();
        click.type = "triangle";
        click.frequency.setValueAtTime(900, time);
        click.frequency.exponentialRampToValueAtTime(240, time + 0.016);
        cg.gain.setValueAtTime(0.0001, time);
        cg.gain.linearRampToValueAtTime(0.28, time + 0.0012);
        cg.gain.exponentialRampToValueAtTime(0.0001, time + 0.018);
        click.connect(cg).connect(this._masterGain);
        click.start(time);
        click.stop(time + 0.022);
      }
    }

    setEnabled(val) {
      const next = !!val;
      if (this.enabled === next) return this.enabled;
      this.enabled = next;
      if (next) this._ensureContext();
      this._syncScheduler();
      return this.enabled;
    }

    toggle() {
      return this.setEnabled(!this.enabled);
    }

    setBpm(bpm) {
      const num = Number(bpm);
      if (!Number.isFinite(num)) return;
      const next = clamp(Math.round(num), 40, 260);
      if (this.bpm === next) return;
      this.bpm = next;
      if (this._ctx && this.isRunning()) {
        const now = this._ctx.currentTime;
        const maxNext = now + 60.0 / this.bpm;
        if (this._nextNoteTime < now || this._nextNoteTime > maxNext) {
          this._nextNoteTime = now + 0.02;
        }
      }
      this._emitState();
    }

    setSound(kind) {
      if (!VALID_SOUNDS.has(kind) || this.sound === kind) return;
      this.sound = kind;
      this._persist();
      this._emitState();
    }

    setAccent(beatsPerBar) {
      const val = Number(beatsPerBar);
      if (!VALID_ACCENTS.has(val) || this.accent === val) return;
      this.accent = val;
      this._beatIndex = 0;
      this._persist();
      this._emitState();
    }

    setVolume(vol) {
      const num = Number(vol);
      if (!Number.isFinite(num)) return;
      this.volume = clamp(Math.round(num), 0, 100);
      this._applyMasterGain();
      this._persist();
      this._emitState();
    }

    setFollowPlayback(val) {
      const next = !!val;
      if (this.followPlayback === next) return;
      this.followPlayback = next;
      this._persist();
      this._syncScheduler();
    }

    setMusicPlaying(playing) {
      const next = !!playing;
      if (this.musicPlaying === next) return;
      this.musicPlaying = next;
      if (this.followPlayback) {
        this._syncScheduler();
      } else {
        this._emitState();
      }
    }

    triggerTestBeat(isAccent = true) {
      const ctx = this._ensureContext();
      if (!ctx) return;
      this._scheduleBeat(ctx, ctx.currentTime + 0.005, 0, !!isAccent);
    }

    destroy() {
      this._stopScheduler();
      this._destroyWorker();
      if (this._ctx) {
        const p = this._ctx.close();
        if (p && typeof p.catch === "function") p.catch(() => {});
        this._ctx = null;
        this._masterGain = null;
      }
    }
  }

  window.RunTempoMetronome = RunTempoMetronome;
})();
