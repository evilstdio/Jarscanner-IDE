                                                                                                          

use crate::workspace::Data;
use reqwest::{redirect::Policy, Client, RequestBuilder};
use serde_json::Value;
use std::time::Duration;

const BASE: &str = "https://api.jarscanner.org";

                                                                                                                    
fn base() -> String {
    #[cfg(debug_assertions)]
    if let Ok(other) = std::env::var("JARSCANNER_TEST_API") {
        return other;
    }
    BASE.into()
}

                                                                                 
const KEY_NAME: &str = if cfg!(debug_assertions) { "api-key-dev" } else { "api-key" };
const MAX_ANSWER: usize = 32 * 1024 * 1024;

fn store() -> Result<keyring::Entry, String> {
    keyring::Entry::new("Jarscanner IDE", KEY_NAME).map_err(|e| format!("Your system's password store is unavailable: {e}"))
}

pub fn key() -> Option<String> {
    store().ok()?.get_password().ok().filter(|k| !k.is_empty())
}

pub fn save_key(key: &str) -> Result<(), String> {
    store()?.set_password(key).map_err(|e| format!("The key could not be saved: {e}"))
}

pub fn forget_key() -> Result<(), String> {
    match store()?.delete_credential() {
        Ok(()) | Err(keyring::Error::NoEntry) => Ok(()),
        Err(e) => Err(format!("The key could not be removed: {e}")),
    }
}

fn client() -> Result<Client, String> {
    Client::builder()
        .connect_timeout(Duration::from_secs(20))
        .redirect(Policy::none())
        .user_agent(concat!("jarscanner-ide/", env!("CARGO_PKG_VERSION")))
        .build()
        .map_err(|e| e.to_string())
}

async fn send(request: RequestBuilder, key: &str) -> Result<Value, String> {
    let mut answer = request.bearer_auth(key).header("accept", "application/json").send().await.map_err(|e| {
        if e.is_timeout() { "Jarscanner took too long to answer. Try again.".to_owned() } else { "Can't reach Jarscanner. Check your internet connection.".to_owned() }
    })?;
    let status = answer.status();
    let mut body = Vec::new();
    while let Some(part) = answer.chunk().await.map_err(|_| "The connection was lost. Try again.")? {
        body.extend_from_slice(&part);
        if body.len() > MAX_ANSWER {
            return Err("The answer from Jarscanner is too large.".into());
        }
    }
    let value: Value = serde_json::from_slice(&body).unwrap_or(Value::Null);
    if status.is_success() && value.is_object() {
        return Ok(value);
    }
    let reason = ["/error/message", "/message", "/error"].iter().find_map(|p| value.pointer(p)?.as_str());
    Err(match (status.as_u16(), reason) {
        (401, _) => "This API key isn't valid.".into(),
        (_, Some(reason)) => reason.into(),
        (413, _) => "This file is larger than your plan allows.".into(),
        (429, _) => "You have used all your scans for now.".into(),
        (code, _) => format!("Jarscanner answered with an error ({code})."),
    })
}

pub async fn account(key: &str) -> Result<Value, String> {
    if !key.bytes().all(|b| b.is_ascii_graphic()) || key.is_empty() {
        return Err("This API key isn't valid.".into());
    }
    send(client()?.get(format!("{}/v1/account", base())).timeout(Duration::from_secs(30)), key).await
}

pub async fn scan(key: &str, name: &str, bytes: Data) -> Result<Value, String> {
    let name: String = name.chars().map(|c| if c.is_ascii_graphic() || c == ' ' { c } else { '_' }).collect();
    let request = client()?
        .post(format!("{}/v1/scan", base()))
        .header("content-type", "application/java-archive")
        .header("x-filename", name)
        .header("x-include-secrets", "true")
        .timeout(Duration::from_secs(240))
        .body(bytes.to_vec());
    send(request, key).await
}
