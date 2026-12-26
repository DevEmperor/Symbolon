//! What the app calls, see net/Far.kt. There is one [`Far`] at a time.

use std::{
    sync::{Arc, Mutex, OnceLock},
    time::Duration,
};

use jni::{
    JNIEnv,
    objects::{JByteArray, JObject, JString},
    sys::{jboolean, jint, jstring},
};
use tokio::runtime::Runtime;

use crate::{Far, entrance::Entrance, id_of, lock};

static RUNTIME: OnceLock<Runtime> = OnceLock::new();
static FAR: Mutex<Option<Arc<Far>>> = Mutex::new(None);

fn runtime() -> &'static Runtime {
    RUNTIME.get_or_init(|| {
        tokio::runtime::Builder::new_multi_thread().worker_threads(2).thread_name("far").enable_all().build().expect("threads")
    })
}

fn far() -> Option<Arc<Far>> {
    lock(&FAR).clone()
}

fn text(env: &mut JNIEnv, text: &JString) -> String {
    env.get_string(text).map(Into::into).unwrap_or_default()
}

fn answer(env: &JNIEnv, text: &str) -> jstring {
    env.new_string(text).map(|s| s.into_raw()).unwrap_or(std::ptr::null_mut())
}

fn secret_of(env: &JNIEnv, secret: &JByteArray) -> Option<[u8; 32]> {
    env.convert_byte_array(secret).ok()?.try_into().ok()
}

fn entrance(env: &mut JNIEnv, pc: &JString) -> Option<Arc<Entrance>> {
    let pc = text(env, pc);
    let far = far()?;
    runtime().block_on(far.entrance(&pc)).ok()
}

/// The name that belongs to this secret.
#[unsafe(no_mangle)]
extern "system" fn Java_net_devemperor_symbolon_net_FarLibrary_id(env: JNIEnv, _this: JObject, secret: JByteArray) -> jstring {
    answer(&env, &secret_of(&env, &secret).map(|s| id_of(&s)).unwrap_or_default())
}

/// Empty if it works, or what has gone wrong.
#[unsafe(no_mangle)]
extern "system" fn Java_net_devemperor_symbolon_net_FarLibrary_start(mut env: JNIEnv, _this: JObject, secret: JByteArray, relays: JString) -> jstring {
    let relays = text(&mut env, &relays);
    let Some(secret) = secret_of(&env, &secret) else { return answer(&env, "Damaged secret") };
    match runtime().block_on(Far::start(&secret, &relays)) {
        Ok(far) => {
            let old = lock(&FAR).replace(far);
            if let Some(old) = old {
                runtime().block_on(old.stop());
            }
            answer(&env, "")
        }
        Err(e) => answer(&env, &format!("{e:#}")),
    }
}

#[unsafe(no_mangle)]
extern "system" fn Java_net_devemperor_symbolon_net_FarLibrary_stop(_env: JNIEnv, _this: JObject) {
    let old = lock(&FAR).take();
    if let Some(old) = old {
        runtime().block_on(old.stop());
    }
}

#[unsafe(no_mangle)]
extern "system" fn Java_net_devemperor_symbolon_net_FarLibrary_changed(_env: JNIEnv, _this: JObject) {
    if let Some(far) = far() {
        runtime().spawn(async move { far.changed().await });
    }
}

/// The port of the entrance to this PC, or 0.
#[unsafe(no_mangle)]
extern "system" fn Java_net_devemperor_symbolon_net_FarLibrary_entrance(mut env: JNIEnv, _this: JObject, pc: JString) -> jint {
    entrance(&mut env, &pc).map_or(0, |e| e.port().into())
}

/// Waits until the PC has answered. Empty if it has, or what has gone wrong.
#[unsafe(no_mangle)]
extern "system" fn Java_net_devemperor_symbolon_net_FarLibrary_call(mut env: JNIEnv, _this: JObject, pc: JString, relay: JString, patience: jint) -> jstring {
    let (pc, relay) = (text(&mut env, &pc), text(&mut env, &relay));
    let Some(far) = far() else { return answer(&env, "Not started") };
    let patience = Duration::from_millis(patience.max(0) as u64);
    let result = runtime().block_on(far.call(&pc, &relay, patience));
    answer(&env, &result.map_or_else(|e| format!("{e:#}"), |_| String::new()))
}

#[unsafe(no_mangle)]
extern "system" fn Java_net_devemperor_symbolon_net_FarLibrary_hangUp(mut env: JNIEnv, _this: JObject, pc: JString) {
    if let Some(entrance) = entrance(&mut env, &pc) {
        entrance.hang_up();
    }
}

/// A socket of the app, by its own port, may use the entrance.
#[unsafe(no_mangle)]
extern "system" fn Java_net_devemperor_symbolon_net_FarLibrary_allow(mut env: JNIEnv, _this: JObject, pc: JString, port: jint, on: jboolean) {
    if let Some(entrance) = entrance(&mut env, &pc) {
        entrance.allow(port as u16, on != 0);
    }
}

/// "direct 23 4096" or "relay 23 4096": how it runs, the milliseconds there and back, and the bytes so far. Empty without a connection.
#[unsafe(no_mangle)]
extern "system" fn Java_net_devemperor_symbolon_net_FarLibrary_path(mut env: JNIEnv, _this: JObject, pc: JString) -> jstring {
    let path = entrance(&mut env, &pc).and_then(|e| e.path());
    let text = path.map_or(String::new(), |p| format!("{} {} {}", if p.direct { "direct" } else { "relay" }, p.trip.as_millis(), p.carried));
    answer(&env, &text)
}

/// The relay this phone is connected to, or "!" and why there is none.
#[unsafe(no_mangle)]
extern "system" fn Java_net_devemperor_symbolon_net_FarLibrary_relay(env: JNIEnv, _this: JObject) -> jstring {
    let text = far().map_or(String::new(), |f| f.relay().unwrap_or_else(|| format!("!{}", f.trouble().unwrap_or_default())));
    answer(&env, &text)
}
