//! Motor de voz de Walkie-Talkie. Kotlin abre el micrófono y el altavoz, y habla con el otro teléfono; aquí solo se limpia la
//! voz: fuera el eco, menos ruido y un volumen parejo. No guarda nada ni abre conexiones.
//!
//! El procesado es Sonora (BSD-3), el de WebRTC escrito en Rust. Aquí está lo que hace falta alrededor: [`Limpia`] le da a
//! Sonora lo que suena **al ritmo del micrófono**. En la llamada la voz llega en golpes de 100 ms y a veces falta alguno; así
//! las dos cuentas van siempre a la par.

pub mod limpia;
mod puente;
