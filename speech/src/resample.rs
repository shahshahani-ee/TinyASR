//! Any sample rate to the 16 kHz the recognizer hears, block by block.

pub const RATE: u32 = tinyasr::SAMPLE_RATE;

/// Zero crossings of the sinc on each side.
const CROSSINGS: f64 = 16.0;
/// Passband edge, as a part of the lower of the two Nyquist frequencies.
const ROLLOFF: f64 = 0.94;

fn gcd(a: u32, b: u32) -> u32 {
    if b == 0 { a } else { gcd(b, a % b) }
}

/// A windowed-sinc filter with one set of taps for each position an output sample can have between two input samples.
pub struct Resampler {
    /// Output sample n is at input position n * num / den.
    num: usize,
    den: usize,
    /// `den` rows of `width` taps; empty when the rate is already right.
    taps: Vec<f32>,
    width: usize,
    /// Input not used up yet.
    buf: Vec<f32>,
    /// The next output's position: whole samples into `buf` (where its taps start), and 1/den-ths.
    at: usize,
    phase: usize,
}

impl Resampler {
    pub fn new(from: u32) -> Resampler {
        let from = from.max(1);
        let g = gcd(from, RATE);
        let (num, den) = ((from / g) as usize, (RATE / g) as usize);
        if num == den {
            return Resampler { num, den, taps: Vec::new(), width: 0, buf: Vec::new(), at: 0, phase: 0 };
        }
        let cutoff = ROLLOFF * f64::min(1.0, den as f64 / num as f64);
        let half = (CROSSINGS / cutoff).ceil() as usize;
        let width = 2 * half;
        let mut taps = Vec::with_capacity(den * width);
        for phase in 0..den {
            let row: Vec<f64> = (0..width)
                .map(|k| {
                    let x = k as f64 - (half - 1) as f64 - phase as f64 / den as f64;
                    let window = (std::f64::consts::FRAC_PI_2 * x / half as f64).cos().powi(2);
                    let y = std::f64::consts::PI * x * cutoff;
                    window * if y.abs() < 1e-9 { 1.0 } else { y.sin() / y }
                })
                .collect();
            let sum: f64 = row.iter().sum();
            taps.extend(row.iter().map(|t| (t / sum) as f32));
        }
        // Silence before the start, so that the first output is at the first input.
        Resampler { num, den, taps, width, buf: vec![0.0; half - 1], at: 0, phase: 0 }
    }

    pub fn push(&mut self, input: &[f32]) -> Vec<f32> {
        if self.taps.is_empty() {
            return input.to_vec();
        }
        self.buf.extend_from_slice(input);
        let mut out = Vec::with_capacity(input.len() * self.den / self.num + 1);
        while let Some(x) = self.buf.get(self.at..self.at + self.width) {
            let taps = &self.taps[self.phase * self.width..][..self.width];
            out.push(x.iter().zip(taps).map(|(a, b)| a * b).sum());
            self.phase += self.num;
            self.at += self.phase / self.den;
            self.phase %= self.den;
        }
        let used = self.at.min(self.buf.len());
        self.buf.drain(..used);
        self.at -= used;
        out
    }

    /// The end of the audio, which the filter was still holding back.
    pub fn finish(&mut self) -> Vec<f32> {
        self.push(&vec![0.0; self.width / 2])
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn sine(hz: f64, rate: u32, n: usize) -> Vec<f32> {
        (0..n).map(|i| (std::f64::consts::TAU * hz * i as f64 / rate as f64).sin() as f32).collect()
    }

    fn run(rate: u32, input: &[f32], block: usize) -> Vec<f32> {
        let mut r = Resampler::new(rate);
        let mut out: Vec<f32> = input.chunks(block).flat_map(|b| r.push(b)).collect();
        out.extend(r.finish());
        out
    }

    #[test]
    fn keeps_a_tone_in_place_at_every_common_rate() {
        for rate in [8_000, 11_025, 22_050, 32_000, 44_100, 48_000, 96_000] {
            let out = run(rate, &sine(440.0, rate, rate as usize), 480);
            assert!((out.len() as i64 - 16_000).abs() <= 2, "{rate}: {}", out.len());
            let want = sine(440.0, RATE, out.len());
            let worst = out[200..15_800].iter().zip(&want[200..]).map(|(a, b)| (a - b).abs()).fold(0.0, f32::max);
            assert!(worst < 0.01, "{rate}: off by {worst}");
        }
    }

    #[test]
    fn removes_what_16_khz_cannot_hold() {
        let out = run(48_000, &sine(11_000.0, 48_000, 48_000), 1_000);
        assert!(out[200..15_800].iter().all(|x| x.abs() < 0.01));
    }

    #[test]
    fn block_size_does_not_matter() {
        let x = sine(300.0, 44_100, 10_000);
        assert_eq!(run(44_100, &x, 1), run(44_100, &x, 10_000));
    }

    #[test]
    fn leaves_16_khz_alone() {
        let x = sine(300.0, RATE, 1_000);
        assert_eq!(run(RATE, &x, 77), x);
    }
}
