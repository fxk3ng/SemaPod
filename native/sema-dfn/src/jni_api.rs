// Copyright 2026 Felix Knauff
// SPDX-License-Identifier: Apache-2.0
//! JNI surface for `app.semapod.ai.android.bundled.DfnNative`. Handles are boxed [`Stream`]s; the Kotlin side uses
//! one handle from one thread at a time. Errors and panics become a `RuntimeException`, never an abort.

use crate::Stream;
use jni::objects::{JClass, JFloatArray};
use jni::sys::{jfloat, jint, jlong};
use jni::JNIEnv;
use std::panic::{catch_unwind, AssertUnwindSafe};

fn throw(env: &mut JNIEnv, msg: &str) {
    let _ = env.throw_new("java/lang/RuntimeException", format!("sema_dfn: {msg}"));
}

fn guarded<T: Default>(env: &mut JNIEnv, f: impl FnOnce(&mut JNIEnv) -> Result<T, String>) -> T {
    match catch_unwind(AssertUnwindSafe(|| f(env))) {
        Ok(Ok(v)) => v,
        Ok(Err(e)) => {
            throw(env, &e);
            T::default()
        }
        Err(_) => {
            throw(env, "panic");
            T::default()
        }
    }
}

#[no_mangle]
pub extern "system" fn Java_app_semapod_ai_android_bundled_DfnNative_create(
    mut env: JNIEnv,
    _: JClass,
    sample_rate: jint,
    atten_lim_db: jfloat,
) -> jlong {
    guarded(&mut env, |_| {
        let s = Stream::new(sample_rate as usize, atten_lim_db)?;
        Ok(Box::into_raw(Box::new(s)) as jlong)
    })
}

#[no_mangle]
pub extern "system" fn Java_app_semapod_ai_android_bundled_DfnNative_latency(_: JNIEnv, _: JClass, h: jlong) -> jint {
    let s = unsafe { &*(h as *const Stream) };
    s.latency() as jint
}

#[no_mangle]
pub extern "system" fn Java_app_semapod_ai_android_bundled_DfnNative_process(
    mut env: JNIEnv,
    _: JClass,
    h: jlong,
    input: JFloatArray,
    output: JFloatArray,
    n: jint,
) {
    guarded(&mut env, |env| {
        let s = unsafe { &mut *(h as *mut Stream) };
        let n = n as usize;
        let mut a = vec![0f32; n];
        let mut b = vec![0f32; n];
        env.get_float_array_region(&input, 0, &mut a).map_err(|e| e.to_string())?;
        s.process(&a, &mut b)?;
        env.set_float_array_region(&output, 0, &b).map_err(|e| e.to_string())?;
        Ok(())
    })
}

#[no_mangle]
pub extern "system" fn Java_app_semapod_ai_android_bundled_DfnNative_reset(mut env: JNIEnv, _: JClass, h: jlong) {
    guarded(&mut env, |_| {
        unsafe { &mut *(h as *mut Stream) }.reset();
        Ok(())
    })
}

#[no_mangle]
pub extern "system" fn Java_app_semapod_ai_android_bundled_DfnNative_destroy(_: JNIEnv, _: JClass, h: jlong) {
    if h != 0 {
        drop(unsafe { Box::from_raw(h as *mut Stream) });
    }
}
