//! Thin JNI entry points for `com.shanjie.ime.ShanjieBridge`.
//! Only handles type conversion and handle lifetime; all IME logic lives in `session::LiuSession`.

use std::panic::{catch_unwind, AssertUnwindSafe};
use std::path::PathBuf;
use std::sync::{Arc, Mutex};

use jni::objects::{JClass, JObject, JString, JValue};
use jni::sys::{jfloat, jfloatArray, jint, jlong, jobject};
use jni::JNIEnv;

use crate::session::{LiuSession, SessionOutput};

const OUTPUT_CLASS: &str = "com/shanjie/ime/EngineOutput";
const OUTPUT_CTOR_SIG: &str = "(Ljava/lang/String;Ljava/lang/String;[Ljava/lang/String;Z)V";

type HandleBox = Arc<Mutex<LiuSession>>;

fn handle_to_jlong(h: HandleBox) -> jlong {
    Box::into_raw(Box::new(h)) as jlong
}

/// Borrow the handle without taking ownership.
unsafe fn borrow_handle<'a>(handle: jlong) -> Option<&'a HandleBox> {
    if handle == 0 {
        None
    } else {
        Some(&*(handle as *const HandleBox))
    }
}

fn to_java_output(env: &mut JNIEnv, out: &SessionOutput) -> jobject {
    let Ok(commit) = env.new_string(&out.commit) else {
        return std::ptr::null_mut();
    };
    let Ok(preedit) = env.new_string(&out.preedit) else {
        return std::ptr::null_mut();
    };
    let Ok(str_cls) = env.find_class("java/lang/String") else {
        return std::ptr::null_mut();
    };
    let Ok(empty) = env.new_string("") else {
        return std::ptr::null_mut();
    };
    let Ok(cands) = env.new_object_array(out.candidates.len() as i32, str_cls, &empty) else {
        return std::ptr::null_mut();
    };
    for (i, c) in out.candidates.iter().enumerate() {
        if let Ok(js) = env.new_string(c) {
            let _ = env.set_object_array_element(&cands, i as i32, js);
        }
    }
    let Ok(out_cls) = env.find_class(OUTPUT_CLASS) else {
        return std::ptr::null_mut();
    };
    let obj = env.new_object(
        out_cls,
        OUTPUT_CTOR_SIG,
        &[
            JValue::Object(&JObject::from(commit)),
            JValue::Object(&JObject::from(preedit)),
            JValue::Object(&JObject::from(cands)),
            JValue::Bool(u8::from(out.handled)),
        ],
    );
    match obj {
        Ok(o) => o.into_raw(),
        Err(_) => std::ptr::null_mut(),
    }
}

#[no_mangle]
pub extern "system" fn Java_com_shanjie_ime_ShanjieBridge_init(
    mut env: JNIEnv,
    _class: JClass,
    data_dir: JString,
    liu_cin_path: JString,
    packs_mask: jint,
) -> jlong {
    catch_unwind(AssertUnwindSafe(|| {
        let Ok(data_str) = env.get_string(&data_dir) else {
            return 0;
        };
        let Ok(cin_str) = env.get_string(&liu_cin_path) else {
            return 0;
        };
        let data_path = PathBuf::from(String::from(data_str));
        let cin_path = PathBuf::from(String::from(cin_str));
        let Ok(session) = LiuSession::new(&data_path, &cin_path, packs_mask as u32) else {
            return 0;
        };
        let shared = Arc::new(Mutex::new(session));
        // Background-load bigram + TinyLM so the keyboard is usable immediately on cold start.
        let weak = Arc::downgrade(&shared);
        let bg_data = data_path;
        let _ = std::thread::Builder::new()
            .name("shanjie-lm-loader".into())
            .spawn(move || {
                if let Some(arc) = weak.upgrade() {
                    if let Ok(mut guard) = arc.lock() {
                        let _ = guard.load_models(&bg_data);
                    }
                }
            });
        handle_to_jlong(shared)
    }))
    .unwrap_or(0)
}

#[no_mangle]
pub extern "system" fn Java_com_shanjie_ime_ShanjieBridge_key(
    mut env: JNIEnv,
    _class: JClass,
    handle: jlong,
    kind: jint,
    ch: jint,
) -> jobject {
    catch_unwind(AssertUnwindSafe(|| {
        let Some(arc) = (unsafe { borrow_handle(handle) }) else {
            return std::ptr::null_mut();
        };
        let Ok(mut guard) = arc.lock() else {
            return std::ptr::null_mut();
        };
        match guard.key(kind as u32, ch as u32) {
            Ok(out) => to_java_output(&mut env, &out),
            Err(_) => std::ptr::null_mut(),
        }
    }))
    .unwrap_or(std::ptr::null_mut())
}

#[no_mangle]
pub extern "system" fn Java_com_shanjie_ime_ShanjieBridge_pick(
    mut env: JNIEnv,
    _class: JClass,
    handle: jlong,
    idx: jint,
) -> jobject {
    catch_unwind(AssertUnwindSafe(|| {
        if idx < 0 {
            return std::ptr::null_mut();
        }
        let Some(arc) = (unsafe { borrow_handle(handle) }) else {
            return std::ptr::null_mut();
        };
        let Ok(mut guard) = arc.lock() else {
            return std::ptr::null_mut();
        };
        match guard.pick(idx as usize) {
            Ok(Some(out)) => to_java_output(&mut env, &out),
            _ => std::ptr::null_mut(),
        }
    }))
    .unwrap_or(std::ptr::null_mut())
}

#[no_mangle]
pub extern "system" fn Java_com_shanjie_ime_ShanjieBridge_setLeftContext(
    mut env: JNIEnv,
    _class: JClass,
    handle: jlong,
    text: JString,
) {
    let _ = catch_unwind(AssertUnwindSafe(|| {
        let Some(arc) = (unsafe { borrow_handle(handle) }) else {
            return;
        };
        let Ok(s) = env.get_string(&text) else {
            return;
        };
        if let Ok(mut guard) = arc.lock() {
            guard.set_left_context(&String::from(s));
        }
    }));
}

#[no_mangle]
pub extern "system" fn Java_com_shanjie_ime_ShanjieBridge_reset(
    _env: JNIEnv,
    _class: JClass,
    handle: jlong,
) {
    let _ = catch_unwind(AssertUnwindSafe(|| {
        let Some(arc) = (unsafe { borrow_handle(handle) }) else {
            return;
        };
        if let Ok(mut guard) = arc.lock() {
            let _ = guard.reset();
        }
    }));
}

#[no_mangle]
pub extern "system" fn Java_com_shanjie_ime_ShanjieBridge_free(
    _env: JNIEnv,
    _class: JClass,
    handle: jlong,
) {
    let _ = catch_unwind(AssertUnwindSafe(|| {
        if handle != 0 {
            unsafe {
                drop(Box::from_raw(handle as *mut HandleBox));
            }
        }
    }));
}

#[no_mangle]
pub extern "system" fn Java_com_shanjie_ime_ShanjieBridge_keyWithTouch(
    mut env: JNIEnv,
    _class: JClass,
    handle: jlong,
    kind: jint,
    ch: jint,
    alt_ch: jint,
    alt_ratio: jfloat,
) -> jobject {
    catch_unwind(AssertUnwindSafe(|| {
        let Some(arc) = (unsafe { borrow_handle(handle) }) else {
            return std::ptr::null_mut();
        };
        let Ok(mut guard) = arc.lock() else {
            return std::ptr::null_mut();
        };
        match guard.key_with_touch(kind as u32, ch as u32, alt_ch.max(0) as u32, alt_ratio) {
            Ok(out) => to_java_output(&mut env, &out),
            Err(_) => std::ptr::null_mut(),
        }
    }))
    .unwrap_or(std::ptr::null_mut())
}

#[no_mangle]
pub extern "system" fn Java_com_shanjie_ime_ShanjieBridge_nextKeyWeights(
    env: JNIEnv,
    _class: JClass,
    handle: jlong,
) -> jfloatArray {
    catch_unwind(AssertUnwindSafe(|| {
        let Some(arc) = (unsafe { borrow_handle(handle) }) else {
            return std::ptr::null_mut();
        };
        let Ok(guard) = arc.lock() else {
            return std::ptr::null_mut();
        };
        let weights = guard.next_key_weights();
        let Ok(arr) = env.new_float_array(weights.len() as i32) else {
            return std::ptr::null_mut();
        };
        if env.set_float_array_region(&arr, 0, &weights).is_err() {
            return std::ptr::null_mut();
        }
        arr.into_raw()
    }))
    .unwrap_or(std::ptr::null_mut())
}
