//! C ABI (include/tinyasr.h). Results are JSON text owned by the object they came from, valid until the next call
//! on it.
#![allow(unsafe_code)]

use alloc::boxed::Box;
use alloc::string::String;
use alloc::vec::Vec;
use core::ffi::{c_char, CStr};

use crate::{Event, Files, Models, Options, Session, Transcription, Word};

pub struct CSession {
    m: &'static Models,
    s: Session<'static>,
    refinement: Option<crate::session::FinishAudio>,
    hints: Vec<Hint>,
    opening: Opening,
    pub(crate) lid_vad: Option<crate::lid::PrefixVad>,
    pushed: usize,
    out: Vec<u8>,
}

// Syllaba: a foreign word can vanish in a later full-context decode. Keep
// bounded, session-local acoustic clues, never splice draft text into output.
struct Hint {
    word: String,
    start: f32,
    first_seen: usize,
    repeated: bool,
    paired: bool,
    continuation: Option<Continuation>,
}

// An English name may pull the next Russian word into Latin script.
// A repeated short phrase can support switching back in the acoustic search.
struct Continuation {
    phrase: String,
    first_seen: usize,
    repeated: bool,
}

impl Hint {
    fn observe_continuation(&mut self, open: &[Word], samples: usize) {
        if self.continuation.as_ref().is_some_and(|c| c.repeated) {
            return;
        }
        let Some((name, rest)) = open.split_first() else { return };
        if name.join { return; }
        let mut phrase = self.word.clone();
        let mut prev = name;
        for w in rest.iter().take(2) {
            if w.join || prev.text.ends_with(['.', '?', '!', '…'])
                || hint_frame(w.start).saturating_sub(hint_frame(prev.end)) > 12
            {
                break;
            }
            let part = w.text.trim_matches(|c: char| !c.is_alphanumeric());
            if part.is_empty() || part.len() > 28 || !part.chars().all(|c| matches!(c, 'а'..='я' | 'ё')) {
                break;
            }
            phrase.push(' ');
            phrase.push_str(part);
            prev = w;
        }
        if phrase == self.word {
            return;
        }
        match &mut self.continuation {
            Some(c) if c.phrase == phrase => c.repeated = samples.saturating_sub(c.first_seen) >= 2560,
            slot => *slot = Some(Continuation { phrase, first_seen: samples, repeated: false }),
        }
    }

    // If two spellings compete for the same audio, keep the one that
    // also led back to the same Russian words in two distinct previews.
    fn has_stronger_alternative(&self, hints: &[Hint]) -> bool {
        self.observed_phrase().is_none() && hints.iter().any(|other|
            same_hint_start(self.start, other.start) && other.observed_phrase().is_some())
    }

    // A one-letter connector between names often changes alphabet in
    // the next preview. Require the first name twice and a later name
    // from paired full previews. Only bias the complete phrase.
    fn between_names(&self, hints: &[Hint]) -> Option<&str> {
        let c = self.continuation.as_ref()?;
        let (_, word) = c.phrase.split_once(' ')?;
        (self.repeated && self.paired && !c.repeated && word.chars().count() == 1
            && hints.iter().any(|h| h.paired && h.start > self.start && !same_hint_start(self.start, h.start)))
            .then_some(c.phrase.as_str())
    }

    fn observed_phrase(&self) -> Option<&str> {
        self.continuation.as_ref().filter(|c| self.repeated && c.repeated).map(|c| c.phrase.as_str())
    }
}

// text::spans places word boundaries on a 40 ms grid. Subtracting
// rounded seconds directly can reject a gap exactly on the boundary.
fn hint_frame(seconds: f32) -> u32 {
    (seconds * 25.0 + 0.5) as u32
}

fn same_hint_start(a: f32, b: f32) -> bool {
    hint_frame(a).abs_diff(hint_frame(b)) <= 5
}

// A short command can cross the cutoff while waiting in silence. Discount
// at most one decoder tail and only with positive voice activity evidence.
// The complete recording still goes through the full-context pass.
fn short_command(samples: usize, last_voiced_end: usize) -> bool {
    const LIMIT: usize = 6 * 16000;
    samples <= LIMIT || (samples <= LIMIT + crate::session::TAIL && (1..=LIMIT).contains(&last_voiced_end))
}

// Brief switches to English can be names inside a Russian command.
// Only count words in the full-context preview. An unfinished tail or a
// single guess at speech onset is not enough to hold the original language.
#[derive(Default)]
struct Opening {
    first: Option<(String, usize, f32)>,
    stable: bool,
    committed_single: bool,
    latin: bool,
    dense_latin: bool,
    adjacent_names: bool,
}

fn spoken_name(w: &Word) -> bool {
    let t = w.text.trim_matches(|c: char| !c.is_alphanumeric());
    (3..=32).contains(&t.len()) && t.bytes().all(|c| c.is_ascii_alphabetic())
        && t.as_bytes()[0].is_ascii_uppercase() && w.end - w.start >= 0.15 && w.start >= 0.5
}

// A long untranscribed gap before a name can hide another word. Do
// not bias short mixed search towards that incomplete pair on one sighting.
fn continuous_names(open: &[Word]) -> bool {
    open.windows(2).all(|pair| !spoken_name(&pair[1])
        || hint_frame(pair[1].start).saturating_sub(hint_frame(pair[0].end)) <= 12)
}

impl Opening {
    fn observe(&mut self, open: &[Word], samples: usize) {
        if samples > 4 * 16000 { return; }
        let Some(first) = open.first() else { return };
        if first.start >= 1.0 { return; }
        let text = first.text.trim_matches(|c: char| !c.is_alphabetic());
        if !(4..=32).contains(&text.chars().count())
            || !text.chars().all(|c| matches!(c, 'А'..='я' | 'ё' | 'Ё'))
        {
            *self = Self::default();
            return;
        }
        match &self.first {
            Some((word, seen, _)) if word == text => {
                self.stable |= samples.saturating_sub(*seen) >= 5120;
            }
            _ => {
                self.first = Some((String::from(text), samples, first.start));
                self.committed_single = false;
                self.stable = false;
                self.latin = false;
                self.adjacent_names = false;
            }
        }
        self.latin |= open[1..].iter().any(|w| {
            let term = w.text.trim_matches(|c: char| !c.is_alphanumeric());
            (3..=40).contains(&term.len()) && term.bytes().all(|c| c.is_ascii_alphabetic())
                && w.start >= first.end && w.end - w.start >= 0.15
        });
    }

    // A slow refresh may skip the second preview of a one-word
    // command. Its live beam can corroborate an earlier full preview,
    // but must not change the language detector's evidence.
    fn confirm_single(&mut self, words: &[Word], samples: usize) {
        let [word] = words else { return };
        let Some((text, seen, start)) = &self.first else { return };
        if !self.latin && word.start < 1.0 && same_hint_start(*start, word.start)
            && samples <= 4 * 16000 && samples.saturating_sub(*seen) >= 5120
            && word.text.trim_matches(|c: char| !c.is_alphabetic()) == text
        {
            self.committed_single = true;
        }
    }

    fn mixed(&self) -> bool {
        self.stable && self.latin
    }
}

/// # Safety
/// The session is null or a live CSession not being mutated during this call.
#[unsafe(no_mangle)]
pub unsafe extern "C" fn syllaba_mixed_start(s: *const CSession) -> i32 {
    unsafe { s.as_ref() }.is_some_and(|s| s.opening.mixed()) as i32
}

/// # Safety
/// The session is null or live and immutable during this call.
#[unsafe(no_mangle)]
pub unsafe extern "C" fn syllaba_confirmed_pair(s: *const CSession, from: usize) -> i32 {
    let Some(s) = (unsafe { s.as_ref() }) else { return 0 };
    crate::file::recovery::committed_pair(from, s.s.last_commit()).is_some() as i32
}

// A weak language score needs the same Latin word in the preview and
// the last live commit, both within the final VAD island. Avoid cutting
// a multi-word English name after an earlier, repeated Latin fragment.
fn latin_tail(hints: &[Hint], frozen: &[(f64, String)], start: f32, end: f32) -> bool {
    if hints.iter().any(|h| h.repeated && h.start < start) { return false; }
    hints.iter().any(|h| h.start >= start && h.start < end && h.word.len() >= 4
        && frozen.iter().any(|(t, word)| {
            let at = *t as f32;
            at > h.start && at <= end && h.word.eq_ignore_ascii_case(word)
        }))
}

/// # Safety
/// The session is null or a live CSession not being mutated during this call.
#[unsafe(no_mangle)]
pub unsafe extern "C" fn syllaba_latin_tail(s: *const CSession, start: f32, end: f32) -> i32 {
    let Some(s) = (unsafe { s.as_ref() }) else { return 0 };
    s.s.last_commit().is_some_and(|(_, words)| latin_tail(&s.hints, words, start, end)) as i32
}

#[cfg(test)]
mod opening_tests {
    use super::*;
    fn word(text: &str, start: f32, end: f32) -> Word {
        Word { text: text.into(), start, end, join: false }
    }

    #[test]
    fn continuation_requires_a_repeated_switch_in_the_same_phrase() {
        let mut h = Hint { word: String::from("Notes"), start: 0.8, first_seen: 20000,
            repeated: true, paired: false, continuation: None };
        let mut words = [word("Notes", 0.8, 1.1), word("а", 1.2, 1.3), word("потом.", 1.4, 1.7)];
        h.observe_continuation(&words, 32000);
        h.observe_continuation(&words, 34000);
        assert!(h.observed_phrase().is_none());
        words[2].text = String::from("после");
        h.observe_continuation(&words, 39000);
        assert!(h.observed_phrase().is_none());
        h.observe_continuation(&words, 41560);
        assert_eq!(h.observed_phrase(), Some("Notes а после"));
        words[2].text = String::from("after");
        h.observe_continuation(&words, 46000);
        assert_eq!(h.observed_phrase(), Some("Notes а после"));
        h.repeated = false;
        assert!(h.observed_phrase().is_none());
    }

    fn paired_word(text: &str, start: f32) -> Hint {
        Hint { word: String::from(text), start, first_seen: 10000,
            repeated: true, paired: true, continuation: None }
    }

    #[test]
    fn only_a_confirmed_return_can_displace_a_competing_spelling() {
        let mut hints = [paired_word("Nodes", 0.8), paired_word("Notes", 1.0)];
        let words = [word("Notes", 1.0, 1.3), word("а", 1.4, 1.5)];
        hints[1].observe_continuation(&words, 32000);
        assert!(!hints[0].has_stronger_alternative(&hints));
        hints[1].observe_continuation(&words, 37000);
        assert!(hints[0].has_stronger_alternative(&hints));
        assert!(!hints[1].has_stronger_alternative(&hints));
        hints[0].start = 0.76;
        assert!(!hints[0].has_stronger_alternative(&hints));
    }

    #[test]
    fn a_single_connector_needs_a_repeated_name_and_a_distinct_later_name() {
        let mut hints = [paired_word("Home", 0.8), paired_word("Notes", 1.48)];
        let mut words = [word("Home", 0.8, 1.1), word("и", 1.2, 1.3)];
        hints[0].observe_continuation(&words, 32000);
        assert_eq!(hints[0].between_names(&hints), Some("Home и"));
        hints[0].repeated = false;
        assert!(hints[0].between_names(&hints).is_none());
        hints[0].repeated = true;
        hints[1].paired = false;
        assert!(hints[0].between_names(&hints).is_none());
        hints[1].paired = true;
        hints[1].start = 1.0;
        assert!(hints[0].between_names(&hints).is_none());
        hints[1].start = 1.48;
        words[1].text = String::from("или");
        hints[0].observe_continuation(&words, 37000);
        assert!(hints[0].between_names(&hints).is_none());
    }

    #[test]
    fn continuation_respects_sentence_boundaries_and_token_joins() {
        let mut h = Hint { word: String::from("Notes"), start: 0.8, first_seen: 20000,
            repeated: true, paired: false, continuation: None };
        let mut words = [word("Notes.", 0.8, 1.1), word("рядом", 1.2, 1.5)];
        h.observe_continuation(&words, 32000);
        words[0].text = String::from("Notes");
        words[1].join = true;
        h.observe_continuation(&words, 36000);
        words[1].join = false;
        words[1].start = 1.64;
        h.observe_continuation(&words, 41000);
        assert!(h.continuation.is_none());
    }

    #[test]
    fn short_command_discounts_only_verified_trailing_silence() {
        let n = 6 * 16000;
        assert!(short_command(n, n));
        assert!(short_command(n + crate::session::TAIL, n));
        assert!(!short_command(n + 1, n + 1));
        assert!(!short_command(n + 1, 0));
        assert!(!short_command(n + crate::session::TAIL + 1, n));
    }

    #[test]
    fn hint_window_is_inclusive_at_every_frame() {
        let seconds = |i: u32| (i as f64 * 0.04) as f32;
        for i in 0..=300 * 25 {
            let at = seconds(i);
            assert!(same_hint_start(at, at));
            assert_eq!(hint_frame(seconds(i + 12)) - hint_frame(at), 12);
            assert!(same_hint_start(at, seconds(i + 5)));
            assert!(same_hint_start(seconds(i + 5), at));
            assert!(!same_hint_start(at, seconds(i + 6)));
        }
    }

    #[test]
    fn single_commit_can_confirm_but_never_introduce_a_command() {
        let mut o = Opening::default();
        let confirmed = [word("Открой.", 0.12, 0.40)];
        o.confirm_single(&confirmed, 19200);
        assert!(!o.committed_single);
        o.observe(&[word("Открой", 0.16, 0.32)], 10240);
        o.confirm_single(&confirmed, 15359);
        o.confirm_single(&[word("Отдай.", 0.12, 0.40)], 19200);
        o.confirm_single(&[word("Открой.", 0.60, 0.90)], 19200);
        o.confirm_single(&[word("Открой", 0.12, 0.40), word("Notes.", 0.52, 0.8)], 19200);
        assert!(!o.committed_single);
        o.confirm_single(&confirmed, 19200);
        let hint = Hint { word: String::from("Notes"), start: 1.16, first_seen: 32000,
            repeated: false, paired: false, continuation: None };
        assert!(!o.stable && !o.mixed());
        assert!(!sparse_latin(&o, &[], 64000, 0, 0.0, 4.0));
        assert!(sparse_latin(&o, &[hint], 64000, 0, 0.0, 4.0));
        o.observe(&[word("Покажи", 0.16, 0.32)], 24000);
        assert!(!o.committed_single);
    }

    #[test]
    fn requires_stable_prefix_and_separate_spoken_term() {
        let mut o = Opening::default();
        o.observe(&[word("Покажи.", 0.26, 0.54)], 10000);
        let words = [word("Покажи", 0.20, 0.60), word("Notes.", 0.70, 1.05)];
        o.observe(&words, 11000);
        assert!(!o.mixed());
        o.observe(&words, 22000);
        assert!(o.mixed());
        o.observe(&[word("Покажи", 0.20, 0.60)], 26000);
        assert!(o.mixed());
        o.observe(&[word("Show", 0.2, 0.60)], 33000);
        assert!(!o.mixed());
    }

    #[test]
    fn single_preview_cannot_compete_with_repeated_names_or_cross_spans() {
        let term = |start| Hint {
            word: String::from("Notes"), start, first_seen: 10000, repeated: false, paired: true, continuation: None,
        };
        let mut hints = [term(1.0), term(2.0)];
        assert!(!paired_fallback(&hints, 0.0, 2.0));
        assert!(paired_fallback(&hints, 0.0, 4.0));
        assert!(!paired_fallback(&hints, 0.2, 4.0));
        assert!(!paired_fallback(&hints, 0.0, 6.1));
        hints[1].repeated = true;
        assert!(!paired_fallback(&hints, 0.0, 4.0));
        assert!(!spoken_name(&word("Online", 0.1, 0.4)));
        assert!(!spoken_name(&word("Яндекс", 0.7, 1.1)));
        assert!(spoken_name(&word("«Notes»", 0.7, 1.1)));
    }

    #[test]
    fn mixed_search_requires_sparse_evidence_and_a_single_turn() {
        let term = |start| Hint {
            word: String::from("Notes"), start, first_seen: 10000, repeated: true, paired: false, continuation: None,
        };
        let mut opening = Opening::default();
        let hints = [term(0.9), term(1.7), term(2.4)];
        assert!(!sparse_latin(&opening, &hints[..1], 64000, 0, 0.0, 4.0));
        opening.stable = true;
        assert!(sparse_latin(&opening, &hints[..1], 64000, 0, 0.0, 4.0));
        assert!(!sparse_latin(&opening, &hints, 64000, 0, 0.0, 4.0));
        assert!(!sparse_latin(&opening, &[], 64000, 0, 0.0, 4.0));
        assert!(!sparse_latin(&opening, &[term(0.1)], 64000, 0, 0.0, 4.0));
        assert!(!sparse_latin(&opening, &hints[..1], 64000, 0, 0.0, 2.0));
        assert!(!sparse_latin(&opening, &hints[..1], 64000, 0, 0.5, 4.0));
        assert!(!sparse_latin(&opening, &hints[..1], 96001, 0, 0.0, 6.1));
        opening.dense_latin = true;
        assert!(!sparse_latin(&opening, &hints[..1], 64000, 0, 0.0, 4.0));
    }

    #[test]
    fn short_mixed_search_needs_bounded_quiet_and_the_complete_recording() {
        let o = Opening { stable: true, ..Opening::default() };
        let mut hints = [paired_word("Notes", 1.0)];
        let voice = 6 * 16000;
        let n = voice + 3 * 16000;
        assert!(sparse_latin(&o, &hints, n, voice, 0.0, 9.0));
        assert!(!sparse_latin(&o, &hints, n, voice, 0.0, 7.0));
        assert!(!sparse_latin(&o, &hints, n, 0, 0.0, 9.0));
        assert!(!sparse_latin(&o, &hints, n, voice + 1, 0.0, 9.0));
        assert!(!sparse_latin(&o, &hints, n, voice - 1, 0.0, 9.0));
        hints[0].repeated = false;
        assert!(!sparse_latin(&o, &hints, n, voice, 0.0, 9.0));
    }

    #[test]
    fn a_gap_before_either_name_can_hide_speech() {
        let mut words = [word("Запусти", 0.1, 0.52), word("Notes", 1.0, 1.32), word("Home", 1.8, 2.1)];
        assert!(continuous_names(&words));
        words[1].start = 1.04;
        assert!(!continuous_names(&words));
        words[1].start = 1.0;
        words[2].start = 1.84;
        assert!(!continuous_names(&words));
    }

    #[test]
    fn preserve_the_anchor_when_a_compound_name_has_alternatives() {
        let mut hints = [paired_word("Home", 0.8), paired_word("Notes", 1.48), paired_word("Note", 1.52)];
        assert!(independent_pair(&hints[..2]));
        assert!(!independent_pair(&hints));
        assert!(!independent_pair(&hints[1..]));
        hints[1].word = String::from("HOME");
        assert!(!independent_pair(&hints[..2]));
    }

    fn fragment(text: &str, start: f32, seen: usize) -> Hint {
        Hint { word: String::from(text), start, first_seen: seen,
            repeated: false, paired: false, continuation: None }
    }

    #[test]
    fn short_switch_needs_a_confirmed_word_in_the_final_island() {
        let mut h = [fragment("Mail", 2.0, 36000), fragment("Now", 2.6, 48000)];
        let words = [(2.32, String::from("mail")), (2.96, String::from("now"))];
        assert!(!latin_tail(&h, &[], 2.0, 3.0));
        assert!(!latin_tail(&h, &words[1..], 2.0, 3.0));
        assert!(latin_tail(&h, &words, 2.0, 3.0));
        assert!(!latin_tail(&h, &words, 2.0, 2.2));
        assert!(!latin_tail(&h, &words, 2.1, 3.0));
        assert!(!latin_tail(&h, &[(1.98, String::from("Mail"))], 2.0, 3.0));
        h[1].word = String::from("Online");
        let later = [(2.96, String::from("online"))];
        assert!(latin_tail(&h, &later, 2.5, 3.0));
        h[0].repeated = true;
        assert!(!latin_tail(&h, &later, 2.5, 3.0));
        assert_eq!(unsafe { syllaba_latin_tail(core::ptr::null(), 2.0, 3.0) }, 0);
    }

    #[test]
    fn one_growing_name_requires_independent_confirmation_at_the_end() {
        let mut hints = [fragment("Cal", 0.8, 20000), fragment("Calen", 0.92, 24000),
            fragment("Calendar", 1.0, 30000)];
        let words = [(1.6, String::from("calendar")), (1.84, String::from("app"))];
        assert_eq!(completed_name(&hints, &words), Some("Calendar"));
        assert!(completed_name(&hints, &words[1..]).is_none());
        assert!(completed_name(&hints, &[(0.76, String::from("calendar"))]).is_none());
        assert!(completed_name(&hints[2..], &words).is_none());
        hints[0].start = 0.76;
        assert!(completed_name(&hints, &words).is_none());
        hints[0].start = 0.8;
        hints[1].word = String::from("Clock");
        assert!(completed_name(&hints, &words).is_none());
    }

    #[test]
    fn prefixes_from_one_preview_do_not_promote_a_lone_guess() {
        let mut hints = [fragment("Not", 1.0, 22000), fragment("Notes", 1.0, 22000)];
        let words = [(1.36, String::from("notes"))];
        assert!(completed_name(&hints, &words).is_none());
        hints[1].first_seen += 2560;
        assert_eq!(completed_name(&hints, &words), Some("Notes"));
        hints[0].repeated = true;
        assert!(completed_name(&hints, &words).is_none());
    }

    #[test]
    fn distinguish_a_dropped_name_from_a_confirmed_return_to_russian() {
        let mut hints = [paired_word("Notes", 0.8), fragment("Pages", 2.4, 42000)];
        assert!(!extend_mixed(&hints[1..], false, None));
        assert!(!extend_mixed(&hints[1..], false, Some(2.2)));
        assert!(extend_mixed(&hints[1..], false, Some(2.16)));
        let words = [word("Notes", 0.8, 1.1), word("а", 1.24, 1.32)];
        hints[0].observe_continuation(&words, 32000);
        assert!(extend_mixed(&hints, false, Some(2.0)));
        hints[0].observe_continuation(&words, 36000);
        assert!(!extend_mixed(&hints, true, Some(2.0)));
        assert!(extend_mixed(&hints, true, Some(2.6)));
        hints[1].repeated = true;
        assert!(extend_mixed(&hints, true, Some(2.0)));
    }

    #[test]
    fn ignores_fragments_and_late_guesses() {
        let mut o = Opening::default();
        for n in [10000, 20000, 30000] {
            o.observe(&[word("Покажи", 0.20, 0.60), word("Not", 0.70, 0.74)], n);
        }
        o.observe(&[word("Покажи", 0.20, 0.60), word("Notes", 0.70, 1.05)], 90000);
        assert!(!o.mixed());
    }
}

impl CSession {
    fn observe_latin(&mut self, events: &[Event]) {
        for event in events {
            if let Event::Commit(words) = event {
                if self.s.lang() == "ru" {
                    self.opening.confirm_single(words, self.pushed);
                }
                continue;
            }
            let Event::Partial { open, tail } = event else { continue };
            if self.s.lang() == "ru" {
                self.opening.observe(open, self.pushed);
            }
            let names = self.pushed <= 6 * 16000 && self.opening.mixed()
                && open.iter().filter(|w| spoken_name(w)).nth(1).is_some();
            if names {
                self.opening.adjacent_names |= continuous_names(open);
            }
            let mut latin_words = 0;
            for (index, w) in open.iter().chain(tail).enumerate() {
                let paired = names && index < open.len() && spoken_name(w);
                let t = w.text.trim_matches(|c: char| !c.is_alphanumeric());
                if !(3..=40).contains(&t.len()) || !t.bytes().all(|c| c.is_ascii_alphabetic()) { continue; }
                latin_words += 1;
                let hint = if let Some(h) = self.hints.iter_mut().rev().find(|h|
                    h.word.eq_ignore_ascii_case(t) && same_hint_start(h.start, w.start)) {
                    h.paired |= paired;
                    if self.pushed.saturating_sub(h.first_seen) >= 2560 { h.repeated = true; }
                    h
                } else if self.hints.len() < 128 {
                    self.hints.push(Hint { word: String::from(t), start: w.start,
                        first_seen: self.pushed, repeated: false, paired, continuation: None });
                    self.hints.last_mut().unwrap()
                } else {
                    continue;
                };
                if self.s.lang() == "ru" && self.pushed <= 6 * 16000 && index + 1 < open.len() {
                    hint.observe_continuation(&open[index..], self.pushed);
                }
            }
            // Do not encourage extra pieces if the draft already splits a
            // foreign phrase into many words, even if it later retracts them.
            self.opening.dense_latin |= latin_words >= 3;
        }
    }
}

// Do not dilute repeated names with a single competing guess. Only when
// there is no repeated term can two spoken names in the same full-context
// preview supply a fallback. The acoustic beam still decides what to emit.
fn paired_fallback(hints: &[Hint], start: f32, end: f32) -> bool {
    if start != 0.0 || end > 6.0 { return false; }
    let mut count = 0;
    for hint in hints.iter().filter(|h| h.start >= start && h.start < end) {
        if hint.repeated { return false; }
        if hint.paired { count += 1; }
    }
    count >= 2
}

// Keep the repeated anchor when one part of a name has competing
// spellings, moved between previews or split into several candidates.
fn independent_pair(hints: &[Hint]) -> bool {
    matches!(hints, [a, b] if !same_hint_start(a.start, b.start)
        && !a.word.eq_ignore_ascii_case(&b.word))
}

// One name can first appear as successively longer prefixes. Accept
// only a single onset, with the completed spelling confirmed in the last
// live commit. This is a soft context hint for the independent file pass.
fn completed_name<'a>(hints: &'a [Hint], frozen: &[(f64, String)]) -> Option<&'a str> {
    let (name, prefixes) = hints.split_last()?;
    let first = prefixes.first()?;
    if name.repeated || name.word.len() < 4 || !name.word.as_bytes()[0].is_ascii_uppercase()
        || name.first_seen.saturating_sub(first.first_seen) < 2560
        || !prefixes.iter().all(|p| !p.repeated && same_hint_start(name.start, p.start)
            && p.word.len() < name.word.len() && name.word.starts_with(&p.word))
    {
        return None;
    }
    frozen.iter().any(|(end, w)| hint_frame(*end as f32) >= hint_frame(name.start)
        && name.word.eq_ignore_ascii_case(w))
        .then_some(name.word.as_str())
}

// If the live pass retracted a final name, keep longer candidates in
// contention for a lone switch. After a confirmed return to Russian,
// the extra length bonus can instead distort the last Russian word.
fn extend_mixed(hints: &[Hint], observed: bool, committed: Option<f32>) -> bool {
    if let (Some((last, earlier)), Some(end)) = (hints.split_last(), committed) {
        if !last.repeated && hint_frame(last.start).saturating_sub(hint_frame(end)) > 5 {
            if earlier.is_empty() { return true; }
            if earlier.iter().any(|h| h.observed_phrase().is_some()) { return false; }
        }
    }
    hints.len() > 1 || observed
}

// Limit the change to a short Russian utterance containing some Latin
// evidence. Several corroborated Latin words already provide a strong
// context graph. Keep that search and any explicit dictionary unchanged.
fn sparse_latin(opening: &Opening, hints: &[Hint], samples: usize, voiced: usize, start: f32, end: f32) -> bool {
    const LIMIT: usize = 6 * 16000;
    // A short command can cross the cutoff while waiting for auto-stop.
    // Discount at most three seconds of VAD-confirmed quiet, only
    // when the same foreign word survived more than one preview.
    let short = samples <= LIMIT || ((1..=LIMIT).contains(&voiced)
        && samples.saturating_sub(voiced) <= 3 * 16000
        && hints.iter().any(|h| h.repeated && h.start >= 0.5 && h.start < end));
    if !(opening.stable || opening.committed_single) || opening.dense_latin || !short
        || start != 0.0 || end < samples as f32 / 16000.0
    {
        return false;
    }
    hints.iter().any(|h| h.start >= 0.5 && h.start < end)
        && hints.iter().filter(|h| h.repeated).nth(2).is_none()
}

/// Syllaba: apply weaker hints from Latin words only within the same
/// non-English span, in addition to the user's vocabulary.
/// # Safety
/// File and session are distinct valid handles. Both strings are null or NUL-terminated.
#[unsafe(no_mangle)]
pub unsafe extern "C" fn syllaba_context(f: *mut CFile, s: *const CSession,
    vocab: *const c_char, start: f32, end: f32, candidates: *const c_char, retry_from: usize, tentative: i32) {
    let (Some(f), Some(s)) = (unsafe { f.as_mut() }, unsafe { s.as_ref() }) else { return };
    let vocab = unsafe { text(vocab) };
    let voiced = s.s.last_voiced_end();
    let automatic = f.f.lang() == "ru" && vocab.is_empty();
    let sparse = automatic && f.f.supports_mixed_search()
        && sparse_latin(&s.opening, &s.hints, s.pushed, voiced, start, end);
    let mut hints = String::new();
    let mut observed = Vec::new();
    let mixed = s.opening.mixed();
    let fallback = f.f.lang() == "ru" && mixed && (!sparse || s.opening.adjacent_names)
        && paired_fallback(&s.hints, start, end);
    let whole_turn = sparse || (automatic && start == 0.0
        && end >= s.pushed as f32 / 16000.0 && short_command(s.pushed, voiced));
    if f.f.lang() != "en" {
        for h in &s.hints {
            if (h.repeated || (fallback && h.paired)) && h.start >= start && h.start < end {
                if hints.len() > 380 { break; }
                if sparse && mixed {
                    if h.has_stronger_alternative(&s.hints) { continue; }
                    if let Some(phrase) = h.between_names(&s.hints) {
                        observed.push(phrase);
                        continue;
                    }
                }
                if !hints.is_empty() { hints.push(' '); }
                hints.push_str(&h.word);
                if whole_turn {
                    if let Some(phrase) = h.observed_phrase() {
                        observed.push(phrase);
                    }
                }
            }
        }
    }
    // Only reconsider the last live boundary for short, mixed-language
    // searches. The file decoder still receives the complete recording.
    let commitment = if sparse { s.s.last_commit() } else { None };
    let extended = mixed && extend_mixed(&s.hints, !observed.is_empty(), commitment.map(|c| c.0));
    // Extended search already favors multi-piece names during pruning.
    // Reinforcing isolated fragments again can crowd out adjacent words.
    if sparse && extended && observed.is_empty() && !fallback && independent_pair(&s.hints) {
        hints.clear();
    }
    if !mixed && hints.is_empty() {
        if let Some(name) = commitment.and_then(|c| completed_name(&s.hints, c.1)) {
            hints.push_str(name);
        }
    }
    // A slow device can skip the one preview that supplied the Latin
    // hint. Never rely on that preview alone to recover an empty search.
    let recover = whole_turn && (s.opening.stable || s.opening.committed_single
        || s.opening.first.is_some() && !s.hints.is_empty());
    f.f.set_mixed_search(sparse, extended, recover);
    if automatic && start == 0.0 && end >= s.pushed as f32 / 16000.0
        && (recover || retry_from != 0) && f.f.supports_mixed_search()
        && unsafe { text(candidates) }.split(',').any(|code| code == "en")
    {
        // Timing and spelling can corroborate an isolated read. Neither
        // the preview nor the hints supply any text to insert.
        let anchors = s.hints.iter().filter(|h| h.repeated || h.paired)
            .map(|h| (h.start, h.word.as_str()));
        f.f.enable_english_retry(retry_from, tentative != 0, s.s.last_commit(), anchors);
    }
    f.f.set_observed_context(&[(vocab, 2.0), (&hints, 1.3)], 0.0, &observed);
}

pub struct CFile {
    m: &'static Models,
    f: Transcription<'static>,
    out: Vec<u8>,
}

/// # Safety: p is null or points to n bytes.
unsafe fn bytes<'a>(p: *const u8, n: usize) -> Option<&'a [u8]> {
    if p.is_null() { None } else { Some(unsafe { core::slice::from_raw_parts(p, n) }) }
}

/// n samples at p; null (or n = 0): none.
/// # Safety: p is null or points to n floats.
unsafe fn samples<'a>(p: *const f32, n: usize) -> &'a [f32] {
    if p.is_null() || n == 0 { &[] } else { unsafe { core::slice::from_raw_parts(p, n) } }
}

/// A string (null or not UTF-8: empty).
/// # Safety: p is null or a NUL-terminated string.
unsafe fn text<'a>(p: *const c_char) -> &'a str {
    if p.is_null() {
        return "";
    }
    unsafe { CStr::from_ptr(p) }.to_str().unwrap_or("")
}

/// The reason of a failure, NUL-terminated, cut to fit (at a character's start).
/// # Safety: err is null or has err_len bytes.
unsafe fn put_err(e: &str, err: *mut c_char, err_len: usize) {
    if err.is_null() || err_len == 0 {
        return;
    }
    let mut n = e.len().min(err_len - 1);
    while !e.is_char_boundary(n) {
        n -= 1;
    }
    unsafe {
        core::ptr::copy_nonoverlapping(e.as_ptr(), err as *mut u8, n);
        *err.add(n) = 0;
    }
}

/// The model's NUL-terminated copy of a language code (lives as long as the models).
fn lang_str(m: &Models, code: &str) -> *const c_char {
    m.asr.langs.iter().find(|l| l.code.eq_ignore_ascii_case(code)).map_or(core::ptr::null(), |l| l.code0.as_ptr() as *const c_char)
}

fn put(out: &mut Vec<u8>, s: &str) -> *const c_char {
    out.clear();
    out.extend_from_slice(s.as_bytes());
    out.push(0);
    out.as_ptr() as *const c_char
}

fn push_u64(o: &mut String, mut n: u64) {
    let mut buf = [0u8; 20];
    let mut i = 20;
    loop {
        i -= 1;
        buf[i] = b'0' + (n % 10) as u8;
        n /= 10;
        if n == 0 {
            break;
        }
    }
    for &b in &buf[i..] {
        o.push(b as char);
    }
}

fn push_fixed(o: &mut String, v: f32, dp: u32) {
    if !v.is_finite() {
        o.push_str(if dp == 3 { "0.000" } else { "0.00" });
        return;
    }
    let scale = if dp == 3 { 1000.0f64 } else { 100.0f64 };
    let mut n = v as f64 * scale;
    if n < 0.0 {
        o.push('-');
        n = -n;
    }
    let scaled = (n + 0.5) as u64;
    let div = if dp == 3 { 1000 } else { 100 };
    push_u64(o, scaled / div);
    o.push('.');
    let frac = scaled % div;
    if dp == 3 {
        o.push((b'0' + (frac / 100) as u8) as char);
        o.push((b'0' + ((frac / 10) % 10) as u8) as char);
        o.push((b'0' + (frac % 10) as u8) as char);
    } else {
        o.push((b'0' + (frac / 10) as u8) as char);
        o.push((b'0' + (frac % 10) as u8) as char);
    }
}

fn esc(s: &str, o: &mut String) {
    o.push('"');
    for c in s.chars() {
        match c {
            '"' => o.push_str("\\\""),
            '\\' => o.push_str("\\\\"),
            '\n' => o.push_str("\\n"),
            c if (c as u32) < 0x20 => {
                const HEX: &[u8; 16] = b"0123456789abcdef";
                let v = c as usize;
                o.push_str("\\u00");
                o.push(HEX[(v >> 4) & 15] as char);
                o.push(HEX[v & 15] as char);
            }
            c => o.push(c),
        }
    }
    o.push('"');
}

fn words(ws: &[Word], o: &mut String) {
    file_words(ws, o, false);
}

fn file_words(ws: &[Word], o: &mut String, review: bool) {
    o.push('[');
    for (i, w) in ws.iter().enumerate() {
        if i > 0 {
            o.push(',');
        }
        o.push_str("{\"text\":");
        esc(&w.text, o);
        o.push_str(",\"start\":");
        push_fixed(o, w.start, 2);
        o.push_str(",\"end\":");
        push_fixed(o, w.end, 2);
        if i == 0 && review {
            o.push_str(",\"missingOpening\":true");
        }
        o.push_str(if w.join { ",\"join\":true}" } else { "}" });
    }
    o.push(']');
}

/// Events as a JSON array: {"type": "commit", "words": [...]}, {"type": "partial", "open": [...], "tail": [...]},
/// {"type": "eou", "at": s, "p": P}; a word is {"text", "start", "end"} plus "join": true when it is written without a
/// space before it (Khmer syllables, Chinese characters).
pub fn events_json(ev: &[Event]) -> String {
    let mut o = String::from("[");
    for (i, e) in ev.iter().enumerate() {
        if i > 0 {
            o.push(',');
        }
        match e {
            Event::Commit(w) => {
                o.push_str("{\"type\":\"commit\",\"words\":");
                words(w, &mut o);
                o.push('}');
            }
            Event::Replace(w) => {
                o.push_str("{\"type\":\"replace\",\"words\":");
                words(w, &mut o);
                o.push('}');
            }
            Event::Partial { open, tail } => {
                o.push_str("{\"type\":\"partial\",\"open\":");
                words(open, &mut o);
                o.push_str(",\"tail\":");
                words(tail, &mut o);
                o.push('}');
            }
            Event::Eou { at, p } => {
                o.push_str("{\"type\":\"eou\",\"at\":");
                push_fixed(&mut o, *at, 2);
                o.push_str(",\"p\":");
                push_fixed(&mut o, *p, 3);
                o.push('}');
            }
        }
    }
    o.push(']');
    o
}

/// Version of the library (its API and the model files it reads).
#[unsafe(no_mangle)]
pub extern "C" fn tinyasr_version() -> u32 {
    crate::version()
}

/// Load the models from memory (copied; the caller may free them after). On failure
/// returns null and writes the reason (NUL-terminated, truncated) to `err` if not null.
#[unsafe(no_mangle)]
pub unsafe extern "C" fn tinyasr_load(
    asr: *const u8,
    asr_len: usize,
    vad: *const u8,
    vad_len: usize,
    err: *mut c_char,
    err_len: usize,
) -> *mut Models {
    let r = (|| {
        // SAFETY: the caller passes valid (pointer, length) pairs.
        let f = unsafe {
            Files {
                asr: bytes(asr, asr_len).ok_or("no recognizer model")?,
                vad: bytes(vad, vad_len).ok_or("no VAD model")?,
            }
        };
        Models::load(f)
    })();
    match r {
        Ok(m) => Box::into_raw(Box::new(m)),
        Err(e) => {
            // SAFETY: err is null or has err_len bytes.
            unsafe { put_err(e, err, err_len) };
            core::ptr::null_mut()
        }
    }
}

/// Load the models directly from disk paths (std builds). The `.tzf` recognizer is streamed one tensor at a time so
/// the full raw file is never held in RAM alongside the packed model. On failure returns null and writes the reason
/// to `err` if not null.
#[cfg(feature = "std")]
#[unsafe(no_mangle)]
pub unsafe extern "C" fn tinyasr_load_file(
    asr_path: *const c_char,
    vad_path: *const c_char,
    err: *mut c_char,
    err_len: usize,
) -> *mut Models {
    let r = (|| {
        // SAFETY: caller passes null or NUL-terminated UTF-8 path strings.
        let asr = unsafe { text(asr_path) };
        let vad = unsafe { text(vad_path) };
        if asr.is_empty() {
            return Err("no recognizer model");
        }
        if vad.is_empty() {
            return Err("no VAD model");
        }
        Models::load_file(asr, vad)
    })();
    match r {
        Ok(m) => Box::into_raw(Box::new(m)),
        Err(e) => {
            // SAFETY: err is null or has err_len bytes.
            unsafe { put_err(e, err, err_len) };
            core::ptr::null_mut()
        }
    }
}

/// Bind an optional `tinypar` model from a file path (std builds). Pass null or empty string to disable.
#[cfg(feature = "std")]
#[unsafe(no_mangle)]
pub unsafe extern "C" fn tinyasr_set_para_file(
    m: *mut Models,
    para_path: *const c_char,
    err: *mut c_char,
    err_len: usize,
) -> i32 {
    // SAFETY: m is null or came from tinyasr_load / tinyasr_load_file.
    let Some(m) = (unsafe { m.as_mut() }) else {
        return 0;
    };
    // SAFETY: caller passes null or a NUL-terminated path string.
    let p = unsafe { text(para_path) };
    let path = if p.is_empty() { None } else { Some(std::path::Path::new(p)) };
    match m.set_para_file(path) {
        Ok(()) => 1,
        Err(e) => {
            // SAFETY: err is null or has err_len bytes.
            unsafe { put_err(e, err, err_len) };
            0
        }
    }
}

/// Bind an optional `tinypar` paragraph / line-break model (.tpar, uncompressed, copied).
/// Pass null (or len 0) to disable paragraphing. Returns 1 on success, 0 on failure (reason in `err`).
#[unsafe(no_mangle)]
pub unsafe extern "C" fn tinyasr_set_para(
    m: *mut Models,
    para: *const u8,
    para_len: usize,
    err: *mut c_char,
    err_len: usize,
) -> i32 {
    // SAFETY: m is null or came from tinyasr_load, and no session or file uses it at the moment.
    let Some(m) = (unsafe { m.as_mut() }) else {
        return 0;
    };
    // SAFETY: caller passes valid (pointer, length) pair or null.
    let data = unsafe { bytes(para, para_len) }.filter(|b| !b.is_empty());
    match m.set_para(data) {
        Ok(()) => 1,
        Err(e) => {
            // SAFETY: err is null or has err_len bytes.
            unsafe { put_err(e, err, err_len) };
            0
        }
    }
}

/// Free models (after every session / file using them).
#[unsafe(no_mangle)]
pub unsafe extern "C" fn tinyasr_free(m: *mut Models) {
    if !m.is_null() {
        // SAFETY: m came from tinyasr_load.
        drop(unsafe { Box::from_raw(m) });
    }
}

/// Run the bigger steps on up to `threads` threads (0, 1: only the calling one). See `Models::set_threads`.
#[unsafe(no_mangle)]
pub unsafe extern "C" fn tinyasr_set_threads(m: *mut Models, threads: u32) {
    // SAFETY: m is null or came from tinyasr_load, and no session or file uses it at the moment.
    #[cfg(feature = "std")]
    if let Some(m) = unsafe { m.as_mut() } {
        m.set_threads(threads as usize);
    }
    #[cfg(not(feature = "std"))]
    let _ = (m, threads);
}

/// A task of a parallel step: the host's parallel-for calls it with `ctx` and each index.
pub type Task = unsafe extern "C" fn(ctx: *mut core::ffi::c_void, i: usize);
/// The host's parallel-for: call `task(ctx, i)` for every i in 0..n (any threads, any order, possibly at the same time),
/// return when all have finished.
pub type ParallelFor = unsafe extern "C" fn(user: *mut core::ffi::c_void, n: usize, task: Task, ctx: *mut core::ffi::c_void);

/// The host's `user` pointer, handed back to its parallel-for from whichever thread runs a step.
#[cfg(feature = "std")]
struct User(*mut core::ffi::c_void);
// SAFETY: the host promises its parallel-for may be called from any thread (tinyasr.h).
#[cfg(feature = "std")]
unsafe impl Send for User {}
#[cfg(feature = "std")]
unsafe impl Sync for User {}

#[cfg(feature = "std")]
impl User {
    /// (a method: closures capture the whole wrapper, not its field)
    fn get(&self) -> *mut core::ffi::c_void {
        self.0
    }
}

/// Run the bigger steps through the host's parallel-for (`threads`: how many it runs at once); NULL: one thread.
#[unsafe(no_mangle)]
pub unsafe extern "C" fn tinyasr_set_parallel_for(m: *mut Models, f: Option<ParallelFor>, user: *mut core::ffi::c_void, threads: u32) {
    // SAFETY: m is null or came from tinyasr_load, and no session or file uses it at the moment.
    #[cfg(feature = "std")]
    if let Some(m) = unsafe { m.as_mut() } {
        let Some(f) = f else {
            m.set_threads(1);
            return;
        };
        let user = User(user);
        m.set_parallel_for(threads as usize, move |n, task: &(dyn Fn(usize) + Sync)| {
            unsafe extern "C" fn tramp(ctx: *mut core::ffi::c_void, i: usize) {
                // SAFETY: ctx is the `&task` below, alive until the host's parallel-for returns.
                let task = unsafe { &*(ctx as *const &(dyn Fn(usize) + Sync)) };
                task(i);
            }
            let ctx = &task as *const &(dyn Fn(usize) + Sync) as *mut core::ffi::c_void;
            // SAFETY: the host's function, with its pointer; it returns only when every task has run.
            unsafe { f(user.get(), n, tramp, ctx) };
        });
    }
    #[cfg(not(feature = "std"))]
    let _ = (m, f, user, threads);
}

/// Streaming chunk of the recognizer (ms).
#[unsafe(no_mangle)]
pub unsafe extern "C" fn tinyasr_chunk_ms(m: *const Models) -> u32 {
    // SAFETY: m is null or came from tinyasr_load.
    unsafe { m.as_ref() }.map_or(0, |m| m.chunk_ms())
}

/// How many languages the model has.
#[unsafe(no_mangle)]
pub unsafe extern "C" fn tinyasr_lang_count(m: *const Models) -> u32 {
    // SAFETY: m is null or came from tinyasr_load.
    unsafe { m.as_ref() }.map_or(0, |m| m.asr.langs.len() as u32)
}

/// The code of the model's i-th language ("en", "uz_cyrillic", ...; valid while the models are loaded), or null.
#[unsafe(no_mangle)]
pub unsafe extern "C" fn tinyasr_lang(m: *const Models, i: u32) -> *const c_char {
    // SAFETY: m is null or came from tinyasr_load.
    unsafe { m.as_ref() }.and_then(|m| m.asr.langs.get(i as usize)).map_or(core::ptr::null(), |l| l.code0.as_ptr() as *const c_char)
}

/// A live session. `lang`: the one language to recognize in (see `Session::new`). Null with the
/// reason in `err` for no language (null or ""), a list, or a language the model lacks. `clock`: a monotonic clock in seconds, or null (re-decode time is then estimated).
/// `beam`: beam width of the full-context passes (0: the default, 4; 1: greedy). `low_cpu`: non-zero to save CPU on low/mid-range devices.
#[unsafe(no_mangle)]
pub unsafe extern "C" fn tinyasr_session_new(
    m: *const Models,
    lang: *const c_char,
    clock: Option<extern "C" fn() -> f64>,
    beam: u32,
    low_cpu: i32,
    err: *mut c_char,
    err_len: usize,
) -> *mut CSession {
    // SAFETY: m is null or came from tinyasr_load and outlives the session (the caller's contract).
    let Some(m): Option<&'static Models> = (unsafe { m.as_ref() }) else {
        return core::ptr::null_mut();
    };
    let mut opt = Options::default();
    if beam > 0 {
        opt.beam = beam as usize;
    }
    opt.low_cpu = low_cpu != 0;
    if let Some(c) = clock {
        opt.clock = Some(Box::new(move || c()));
    }
    // SAFETY: lang is null or NUL-terminated; err is null or has err_len bytes.
    match Session::new(m, unsafe { text(lang) }, opt) {
        Ok(s) => Box::into_raw(Box::new(CSession { m, s, refinement: None, hints: Vec::new(), opening: Opening::default(), lid_vad: None, pushed: 0, out: Vec::new() })),
        Err(e) => {
            unsafe { put_err(&e, err, err_len) };
            core::ptr::null_mut()
        }
    }
}

/// Feed n samples (16 kHz); returns the events (JSON array).
#[unsafe(no_mangle)]
pub unsafe extern "C" fn tinyasr_session_push(s: *mut CSession, pcm: *const f32, n: usize) -> *const c_char {
    unsafe { push_impl(s, pcm, n, false, None) }
}

/// Prime a new decoder with the original samples after language detection.
/// # Safety
/// Same handles and PCM lifetimes as tinyasr_session_push.
#[unsafe(no_mangle)]
pub unsafe extern "C" fn syllaba_replay(s: *mut CSession, pcm: *const f32, n: usize) -> *const c_char {
    unsafe { push_impl(s, pcm, n, true, None) }
}

/// Replay after language detection with an optional source for acoustic features.
/// # Safety
/// As for tinyasr_session_push. The previous session must be null or a
/// distinct, live session that is not modified for the duration of this call.
#[unsafe(no_mangle)]
pub unsafe extern "C" fn syllaba_replay_from(
    s: *mut CSession, pcm: *const f32, n: usize, previous: *const CSession,
) -> *const c_char {
    let source = if core::ptr::eq(s, previous) { None } else { unsafe { previous.as_ref() } };
    unsafe { push_impl(s, pcm, n, true, source) }
}

unsafe fn push_impl(
    s: *mut CSession, pcm: *const f32, n: usize, replay: bool, previous: Option<&CSession>,
) -> *const c_char {
    // SAFETY: s is null or came from tinyasr_session_new; pcm is null or points to n floats.
    let Some(s) = (unsafe { s.as_mut() }) else {
        return core::ptr::null();
    };
    let audio = unsafe { samples(pcm, n) };
    let events = if replay && s.pushed == 0 {
        s.s.replay(audio, previous.filter(|old| old.pushed == n).map(|old| &old.s))
    } else {
        s.s.push(audio)
    };
    s.pushed = s.pushed.saturating_add(n);
    if s.s.lang() != "en" {
        s.observe_latin(&events);
    }
    let e = events_json(&events);
    put(&mut s.out, &e)
}

/// End of audio: the last events (everything final).
#[unsafe(no_mangle)]
pub unsafe extern "C" fn tinyasr_session_finish(s: *mut CSession) -> *const c_char {
    // SAFETY: s is null or came from tinyasr_session_new.
    let Some(s) = (unsafe { s.as_mut() }) else {
        return core::ptr::null();
    };
    let e = events_json(&s.s.finish());
    put(&mut s.out, &e)
}

/// Finish a live session that will be followed by a full file pass.
/// # Safety
/// Same handle and return lifetime as tinyasr_session_finish.
#[unsafe(no_mangle)]
pub unsafe extern "C" fn syllaba_finish_for_file(s: *mut CSession) -> *const c_char {
    let Some(s) = (unsafe { s.as_mut() }) else { return core::ptr::null() };
    let (events, audio) = s.s.finish_for_file();
    s.refinement = audio;
    put(&mut s.out, &events_json(&events))
}

/// Move only matching acoustics, once. Retries always have the original PCM.
/// # Safety
/// Both handles are null or uniquely borrowed for this call.
#[unsafe(no_mangle)]
pub unsafe extern "C" fn syllaba_use_finish(f: *mut CFile, s: *mut CSession) {
    let (Some(f), Some(s)) = (unsafe { f.as_mut() }, unsafe { s.as_mut() }) else { return };
    let audio = s.refinement.take();
    if core::ptr::eq(f.m, s.m) && f.f.lang() == s.s.lang() {
        f.f.refinement = audio;
    }
}

/// The session's language code (valid while the models are loaded).
#[unsafe(no_mangle)]
pub unsafe extern "C" fn tinyasr_session_lang(s: *const CSession) -> *const c_char {
    // SAFETY: s is null or came from tinyasr_session_new.
    unsafe { s.as_ref() }.map_or(core::ptr::null(), |s| lang_str(s.m, s.s.lang()))
}

/// Set context biasing for a live session's full-context re-decodes from raw text (any may be NULL/empty):
/// `title` (highest priority: chat/contact/channel name), `description` (chat description / user bio),
/// `caption` (media caption). Common 1-piece words are automatically filtered out using the model's BPE vocabulary.
/// `score <= 0` uses the default (`1.5`). Passing all NULL/empty clears biasing.
#[unsafe(no_mangle)]
pub unsafe extern "C" fn tinyasr_session_set_context(
    s: *mut CSession,
    title: *const c_char,
    description: *const c_char,
    caption: *const c_char,
    score: f32,
) {
    // SAFETY: s is null or came from tinyasr_session_new; strings are null or NUL-terminated UTF-8.
    let Some(s) = (unsafe { s.as_mut() }) else {
        return;
    };
    let (t, d, c) = unsafe { (text(title), text(description), text(caption)) };
    let sources = [(t, 2.0f32), (c, 1.3f32), (d, 1.0f32)];
    s.s.set_context(&sources, score);
}

#[unsafe(no_mangle)]
pub unsafe extern "C" fn tinyasr_session_free(s: *mut CSession) {
    if !s.is_null() {
        // SAFETY: s came from tinyasr_session_new.
        drop(unsafe { Box::from_raw(s) });
    }
}

/// A recorded file, fed in chunks (16 kHz mono float) via `tinyasr_file_push` and ended with `tinyasr_file_finish`.
/// `lang` (exactly one), `beam` and `err` as for sessions.
#[unsafe(no_mangle)]
pub unsafe extern "C" fn tinyasr_file_new(m: *const Models, lang: *const c_char, beam: u32, err: *mut c_char, err_len: usize) -> *mut CFile {
    // SAFETY: m is null or came from tinyasr_load and outlives the file.
    let Some(m): Option<&'static Models> = (unsafe { m.as_ref() }) else {
        return core::ptr::null_mut();
    };
    let beam = if beam > 0 { beam as usize } else { crate::DEFAULT_BEAM };
    // SAFETY: lang is null or NUL-terminated; err is null or has err_len bytes.
    match Transcription::new(m, unsafe { text(lang) }, beam) {
        Ok(f) => Box::into_raw(Box::new(CFile { m, f, out: Vec::new() })),
        Err(e) => {
            unsafe { put_err(&e, err, err_len) };
            core::ptr::null_mut()
        }
    }
}

/// Set context biasing for a file transcription from raw text (any may be NULL/empty):
/// `title` (highest priority: chat/contact/channel name), `description` (chat description / user bio),
/// `caption` (video caption). Common 1-piece words are automatically filtered out using the model's BPE vocabulary.
/// `score <= 0` uses the default (`1.5`). Passing all NULL/empty clears biasing.
#[unsafe(no_mangle)]
pub unsafe extern "C" fn tinyasr_file_set_context(
    f: *mut CFile,
    title: *const c_char,
    description: *const c_char,
    caption: *const c_char,
    score: f32,
) {
    // SAFETY: f is null or came from tinyasr_file_new; strings are null or NUL-terminated UTF-8.
    let Some(f) = (unsafe { f.as_mut() }) else {
        return;
    };
    let (t, d, c) = unsafe { (text(title), text(description), text(caption)) };
    let sources = [(t, 2.0f32), (c, 1.3f32), (d, 1.0f32)];
    f.f.set_context(&sources, score);
}

/// Append `n` samples (16 kHz mono float) to the file transcription.
#[unsafe(no_mangle)]
pub unsafe extern "C" fn tinyasr_file_push(f: *mut CFile, pcm: *const f32, n: usize) {
    // SAFETY: f is null or came from tinyasr_file_new; pcm is null or points to n floats.
    if let Some(f) = unsafe { f.as_mut() } {
        f.f.push(unsafe { samples(pcm, n) });
    }
}

/// Signal end-of-audio so `tinyasr_file_next` flushes the remaining pieces.
#[unsafe(no_mangle)]
pub unsafe extern "C" fn tinyasr_file_finish(f: *mut CFile) {
    // SAFETY: f is null or came from tinyasr_file_new.
    if let Some(f) = unsafe { f.as_mut() } {
        f.f.finish();
    }
}

#[unsafe(no_mangle)]
pub unsafe extern "C" fn tinyasr_file_lang(f: *const CFile) -> *const c_char {
    // SAFETY: f is null or came from tinyasr_file_new.
    unsafe { f.as_ref() }.map_or(core::ptr::null(), |f| lang_str(f.m, f.f.lang()))
}

/// The next piece's final words (JSON array of {"text", "start", "end"}), or null when more audio is needed
/// (before `tinyasr_file_finish`) or when all pieces have been emitted (after `tinyasr_file_finish`).
#[unsafe(no_mangle)]
pub unsafe extern "C" fn tinyasr_file_next(f: *mut CFile) -> *const c_char {
    unsafe { syllaba_file_next_at(f, 0.0) }
}

/// Syllaba addition: keep timestamps on the recording timeline when the
/// primary language changes between two sentences separated by a pause.
#[unsafe(no_mangle)]
pub unsafe extern "C" fn syllaba_file_next_at(f: *mut CFile, offset: f32) -> *const c_char {
    // SAFETY: f is null or came from tinyasr_file_new.
    let Some(f) = (unsafe { f.as_mut() }) else {
        return core::ptr::null();
    };
    match f.f.next() {
        Some(mut ws) => {
            for w in &mut ws {
                w.start += offset;
                w.end += offset;
            }
            let mut o = String::new();
            file_words(&ws, &mut o, f.f.missing_opening);
            put(&mut f.out, &o)
        }
        None => core::ptr::null(),
    }
}

/// How far the file is recognized (0..1 of audio pushed so far); -1 for null.
#[unsafe(no_mangle)]
pub unsafe extern "C" fn tinyasr_file_progress(f: *const CFile) -> f32 {
    // SAFETY: f is null or came from tinyasr_file_new.
    let Some(f) = (unsafe { f.as_ref() }) else {
        return -1.0;
    };
    let f = &f.f;
    if f.duration() > 0.0 { (f.position() / f.duration()).min(1.0) } else { 1.0 }
}

/// Current decoded position in seconds; -1 for null.
#[unsafe(no_mangle)]
pub unsafe extern "C" fn tinyasr_file_position(f: *const CFile) -> f32 {
    // SAFETY: f is null or came from tinyasr_file_new.
    unsafe { f.as_ref() }.map_or(-1.0, |f| f.f.position())
}

#[unsafe(no_mangle)]
pub unsafe extern "C" fn tinyasr_file_free(f: *mut CFile) {
    if !f.is_null() {
        // SAFETY: f came from tinyasr_file_new.
        drop(unsafe { Box::from_raw(f) });
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn events_json_formats_floats_and_escapes() {
        let ev = [
            Event::Commit(vec![Word { text: "hi\t\"\\\n".into(), start: 0.0, end: 1.236, join: true }]),
            Event::Eou { at: 12.344, p: 0.9876 },
        ];
        let got = events_json(&ev);
        assert_eq!(
            got,
            r#"[{"type":"commit","words":[{"text":"hi\u0009\"\\\n","start":0.00,"end":1.24,"join":true}]},{"type":"eou","at":12.34,"p":0.988}]"#
        );
    }
}
