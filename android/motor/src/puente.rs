//! El puente con Kotlin (`com.zirakusa.walkie.net.Cleaner`), que guarda el número de cada limpiador, lo usa de uno en uno y lo cierra
//! una sola vez. Un fallo del motor se atrapa: la voz sigue como estaba.
#![allow(non_snake_case)]

use std::panic::{catch_unwind, AssertUnwindSafe};

use jni::objects::{JByteArray, JClass};
use jni::sys::{jboolean, jint, jlong};
use jni::JNIEnv;

use crate::limpia::Limpia;

/// Un segundo a 48 kHz y dos canales: más que esto no es un trozo de llamada.
const TOPE: usize = 48_000 * 2 * 2;

/// Los primeros `bytes` de una lista de Kotlin (16 bits, el orden del teléfono).
fn lee(env: &JNIEnv, pcm: &JByteArray, bytes: jint) -> Option<Vec<i16>> {
    let n = usize::try_from(bytes).ok()? / 2 * 2;
    if n > TOPE || n > env.get_array_length(pcm).ok()? as usize { return None }
    let mut b = vec![0i8; n];
    env.get_byte_array_region(pcm, 0, &mut b).ok()?;
    Some(b.chunks_exact(2).map(|p| i16::from_ne_bytes([p[0] as u8, p[1] as u8])).collect())
}
/// SAFETY: `n` sale de `abre` y Kotlin no lo usa después de `cierra`, ni desde dos hilos a la vez.
unsafe fn de<'a>(n: jlong) -> Option<&'a mut Limpia> { (n as *mut Limpia).as_mut() }
fn seguro(hace: impl FnOnce() -> Option<()>) -> jboolean { matches!(catch_unwind(AssertUnwindSafe(hace)), Ok(Some(()))) as jboolean }

/// 0 si no se pudo.
#[no_mangle]
pub extern "system" fn Java_com_zirakusa_walkie_net_Cleaner_abre(_: JNIEnv, _: JClass) -> jlong {
    catch_unwind(|| Box::into_raw(Box::new(Limpia::new())) as jlong).unwrap_or(0)
}

#[no_mangle]
pub extern "system" fn Java_com_zirakusa_walkie_net_Cleaner_altavoz(env: JNIEnv, _: JClass, n: jlong, pcm: JByteArray, bytes: jint, ritmo: jint, canales: jint) -> jboolean {
    seguro(|| {
        let l = unsafe { de(n) }?;
        l.altavoz(&lee(&env, &pcm, bytes)?, u32::try_from(ritmo).ok()?, usize::try_from(canales).ok()?).then_some(())
    })
}

/// Limpia `pcm` en su sitio. 0 si no se pudo, y entonces queda como estaba.
#[no_mangle]
pub extern "system" fn Java_com_zirakusa_walkie_net_Cleaner_microfono(env: JNIEnv, _: JClass, n: jlong, pcm: JByteArray, bytes: jint) -> jboolean {
    seguro(|| {
        let l = unsafe { de(n) }?;
        let mut v = lee(&env, &pcm, bytes)?;
        l.microfono(&mut v);
        let b: Vec<i8> = v.iter().flat_map(|x| x.to_ne_bytes().map(|b| b as i8)).collect();
        env.set_byte_array_region(&pcm, 0, &b).ok()
    })
}

#[no_mangle]
pub extern "system" fn Java_com_zirakusa_walkie_net_Cleaner_olvida(_: JNIEnv, _: JClass, n: jlong) { seguro(|| { unsafe { de(n) }?.olvida(); Some(()) }); }

#[no_mangle]
pub extern "system" fn Java_com_zirakusa_walkie_net_Cleaner_cierra(_: JNIEnv, _: JClass, n: jlong) {
    if n != 0 { let _ = catch_unwind(|| drop(unsafe { Box::from_raw(n as *mut Limpia) })); }
}
