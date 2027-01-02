//! A short change of script can survive even when there is no separate VAD island.
//! Align it to a local dip in power near the delayed transducer emission.
use super::{Island, STEP};
use alloc::vec::Vec;

struct Evidence<'a> {
    scores: &'a [f32],
    power: Vec<f32>,
    peak: f32,
}

impl Evidence<'_> {
    fn mean(&self, a: usize, b: usize) -> Option<f32> {
        let v = self.scores.get(a..b)?;
        (!v.is_empty()).then(|| v.iter().sum::<f32>() / v.len() as f32)
    }

    // One score per 40 ms, power every 10 ms. Look for an acoustic
    // transition near a word boundary, not a particular spelling.
    fn cut(&self, emitted: usize, onset: bool) -> Option<usize> {
        let lag = if onset { 4 } else { 10 };
        let center = emitted.saturating_sub(lag);
        let mut best = None;
        let mut high = f32::NEG_INFINITY;
        for i in center.saturating_sub(5).max(4)..=(center + 6).min(emitted + 1) {
            let Some(local) = self.power.get(i * 4 - 2..i * 4 + 2) else {
                continue;
            };
            let Some(after) = self.mean(i, i + 4) else {
                continue;
            };
            let change = after - self.mean(i - 4, i)?;
            let strength = if onset { change } else { -change };
            let valley = local.iter().sum::<f32>() / (4.0 * self.peak);
            if valley > 0.008 && strength < 3.0 {
                continue;
            }
            let quiet = 1.0 / (1.0 + 1000.0 * valley);
            let score = strength + 4.0 * quiet - 0.45 * i.abs_diff(center) as f32;
            if score > high {
                high = score;
                best = Some(i);
            }
        }
        best
    }

    fn span(&self, start: usize, end: usize, base: usize) -> Option<Island> {
        if !(7..=40).contains(&end.checked_sub(start)?) || self.mean(start, end)? < -3.0 {
            return None;
        }
        Some(Island {
            start: base + start,
            end: base + end,
        })
    }
}

pub(super) fn split(
    scores: &[f32],
    pcm: &[f32],
    base: usize,
    head: Option<(usize, usize)>,
    tail: Option<(usize, usize)>,
) -> Option<(Option<Island>, Option<Island>)> {
    let power: Vec<f32> = pcm
        .chunks_exact(STEP)
        .map(|part| part.iter().map(|x| x * x).sum::<f32>())
        .collect();
    let peak = power.iter().copied().fold(0.0, f32::max);
    if peak < 0.0000005 * STEP as f32 {
        return None;
    }
    let evidence = Evidence {
        scores,
        power,
        peak,
    };
    let first = if let Some((previous, link)) = head {
        let start = evidence.cut(previous.checked_sub(base)?, true)?;
        let end = evidence.cut(link.checked_sub(base)?, false)?;
        let span = evidence.span(start, end, base)?;
        if evidence.mean(start - 4, start)? + 1.5 > evidence.mean(start, end)? {
            return None;
        }
        Some(span)
    } else {
        None
    };
    let second = if let Some((last, stop)) = tail {
        let next = evidence.cut(last.checked_sub(base)?, true)?;
        let end = stop.checked_sub(base)?;
        let span = evidence.span(next, end, base)?;
        if let Some(left) = first {
            if span.start < left.end + 2 {
                return None;
            }
        } else if evidence.mean(next - 4, next)? + 1.5 > evidence.mean(next, end)? {
            return None;
        }
        Some(span)
    } else {
        None
    };
    Some((first, second))
}

#[cfg(test)]
mod tests {
    use super::*;
    use alloc::vec;

    #[test]
    fn continuous_speech_needs_a_change_of_script() {
        let signal = vec![0.3; 60 * 4 * STEP];
        let mut scores = [-7.0; 60];
        scores[12..26].fill(0.0);
        scores[36..53].fill(0.0);
        let expected = (
            Some(Island { start: 17, end: 31 }),
            Some(Island { start: 41, end: 58 }),
        );
        assert_eq!(
            split(&scores, &signal, 5, Some((21, 41)), Some((45, 58))),
            Some(expected)
        );
        assert_eq!(
            split(&scores, &signal, 5, Some((21, 41)), None),
            Some((expected.0, None))
        );
        assert_eq!(
            split(&scores, &signal, 5, None, Some((45, 58))),
            Some((None, expected.1))
        );
        for value in [-7.0, 0.0] {
            scores.fill(value);
            assert!(split(&scores, &signal, 5, Some((21, 41)), None).is_none());
        }
    }

    #[test]
    fn quiet_or_incomplete_context_does_not_create_names() {
        let mut signal = vec![0.0; 60 * 4 * STEP];
        let mut scores = [-7.0; 60];
        scores[12..26].fill(0.0);
        assert!(split(&scores, &signal, 0, Some((16, 36)), None).is_none());
        signal.fill(0.3);
        assert!(split(&scores, &signal, 0, Some((16, 36)), Some((40, 53))).is_none());
        assert!(split(&scores[..17], &signal, 0, Some((16, 36)), None).is_none());
        assert!(split(&scores, &signal, 20, Some((16, 36)), None).is_none());
        assert!(split(&scores, &signal, 0, Some((16, 18)), None).is_none());
        assert!(split(&scores, &signal, 0, Some((16, 36)), Some((18, 30))).is_none());
    }
}
