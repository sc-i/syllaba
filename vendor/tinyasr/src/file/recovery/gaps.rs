//! Locate missing names in the final utterance. The timeline is always
//! that of the recording, including when a previous sentence ended early.
use super::{English, FR, SearchMode, Transcription, W, agrees, frame, latin, norm, russian, unstop, words};
use alloc::vec::Vec;

mod boundary;

// A 10 ms power envelope separates short pauses that the speech detector
// bridges. Only propose gaps bounded by other speech and confirmed by VAD.
const STEP: usize = FR as usize / 4;
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
struct Island {
    start: usize,
    end: usize,
}

fn islands(pcm: &[f32], origin: usize) -> Vec<Island> {
    let energy: Vec<f32> = pcm.chunks_exact(STEP)
        .map(|part| part.iter().map(|x| x * x).sum::<f32>()).collect();
    let peak = energy.iter().copied().fold(0.0, f32::max);
    // Dynamic range of 34 dB, with a quiet floor near -63 dBFS.
    let threshold = (peak * 0.0004).max(0.0000005 * STEP as f32);
    let mut runs: Vec<Island> = Vec::new();
    for (i, &e) in energy.iter().enumerate() {
        if e <= threshold {
            continue;
        }
        if let Some(last) = runs.last_mut().filter(|v| i - v.end < 11) {
            last.end = i + 1;
        } else {
            runs.push(Island { start: i, end: i + 1 });
        }
    }
    runs.retain(|v| v.end - v.start >= 6);
    for v in &mut runs {
        v.start = origin + v.start / 4;
        v.end = origin + v.end.div_ceil(4);
    }
    runs
}

fn conjunction(w: &W) -> bool {
    matches!(norm(&w.w).as_str(), "и" | "или" | "либо" | "затем")
}

fn plausible(span: Island, vad: &[bool]) -> bool {
    let n = span.end - span.start;
    (7..=40).contains(&n) && vad.iter().filter(|&&v| v).count() >= (n / 3).max(5)
}

fn may_precede(ws: &[W], i: usize, origin: usize) -> bool {
    let at = frame(ws[i].t);
    if i == 0 {
        origin > 0 && at >= origin + 12
    } else {
        russian(&ws[i - 1].w) && at >= frame(ws[i - 1].tw) + 12
    }
}

// The transducer emits near a word's end. The middle island must be
// separate from both the previous word and the following connector.
// A pause alone and a long trailing word are not evidence of a gap.
fn before(runs: &[Island], prev: usize, link: usize) -> Option<Island> {
    if link < prev + 12 {
        return None;
    }
    let i = runs.iter().rposition(|v| v.start <= link)?;
    let gap = *runs.get(i.checked_sub(1)?)?;
    let left = *runs.get(i.checked_sub(2)?)?;
    (runs[i].end + 6 >= link && gap.start + 3 >= prev && left.end.abs_diff(prev) <= 7
        && gap.end + 2 <= link && gap.end >= prev + 5).then_some(gap)
}

fn after(runs: &[Island], last: usize) -> Option<Island> {
    let [.., left, gap] = runs else { return None };
    (left.end.abs_diff(last) <= 10 && gap.start + 2 >= last && gap.end >= last + 8)
        .then_some(*gap)
}

// The previous piece can end in silence immediately before a name.
// Never look back into audio that has already produced a sentence.
fn leading(runs: &[Island], origin: usize, link: usize) -> Option<Island> {
    let [gap, next, ..] = runs else { return None };
    (origin > 0 && gap.start >= origin && gap.end + 2 <= link
        && next.start <= link && link <= next.end + 6).then_some(*gap)
}

fn name_word(w: &W) -> bool {
    let s = w.w.strip_suffix('.').unwrap_or(&w.w);
    latin(s) && !w.join
}

// Unlike contextual re-decoding, this search has no adjacent words to
// constrain it. Do not silently turn a single short sound into a phrase.
fn approved(term: &[W], greedy: &[W], anchored: bool, quality: f32) -> bool {
    if !term.iter().all(name_word) {
        return false;
    }
    let consistent = agrees(term, greedy);
    if anchored {
        return consistent || quality >= -0.5;
    }
    let [name] = term else { return false };
    let label = norm(&name.w);
    consistent && label.len() >= 3 && quality >= -1.0
}

// Do not accept a confidently decoded prefix when speech carries on.
// Allow a single 40 ms frame for quantization of the word boundary.
fn covers_end(term: &[W], end: usize) -> bool {
    matches!(term, [w] if name_word(w) && frame(w.tw) + 1 >= end)
}

// Two short fragments can give the acoustic encoder enough context to
// distinguish speech from blank. Keep the token histories independent.
const LEAD: usize = 4; // 160 ms
const SEPARATOR: usize = 12; // 480 ms, including the delay in emitting the first word
const TRAIL: usize = 24; // 960 ms

struct Window<'a> {
    encoded: &'a [f32],
    frames: usize,
    origin: usize,
    max_lag: usize,
}

fn split_windows(
    enc: &[f32], frames: usize, left: Island, right: Island,
) -> Option<(Window<'_>, Window<'_>)> {
    let width = enc.len().checked_div(frames)?;
    let cut = left.end.checked_sub(left.start)?.checked_add(LEAD + SEPARATOR)?;
    if width == 0 || !enc.len().is_multiple_of(frames)
        || left.start >= left.end || left.end > right.start || right.start >= right.end
        || cut >= frames || frames - cut < right.end - right.start
    {
        return None;
    }
    // Give the separator to the first search so the final syllable can
    // be emitted. Leave four empty frames between the last allowed
    // lexical token and the next fragment. The second clock starts anew.
    let max_lag = SEPARATOR - 4;
    let (a, b) = enc.split_at(cut * width);
    Some((
        Window { encoded: a, frames: cut, origin: left.start.checked_sub(LEAD)?, max_lag },
        Window { encoded: b, frames: frames - cut, origin: right.start, max_lag },
    ))
}

impl English {
    // Try one shared pass before the two independent retries.
    // No Russian connector enters this buffer.
    fn paired_names(
        &self, file: &Transcription<'_>, left: Island, right: Island, link: usize, end: usize,
    ) -> Option<(Vec<W>, Vec<W>)> {
        if file.beam <= 1 || left.start < LEAD || left.end >= link || left.end > right.start || right.end > end
            || ![left, right].iter().all(|v| plausible(*v, file.vf_slice(v.start, v.end)))
        {
            return None;
        }
        let mut audio = alloc::vec![0.0; LEAD * FR as usize];
        audio.extend_from_slice(file.audio_slice(left.start, left.end));
        audio.resize(audio.len() + SEPARATOR * FR as usize, 0.0);
        audio.extend_from_slice(file.audio_slice(right.start, right.end));
        audio.resize(audio.len() + TRAIL * FR as usize, 0.0);
        let (enc, frames) = file.m.asr.encode_audio(&audio, self.lang)?;
        let (a, b) = split_windows(&enc, frames, left, right)?;
        // Both searches start from an empty predictor. No hypothesis,
        // word or score can continue from one name into the next.
        // A Russian word can change the spelling of an English neighbour.
        // Never take a single surviving word from shared context.
        let first = self.read_name(file, left, link, a, true)?;
        let second = self.read_name(file, right, end, b, true)?;
        Some((first, second))
    }

    fn local_name(
        &self, file: &Transcription<'_>, gap: Island, origin: usize, right: usize, continuous: bool,
    ) -> Option<Vec<W>> {
        if !plausible(gap, file.vf_slice(gap.start, gap.end)) {
            return None;
        }
        let margin = if continuous { 0 } else { 2 };
        let from = gap.start.saturating_sub(margin).max(origin);
        let to = (gap.end + margin).min(right);
        // Only keep 80 ms of real margins when there is a pause. Silence provides the same
        // onset context as the short-turn retry without pulling another
        // word into the window. It does not change the source timeline.
        let start = gap.start.saturating_sub(5);
        let mut audio = alloc::vec![0.0; (from - start) * FR as usize];
        audio.extend_from_slice(file.audio_slice(from, to));
        audio.resize(audio.len() + 20 * FR as usize, 0.0);
        let asr = &file.m.asr;
        let (enc, frames) = asr.encode_audio(&audio, self.lang)?;
        let window = Window { encoded: &enc, frames, origin: start, max_lag: 7 };
        self.read_name(file, gap, right, window, continuous)
    }

    fn read_name(
        &self, file: &Transcription<'_>, gap: Island, right: usize, window: Window<'_>, continuous: bool,
    ) -> Option<Vec<W>> {
        let asr = &file.m.asr;
        let Window { encoded, frames, origin, max_lag } = window;
        let mode = if continuous { SearchMode::IsolatedName } else { SearchMode::File };
        let decode = |beam| asr.search(encoded, frames, self.lang, beam, mode, None);
        let origin = origin as f64 * 0.04;
        // The continuous case has no silence anchor. Always require agreement,
        // and skip the beam entirely if the cheap search found no single word.
        let greedy = words(&asr.pieces, &decode(1), origin);
        if continuous && (file.beam <= 1 || !covers_end(&greedy, gap.end)) {
            return None;
        }
        let tokens = decode(file.beam);
        let mut term = words(&asr.pieces, &tokens, origin);
        if (continuous && !covers_end(&term, gap.end))
            || !(1..=2).contains(&term.len()) || frame(term[0].t) < gap.start
            || frame(term.last()?.tw) > gap.end + max_lag || frame(term.last()?.tw) >= right
        {
            return None;
        }
        let score = super::lexical_score(&asr.pieces, &tokens)?;
        let anchored = !continuous && term.iter().all(|w| {
            let word = norm(&w.w);
            self.anchors.iter().any(|(t, hint)| *t + 5 >= gap.start && *t <= gap.end && *hint == word)
        });
        if !approved(&term, &greedy, anchored, score) {
            return None;
        }
        unstop(term.last_mut()?);
        Some(term)
    }

    // Report whether a local read was already attempted. A rejected
    // fragment must not trigger another pass over the same signal.
    pub(super) fn restore_gaps(
        &self, file: &Transcription<'_>, ws: &mut Vec<W>, a: usize, b: usize,
        encoded: Option<(&[f32], usize)>,
    ) -> bool {
        let Some(last) = ws.last() else { return false };
        // Choose a connector with missing speech, even after an earlier,
        // complete name. Never infer a connector from the silence itself.
        let Some(link) = ws.iter().enumerate().find_map(|(i, w)| {
            (conjunction(w) && may_precede(ws, i, a)).then_some(i)
        }).or_else(|| ws.iter().rposition(conjunction)) else { return false };
        let at = frame(ws[link].t);
        let prev = link.checked_sub(1).map(|p| &ws[p]);
        let lat = |w: &W| latin(&norm(&w.w));
        let left_anchor = ws[..link].iter().any(lat);
        let right_anchor = ws[link + 1..].iter().any(lat);
        let missing_left = may_precede(ws, link, a);
        let missing_right = russian(&last.w) && b >= frame(last.tw) + 8;
        if !(missing_left && (right_anchor || missing_right) || missing_right && left_anchor) {
            return false;
        }
        let runs = islands(file.audio_slice(a, b), a);
        let left = if missing_left {
            match prev {
                Some(w) => before(&runs, frame(w.tw), at),
                None => leading(&runs, a, at),
            }
        } else {
            None
        };
        let right = if missing_right { after(&runs, frame(last.tw)) } else { None };
        let (left, right, continuous) = if (left.is_none() && !left_anchor) || (right.is_none() && !right_anchor) {
            let Some((enc, frames)) = encoded else { return false };
            let Some(end) = runs.last().map(|r| r.end) else { return false };
            let start = prev.filter(|_| missing_left).map(|p| frame(p.tw));
            let tail = frame(last.tw);
            if at > b || (!right_anchor && (end < tail + 4 || end > tail + 42)) {
                return false;
            }
            if let Some(t) = start {
                if t < a + 5 || at > t + 55 { return false; }
            } else if !left_anchor || right_anchor || !missing_right {
                return false;
            }
            // Do not score the synthetic silence appended by compress().
            let Some(width) = enc.len().checked_div(frames) else { return false };
            let n = frames.min(b - a);
            let Some(scores) = file.m.asr.script_margins(&enc[..n * width], n, file.lang) else { return false };
            let Some(pair) = boundary::split(
                &scores, file.audio_slice(a, b), a, start.map(|t| (t, at)), (!right_anchor).then_some((tail, end)),
            ) else { return false };
            (pair.0, pair.1, true)
        } else {
            (left, right, false)
        };
        let pair = left.zip(right).filter(|_| continuous)
            .and_then(|(l, r)| self.paired_names(file, l, r, at, b))
            .filter(|(l, r)| valid_pair(ws, prev, last, l, r));
        if let Some((l, r)) = pair {
            insert(ws, link, Some(l), Some(r));
            return true;
        }
        let (first, second) = (
            left.and_then(|gap| self.local_name(file, gap, a, at, continuous)),
            right.and_then(|gap| self.local_name(file, gap, a, b, continuous)),
        );
        let first = first.filter(|term| !continuous || prev.is_some_and(|p| term[0].t > p.tw));
        let second = second.filter(|term| !continuous || term[0].t > last.tw);
        insert(ws, link, first, second);
        left.is_some() || right.is_some()
    }
}

// Check both names before either can be inserted. If one conflicts with
// the original transcript, retry on the two original timelines.
fn valid_pair(ws: &[W], prev: Option<&W>, last: &W, left: &[W], right: &[W]) -> bool {
    let (Some(prev), [l], [r]) = (prev, left, right) else { return false };
    if l.t <= prev.tw || r.t <= last.tw {
        return false;
    }
    disjoint(left, right) && disjoint(left, ws) && disjoint(right, ws)
}

fn disjoint(left: &[W], right: &[W]) -> bool {
    left.iter().all(|l| {
        let key = norm(&l.w);
        right.iter().all(|r| norm(&r.w) != key)
    })
}

// Insert right-to-left to keep the original connector index valid.
// A failed or duplicate name does not invalidate the other recording.
fn insert(ws: &mut Vec<W>, link: usize, first: Option<Vec<W>>, second: Option<Vec<W>>) {
    let unique = |term: &Vec<W>| !term.is_empty() && disjoint(term, ws);
    let head = first.filter(unique);
    let tail = second.filter(unique);
    if head.as_ref().zip(tail.as_ref()).is_some_and(|(x, y)| !disjoint(x, y)) {
        return;
    }
    if let Some(tail) = tail {
        if let Some(w) = ws.last_mut() {
            unstop(w);
        }
        ws.extend(tail);
    }
    if let Some(head) = head {
        if link != 0 {
            unstop(&mut ws[link - 1]);
        }
        ws[link].w = ws[link].w.to_lowercase();
        ws.splice(link..link, head);
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use alloc::vec;

    fn span(start: usize, end: usize) -> Island {
        Island { start, end }
    }

    #[test]
    fn shared_context_requires_two_distinct_new_words_in_order() {
        let word = |s: &str, t: f64| W { w: s.into(), t, tw: t, ..Default::default() };
        let ws = [word("Покажи", 1.0), word("и", 2.0), word("Mail", 2.5)];
        let valid = |l: &[W], r: &[W]| valid_pair(&ws, ws.first(), &ws[2], l, r);
        let a = [word("Blue", 1.5)];
        let b = [word("Red", 3.0)];
        assert!(valid(&a, &b));
        assert!(!valid(&[], &b));
        assert!(!valid(&a, &[]));
        assert!(!valid(&a, &[word("blue", 3.0)]));
        assert!(!valid(&a, &[word("MAIL", 3.0)]));
        assert!(!valid(&[word("Blue", 1.0)], &b));
        assert!(!valid(&a, &[word("Red", 2.5)]));
        assert!(!valid_pair(&ws, None, &ws[2], &a, &b));
    }

    #[test]
    fn separated_searches_recover_original_frame_offsets() {
        let left = span(61, 73);
        let right = span(117, 130);
        let cut = LEAD + 12 + SEPARATOR;
        let frames = cut + 13 + TRAIL - 1;
        let enc: Vec<_> = (0..frames * 3).map(|i| i as f32).collect();
        let (a, b) = split_windows(&enc, frames, left, right).unwrap();
        assert_eq!(a.encoded, &enc[..cut * 3]);
        assert_eq!(b.encoded, &enc[cut * 3..]);
        assert_eq!(a.frames + b.frames, frames);
        assert_eq!(a.origin + LEAD, left.start);
        assert_eq!(b.origin, right.start);
        assert!(left.end + a.max_lag < a.origin + a.frames);
        assert!(right.end + b.max_lag < b.origin + b.frames);
    }

    #[test]
    fn no_partial_frames_or_overlapping_audio() {
        let data = [0.0; 128];
        let split = |a, b| split_windows(&data, 64, a, b);
        let left = span(5, 16);
        let right = span(30, 47);
        assert!(split_windows(&data, 0, left, right).is_none());
        assert!(split_windows(&data[..127], 64, left, right).is_none());
        assert!(split_windows(&data, 32, left, right).is_none());
        assert!(split(span(1, 16), right).is_none());
        assert!(split(span(20, 16), right).is_none());
        assert!(split(span(9, 9), right).is_none());
        assert!(split(left, span(14, 28)).is_none());
        assert!(split(left, span(30, 30)).is_none());
    }

    #[test]
    fn spoken_suffix_cannot_be_ignored_by_either_decoder() {
        let term = [W { w: "Sound.".into(), tw: 0.8, ..Default::default() }];
        assert!(covers_end(&term, 20));
        assert!(covers_end(&term, 21));
        assert!(!covers_end(&term, 22));
        assert!(!covers_end(&[], 20));
    }

    #[test]
    fn valleys_follow_the_audio_and_keep_the_original_timeline() {
        let mut audio = vec![0.00001; 90 * STEP];
        for (start, end) in [(0, 20), (26, 40), (56, 88)] {
            audio[start * STEP..end * STEP].fill(0.5);
        }
        let expected = [span(7, 17), span(21, 29)];
        assert_eq!(islands(&audio, 7), expected);
        for x in &mut audio {
            *x *= 0.02;
        }
        assert_eq!(islands(&audio, 7), expected);
        audio.fill(0.0);
        audio[30 * STEP] = 1.0;
        assert!(islands(&audio, 0).is_empty());
        assert!(islands(&[], 3).is_empty());
    }

    #[test]
    fn requires_a_separate_spoken_interval_not_just_missing_time() {
        let speech = [span(2, 20), span(25, 45), span(50, 67)];
        assert_eq!(before(&speech, 23, 55), Some(speech[1]));
        assert_eq!(after(&speech, 49), Some(speech[2]));
        assert!(before(&speech, 45, 55).is_none());
        assert!(before(&speech, 10, 55).is_none());
        assert!(before(&speech, 23, 80).is_none());
        assert!(before(&[speech[0], speech[2]], 23, 55).is_none());
        assert!(after(&speech, 68).is_none());
        assert!(after(&speech[..1], 23).is_none());
        assert!(after(&[], 0).is_none());
        assert!(plausible(speech[1], &[true; 20]));
        assert!(!plausible(speech[1], &[false; 20]));
        assert!(!plausible(span(1, 6), &[true; 5]));
        assert!(!plausible(span(0, 60), &[true; 60]));
    }

    #[test]
    fn leading_speech_cannot_cross_the_previous_sentence() {
        let runs = [span(60, 82), span(88, 98)];
        assert_eq!(leading(&runs, 56, 95), Some(runs[0]));
        assert!(leading(&runs, 0, 95).is_none());
        assert!(leading(&runs, 70, 95).is_none());
        assert!(leading(&runs, 56, 87).is_none());
        assert!(leading(&runs, 56, 113).is_none());
    }

    #[test]
    fn a_guess_alone_cannot_expand_a_short_sound() {
        let name = [W { w: "Blue".into(), ..Default::default() }];
        let two = [name[0].clone(), W { w: "note".into(), ..Default::default() }];
        assert!(approved(&name, &name, false, -0.1));
        assert!(!approved(&name, &name, false, -1.5));
        assert!(!approved(&name, &two, false, -0.1));
        assert!(!approved(&two, &two, false, -0.1));
        assert!(approved(&two, &two, true, -0.1));
    }

    #[test]
    fn insertions_preserve_the_link_and_never_repeat_the_other_name() {
        let word = |s: &str| W { w: s.into(), ..Default::default() };
        let mut ws = vec![word("Покажи."), word("И"), word("сравни.")];
        insert(&mut ws, 1, Some(vec![word("Left")]), Some(vec![word("Right")]));
        let view: Vec<_> = ws.iter().map(|w| w.w.as_str()).collect();
        assert_eq!(view, ["Покажи", "Left", "и", "сравни", "Right"]);
        insert(&mut ws, 2, Some(vec![word("right")]), None);
        insert(&mut ws, 2, None, Some(vec![word("LEFT")]));
        assert_eq!(ws.len(), 5);
        let mut leading = vec![word("И"), word("Blue")];
        insert(&mut leading, 0, Some(vec![word("Light")]), None);
        assert_eq!(leading[0].w, "Light");
        assert_eq!(leading[1].w, "и");
    }

    #[test]
    fn reject_numbers_punctuation_fragments_and_cross_script_words() {
        for s in ["1", "3D", "9:45", "встреча", "Mаil", "I'll", "Home...", "Food?", "A", ""] {
            assert!(!name_word(&W { w: s.into(), ..Default::default() }));
        }
        assert!(name_word(&W { w: "Mail.".into(), ..Default::default() }));
        assert!(!name_word(&W { w: "Mail".into(), join: true, ..Default::default() }));
    }
}
