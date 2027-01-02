//! Live recognition: the logic of the web demo's worker (asr/tinyzipf/web/demo_template.html).
//!
//! One streaming pass (320 ms chunks) over all the audio gives the live text; the "open" region (after the last
//! frozen sentence) is re-decoded with full context at every short pause and every 0.32 s of new audio (less often on a
//! slow device), with left context before it. Speech / silence: Silero VAD. A sentence ends when the model's
//! end-of-turn head says the speaker has finished (read at 0.24 s of silence, from a second pass over the turn; a "no"
//! again at 0.48 s), after 3 s of silence anyway, or when the re-decode writes . ? ! and the next sentence has already
//! started; `finish` freezes everything (the last sentence's end: see `close_last`). The language is fixed for the
//! session: to change it, start another one.

use alloc::string::String;
use alloc::vec::Vec;

use crate::model::Token;

#[cfg(not(feature = "std"))]
use crate::compat::F64Ext;
use crate::text::{W, balance_quotes, blank, cap, end_mark, is_end, norm, show_quotes, spans, trim_trail, units, words};
use crate::vad::{CHUNK, VadState};
use crate::{Event, Models, Options, Word};

pub(crate) const SR: i64 = 16000;
/// 40 ms frames: the unit of all cuts and of the VAD flags.
pub(crate) const FR: i64 = 640;
/// Left context of every re-decode.
const CTX: i64 = 4 * SR;
/// Frames of quiet that count as a pause (0.32 s).
const PAUSE: i64 = 8;
/// Silence the end-of-turn head is asked after (0.24 s).
pub(crate) const PAD: i64 = 6;
/// Quiet frames before a positive end-of-turn prediction is committed.
const CONFIRM: i64 = 12;
/// Re-decode at least this often (0.32 s) while there is new audio: the stream's words are often corrected by the
/// re-decode, so this is how soon the right word shows. A slow device re-decodes less often: the gap after each one is
/// twice its time (at most ~1/3 of real time).
const REFRESH: i64 = 5120;
/// Frames of speech (0.2 s) a re-decode waits for when a sound begins.
const ONSET: usize = 5;
/// Frames of speech (0.4 s) behind words that stay when the next re-decode writes nothing.
const HEARD: usize = 10;
/// Audio a re-decode must have heard after a sentence end it writes before that sentence is frozen (s).
const SURE: f64 = 1.5;
/// Re-decoded length that forces a cut at the longest pause.
pub(crate) const CAP: i64 = 20 * SR;
/// Silence after the audio of a full pass (the model writes the last word only once it has heard some).
pub(crate) const TAIL: usize = 12800;

#[cfg(feature = "c-api")]
fn replay_start(samples: usize, low_cpu: bool) -> i64 {
    // Limit this shortcut to the first two language checks. Older sessions
    // can span several clauses whose re-decodes inform commit decisions.
    if samples > (SR * 16 / 5) as usize {
        return 0;
    }
    let step = if low_cpu { 2 * REFRESH } else { REFRESH };
    samples as i64 / step * step
}

#[cfg(all(test, feature = "c-api"))]
#[test]
fn initial_replay_refresh_stays_inside_audio() {
    assert_eq!(replay_start(0, true), 0);
    assert_eq!(replay_start(25600, true), 20480);
    assert_eq!(replay_start(49920, true), 40960);
    assert_eq!(replay_start(49920, false), 46080);
    assert_eq!(replay_start(98560, true), 0);
}

// Distinguish the existing noise floor from a new quiet onset the VAD
// could have missed. Compare each 10 ms block to the last 240 ms of the
// confirmed pause. Reject a rise above 3 dB, prominent peaks or loud noise.
fn steady_pause(audio: &[f32]) -> bool {
    const WINDOW: usize = (SR / 100) as usize;
    const BASE: usize = (PAD * FR) as usize;
    if audio.len() < BASE || audio.len() % WINDOW != 0 { return false; }
    let energy = |block: &[f32]| block.iter().map(|x| x * x).sum::<f32>();
    let floor = energy(&audio[..BASE]) / BASE as f32;
    let limit = (2.0 * floor).min(1.0 / (256.0 * 256.0)) * WINDOW as f32;
    audio.chunks_exact(WINDOW).all(|block|
        block.iter().all(|x| x.abs() <= 1.0 / 128.0) && energy(block) <= limit)
}

// A greedy refresh 320–440 ms into a pause has already encoded the
// utterance with a padded tail. Keep the matrix (never the hypothesis)
// until speech resumes or the end-of-turn check at 480 ms.
struct PausePreview {
    at: i64,
    open: i64,
    map: Vec<i64>,
    enc: Vec<f32>,
    frames: usize,
}

impl PausePreview {
    fn matches(&self, pos: i64, open: i64, map: &[i64]) -> bool {
        let age = pos - self.at;
        age > 0 && age <= (CONFIRM - PAUSE) * FR
            && self.open == open && self.map.len() as i64 * FR + age == map.len() as i64 * FR
            && map.starts_with(&self.map)
    }
}

// Encoder output for the just-completed turn, before adding any artificial silence.
struct PauseEncoding {
    start: i64,
    end: i64,
    frames: usize,
    enc: Vec<f32>,
    cost: f64,
}

impl PauseEncoding {
    fn covers(&self, a: i64, b: i64, kept: usize) -> bool {
        // compress only drops frames, so equal bounds and count also
        // rule out compressed silence and any change of left context.
        self.start == a * FR && self.end == b * FR && self.end - self.start == kept as i64 * FR
    }
}

// Single-use acoustics for the same recording and model. All original PCM
// and zero padding must match before reusing a complete encoder output or
// turn score. A shorter prefix can share only local convolution results.
#[derive(Default)]
pub(crate) struct FinishAudio {
    pcm: Vec<f32>,
    front: Vec<f32>,
    padded: Option<(Vec<f32>, usize)>,
    end: Option<(usize, f32)>,
}

impl FinishAudio {
    fn matches(&self, x: &[f32]) -> bool {
        !x.is_empty() && !self.pcm.is_empty() && x.iter().zip(&self.pcm).all(|(a, b)| a.to_bits() == b.to_bits())
            && x.get(self.pcm.len()..).is_none_or(|pad| pad.iter().all(|v| v.to_bits() == 0))
    }

    pub(crate) fn prefix(&self, x: &[f32]) -> &[f32] {
        if !self.front.is_empty() && self.matches(x) { &self.front } else { &[] }
    }

    pub(crate) fn encoded(&self, x: &[f32]) -> Option<(&[f32], usize)> {
        let (enc, frames) = self.padded.as_ref()?;
        (x.len() == self.pcm.len() + TAIL && self.matches(x)).then_some((enc, *frames))
    }

    pub(crate) fn probability(&self, x: &[f32]) -> Option<f32> {
        let (samples, p) = self.end?;
        (samples == x.len() && self.matches(x)).then_some(p)
    }
}

pub struct Session<'m> {
    m: &'m Models,
    opt: Options,
    #[cfg(all(feature = "std", not(target_arch = "wasm32")))]
    t_start: std::time::Instant,
    lang: usize, // its place among the model's languages
    stream: crate::model::Stream<'m>,
    stoks: Vec<Token>,
    pending: Vec<f32>, // input not making a whole frame yet
    aud: Vec<f32>,     // kept audio, whole frames
    vf: Vec<bool>,     // their voiced flags
    last_end: f64,     // end of the last committed word (s)
    aud0: i64,         // sample of aud[0]
    pos: i64,          // samples received (whole frames)
    open0: i64,
    open: Vec<W>,
    sure: Vec<W>, // the words of `open` that the re-decode before it wrote too
    heard: usize, // frames of speech the last re-decode that wrote words had
    full_at: i64,
    full_dirty: bool,
    preview: Option<W>, // display only, never committed or retained as an open word
    pause_preview: Option<PausePreview>,
    quiet: i64,
    vbuf: Vec<f32>,
    vst: VadState,
    v_on: bool,
    spoke: bool,
    eou: bool,
    turn0: i64,
    gap: f64,
    ctx_len: i64,
    ended: bool,
    ntok: usize,
    dec_len: i64,
    last_shown: String,
    finished: bool,
    ev: Vec<Event>,
    unfinished: bool, // in a pause the end-of-turn head says the speaker goes on after
    skip_stream: bool, // second-pass only (enabled dynamically when falling behind)
    stream_secs: f64,  // cumulative wall time spent in stream.accept()
    stream_aud: i64,   // cumulative samples passed to stream.accept()
    open_ends: Vec<(f64, String)>, // sentence ends the last re-decode wrote (end s, word)
    prev_ends: Vec<(f64, String)>, // and the one before it
    last_frozen: Vec<(f64, String)>, // last few frozen words (end s, norm) to dedup late stream tail after freeze
    committed: Vec<Vec<Word>>, // kept only when tinypar is set, to format with full context at finish()
    ctx_graph: Option<crate::context::ContextGraph>, // context biasing for full-context re-decodes
}

impl<'m> Session<'m> {
    /// `lang`: the one language to recognize in: a code of [`Models::langs`], or a plain language the model has variants
    /// of ("uz": its first, "uz-Latn"). No language (""), a list, or a language the model does not have is an
    /// error: to choose among several, run [`crate::lid::Model::detect`] first and pass its answer.
    pub fn new(m: &'m Models, lang: &str, opt: Options) -> Result<Session<'m>, String> {
        let lang = m.one_lang(lang)?;
        Ok(Session {
            m,
            #[cfg(all(feature = "std", not(target_arch = "wasm32")))]
            t_start: std::time::Instant::now(),
            stream: m.asr.stream(lang, opt.low_cpu),
            opt,
            lang,
            stoks: Vec::new(),
            pending: Vec::new(),
            aud: Vec::new(),
            vf: Vec::new(),
            last_end: 0.0,
            aud0: 0,
            pos: 0,
            open0: 0,
            open: Vec::new(),
            sure: Vec::new(),
            heard: 0,
            full_at: 0,
            full_dirty: false,
            preview: None,
            pause_preview: None,
            quiet: 0,
            vbuf: Vec::new(),
            vst: VadState::new(),
            v_on: false,
            spoke: false,
            eou: false,
            turn0: 0,
            gap: 0.0,
            ctx_len: 0,
            ended: true,
            ntok: 0,
            dec_len: 0,
            last_shown: String::new(),
            finished: false,
            ev: Vec::new(),
            unfinished: false,
            skip_stream: false,
            stream_secs: 0.0,
            stream_aud: 0,
            open_ends: Vec::new(),
            prev_ends: Vec::new(),
            last_frozen: Vec::new(),
            committed: Vec::new(),
            ctx_graph: None,
        })
    }

    /// Bias full-context re-decodes toward rare / OOV words automatically extracted from prioritized raw text sources
    /// `(text, weight)`. Pass `score <= 0.0` for [`crate::DEFAULT_CONTEXT_SCORE`], or empty `sources` to clear.
    pub fn set_context(&mut self, sources: &[(&str, f32)], score: f32) {
        if sources.is_empty() || sources.iter().all(|(s, w)| s.trim().is_empty() || *w <= 0.0) {
            self.ctx_graph = None;
            return;
        }
        self.ctx_graph = self.m.asr.build_context(self.lang, sources, score, &[]);
    }

    /// Bias full-context re-decodes toward explicit hotword phrases. Pass empty `phrases` to clear.
    pub fn set_context_phrases(&mut self, phrases: &[&str], score: f32) {
        if phrases.is_empty() {
            self.ctx_graph = None;
            return;
        }
        self.ctx_graph = self.m.asr.build_context_phrases(self.lang, phrases, score);
    }

    /// The session's language: the model's own code for the one given.
    pub fn lang(&self) -> &str {
        self.m.code(self.lang)
    }

    /// End of the last voiced frame on the original timeline, in samples.
    #[cfg(feature = "c-api")]
    pub(crate) fn last_voiced_end(&self) -> usize {
        (self.pos - self.quiet * FR) as usize
    }

    /// Last live commitment, after all pending words have been resolved.
    #[cfg(feature = "c-api")]
    pub(crate) fn last_commit(&self) -> Option<(f32, &[(f64, String)])> {
        (self.finished && self.last_end > 0.0).then_some((self.last_end as f32, &self.last_frozen))
    }

    /// Feed 16 kHz audio (any length); returns what changed.
    pub fn push(&mut self, x: &[f32]) -> Vec<Event> {
        let m = self.m;
        m.with_threads(|| self.push_here(x, 0))
    }

    // When language detection replaces a young session, all the audio is
    // available at once. Keep stream state, VAD and pause handling, but skip
    // periodic previews preceding the last complete refresh interval.
    #[cfg(feature = "c-api")]
    pub(crate) fn replay(&mut self, x: &[f32], previous: Option<&Self>) -> Vec<Event> {
        let start = replay_start(x.len(), self.opt.low_cpu);
        let m = self.m;
        m.with_threads(|| {
            let Some(source) = previous.filter(|old| self.can_replay(old, x)) else {
                return self.push_here(x, start);
            };
            for frame in source.aud.chunks_exact(FR as usize) {
                self.frame(frame, start, Some(source));
            }
            self.pending.clone_from(&source.pending);
            self.vst = source.vst.clone();
            self.vbuf.clone_from(&source.vbuf);
            self.v_on = source.v_on;
            core::mem::take(&mut self.ev)
        })
    }

    // Even a single altered sample, a shifted start or a partial cache
    // requires the normal replay. The pending fragment has no VAD flag yet.
    #[cfg(feature = "c-api")]
    fn can_replay(&self, old: &Self, x: &[f32]) -> bool {
        self.opt.low_cpu && self.pos == 0 && self.pending.is_empty() && !self.finished
            && core::ptr::eq(self.m, old.m) && !old.finished && !old.skip_stream
            && old.aud0 == 0 && old.vf.len() * FR as usize == old.aud.len()
            && old.stream.has_replay_input(old.aud.len())
            && x.len() == old.aud.len() + old.pending.len()
            && x.iter().zip(old.aud.iter().chain(&old.pending)).all(|(a, b)| a.to_bits() == b.to_bits())
    }

    fn push_here(&mut self, x: &[f32], preview_from: i64) -> Vec<Event> {
        if self.finished {
            return Vec::new();
        }
        // Aligned microphone blocks can go directly to the decoder. Only
        // buffer a frame that straddles two pushes, even for long replays.
        let mut input = x;
        if !self.pending.is_empty() {
            let n = input.len().min(FR as usize - self.pending.len());
            self.pending.extend_from_slice(&input[..n]);
            input = &input[n..];
            if self.pending.len() == FR as usize {
                let mut joined = core::mem::take(&mut self.pending);
                self.frame(&joined, preview_from, None);
                joined.clear();
                self.pending = joined;
            }
        }
        let frames = input.chunks_exact(FR as usize);
        self.pending.extend_from_slice(frames.remainder());
        for frame in frames {
            self.frame(frame, preview_from, None);
        }
        core::mem::take(&mut self.ev)
    }

    /// End of audio: everything is frozen (the last `Commit`), then nothing more happens.
    #[cold]
    pub fn finish(&mut self) -> Vec<Event> {
        let m = self.m;
        m.with_threads(|| self.finish_here(None))
    }

    #[cfg(feature = "c-api")]
    pub(crate) fn finish_for_file(&mut self) -> (Vec<Event>, Option<FinishAudio>) {
        // Keep this path bounded to the low-CPU profile's ten-second turn.
        if self.finished || !self.opt.low_cpu || self.aud0 != 0
            || self.aud.len() + self.pending.len() > (10 * SR) as usize
        {
            return (self.finish(), None);
        }
        let m = self.m;
        let mut audio = FinishAudio::default();
        let events = m.with_threads(|| self.finish_here(Some(&mut audio)));
        (events, (!audio.pcm.is_empty()).then_some(audio))
    }

    fn finish_here(&mut self, mut cache: Option<&mut FinishAudio>) -> Vec<Event> {
        if self.finished {
            return Vec::new();
        }
        if !self.pending.is_empty() {
            let rest = core::mem::take(&mut self.pending);
            self.frame(&rest, 0, None);
        }
        self.finished = true;
        self.pause_preview = None;
        // The full pass reads the buffered audio including the last frame.
        // Padding the private live stream would only compute unused tokens.
        // A quiet tail after a frozen sentence has no open words left to
        // close. Never skip a refresh while dictation could still resume.
        if !self.settled_pause() {
            self.redecode(true, None, cache.as_deref_mut());
        }
        self.close_last(cache.as_deref_mut());
        if let Some(c) = cache {
            // Neither commit nor display needs the waveform after this point.
            // Keep the speech flags for word timing. Reject any earlier trim.
            if self.aud0 == 0 && self.aud.len() == self.pos as usize {
                c.front = self.stream.take_prefix();
                c.pcm = core::mem::take(&mut self.aud);
            }
        }
        self.stream.release_prefix();
        self.commit(true);
        self.stoks.clear();
        self.display();
        if let Some(ref para) = self.m.para {
            let pieces = core::mem::take(&mut self.committed);
            let total_chars: usize = pieces.iter().map(|ws| crate::tinypar::ParaState::split_texts(ws).iter().map(|s| s.chars().count()).sum::<usize>()).sum();
            if pieces.len() >= 2 && total_chars >= crate::tinypar::MIN_PARA_CHARS {
                let formatted = para.format_all(pieces, self.m.code(self.lang));
                self.ev.push(Event::Replace(formatted));
            }
        }
        core::mem::take(&mut self.ev)
    }

    fn now(&self) -> Option<f64> {
        if let Some(c) = &self.opt.clock {
            return Some(c());
        }
        // std::time::Instant panics on wasm32-unknown-unknown: the browser passes its clock
        #[cfg(all(feature = "std", not(target_arch = "wasm32")))]
        return Some(self.t_start.elapsed().as_secs_f64());
        #[cfg(not(all(feature = "std", not(target_arch = "wasm32"))))]
        None
    }

    /// Words out with the given texts, timed by [`spans`] from `from` (s).
    fn out(&self, ws: &[W], texts: impl Iterator<Item = String>, from: f64) -> Vec<Word> {
        let f0 = self.aud0 / FR;
        // the given texts (capitals) on the words; Khmer words cut into timed syllables, Chinese into characters
        let mut ws: Vec<W> = ws.iter().zip(texts).map(|(w, text)| W { w: text, ..w.clone() }).collect();
        ws = units(ws, self.m.asr.langs[self.lang].units);
        let sp = spans(&ws, from, |f| usize::try_from(f - f0).ok().and_then(|i| self.vf.get(i).copied()));
        ws.into_iter().zip(sp).map(|(w, (start, end))| Word { text: show_quotes(w.w, &self.m.asr.langs[self.lang]), start, end, join: w.join }).collect()
    }

    fn stream_words(&self) -> Vec<W> {
        words(&self.m.asr.pieces, &self.stoks, 0.0)
    }

    /// Frames [a, b) of the kept buffer, with their voiced flags. Clamped: at a sentence end the current frame's
    /// flag is not stored yet (it then counts as unvoiced).
    fn frames(&self, a: i64, b: i64) -> (&[f32], &[bool]) {
        let f0 = self.aud0 / FR;
        let (na, nv) = (self.aud.len() / FR as usize, self.vf.len());
        let (i, j) = ((a - f0) as usize, ((b - f0) as usize).min(na));
        (&self.aud[i * FR as usize..j * FR as usize], &self.vf[i.min(nv)..j.min(nv)])
    }

    /// Samples [a, b) from the kept buffer.
    fn audio(&self, a: i64, b: i64) -> &[f32] {
        let lo = (a - self.aud0).clamp(0, self.aud.len() as i64) as usize;
        let hi = (b - self.aud0).clamp(lo as i64, self.aud.len() as i64) as usize;
        &self.aud[lo..hi]
    }

    /// Keep only the audio a re-decode can still need (open region + left context).
    fn trim(&mut self) {
        let keep = (self.open0 - CTX).max(0);
        // Preserve the first short command through a confirmed pause so
        // the file pass can verify its convolution prefix. Bound the extra
        // history to two seconds beyond CTX. Token trimming is unchanged.
        let hold = self.opt.low_cpu && self.aud0 == 0 && self.turn0 == self.pos && self.pos <= CTX + 2 * SR;
        let k = if hold { 0 } else { ((keep - self.aud0) / FR).max(0) as usize };
        let k = k.min(self.aud.len() / FR as usize);
        self.aud.drain(..k * FR as usize);
        self.vf.drain(..k.min(self.vf.len()));
        self.aud0 += k as i64 * FR;
        if self.aud0 != 0 {
            self.stream.release_prefix();
        }
        // stream tokens before that too, up to a word start (the words after it come out the same)
        let first = |t: &Token| t.frame as i64 * FR >= keep;
        let word = |t: &Token| self.m.asr.pieces.get(t.id as usize).is_some_and(|p| p.starts_with('▁'));
        if let Some(j) = self.stoks.iter().position(first).and_then(|i| (1..=i).rev().find(|&j| word(&self.stoks[j]))) {
            self.stoks.drain(..j);
            self.ntok = self.ntok.saturating_sub(j);
        }
    }

    /// Capital after . ? ! (the re-decode sees the frozen sentence as left context and often continues it in
    /// lowercase).
    fn cap_first(&self, ws: &[W]) -> Vec<Word> {
        self.out(ws, ws.iter().enumerate().map(|(i, w)| if i == 0 && self.ended { cap(&w.w) } else { w.w.clone() }), self.last_end)
    }

    /// Frozen words go out once (commit); the open region and the live tail on every change.
    #[cold]
    fn display(&mut self) {
        // stream words after the last word the re-decode wrote (not after the audio it saw: if it wrote nothing for
        // the end, the stream's words stay)
        let o0 = self.open0 as f64 / SR as f64;
        let after = self.open.last().map_or(o0, |w| w.te + 0.04);
        let mut tw: Vec<W> = self.stream_words().into_iter().filter(|w| w.t >= after && w.t >= o0).collect();
        // the full pass times a word earlier than the stream: the stream's copy of the re-decode's last words (or
        // a partial word piece like "дума" after "думаешь?") can pass the time filter and show twice. Stream words
        // that repeat or prefix-match the last open (or just-frozen) words within 0.8 s go
        let (lw_te, last): (Option<f64>, Vec<String>) = if let Some(lw) = self.open.last() {
            (Some(lw.te), self.open[self.open.len().saturating_sub(3)..].iter().map(|w| norm(&w.w)).collect())
        } else if let Some((te, _)) = self.last_frozen.last() {
            (Some(*te), self.last_frozen.iter().map(|(_, w)| w.clone()).collect())
        } else {
            (None, Vec::new())
        };
        if let Some(lw_te) = lw_te {
            let (mut k, mut j) = (0, 0);
            while k < tw.len() && tw[k].t < lw_te + 0.8 {
                let nt = norm(&tw[k].w);
                let Some(i) = last[j.min(last.len())..].iter().position(|w| {
                    *w == nt || (!w.is_empty() && nt.chars().count() >= 2 && (w.starts_with(&nt) || nt.starts_with(w.as_str())))
                }) else {
                    break;
                };
                j += i + 1;
                k += 1;
            }
            tw.drain(..k);
        }
        // A stream fragment can arrive just after the extra preview.
        // Do not shorten its first word until a fresh hypothesis is ready.
        if let Some(first) = &self.preview {
            if tw.is_empty() {
                tw.push(first.clone());
            } else if tw.len() == 1 && norm(&first.w).starts_with(&norm(&tw[0].w)) {
                tw[0] = first.clone();
            }
        }
        // the tail's first letter is capitalized as one string (the first word with a letter)
        let mut open = self.cap_first(&self.open);
        let from = open.last().map_or(self.last_end, |w| w.end as f64); // the tail goes on after the open words
        let mut tail: Vec<Word> = self.out(&tw, tw.iter().map(|w| w.w.clone()), from);
        if self.open.is_empty() && self.ended {
            if let Some(w) = tail.iter_mut().find(|w| w.text.chars().any(|c| c.is_alphanumeric())) {
                w.text = cap(&w.text);
            }
        }
        let lang = &self.m.asr.langs[self.lang];
        // At the first refresh the greedy pass often invents a sentence
        // ending over padding. Hold just that last word until more evidence.
        // Keep the full hypothesis for re-decoding, commits and finish.
        if self.opt.low_cpu && self.full_at == 2 * REFRESH && self.open0 == 0
            && tail.is_empty() && open.len() > 1
            && open.last().is_some_and(|w| !w.join && is_end(&w.text, lang))
        {
            open.pop();
        }
        // a pause the end-of-turn head says the speaker goes on after: "..." on the last word shown (no mark or a
        // plain full stop) until speech comes back; shown only, never committed
        if let Some(w) = if tail.is_empty() { open.last_mut() } else { tail.last_mut() }.filter(|w| self.unfinished && open_end(&w.text, lang)) {
            w.text = close(&w.text, false, lang);
        }
        let mut key = String::new();
        for w in open.iter().chain([Word { text: "\0".into(), start: 0.0, end: 0.0, join: false }].iter()).chain(&tail) {
            key.push_str(&w.text);
            key.push(' ');
        }
        if key != self.last_shown {
            self.last_shown = key;
            self.ev.push(Event::Partial { open, tail });
        }
    }

    // A confirmed turn has already had its full beam search. A delayed
    // stream token dated before the cut belongs to that frozen turn.
    // Preserve the full recording and the independent file pass.
    fn settled_pause(&self) -> bool {
        let since = self.pos - self.turn0;
        self.opt.low_cpu && !self.skip_stream && !self.spoke && self.open.is_empty()
            && self.ended && !self.last_frozen.is_empty() && self.ctx_len == 0
            && self.turn0 == self.open0 + FR && self.full_at >= self.turn0
            && since <= 3 * SR && self.quiet == CONFIRM + since / FR
            && self.stoks.last().is_none_or(|t| t.frame as i64 * FR < self.open0)
            && self.aud0 <= self.turn0 - PAD * FR
            && steady_pause(self.audio(self.turn0 - PAD * FR, self.pos))
    }

    // A blank initial refresh can hide speech until 1.28 s. Allow one
    // tentative word after another 240 ms of uninterrupted speech. The
    // usual CPU budget and language replay cutoff apply to this pass too.
    fn retry_preview(&self) -> bool {
        self.opt.low_cpu && self.pos == 2 * REFRESH + PAD * FR && self.full_at == 2 * REFRESH
            && !self.skip_stream && self.ctx_graph.is_none() && self.open0 == 0
            && self.open.is_empty() && self.stoks.is_empty()
            && self.vf.iter().rev().take_while(|v| **v).count() >= HEARD
    }

    fn redecode(&mut self, final_pass: bool, pause: Option<PauseEncoding>, mut cache: Option<&mut FinishAudio>) {
        // left context, by how the last sentence was cut: none after an end of utterance, 1 s after a dot inside a
        // re-decode, 4 s after a forced cut mid-sentence
        let a = self.aud0.max(self.open0 - self.ctx_len) / FR;
        let b = self.pos / FR; // frames (cuts and the buffer are frame aligned)
        if b * FR - self.open0 < SR / 5 {
            return;
        }
        let (x, mut map) = {
            let (fr, v) = self.frames(a, b);
            compress(fr, v, a)
        };
        self.dec_len = map.len() as i64 * FR;
        if map.is_empty() {
            return;
        }
        let t0 = self.now();
        // the search on this thread: other threads sleep through its small steps (fewer cycles, a few ms later);
        // in low_cpu mode, mid-sentence live refreshes use greedy (beam 1), while sentence-end / finish use opt.beam
        let beam = if self.opt.low_cpu && !final_pass { 1 } else { self.opt.beam };
        // A short, still-open first preview needs less artificial silence.
        // Leave the captured samples, subsequent passes and final beam intact.
        let retry = !final_pass && self.retry_preview();
        let first = self.opt.low_cpu && !final_pass && self.full_at == 0 && self.pos == 2 * REFRESH;
        let x = if retry || first {
            &x[..x.len() - TAIL + REFRESH as usize]
        } else {
            &x[..]
        };
        // Like file decoding, a confirmed end already has a full-context
        // encoding with real trailing silence (480 ms). Re-run the beam,
        // never reuse greedy tokens. Retry with padding on a blank result.
        let search = |enc: &[f32], t| self.m.asr.search(enc, t, self.lang, beam,
            crate::model::SearchMode::Live, self.ctx_graph.as_ref());
        let origin = a == 0 && map.len() == b as usize;
        let keep = self.opt.low_cpu && !final_pass && !retry && !first && self.spoke
            && self.ctx_len == 0 && (PAUSE..CONFIRM).contains(&self.quiet) && self.m.asr.has_head()
            && x.len() <= 10 * SR as usize && self.pos - self.open0 >= SR + self.quiet * FR;
        // Only use the preview in place of a padded pass, after the
        // real (uncompressed) recording confirmed the end of the turn.
        let prior = self.pause_preview.take().filter(|old|
            pause.is_some() && self.quiet == CONFIRM && self.ctx_len == 0
            && old.matches(self.pos, self.open0, &map) && self.aud0 <= old.at - PAD * FR
            && steady_pause(self.audio(old.at - PAD * FR, self.pos)));
        let mut saved = None;
        let mut padded = || {
            if let Some(old) = &prior {
                return search(&old.enc, old.frames);
            }
            let enc = if origin {
                self.stream.encode_origin(x)
            } else {
                self.m.asr.encode_audio(x, self.lang)
            };
            let Some((enc, t)) = enc else { return Vec::new() };
            let words = search(&enc, t);
            if keep && enc.capacity() <= 128 * 1024 {
                saved = Some((enc, t));
            } else if origin && enc.capacity() <= 128 * 1024 {
                if let Some(c) = cache.as_deref_mut() {
                    c.padded = Some((enc, t));
                }
            }
            words
        };
        let encoding_cost = pause.as_ref().filter(|p| prior.is_some() || p.covers(a, b, map.len()))
            .map_or(0.0, |p| p.cost);
        let pause = pause.filter(|p| p.covers(a, b, map.len()));
        let mut tk = pause.as_ref().map_or_else(&mut padded, |p| search(&p.enc, p.frames));
        // Long silence sometimes suppresses an isolated word in either
        // profile. Only accept one word from the same bounded speech
        // window as the file decoder. Keep its absolute frame positions.
        if final_pass && a == 0 && self.open0 == 0 && blank(&tk) {
            if let Some(window) = crate::file::short_turn_window(&self.vf, 0) {
                let audio = self.audio(window.start as i64 * FR, window.end as i64 * FR);
                let retry = self.m.asr.full(audio, self.lang, beam, crate::model::SearchMode::Live, self.ctx_graph.as_ref());
                if words(&self.m.asr.pieces, &retry, 0.0).len() == 1 {
                    map = window.map(|i| i as i64).collect();
                    tk = retry;
                }
            }
        }
        if pause.is_some() && blank(&tk) {
            tk = padded();
        }
        self.pause_preview = saved.map(|(enc, frames)| PausePreview {
            at: self.pos, open: self.open0, map: map.clone(), enc, frames,
        });
        // Include the shared encoder when pacing the next live refresh.
        let secs = match (t0, self.now()) {
            (Some(a), Some(b)) => b - a + encoding_cost,
            _ => x.len() as f64 / SR as f64 * self.opt.decode_rtf as f64,
        };
        if !retry && !self.skip_stream && x.len() >= SR as usize {
            let rtf = secs / (x.len() as f64 / SR as f64);
            if rtf > 0.45 {
                self.skip_stream = true;
                self.stoks.clear();
            }
        }
        let mult = if self.skip_stream { 1.5 } else if self.opt.low_cpu { 3.0 } else { 2.0 };
        let gap = mult * secs * SR as f64;
        // output frames are 40 ms = one input frame: back to the original timeline
        let tk: Vec<Token> = tk.iter().map(|t| Token { frame: map[(t.frame as usize).min(map.len() - 1)] as u32, ..*t }).collect();
        let all = words(&self.m.asr.pieces, &tk, 0.0);
        if retry {
            // Leave the regular preview clock, word agreement, and final
            // beam untouched. Only charge the additional decoding time.
            self.gap += gap;
            self.preview = all.into_iter().next().filter(|w| norm(&w.w).chars().count() > 1);
            return;
        }
        self.gap = gap;
        self.preview = None;
        let prev = core::mem::take(&mut self.open);
        // the left context's own words are dropped
        let o0 = self.open0 as f64 / SR as f64 - 0.02;
        let mut open: Vec<W> = all.into_iter().filter(|w| w.t >= o0).collect();
        // a re-decode never takes away words that two in a row wrote: if it wrote fewer words than the last one, those
        // before its first word stay. A word only one of them wrote goes: over the first moments of a sound the model
        // often guesses words nobody said, and the next re-decode, hearing more, writes others. One that writes nothing at
        // all says nothing about them (the model goes blank on some short sentences): they stay, if they came from
        // enough speech
        let wrote = !open.is_empty();
        let near = |w: &W, l: &[W]| l.iter().any(|o| (o.te - w.te).abs() < 0.5 && norm(&o.w) == norm(&w.w));
        if open.len() < prev.len() {
            let t1 = open.first().map_or(f64::INFINITY, |w| w.t - 0.1);
            let mut keep: Vec<W> = prev.iter().filter(|w| w.te < t1 && (near(w, &self.sure) || (open.is_empty() && self.heard >= HEARD))).cloned().collect();
            keep.extend(open);
            open = keep;
        }
        if wrote {
            self.heard = self.frames(a, b).1.iter().filter(|v| **v).count();
        }
        self.sure = open.iter().filter(|w| near(w, &prev)).cloned().collect();
        let ends = open.iter().filter(|w| is_end(&w.w, &self.m.asr.langs[self.lang])).map(|w| (w.te, norm(&w.w))).collect();
        self.prev_ends = core::mem::replace(&mut self.open_ends, ends);
        self.open = open;
        self.full_at = b * FR;
        self.full_dirty = false;
        self.ntok = self.stoks.len();
        self.commit(false);
    }

    /// The first n open words are final; the open region restarts at sample `cut`, with `ctx` samples of left context.
    fn freeze(&mut self, n: usize, cut: i64, ctx: i64) {
        if n == 0 {
            return;
        }
        let mut ws = self.open[..n].to_vec();
        if self.ended {
            ws[0].w = cap(&ws[0].w);
        }
        let ws = balance_quotes(ws);
        let words = self.out(&ws, ws.iter().map(|w| w.w.clone()), self.last_end);
        if let Some(w) = words.last() {
            self.last_end = w.end as f64;
        }
        if self.m.para.is_some() {
            self.committed.push(words.clone());
        }
        self.ev.push(Event::Commit(words));
        self.ended = is_end(&self.open[n - 1].w, &self.m.asr.langs[self.lang]);
        let start = n.saturating_sub(3);
        self.last_frozen = self.open[start..n].iter().map(|w| (w.te, norm(&w.w))).collect();
        let b = (cut as f64 / FR as f64).round() as i64 * FR;
        self.open.drain(..n);
        self.open0 = b;
        self.ctx_len = ctx;
        self.trim();
    }

    fn commit(&mut self, all: bool) {
        let ws = &self.open;
        if all {
            self.freeze(ws.len(), self.pos, 0);
            return;
        }
        let at = |j: usize| ((ws[j].te + ws[j + 1].t) / 2.0 * SR as f64).round() as i64;
        // a sentence end that the next sentence has already followed, once the re-decode heard SURE of audio after it
        // and the one before wrote it there too (one over a short stretch can end a sentence at a pause that more
        // audio shows to go on; the open text is on screen either way)
        if let Some(j) = (0..ws.len().saturating_sub(1)).rev().find(|&j| is_end(&ws[j].w, &self.m.asr.langs[self.lang])) {
            let heard = (self.full_at as f64 / SR as f64 - ws[j].te) >= SURE;
            if !heard || !self.prev_ends.iter().any(|(te, w)| (te - ws[j].te).abs() < 0.12 && *w == norm(&ws[j].w)) {
                return;
            }
            let cut = at(j);
            self.freeze(j + 1, cut, SR);
            return;
        }
        // no dot: when the re-decoded audio passes CAP, cut at the longest pause between words
        if self.dec_len > CAP && ws.len() > 1 {
            if let Some(j) = longest_pause(ws) {
                let cut = at(j);
                self.freeze(j + 1, cut, CTX);
            }
        }
    }

    /// The sentence is over (end of utterance): freeze the open text, words the re-decode did not give taken from the
    /// stream; a dot is added if the model wrote none.
    fn end_sentence(&mut self, pause: Option<PauseEncoding>) {
        let p0 = self.pos - self.quiet * FR; // where the pause began
        if self.full_dirty || self.full_at < self.pos - FR {
            self.redecode(true, pause, None);
        }
        let o0 = self.open0 as f64 / SR as f64;
        let after = self.open.last().map_or(o0, |w| w.te + 0.04);
        let lim = p0 as f64 / SR as f64 + 0.5;
        let extra: Vec<W> = self.stream_words().into_iter().filter(|w| w.t >= after && w.t >= o0 && w.t < lim).collect();
        self.open.extend(extra);
        self.spoke = false;
        self.unfinished = false;
        self.turn0 = self.pos;
        let Some(last) = self.open.last_mut() else {
            // nothing said (a noise the VAD took for speech): done with this audio, as in file mode; left in the open
            // region, it would be decoded again with the next sentence, and the model writes words on it
            self.open0 = self.pos - FR;
            self.ctx_len = 0;
            self.trim();
            return;
        };
        if !is_end(&last.w, &self.m.asr.langs[self.lang]) {
            last.w = crate::compat::cat_char(trim_trail(&last.w, &self.m.asr.langs[self.lang]), end_mark(&self.m.asr.langs[self.lang]));
        }
        self.freeze(self.open.len(), self.pos - FR, 0);
    }

    fn turn_probability(&self, turn: &[f32], from: i64) -> Option<(f32, Vec<f32>, usize)> {
        let (enc, frames) = if from == 0 {
            self.stream.encode_origin(turn)?
        } else {
            self.m.asr.encode_audio(turn, self.lang)?
        };
        let p = self.m.asr.head_on(&enc, frames, self.lang).1?;
        Some((p, enc, frames))
    }

    /// End of audio with the last sentence open: if it ends with no mark or a plain full stop, the end-of-turn head
    /// (on the turn with at least 0.24 s of silence after it, as it hears a pause) decides: the speaker had finished,
    /// a full stop (kept, or added); they were cut off mid-thought, "..." (the model writes a full stop on cut-off
    /// speech too: the audio it decodes ends in silence). ? ! and "..." stay. Without the head the text stays.
    fn close_last(&mut self, cache: Option<&mut FinishAudio>) {
        let lang = &self.m.asr.langs[self.lang];
        if self.open.last().is_none_or(|w| !open_end(&w.w, lang)) {
            return;
        }
        let eou_win = if self.opt.low_cpu { 10 * SR } else { 30 * SR };
        let from = self.aud0.max(self.turn0).max(self.pos - eou_win);
        let mut turn = self.audio(from, self.pos).to_vec();
        turn.resize(turn.len() + (PAD - self.quiet.min(PAD)) as usize * FR as usize, 0.0);
        let Some((p, _, _)) = self.turn_probability(&turn, from) else { return };
        if let Some(c) = cache.filter(|_| from == 0) {
            c.end = Some((turn.len(), p));
        }
        self.ev.push(Event::Eou { at: self.pos as f32 / SR as f32, p });
        if let Some(last) = self.open.last_mut() {
            last.w = close(&last.w, p > 0.5, &self.m.asr.langs[self.lang]);
        }
    }

    /// One 40 ms frame (the last one of the audio may be shorter; it is zero padded).
    fn frame(&mut self, fr: &[f32], preview_from: i64, replay: Option<&Self>) {
        self.aud.extend_from_slice(fr);
        if fr.len() < FR as usize {
            self.aud.resize(self.aud.len() + (FR as usize - fr.len()), 0.0);
        }
        self.pos += FR;
        if !self.skip_stream {
            let t0 = self.now();
            let new = match replay {
                Some(old) => self.stream.replay_through(&old.stream, self.pos as usize),
                None => self.stream.accept(fr),
            };
            self.stoks.extend(new);
            if let (Some(a), Some(b)) = (t0, self.now()) {
                self.stream_secs += b - a;
                self.stream_aud += FR;
                // if streaming alone takes >55% of real time over >= 1 s of audio, we can't keep up running both
                // passes: drop streaming and rely on the full-context second pass directly
                if self.stream_aud >= SR && self.stream_secs / (self.stream_aud as f64 / SR as f64) > 0.55 {
                    self.skip_stream = true;
                    self.stoks.clear();
                }
            }
        }
        let voiced = if let Some(old) = replay {
            old.vf[(self.pos / FR - 1) as usize]
        } else {
            // Silero, 32 ms chunks; speech from p > vad_on until p <= vad_off
            let (vad_on, vad_off) = (self.m.asr.vad_on, self.m.asr.vad_off);
            self.vbuf.extend_from_slice(&self.aud[self.aud.len() - FR as usize..]);
            while self.vbuf.len() >= CHUNK {
                let p = self.m.vad.chunk(&mut self.vst, &self.vbuf[..CHUNK]);
                self.vbuf.drain(..CHUNK);
                self.v_on = p > vad_on || (self.v_on && p > vad_off);
            }
            self.v_on
        };
        // end of utterance: the end-of-turn head at 0.24 s of silence (it was trained on 0-0.5 s of silence after the
        // speech), from a second pass over the turn so far (<= 30 s); ended at P > 0.5, frozen at 0.48 s of silence so
        // the re-decode hears the word's end (speech before that cancels it); a "no" is asked again at 0.48 s; or
        // after 3 s of silence anyway (without the head: 1.6 s)
        if voiced {
            self.pause_preview = None;
            self.spoke = true;
            self.eou = false;
            self.unfinished = false;
        } else if self.spoke {
            let q = self.quiet + 1;
            self.quiet = q; // end_sentence reads where the pause began
            let head = self.m.asr.has_head();
            let eou_win = if self.opt.low_cpu { 10 * SR } else { 30 * SR };
            if head && !self.opt.low_cpu && q == 6 {
                let from = self.aud0.max(self.turn0).max(self.pos - eou_win);
                if let Some((p, _, _)) = self.turn_probability(self.audio(from, self.pos), from) {
                    self.ev.push(Event::Eou { at: self.pos as f32 / SR as f32, p });
                    if p > 0.5 {
                        self.eou = true;
                    } else {
                        self.unfinished = true;
                    }
                }
            } else if head && q == CONFIRM {
                // a "not done" at 0.24 s is asked again on the longer silence (still inside the head's 0-0.5 s);
                // in low_cpu mode this is the single EOU check per pause, and its time counts toward `self.gap`
                let mut end = self.eou;
                let mut pause = None;
                if !end {
                    let from = self.aud0.max(self.turn0).max(self.pos - eou_win);
                    let t0 = if self.opt.low_cpu { self.now() } else { None };
                    let x = self.audio(from, self.pos);
                    if let Some((p, enc, frames)) = self.turn_probability(x, from) {
                        if self.opt.low_cpu {
                            let secs = match (t0, self.now()) {
                                (Some(a), Some(b)) => b - a,
                                _ => x.len() as f64 / SR as f64 * self.opt.decode_rtf as f64,
                            };
                            self.gap += 3.0 * secs * SR as f64;
                            if p > 0.5 {
                                pause = Some(PauseEncoding { start: from, end: self.pos, enc, frames, cost: secs });
                            }
                        }
                        self.ev.push(Event::Eou { at: self.pos as f32 / SR as f32, p });
                        end = p > 0.5;
                        self.unfinished = !end;
                    }
                }
                self.eou = false;
                if end {
                    self.end_sentence(pause);
                }
            } else if q == if head { 75 } else { 40 } {
                self.end_sentence(None);
            }
            if q >= CONFIRM { self.pause_preview = None; }
            self.quiet = q - 1;
        }
        self.quiet = if voiced { 0 } else { self.quiet + 1 };
        self.vf.push(voiced);
        if voiced {
            self.full_dirty = true;
        }
        if self.stoks.len() > self.ntok {
            self.full_dirty = true; // the stream heard something even if the VAD did not say so
        }
        // at most ~1/3 of real time on re-decodes (1/4 in low_cpu): the next one waits for 2x (3x) the audio the last one took
        let refresh = if self.opt.low_cpu { REFRESH * 2 } else { REFRESH };
        // not on the first moments of a sound: the model guesses whole words from 40 ms of it
        let onset = voiced && self.vf.iter().rev().take(ONSET).any(|v| !v);
        if self.full_dirty
            && !onset
            && (self.pos - self.full_at) as f64 >= self.gap
            && (self.quiet >= PAUSE || (self.pos >= preview_from
                && (self.pos - self.full_at >= refresh || self.retry_preview())))
        {
            self.redecode(false, None, None);
        }
        self.display();
    }
}

/// What a full pass sees of frames starting at frame `a`: silence before the first speech cut to 1 s, pauses over
/// 1.6 s to 0.8 + 0.8 s (Silero can mark speech ~0.5 s late; ~2 s of leading silence made the model write nothing for a
/// whole sentence), and 0.8 s of silence after. Returns the audio and the original frame of each kept frame.
pub(crate) fn compress(fr: &[f32], v: &[bool], a: i64) -> (Vec<f32>, Vec<i64>) {
    let n = fr.len() / FR as usize;
    let voiced = |i: usize| v.get(i).copied().unwrap_or(false);
    let first = (0..n).find(|&i| voiced(i));
    let mut keep = Vec::new();
    let mut i = 0;
    while i < n {
        if voiced(i) {
            keep.push(i);
            i += 1;
            continue;
        }
        let mut j = i;
        while j < n && !voiced(j) {
            j += 1;
        }
        let lead = first.is_none_or(|f| i < f);
        for k in i..j {
            let ok = if lead { j - k <= 25 } else { j - i <= 40 || k - i < 20 || j - k <= 20 };
            if ok || (j == n && k - i < 20) {
                keep.push(k);
            }
        }
        i = j;
    }
    let mut x = Vec::with_capacity(keep.len() * FR as usize + TAIL);
    for &k in &keep {
        x.extend_from_slice(&fr[k * FR as usize..(k + 1) * FR as usize]);
    }
    x.resize(x.len() + TAIL, 0.0);
    (x, keep.into_iter().map(|k| a + k as i64).collect())
}

/// Index j of the longest gap between word j and j + 1.
pub(crate) fn longest_pause(ws: &[W]) -> Option<usize> {
    let mut best = None;
    let mut g = 0.0;
    for j in 0..ws.len().saturating_sub(1) {
        let d = ws[j + 1].t - ws[j].te;
        if d > g {
            g = d;
            best = Some(j);
        }
    }
    best
}

/// A last word the end-of-turn head may still close: no . ? ! or a plain full stop (not "..."). Not Khmer: its chat
/// style has no mark at the end of a message (and no "...").
pub(crate) fn open_end(w: &str, lang: &crate::model::LangInfo) -> bool {
    lang.code != "km" && (!is_end(w, lang) || (w.ends_with(end_mark(lang)) && !w.ends_with("...")))
}

/// The last word of the audio closed: a full stop if the speaker had finished, else "..." (a full stop taken off).
pub(crate) fn close(w: &str, finished: bool, lang: &crate::model::LangInfo) -> String {
    let base = trim_trail(w.trim_end_matches(end_mark(lang)), lang);
    if finished { crate::compat::cat_char(base, end_mark(lang)) } else { crate::compat::cat2(base, "...") }
}


#[cfg(test)]
mod tests {
    use super::*;
    use crate::model::LangInfo;

    #[cfg(all(feature = "std", feature = "c-api"))]
    #[test]
    #[ignore = "set SYLLABA_MODELS and SYLLABA_TEST_PCM to synthetic 16 kHz mono PCM16"]
    fn language_replay_matches_fresh_session() {
        let root = std::path::PathBuf::from(std::env::var_os("SYLLABA_MODELS").unwrap());
        let mut m = Models::load_file(root.join("en-ru-uk.tzf"), root.join("silero_vad.onnx")).unwrap();
        m.set_threads(2);
        let pcm = std::fs::read(std::env::var_os("SYLLABA_TEST_PCM").unwrap()).unwrap();
        assert!(pcm.len() >= 51200 && pcm.len() % 2 == 0);
        let mut x: Vec<_> = pcm.chunks_exact(2)
            .map(|pair| i16::from_le_bytes([pair[0], pair[1]]) as f32 / 32768.0)
            .collect();
        x.extend_from_within(..17920);
        let session = |code| Session::new(&m, code, Options {
            low_cpu: true, clock: Some(Box::new(|| 0.0)), ..Options::default()
        }).unwrap();
        // Include a split frame, complete polling intervals and a pause.
        for (split, from, to) in [(25619, "ru", "en"), (49920, "en", "ru"), (98560, "ru", "en")] {
            if split >= x.len() { continue; }
            let mut source = session(from);
            for block in x[..split].chunks(937) { source.push(block); }
            let mut fast = session(to);
            let mut fresh = session(to);
            let start = &x[..split];
            assert!(fast.can_replay(&source, start));
            let mut altered = start.to_vec();
            altered[split - 1] += 0.25;
            assert!(!fast.can_replay(&source, &altered));
            assert!(!fast.can_replay(&source, &start[1..]));
            assert_eq!(fast.replay(start, Some(&source)), fresh.replay(start, None));
            assert!(!fast.can_replay(&source, start));
            drop(source);
            for block in x[split..].chunks(1281) {
                assert_eq!(fast.push(block), fresh.push(block));
                assert_eq!(fast.vf, fresh.vf);
            }
            assert_eq!(fast.finish(), fresh.finish());
        }
    }

    #[cfg(feature = "std")]
    #[test]
    #[ignore = "set SYLLABA_MODELS and SYLLABA_TEST_PCM to synthetic speech with a blank 640 ms refresh"]
    fn provisional_word_never_becomes_a_commit() {
        let root = std::path::PathBuf::from(std::env::var_os("SYLLABA_MODELS").unwrap());
        let mut m = Models::load_file(root.join("en-ru-uk.tzf"), root.join("silero_vad.onnx")).unwrap();
        m.set_threads(2);
        let pcm = std::fs::read(std::env::var_os("SYLLABA_TEST_PCM").unwrap()).unwrap();
        let x: Vec<_> = pcm.chunks_exact(2)
            .map(|pair| i16::from_le_bytes([pair[0], pair[1]]) as f32 / 32768.0)
            .collect();
        let make = || Session::new(&m, "ru", Options {
            low_cpu: true, clock: Some(Box::new(|| 0.0)), ..Options::default()
        }).unwrap();
        let first = (2 * REFRESH) as usize;
        let retry = first + (PAD * FR) as usize;
        for stop in [retry, x.len()] {
            let (mut preview, mut slow) = (make(), make());
            assert_eq!(preview.push(&x[..first]), slow.push(&x[..first]));
            assert!(preview.open.is_empty() && preview.full_at == first as i64);
            // Give the comparison session too little room for the optional
            // update, but enough for its regular refresh at 1.28 s.
            slow.gap = (retry - first + 1) as f64;
            let events = preview.push(&x[first..retry]);
            let _ = slow.push(&x[first..retry]);
            assert!(slow.preview.is_none() && preview.preview.is_some());
            assert!(preview.open.is_empty() && preview.full_at == first as i64);
            assert!(matches!(&events[..], [Event::Partial { open, tail }] if open.is_empty() && tail.len() == 1));
            let committed = |s: &mut Session<'_>| {
                let mut out = s.push(&x[retry..stop]);
                out.extend(s.finish());
                assert!(s.preview.is_none());
                out.retain(|e| !matches!(e, Event::Partial { .. }));
                out
            };
            assert_eq!(committed(&mut preview), committed(&mut slow));
        }
    }

    #[test]
    fn padded_preview_matches_only_the_same_open_words_and_frame_mapping() {
        let start = 10 * FR;
        let old = PausePreview {
            at: 48 * FR, open: start, map: (12..48).collect(), enc: vec![], frames: 0,
        };
        let mut map: Vec<_> = (12..53).collect();
        assert!(!old.matches(48 * FR, start, &map[..36]));
        for last in 49..=52 {
            assert!(old.matches(last * FR, start, &map[..last as usize - 12]));
        }
        assert!(!old.matches(53 * FR, start, &map));
        assert!(!old.matches(52 * FR, start + FR, &map[..40]));
        assert!(!old.matches(52 * FR, start, &map[..39]));
        map[0] -= 1;
        assert!(!old.matches(52 * FR, start, &map[..40]));
    }

    #[cfg(feature = "std")]
    #[test]
    #[ignore = "set SYLLABA_MODELS and SYLLABA_TEST_PCM to synthetic speech followed by silence"]
    fn padded_preview_lives_only_until_the_pause_decision() {
        let root = std::path::PathBuf::from(std::env::var_os("SYLLABA_MODELS").unwrap());
        let mut m = Models::load_file(root.join("en-ru-uk.tzf"), root.join("silero_vad.onnx")).unwrap();
        m.set_threads(2);
        let pcm = std::fs::read(std::env::var_os("SYLLABA_TEST_PCM").unwrap()).unwrap();
        let mut x: Vec<_> = pcm.chunks_exact(2)
            .map(|pair| i16::from_le_bytes([pair[0], pair[1]]) as f32 / 32768.0)
            .collect();
        x.resize(x.len() + SR as usize, 0.0);
        let make = || Session::new(&m, "ru", Options {
            low_cpu: true, clock: Some(Box::new(|| 0.0)), ..Options::default()
        }).unwrap();
        let mut session = make();
        let mut events = Vec::new();
        let mut seen = None;
        for chunk in x.chunks(FR as usize) {
            events.extend(session.push(chunk));
            if let Some(old) = &session.pause_preview {
                assert!((PAUSE..CONFIRM).contains(&session.quiet));
                assert!(!old.enc.is_empty() && old.enc.capacity() <= 128 * 1024);
                seen = Some(old.at as usize);
            }
        }
        assert!(session.pause_preview.is_none());
        events.extend(session.finish());
        let mut whole = make();
        let mut one = whole.push(&x);
        one.extend(whole.finish());
        assert_eq!(events, one);
        let mut cut = make();
        cut.push(&x[..seen.expect("expected a refresh in the pause")]);
        assert!(cut.pause_preview.is_some());
        cut.finish();
        assert!(cut.pause_preview.is_none());
    }

    #[test]
    fn pause_requires_quiet_and_no_new_onset() {
        let start = (PAD * FR) as usize;
        let mut x = vec![0.0; start + FR as usize];
        assert!(!steady_pause(&[]));
        assert!(!steady_pause(&x[..start - 1]));
        assert!(steady_pause(&x));
        x[start] = 1.0 / 32768.0;
        assert!(!steady_pause(&x));
        x.fill(20.0 / 32768.0);
        assert!(steady_pause(&x));
        // A quiet new onset well below the absolute limit.
        x[start..start + 160].fill(32.0 / 32768.0);
        assert!(!steady_pause(&x));
        x.fill(90.0 / 32768.0);
        assert!(steady_pause(&x));
        for peak in [257.0, -257.0, f32::NAN] {
            x[start] = peak / 32768.0;
            assert!(!steady_pause(&x));
        }
        x.fill(130.0 / 32768.0);
        assert!(!steady_pause(&x));
    }

    #[cfg(feature = "std")]
    #[test]
    #[ignore = "set SYLLABA_MODELS and SYLLABA_TEST_PCM to synthetic speech followed by a confirmed pause"]
    fn confirmed_pause_reopens_on_new_evidence() {
        let root = std::path::PathBuf::from(std::env::var_os("SYLLABA_MODELS").unwrap());
        let mut m = Models::load_file(root.join("en-ru-uk.tzf"), root.join("silero_vad.onnx")).unwrap();
        m.set_threads(2);
        let pcm = std::fs::read(std::env::var_os("SYLLABA_TEST_PCM").unwrap()).unwrap();
        let x: Vec<_> = pcm.chunks_exact(2)
            .map(|pair| i16::from_le_bytes([pair[0], pair[1]]) as f32 / 32768.0)
            .collect();
        let mut s = Session::new(&m, "ru", Options {
            low_cpu: true, clock: Some(Box::new(|| 0.0)), ..Options::default()
        }).unwrap();
        let events = s.push(&x);
        assert!(events.iter().any(|e| matches!(e, Event::Commit(words) if !words.is_empty())));
        assert!(s.settled_pause());
        s.stoks.push(Token { id: 33, logp: 0.0, frame: (s.open0 / FR) as u32 });
        assert!(!s.settled_pause());
        s.stoks.pop();
        s.skip_stream = true;
        assert!(!s.settled_pause());
        s.skip_stream = false;
        // The quiet shortcut leaves no work for the live beam. The
        // caller can still refine the original recording independently.
        let mut done = Session::new(&m, "ru", Options {
            low_cpu: true, clock: Some(Box::new(|| 0.0)), ..Options::default()
        }).unwrap();
        let _ = done.push(&x);
        let _ = done.push(&[0.0; 10 * FR as usize]);
        assert!(done.settled_pause());
        let at = done.full_at;
        assert!(done.pos - done.open0 >= SR / 5 && at < done.pos);
        assert!(done.finish().iter().all(|e| !matches!(e, Event::Commit(_))));
        assert_eq!(done.full_at, at);

        let first = s.turn0;
        let _ = s.push(&x[..x.len() / 2]);
        assert!(!s.settled_pause());
        let events = s.push(&x[x.len() / 2..]);
        assert!(s.turn0 > first);
        assert!(events.iter().any(|e| matches!(e, Event::Commit(words) if !words.is_empty())));
    }

    #[test]
    fn finish_audio_requires_same_samples_and_padding() {
        let cache = FinishAudio {
            pcm: vec![0.25, -0.5, 0.0], front: vec![42.0],
            padded: Some((vec![0.75], 1)), end: Some((4, 0.7)),
        };
        let mut x = cache.pcm.clone();
        x.resize(x.len() + TAIL, 0.0);
        assert!(cache.prefix(&[]).is_empty());
        assert_eq!(cache.prefix(&x[..2]), &[42.0]);
        assert_eq!(cache.encoded(&x), Some((&[0.75][..], 1)));
        assert_eq!(cache.probability(&x[..4]), Some(0.7));
        assert!(cache.encoded(&x[1..]).is_none());
        assert!(cache.encoded(&x[..x.len() - 1]).is_none());
        assert!(cache.probability(&x[..3]).is_none());
        assert!(cache.probability(&x[..5]).is_none());
        for i in [0, 1, 2, 3, x.len() - 1] {
            let mut changed = x.clone();
            changed[i] = f32::from_bits(x[i].to_bits() ^ 1);
            assert!(cache.prefix(&changed).is_empty());
            assert!(cache.encoded(&changed).is_none());
            if i < 4 { assert!(cache.probability(&changed[..4]).is_none()); }
        }
        x[2] = -0.0;
        assert!(cache.encoded(&x).is_none());
        assert!(cache.probability(&x[..4]).is_none());
    }

    #[cfg(all(feature = "std", feature = "c-api"))]
    #[test]
    #[ignore = "set SYLLABA_MODELS and SYLLABA_TEST_PCM to short synthetic 16 kHz mono PCM16"]
    fn finish_reuse_matches_independent_file_search() {
        let root = std::path::PathBuf::from(std::env::var_os("SYLLABA_MODELS").unwrap());
        let mut m = Models::load_file(root.join("en-ru-uk.tzf"), root.join("silero_vad.onnx")).unwrap();
        m.set_threads(2);
        let pcm = std::fs::read(std::env::var_os("SYLLABA_TEST_PCM").unwrap()).unwrap();
        assert!(pcm.len() >= 32000 && pcm.len() % 2 == 0);
        let x: Vec<_> = pcm.chunks_exact(2)
            .map(|pair| i16::from_le_bytes([pair[0], pair[1]]) as f32 / 32768.0)
            .collect();
        let new = || Session::new(&m, "ru", Options {
            low_cpu: true, clock: Some(Box::new(|| 0.0)), ..Options::default()
        }).unwrap();
        let (mut live, mut plain) = (new(), new());
        for block in x.chunks(1281) {
            assert_eq!(live.push(block), plain.push(block));
        }
        let (events, cache) = live.finish_for_file();
        assert_eq!(events, plain.finish());
        assert!(live.finish_for_file().1.is_none());
        let cache = cache.expect("use an untrimmed first turn");
        assert_eq!(&cache.pcm[..x.len()], &x);
        assert!(!cache.front.is_empty());
        m.with_threads(|| {
            if let Some((enc, frames)) = &cache.padded {
                let mut padded = cache.pcm.clone();
                padded.resize(padded.len() + TAIL, 0.0);
                let (fresh, n) = m.asr.encode_audio(&padded, live.lang).unwrap();
                assert_eq!(*frames, n);
                assert!(enc.iter().map(|v| v.to_bits()).eq(fresh.iter().map(|v| v.to_bits())));
            }
            if let Some((len, p)) = cache.end {
                let mut turn = cache.pcm.clone();
                turn.resize(len, 0.0);
                assert_eq!(m.eou(&turn, live.lang).unwrap().to_bits(), p.to_bits());
            }
        });
        let file = |cache| {
            let mut t = crate::Transcription::new(&m, "ru", 8).unwrap();
            t.set_context_phrases(&["Solstice Festival"], 2.0);
            t.refinement = cache;
            let mut words = Vec::new();
            for block in x.chunks(16000) {
                t.push(block);
                words.extend(t.by_ref().flatten());
            }
            t.finish();
            words.extend(t.flatten());
            words
        };
        assert_eq!(file(Some(cache)), file(None));
    }

    #[test]
    fn pause_reuse_requires_the_same_uncompressed_turn() {
        let p = PauseEncoding { start: 5 * FR, end: 30 * FR, enc: Vec::new(), frames: 0, cost: 0.0 };
        assert!(p.covers(5, 30, 25));
        assert!(!p.covers(5, 30, 24)); // compressed
        assert!(!p.covers(4, 29, 25)); // shifted
        assert!(!p.covers(4, 30, 26)); // added context
        assert!(!p.covers(5, 31, 26)); // more audio
    }

    /// The end-of-turn rules' marks: no mark or a plain full stop is closed ("..." or the full stop); ? ! "..." stay;
    /// Khmer is never closed.
    #[test]
    fn closing_marks() {
        let (ru, km) = (LangInfo::new("ru"), LangInfo { full_stop: '។', ..LangInfo::new("km") });
        for w in ["идея", "идея.", "идея,", "идея;"] {
            assert!(open_end(w, &ru), "{w}");
            assert_eq!(close(w, false, &ru), "идея...", "{w}");
            assert_eq!(close(w, true, &ru), "идея.", "{w}");
        }
        for w in ["идея?", "идея!", "идея...", "идея…", "«идея?»"] {
            assert!(!open_end(w, &ru), "{w}");
        }
        for w in ["ទៅ", "ទៅ។"] {
            assert!(!open_end(w, &km), "{w}");
        }
    }
}
