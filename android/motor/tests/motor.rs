use walkie_motor::limpia::*;

struct Dado(u64);
impl Dado { fn tira(&mut self) -> u64 { self.0 ^= self.0 << 13; self.0 ^= self.0 >> 7; self.0 ^= self.0 << 17; self.0 >> 16 } fn f(&mut self) -> f32 { (self.tira() % 20_001) as f32 / 10_000.0 - 1.0 } }

/// Algo con la forma de una voz: sílabas de tono y soplo que cambian, con silencios.
fn voz(semilla: u64, segundos: usize) -> Vec<i16> {
    let mut d = Dado(semilla * 7919 + 1); let (mut out, mut fase) = (vec![], 0.0f32);
    while out.len() < segundos * 16_000 {
        let (largo, tono, fuerte) = (1600 + d.tira() as usize % 3200, 110.0 + (d.tira() % 140) as f32, if d.tira() % 4 == 0 { 0.0 } else { 3000.0 + (d.tira() % 5000) as f32 });
        let f: Vec<f32> = (0..14).map(|_| d.f()).collect(); let mut soplo = 0.0;
        for i in 0..largo { fase += tono / 16_000.0; soplo = soplo * 0.7 + d.f() * 0.3;
            let s: f32 = f.iter().enumerate().map(|(k, a)| a * (std::f32::consts::TAU * fase * (k + 1) as f32).sin()).sum::<f32>() * 0.3 + soplo;
            out.push((s * fuerte * (std::f32::consts::PI * i as f32 / largo as f32).sin()).clamp(-30_000.0, 30_000.0) as i16) }
    }
    out.truncate(segundos * 16_000); out
}
fn db(v: &[i16]) -> f64 { 10.0 * (v.iter().map(|x| (*x as f64).powi(2)).sum::<f64>() / v.len() as f64 / 32768f64.powi(2) + 1e-12).log10() }
fn tarde(x: &[i16], ms: usize) -> Vec<i16> { (0..x.len()).map(|i| if i < ms * 16 { 0 } else { x[i - ms * 16] / 3 }).collect() }

/// La llamada: lo de lejos llega en golpes de 100 ms; `antes` es lo que ya sonó cuando el micrófono empezó y no se tiró.
fn llama(l: &mut Limpia, lejos: &[i16], mic: &[i16], mudo: impl Fn(usize) -> bool) -> Vec<i16> {
    let mut out = vec![];
    for (i, m) in mic.chunks_exact(320).enumerate() {
        if i % 5 == 0 { l.altavoz(&lejos[i * 320..(i * 320 + 1600).min(lejos.len())], 16_000, 1); }
        let mut m = m.to_vec();
        if !mudo(i) { l.microfono(&mut m) }
        out.extend(m);
    }
    out
}
const FIN: usize = 16_000 * 8;

#[test] fn quita_el_eco() {
    let x = voz(1, 14);
    for ms in [30, 150, 300] { let e = tarde(&x, ms); let s = llama(&mut Limpia::new(), &x, &e, |_| false); assert!(db(&e[FIN..]) - db(&s[FIN..]) > 25.0, "{ms} ms: {} -> {}", db(&e[FIN..]), db(&s[FIN..])); }
}
#[test] fn se_recupera_si_el_microfono_pierde_un_trozo() {
    let x = voz(2, 16); let e = tarde(&x, 60);
    // Medio segundo de micrófono perdido: lo que esperaba ya sonó.
    let s = llama(&mut Limpia::new(), &x, &e, |i| (100..125).contains(&i));
    assert!(db(&e[FIN..]) - db(&s[FIN..]) > 25.0, "{} -> {}", db(&e[FIN..]), db(&s[FIN..]));
    let mut l = Limpia::new(); l.altavoz(&voz(3, 1), 16_000, 1); // y si ya sonaba algo al empezar
    let s = llama(&mut l, &x, &e, |_| false);
    assert!(db(&e[FIN..]) - db(&s[FIN..]) > 25.0, "{} -> {}", db(&e[FIN..]), db(&s[FIN..]));
}
#[test] fn la_voz_de_cerca_llega_y_la_baja_se_sube() {
    let x = voz(4, 14); let nada = vec![0; x.len()];
    let normal = llama(&mut Limpia::new(), &nada, &x, |_| false);
    assert!((db(&normal[FIN..]) - db(&x[FIN..])).abs() < 12.0, "{} -> {}", db(&x[FIN..]), db(&normal[FIN..]));
    let bajo: Vec<i16> = x.iter().map(|v| v / 12).collect(); let s = llama(&mut Limpia::new(), &nada, &bajo, |_| false);
    assert!(db(&s[FIN..]) > db(&bajo[FIN..]) + 5.0, "{} -> {}", db(&bajo[FIN..]), db(&s[FIN..]));
}
#[test] fn el_silencio_sigue_en_silencio() {
    let mut m = vec![0i16; 32_000]; Limpia::new().microfono(&mut m); assert!(m.iter().all(|v| v.abs() < 4));
}
#[test] fn medidas_raras_y_ruido_no_rompen_nada() {
    let mut l = Limpia::new(); let mut d = Dado(9);
    for (r, c) in [(0, 1), (7_999, 1), (96_000, 1), (u32::MAX, 2), (16_000, 0), (16_000, 3), (11_025, 1)] { assert!(!l.altavoz(&[1, 2, 3], r, c), "{r} {c}"); }
    l.microfono(&mut []); let mut corto = [7i16; 159]; l.microfono(&mut corto); assert_eq!([7i16; 159], corto);
    for _ in 0..3000 {
        let r = [8_000, 16_000, 24_000, 44_100, 48_000][d.tira() as usize % 5]; let n = d.tira() as usize % 5000;
        let v: Vec<i16> = (0..n).map(|_| d.tira() as i16).collect(); l.altavoz(&v, r, 1 + d.tira() as usize % 2);
        let mut m: Vec<i16> = (0..d.tira() as usize % 700).map(|_| if d.tira() % 3 == 0 { i16::MIN } else { d.tira() as i16 }).collect(); l.microfono(&mut m);
        if d.tira() % 50 == 0 { l.olvida() }
    }
}
