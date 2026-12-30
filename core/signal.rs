#![no_std]

use core::{mem::size_of, slice};

const MAX_SAMPLES: usize = 301 * 16_000;
const MIN_PEAK: u16 = 8;
const TARGET_PEAK: u16 = 2_500;

fn fits(pcm: *const i16, count: usize) -> bool {
    !pcm.is_null()
        && pcm.is_aligned()
        && count != 0
        && count <= MAX_SAMPLES
        && pcm.addr().checked_add(count * size_of::<i16>()).is_some()
}

/// Return one quiet-speech gain for the whole recording.
///
/// # Safety
/// Null, empty, misaligned, wrapping and oversized ranges are never read.
/// Otherwise the caller must supply `count` initialized samples in one
/// allocation and keep them readable and unmodified until this call returns.
#[unsafe(no_mangle)]
pub unsafe extern "C" fn syllaba_pcm16_gain(pcm: *const i16, count: usize) -> f32 {
    if !fits(pcm, count) {
        return 1.0;
    }

    // SAFETY: fits checks alignment and bounds, including address wrap.
    // The sample cap fits in isize bytes on both 32- and 64-bit targets.
    // The caller guarantees the allocation and its lifetime.
    let samples = unsafe { slice::from_raw_parts(pcm, count) };
    let mut peak = 0;
    for &sample in samples {
        peak = peak.max(sample.unsigned_abs()); // Includes the magnitude of -32768.
        if peak >= TARGET_PEAK {
            return 1.0;
        }
    }
    if peak < MIN_PEAK {
        return 1.0;
    }

    let gain = f32::from(TARGET_PEAK) / f32::from(peak);
    if gain > 16.0 { 16.0 } else { gain }
}

#[cfg(test)]
mod tests {
    use super::*;
    use core::ptr;

    fn bits(samples: &[i16]) -> u32 {
        // SAFETY: the slice supplies the entire immutable recording.
        unsafe { syllaba_pcm16_gain(samples.as_ptr(), samples.len()) }.to_bits()
    }

    #[test]
    fn rejected_ranges_need_no_readable_memory() {
        let aligned = ptr::without_provenance::<i16>(2);
        assert!(fits(aligned, 4_816_000));
        for (pcm, count) in [
            (ptr::null(), 1),
            (aligned, 0),
            (aligned, 4_816_001),
            (aligned, usize::MAX),
            (ptr::without_provenance(1), 1),
            (ptr::without_provenance(usize::MAX - 1), 1),
        ] {
            assert!(!fits(pcm, count));
            // SAFETY: each input is explicitly rejected before constructing a slice.
            let gain = unsafe { syllaba_pcm16_gain(pcm, count) };
            assert_eq!(gain.to_bits(), 1.0_f32.to_bits());
        }
    }

    #[test]
    fn thresholds_and_full_scale_are_symmetric() {
        for peak in [0, 7, 2500, i16::MAX] {
            assert_eq!(bits(&[peak]), 1.0_f32.to_bits());
            assert_eq!(bits(&[-peak]), 1.0_f32.to_bits());
        }
        assert_eq!(bits(&[8, i16::MIN]), 1.0_f32.to_bits());
        assert_eq!(bits(&[-8]), 16.0_f32.to_bits());
        assert_eq!(bits(&[156]), 16.0_f32.to_bits());
    }

    #[test]
    fn peak_and_single_precision_rounding() {
        assert_eq!(bits(&[157]), 0x417e_c6ee);
        assert_eq!(bits(&[-12, 513, -600, 42]), 0x4085_5555);
        assert_eq!(bits(&[8, -9, 2499]), 0x3f80_0d1d);
        let mut pcm = [0; 16_001];
        pcm[16_000] = -625;
        assert_eq!(bits(&pcm), 4.0_f32.to_bits());
    }
}
