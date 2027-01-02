//! Some short commands end in untranscribed speech. Use the end of the
//! last Russian word as a time anchor, never as a text prompt.
use super::{English, Transcription, W, agrees, frame, latin, norm, russian, unstop};
use alloc::vec::Vec;

impl English {
    pub(super) fn suffix(&self, file: &Transcription<'_>, ws: &mut Vec<W>, b: usize) {
        let Some(last) = ws.last() else { return };
        let t = frame(last.tw);
        if t < 8 || t + 6 >= b || !russian(&last.w) {
            return;
        }
        let vad = file.vf_slice(t, b);
        let Some(n) = vad.iter().rposition(|v| *v).map(|p| p + 1) else {
            return;
        };
        if !(7..=64).contains(&n) || vad.iter().filter(|v| **v).count() < (n / 2).max(6) {
            return;
        }
        let linked = ws
            .iter()
            .any(|w| matches!(norm(&w.w).as_str(), "и" | "или" | "либо" | "затем"));
        if !linked && n < 21 || linked && n > 34 {
            return;
        }
        let end = t + n;
        let Some((mut tail, greedy, score)) = self.read_tail(file, t - 4, b, end) else {
            return;
        };
        if !valid(&tail, &greedy, t, end, b, linked, score) {
            return;
        }
        // In Russian speech the short conjunction и sounds like the
        // English letter E. Both searches must hear it between the names.
        // Without that evidence leave the names adjacent.
        if tail.len() == 3 {
            let at = tail[1].t;
            tail[1] = W {
                w: "и".into(),
                t: at,
                tw: at,
                te: at,
                ts: alloc::vec![(0, at)],
                ..Default::default()
            };
        }
        if tail
            .iter()
            .any(|w| ws.iter().any(|old| norm(&old.w) == norm(&w.w)))
        {
            return;
        }
        if let Some(w) = ws.last_mut() {
            unstop(w);
        }
        ws.append(&mut tail);
    }
}

fn valid(
    ws: &[W],
    greedy: &[W],
    anchor: usize,
    end: usize,
    b: usize,
    linked: bool,
    score: f32,
) -> bool {
    let (Some(first), Some(last)) = (ws.first(), ws.last()) else {
        return false;
    };
    if frame(first.t) < anchor + 2
        || frame(first.t) > anchor + 18
        || frame(last.tw) + 2 < end
        || frame(last.tw) > end + 10
        || frame(last.tw) >= b
    {
        return false;
    }
    let name = |w: &W| {
        let s = w.w.strip_suffix('.').unwrap_or(&w.w);
        latin(s) && s.len() >= 3 && !w.join
    };
    if !name(first) || !name(last) {
        return false;
    }
    match (ws, greedy) {
        ([_], [_]) => {
            linked
                && score >= -0.5
                && agrees(ws, greedy)
                && (end..=end + 8).contains(&frame(last.tw))
        }
        ([a, b], [_, _]) => {
            !linked
                && score >= -0.45
                && agrees(ws, greedy)
                && frame(b.t) >= frame(a.tw) + 10
                && norm(&a.w) != norm(&b.w)
        }
        ([a, j, b], [x, u, y]) => {
            !linked
                && score >= -0.6
                && norm(&j.w) == "e"
                && norm(&u.w) == "e"
                && frame(j.t).abs_diff(frame(u.t)) <= 5
                && frame(j.t) >= frame(a.tw) + 3
                && frame(b.t) >= frame(j.tw) + 3
                && norm(&a.w) != norm(&b.w)
                && same(a, x)
                && same(b, y)
        }
        _ => false,
    }
}
fn same(a: &W, b: &W) -> bool {
    agrees(core::slice::from_ref(a), core::slice::from_ref(b))
}

#[cfg(test)]
mod tests {
    use super::*;
    fn word(s: &str, a: usize, b: usize) -> W {
        W {
            w: s.into(),
            t: a as f64 * 0.04,
            tw: b as f64 * 0.04,
            ..Default::default()
        }
    }

    #[test]
    fn individual_name_needs_a_connector_and_the_spoken_ending() {
        let term = [word("Amber.", 26, 34)];
        assert!(valid(&term, &term, 20, 33, 50, true, -0.25));
        assert!(!valid(&term, &term, 20, 33, 50, false, -0.25));
        assert!(!valid(&term, &term, 20, 35, 50, true, -0.25));
        assert!(!valid(&term, &term, 20, 25, 50, true, -0.25));
        assert!(!valid(&term, &term, 20, 33, 34, true, -0.25));
        assert!(!valid(&term, &term, 25, 33, 50, true, -0.25));
        assert!(!valid(&term, &term, 20, 33, 50, true, f32::NAN));
        assert!(!valid(&term, &[], 20, 33, 50, true, -0.25));
    }

    #[test]
    fn distinct_pair_requires_both_readings_and_a_real_interval() {
        let pair = [word("Rivers", 25, 32), word("Stone", 48, 57)];
        let check = |x: &[W], y: &[W]| valid(x, y, 20, 55, 65, false, -0.25);
        assert!(check(&pair, &pair));
        let near = [word("Rivers", 25, 39), word("Stone", 42, 57)];
        assert!(!check(&near, &near));
        let repeated = [word("Rivers", 25, 32), word("rivers.", 48, 57)];
        assert!(!check(&repeated, &repeated));
        let mut trio = [
            word("Rivers", 25, 32),
            word("E.", 39, 39),
            word("Stone", 48, 57),
        ];
        assert!(check(&trio, &trio));
        assert!(!check(&trio, &pair));
        let mut other = trio.clone();
        other[1] = word("E", 32, 32);
        assert!(!check(&trio, &other));
        trio[1] = word("And", 39, 39);
        assert!(!check(&trio, &trio));
    }
}
