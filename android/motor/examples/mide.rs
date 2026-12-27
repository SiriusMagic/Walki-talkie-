//! Cuánto eco y ruido quita y cuánto tarda, con voces de verdad. Recibe dos archivos de voz en bruto (16 bits, 16 kHz, un canal):
//! `cargo run --release --example mide -- lejos.raw cerca.raw`. El cuarto, el altavoz y los golpes de red son simulados.
use std::time::Instant;
use walkie_motor::limpia::*;

struct Dado(u64);
impl Dado { fn n(&mut self) -> f32 { (0..6).map(|_| { self.0 ^= self.0 << 13; self.0 ^= self.0 >> 7; self.0 ^= self.0 << 17; (self.0 >> 40) as f32 / (1u64 << 24) as f32 - 0.5 }).sum::<f32>() } }
fn lee(p: &str) -> Vec<f32> { std::fs::read(p).unwrap().chunks_exact(2).map(|b| i16::from_le_bytes([b[0], b[1]]) as f32).collect() }
fn db(v: &[f32]) -> f32 { 10.0 * (v.iter().map(|x| x * x).sum::<f32>() / v.len().max(1) as f32 / 32768f32.powi(2) + 1e-12).log10() }

/// Lo que el micrófono oye del altavoz: retraso, algo de distorsión y un cuarto pequeño.
fn eco(x: &[f32], retraso: usize, fuerza: f32) -> Vec<f32> {
    let mut d = Dado(77); let sala: Vec<f32> = (0..1600).map(|i| d.n() * (-(i as f32) / 260.0).exp() * if i == 0 { 3.0 } else { 0.5 }).collect();
    let y: Vec<f32> = x.iter().map(|v| { let u = v / 32768.0 * 2.0; u.tanh() * 16384.0 }).collect();
    (0..x.len()).map(|n| { if n < retraso { return 0.0 } let k = n - retraso; fuerza * sala.iter().enumerate().take(k + 1).map(|(i, h)| h * y[k - i]).sum::<f32>() }).collect()
}
/// Una llamada: la voz de lejos llega en golpes de 100 ms, a 48 kHz y dos canales como la da el Opus de Android.
fn llama(lejos: &[f32], mic: &[f32]) -> Vec<f32> {
    let mut l = Limpia::new(); let mut out = vec![];
    for (i, m) in mic.chunks_exact(BLOQUE * 2).enumerate() {
        if i % 5 == 0 { let de = i * BLOQUE * 2; let b: Vec<i16> = lejos[de.min(lejos.len())..(de + 1600).min(lejos.len())].iter().flat_map(|v| [*v as i16; 6]).collect(); l.altavoz(&b, 48_000, 2); }
        let mut f: Vec<i16> = m.iter().map(|v| v.clamp(-32768.0, 32767.0) as i16).collect(); l.microfono(&mut f); out.extend(f.iter().map(|v| *v as f32));
    }
    out
}
fn main() {
    let a: Vec<String> = std::env::args().skip(1).collect(); let (lejos, cerca) = (lee(&a[0]), lee(&a[1])); let n = lejos.len().min(cerca.len()) / 1600 * 1600; let (lejos, cerca) = (&lejos[..n], &cerca[..n]);
    let desde = 16_000 * 4;
    for ms in [40, 120, 250, 400] { for f in [0.15f32, 0.5] {
        let e = eco(lejos, ms * 16, f); let s = llama(lejos, &e);
        println!("eco a {ms} ms, fuerza {f}: oye {:.0} dB, manda {:.0} dB (primer segundo {:.0} -> {:.0}, resto quita {:.0} dB)", db(&e), db(&s), db(&e[..16000]), db(&s[..16000]), db(&e[desde..]) - db(&s[desde..]));
    } }
    // Solo la voz de cerca, a tres volúmenes: ¿llega entera y pareja?
    for g in [0.1f32, 0.4, 1.0] { let v: Vec<f32> = cerca.iter().map(|x| x * g).collect(); let s = llama(&vec![0.0; n], &v); println!("voz de cerca a {:.0} dB -> {:.0} dB", db(&v[desde..]), db(&s[desde..])); }
    // Ruido constante solo, y con voz.
    let mut d = Dado(5); let mut p = 0.0; let ruido: Vec<f32> = (0..n).map(|_| { p = p * 0.9 + d.n() * 90.0; p }).collect();
    let s = llama(&vec![0.0; n], &ruido); println!("ruido solo {:.0} dB -> {:.0} dB", db(&ruido[desde..]), db(&s[desde..]));
    // Los dos a la vez.
    let e = eco(lejos, 120 * 16, 0.15); let mix: Vec<f32> = e.iter().zip(cerca).map(|(a, b)| a + b).collect(); let s = llama(lejos, &mix);
    let v = llama(&vec![0.0; n], cerca);
    let corr = |a: &[f32], b: &[f32]| { let k = |x: &[f32]| x.chunks(320).map(|c| c.iter().map(|v| v * v).sum::<f32>().sqrt()).collect::<Vec<_>>(); let (a, b) = (k(a), k(b)); let m = |x: &[f32]| x.iter().sum::<f32>() / x.len() as f32; let (p, q) = (m(&a), m(&b)); a.iter().zip(&b).map(|(x, y)| (x - p) * (y - q)).sum::<f32>() / (a.iter().map(|x| (x - p).powi(2)).sum::<f32>() * b.iter().map(|x| (x - q).powi(2)).sum::<f32>()).sqrt() };
    println!("los dos a la vez: parecido con la voz sola {:.2} (sin limpiar {:.2})", corr(&s[desde..], &v[desde..]), corr(&mix[desde..], &v[desde..]));
    let t = Instant::now(); llama(lejos, &mix); println!("tarda {:.1} us por cada 10 ms ({} s de llamada)", t.elapsed().as_micros() as f64 / (n / 160) as f64, n / 16000);
}
