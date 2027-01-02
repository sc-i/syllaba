//! A second acoustic reading for short, automatically detected Russian input.
//! Never splice text from a partial into a verified result.
use super::{FR, SearchMode, Transcription, W, words};
use crate::text::norm;
use alloc::{string::String, vec::Vec};

mod gaps;
mod suffix;

pub(super) struct English {
    lang: usize,
    reply: usize,
    tentative: bool,
    live_pair: Option<[String; 2]>,
    anchors: Vec<(usize, String)>,
}

pub(crate) fn committed_pair(from: usize, last: Option<(f32, &[(f64, String)])>) -> Option<[String; 2]> {
    let (end, words) = last?;
    let [.., (a, first), (b, second)] = words else { return None };
    let start = from as f64 / 16000.0;
    (end as f64 > start && *a >= start && b > a && latin(first) && latin(second))
        .then(|| [first.clone(), second.clone()])
}

impl Transcription<'_> {
    pub(crate) fn enable_english_retry<'a>(
        &mut self,
        from: usize,
        tentative: bool,
        last: Option<(f32, &[(f64, String)])>,
        anchors: impl Iterator<Item = (f32, &'a str)>,
    ) {
        let Ok(lang) = self.m.one_lang("en") else { return };
        let live_pair = if from == 0 { None } else { committed_pair(from, last) };
        let anchors = anchors.take(16).map(|(t, s)| (frame(t as f64), norm(s))).collect();
        self.recovery = Some(English { lang, tentative, reply: from / FR as usize, live_pair, anchors });
    }
}

fn latin(s: &str) -> bool {
    (2..=32).contains(&s.len()) && s.bytes().all(|c| c.is_ascii_alphabetic())
}

fn russian(s: &str) -> bool {
    s.chars().any(|c| matches!(c, 'А'..='я' | 'ё' | 'Ё'))
}

fn frame(t: f64) -> usize {
    (t * 25.0 + 0.5) as usize
}

fn agrees(a: &[W], b: &[W]) -> bool {
    a.len() == b.len()
        && !a.is_empty()
        && a.iter().zip(b).all(|(x, y)| {
            let word = norm(&x.w);
            latin(&word)
                && word == norm(&y.w)
                && frame(x.t).abs_diff(frame(y.t)) <= 5
                && frame(x.tw).abs_diff(frame(y.tw)) <= 5
        })
}

// Do not discard a number heard during speech. The preceding words
// must match the independent live commitment and the entire expansion
// must be emitted after the last voiced frame plus the transducer lag.
fn retry_reply(ws: &[W], pair: Option<&[String; 2]>, last_voice: usize) -> bool {
    if ws.is_empty() {
        return true;
    }
    let Some([one, two]) = pair else { return false };
    ws.len() > 2
        && norm(&ws[0].w) == *one
        && norm(&ws[1].w) == *two
        && ws[2..].iter().all(|w| frame(w.t) > last_voice + 8)
        && ws[2..].iter().any(|w| w.w.chars().any(|c| c.is_numeric()))
}

fn lexical_score(pieces: &[String], tokens: &[crate::model::Token]) -> Option<f32> {
    let mut total = 0.0;
    let mut count = 0;
    for token in tokens {
        if pieces.get(token.id as usize)?.chars().any(char::is_alphabetic) {
            total += token.logp;
            count += 1;
        }
    }
    (count > 0 && total.is_finite()).then(|| total / count as f32)
}

fn unstop(w: &mut W) {
    if w.w.ends_with('.') && !w.w.ends_with("..") {
        w.w.pop();
        w.ts.retain(|(pos, _)| *pos < w.w.len());
        w.te = w.tw;
    }
}

impl English {
    fn decode(&self, file: &Transcription<'_>, from: usize, end: usize) -> Vec<W> {
        if from < file.base_frame || from + 10 > end || end - from > 100 {
            return Vec::new();
        }
        let asr = &file.m.asr;
        let tk = asr.full(file.audio_slice(from, end), self.lang, file.beam, SearchMode::File, None);
        words(&asr.pieces, &tk, from as f64 * 0.04)
    }

    pub(super) fn tentative_tail(&self, a: usize) -> bool {
        self.tentative && self.reply > 0 && a > 0 && a.abs_diff(self.reply) <= 12
    }

    pub(super) fn check(
        &self, file: &Transcription<'_>, ws: &mut Vec<W>, a: usize, b: usize,
        encoded: Option<(&[f32], usize)>,
    ) {
        if self.reply > 0 && a > 0 && a.abs_diff(self.reply) <= 12 {
            if self.tentative {
                self.check_isolated_reply(file, ws, a, b);
            } else {
                self.check_reply(file, ws, a.max(self.reply), b);
            }
        } else if file.recover_blank && b <= 200 {
            let count = ws.len();
            if a == 0 {
                self.check_names(file, ws, b);
            }
            if ws.len() == count {
                let attempted = self.restore_gaps(file, ws, a, b, encoded);
                if !attempted && a == 0 {
                    self.suffix(file, ws, b);
                }
            }
        }
    }

    // With no reliable language for the whole clip, require agreement of
    // both searches on the same voiced interval, including word times.
    fn check_isolated_reply(&self, file: &Transcription<'_>, ws: &mut Vec<W>, a: usize, b: usize) {
        if !ws.is_empty() || file.beam <= 1 || a < 4 { return; }
        let vad = file.vf_slice(a, b);
        let Some(n) = vad.iter().rposition(|v| *v).map(|p| p + 1) else { return };
        if !(6..=30).contains(&vad.iter().filter(|v| **v).count()) || n > 38 { return; }
        let end = a + n;
        let Some((extra, greedy, score)) = self.read_tail(file, a, b, end) else { return };
        if !(2..=3).contains(&extra.len()) || !agrees(&extra, &greedy)
            || frame(extra[0].t) < a || score < -0.5
        {
            return;
        }
        let finish = frame(extra[extra.len() - 1].tw);
        if finish + 2 >= end && finish <= end + 9 && finish < b {
            *ws = extra;
        }
    }

    // One encoder pass for both readings. Keep leading silence outside
    // the original timeline and retain 200 ms of real release audio.
    fn read_tail(
        &self, file: &Transcription<'_>, from: usize, b: usize, end: usize,
    ) -> Option<(Vec<W>, Vec<W>, f32)> {
        let asr = &file.m.asr;
        let origin = from.checked_sub(4)? as f64 * 0.04;
        let mut audio = alloc::vec![0.0; 4 * FR as usize];
        audio.extend_from_slice(file.audio_slice(from, b.min(end + 5)));
        audio.resize(audio.len() + 20 * FR as usize, 0.0);
        let (enc, frames) = asr.encode_audio(&audio, self.lang)?;
        let decode = |beam| asr.search(&enc, frames, self.lang, beam, SearchMode::IsolatedName, None);
        let greedy = words(&asr.pieces, &decode(1), origin);
        if !(1..=3).contains(&greedy.len()) { return None; }
        let tokens = decode(file.beam);
        let score = lexical_score(&asr.pieces, &tokens)?;
        Some((words(&asr.pieces, &tokens, origin), greedy, score))
    }

    fn check_reply(&self, file: &Transcription<'_>, ws: &mut Vec<W>, a: usize, b: usize) {
        let vad = file.vf_slice(a, b);
        let Some(last) = vad.iter().rposition(|v| *v) else { return };
        if !(6..=30).contains(&vad.iter().filter(|v| **v).count()) {
            return;
        }
        if !retry_reply(ws, self.live_pair.as_ref(), a + last) {
            return;
        }
        let extra = self.decode(file, a, b);
        if !(2..=3).contains(&extra.len()) || !extra.iter().all(|w| latin(&norm(&w.w))) {
            return;
        }
        if let Some([one, two]) = &self.live_pair {
            if extra.len() != 2 || norm(&extra[0].w) != *one || norm(&extra[1].w) != *two {
                return;
            }
        }
        if extra.last().is_some_and(|w| frame(w.tw) <= a + last + 10) {
            *ws = extra;
        }
    }

    fn check_names(&self, file: &Transcription<'_>, ws: &mut Vec<W>, b: usize) {
        let Some((last, prefix)) = ws.split_last() else { return };
        let t = frame(last.tw);
        if !russian(&last.w) || t < 6 || t >= b || file.vf_slice(t, b).iter().filter(|v| **v).count() < 7 {
            return;
        }
        let link = |w: &W| matches!(norm(&w.w).as_str(), "и" | "или" | "либо");
        if link(last) {
            // The Russian decoder heard a conjunction with unaccounted
            // speech on both sides. Retain the conjunction at its own time.
            let Some(prev) = prefix.last() else { return };
            let u = frame(prev.tw);
            if !russian(&prev.w)
                || u < 6
                || t < u + 12
                || b - u > 94
                || file.vf_slice(u, t - 4).iter().filter(|v| **v).count() < 7
            {
                return;
            }
            let mut names = self.decode(file, u, b);
            if !(2..=4).contains(&names.len()) {
                return;
            }
            let second = self.decode(file, u - 6, b);
            if !agrees(&names, &second) {
                return;
            }
            let cut = names.partition_point(|w| w.tw < last.t);
            if cut == 0
                || cut == names.len()
                || frame(names[0].t) <= u
                || frame(names[cut].t) <= t
                || frame(names[cut - 1].tw) + 2 >= frame(last.t)
            {
                return;
            }
            let Some(mut join) = ws.pop() else { return };
            join.w = norm(&join.w);
            if let Some(prev) = ws.last_mut() {
                unstop(prev);
            }
            unstop(&mut names[cut - 1]);
            names.insert(cut, join);
            ws.extend(names);
        } else {
            // A prior Latin name and a Russian link anchor a second name.
            // Compare a short suffix to a longer, overlapping English read.
            let Some(anchor) = prefix.iter().position(|w| latin(&norm(&w.w))) else { return };
            if !prefix[..anchor].iter().any(|w| russian(&w.w)) || !prefix[anchor + 1..].iter().any(link) {
                return;
            }
            let from = frame(prefix[anchor].t).saturating_sub(14);
            if from + 12 >= t || b - from > 100 {
                return;
            }
            let tail = self.decode(file, t - 6, b);
            if !(1..=2).contains(&tail.len()) || frame(tail[0].t) < t + 3 {
                return;
            }
            let longer = self.decode(file, from, b);
            if !agrees(&tail, &longer[longer.len().saturating_sub(tail.len())..]) {
                return;
            }
            if let Some(prev) = ws.last_mut() {
                unstop(prev);
            }
            ws.extend(tail);
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use alloc::vec;

    fn word(s: &str, at: usize) -> W {
        let t = at as f64 * 0.04;
        W { w: s.into(), t, tw: t, te: t, ..Default::default() }
    }

    #[test]
    fn short_pair_is_local_to_the_reply() {
        let mut frozen = [(1.4, "ответ".into()), (2.4, "join".into()), (2.6, "us".into())];
        assert!(committed_pair(32000, Some((2.5, &frozen))).is_some());
        assert!(committed_pair(40000, Some((2.5, &frozen))).is_none());
        assert!(committed_pair(32000, None).is_none());
        frozen[2].1 = "2025".into();
        assert!(committed_pair(32000, Some((2.5, &frozen))).is_none());
        frozen[2].1 = "открыт".into();
        assert!(committed_pair(32000, Some((2.5, &frozen))).is_none());
    }

    #[test]
    fn preserve_numbers_supported_by_speech_and_unconfirmed_edits() {
        let pair = ["call".into(), "us".into()];
        let ws = [word("Call", 10), word("us", 15), word("at", 33), word("9", 35)];
        assert!(retry_reply(&[], None, 25));
        assert!(retry_reply(&ws, Some(&pair), 24));
        assert!(!retry_reply(&ws, Some(&pair), 25));
        assert!(!retry_reply(&ws, None, 18));
        assert!(!retry_reply(&ws[..3], Some(&pair), 18));
        assert!(!retry_reply(&ws, Some(&["join".into(), "us".into()]), 18));
        assert!(!retry_reply(&ws[..2], Some(&pair), 18));
    }

    #[test]
    fn names_must_agree_in_time_and_text() {
        let a = [word("Cloud", 30), word("Mail.", 48)];
        assert!(agrees(&a, &[word("cloud", 31), word("Mail", 43)]));
        assert!(!agrees(&a, &[word("cloud", 31), word("Mail", 42)]));
        assert!(!agrees(&a, &[word("cloud", 31), word("Main", 48)]));
        assert!(!agrees(&a, &[word("cloud", 31)]));
        for s in ["7", "Я", "Studio2", "Itем", "I"] {
            assert!(!agrees(&[word(s, 10)], &[word(s, 10)]));
        }
        let mut last =
            W { w: "Mail.".into(), ts: vec![(0, 1.0), (4, 1.4)], te: 1.4, tw: 1.2, ..Default::default() };
        unstop(&mut last);
        assert_eq!(last.w, "Mail");
        assert_eq!(last.te, 1.2);
        assert_eq!(last.ts.len(), 1);
    }
}
