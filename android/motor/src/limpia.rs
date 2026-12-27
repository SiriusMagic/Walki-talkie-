use std::collections::VecDeque;

use sonora::config::{AdaptiveDigital, EchoCanceller, GainController2, NoiseSuppression, NoiseSuppressionLevel};
use sonora::{AudioProcessing, Config, StreamConfig};

/// El micrófono va siempre a 16 kHz, un canal.
pub const RITMO: u32 = 16_000;
/// 10 ms del micrófono: el bloque de Sonora.
pub const BLOQUE: usize = RITMO as usize / 100;
/// Lo más que se guarda de lo que va a sonar. Con más, el micrófono se paró: se tira lo viejo.
const ESPERA_MS: usize = 600;
/// El cancelador solo entiende un eco que llega **después** de saber qué sonó. Si en un segundo entero la espera no bajó de
/// `SOBRA_MS`, el micrófono perdió un trozo y va por detrás de lo que ya sonó: se salta hasta dejar `DEJA_MS`.
const SOBRA_MS: usize = 40;
const DEJA_MS: usize = 20;

pub struct Limpia {
    apm: AudioProcessing,
    /// Lo que va a sonar, en un canal, a la espera de su turno con el micrófono.
    suena: VecDeque<i16>,
    ritmo: u32,
    /// Lo menos que hubo en espera en este segundo, y cuántos bloques van.
    menos: usize,
    van: u32,
    trozo: Vec<i16>,
    sale: Vec<i16>,
}

impl Default for Limpia { fn default() -> Self { Self::new() } }

impl Limpia {
    pub fn new() -> Self {
        let mono = StreamConfig::new(RITMO, 1);
        let apm = AudioProcessing::builder().config(Config {
            echo_canceller: Some(EchoCanceller::default()),
            noise_suppression: Some(NoiseSuppression { level: NoiseSuppressionLevel::High, ..Default::default() }),
            gain_controller2: Some(GainController2 { adaptive_digital: Some(AdaptiveDigital::default()), ..Default::default() }),
            ..Default::default()
        }).capture_config(mono).render_config(mono).build();
        Limpia { apm, suena: VecDeque::new(), ritmo: RITMO, menos: usize::MAX, van: 0, trozo: Vec::new(), sale: Vec::new() }
    }

    /// Lo que va a sonar por el altavoz (canales entrelazados), justo antes de dárselo a Android. `false`: medidas raras, no se usa.
    pub fn altavoz(&mut self, pcm: &[i16], ritmo: u32, canales: usize) -> bool {
        if !(8_000..=48_000).contains(&ritmo) || ritmo % 100 != 0 || !(1..=2).contains(&canales) { return false }
        if ritmo != self.ritmo { self.suena.clear(); self.ritmo = ritmo }
        if canales == 1 { self.suena.extend(pcm) }
        else { self.suena.extend(pcm.chunks_exact(2).map(|p| ((p[0] as i32 + p[1] as i32) / 2) as i16)) }
        let tope = ritmo as usize / 1000 * ESPERA_MS;
        if self.suena.len() > tope { self.suena.drain(..self.suena.len() - tope); }
        true
    }

    /// Limpia en su sitio lo que oyó el micrófono. Solo bloques enteros de 10 ms: lo que sobre queda como estaba.
    pub fn microfono(&mut self, pcm: &mut [i16]) {
        for voz in pcm.chunks_exact_mut(BLOQUE) {
            // Por cada 10 ms de micrófono, los 10 ms que toca oír; si no hay nada en espera, el altavoz está callado.
            let n = self.ritmo as usize / 100;
            self.trozo.clear();
            self.trozo.extend(self.suena.drain(..n.min(self.suena.len())));
            self.trozo.resize(n, 0);
            self.sale.resize(n, 0);
            self.menos = self.menos.min(self.suena.len());
            self.van += 1;
            if self.van == 100 {
                let ms = self.ritmo as usize / 1000;
                if self.menos > SOBRA_MS * ms { self.suena.drain(..self.menos - DEJA_MS * ms); }
                (self.menos, self.van) = (usize::MAX, 0);
            }
            let c = StreamConfig::new(self.ritmo, 1);
            let _ = self.apm.process_render_i16_with_config(&self.trozo, &c, &c, &mut self.sale);
            let mut limpio = [0i16; BLOQUE];
            if self.apm.process_capture_i16(voz, &mut limpio).is_ok() { voz.copy_from_slice(&limpio) }
        }
    }

    /// El micrófono empieza ahora, o vuelve de una pausa: lo que esperaba ya sonó.
    pub fn olvida(&mut self) { self.suena.clear(); (self.menos, self.van) = (usize::MAX, 0) }
}
