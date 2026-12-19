                                                                                                                  

use crate::{
    helper::{run_once, text},
    workspace::{is_dex, Changes, Data, Files, Tree, Workspace},
    Answer, App, Edit,
};
use serde::Serialize;
use std::{
    collections::HashMap,
    path::{Path, PathBuf},
    sync::Arc,
    time::Duration,
};
use tauri::{AppHandle, Manager, State};

                                                                    
const READING: &[&str] = &[
    "symbol", "uses", "declared", "outline", "hierarchy", "members", "classes", "complete", "mapping.read", "asm.check", "asm.state", "java2asm", "tools",
    "clean.preview", "names", "find.numbers", "find.code", "summary", "structure",
];
const EDITING: &[&str] = &["rename", "asm.build", "clean", "repair"];
const LONG: Duration = Duration::from_secs(660);
const DRAFTS: &str = "Build your edits first, so this works on the newest code.";

fn changes(answer: Vec<Vec<u8>>) -> Changes {
    let mut answer = answer.into_iter();
    let mut next = || text(answer.next().as_ref());
    let note = next();
    let table = next().lines().filter_map(|line| line.split_once('\t')).map(|(a, b)| (a.to_owned(), b.to_owned())).collect();
    let names = next();
    let mut files = Vec::new();
    while let (Some(path), Some(data)) = (answer.next(), answer.next()) {
        files.push((text(Some(&path)), data));
    }
    Changes { note, table, names, files }
}

fn finish(app: &App, files: &Arc<Files>, label: &str, changes: Changes) -> Answer<Edit> {
    app.with(|w| {
        if !Arc::ptr_eq(&w.files(), files) {
            return Err("The JAR changed in the meantime. Try again.".into());
        }
        let mut note = changes.note.trim_end().to_owned();
        let mentions = w.apply(label, changes);
        if mentions > 0 {
            note += &format!("\n{mentions} text file{} updated", if mentions == 1 { "" } else { "s" });
        }
        Ok(Edit { path: String::new(), note, tree: w.tree() })
    })
}

                                                                  
pub fn rename_classes(app: &App, files: &Arc<Files>, names: &str, table: &str) -> Answer<Changes> {
    Ok(changes(app.helper.lock().call(files, &[b"rename", names.as_bytes(), table.as_bytes()], LONG)?))
}

#[tauri::command(async)]
pub fn tool(app: State<App>, op: String, args: Vec<String>) -> Answer<Vec<String>> {
    if !READING.contains(&op.as_str()) {
        return Err("Unknown tool".into());
    }
    let files = app.with(|w| Ok(w.files()))?;
    let mut request: Vec<&[u8]> = vec![op.as_bytes()];
    request.extend(args.iter().map(|a| a.as_bytes()));
    Ok(app.helper.lock().call(&files, &request, Duration::from_secs(150))?.iter().map(|b| text(Some(b))).collect())
}

#[tauri::command(async)]
pub fn apply(app: State<App>, op: String, args: Vec<String>, label: String) -> Answer<Edit> {
    if !EDITING.contains(&op.as_str()) {
        return Err("Unknown tool".into());
    }
    let (files, names) = app.with(|w| if w.drafts().is_empty() { Ok((w.files(), w.names())) } else { Err(DRAFTS.into()) })?;
    let mut request: Vec<&[u8]> = vec![op.as_bytes(), names.as_bytes()];
    request.extend(args.iter().map(|a| a.as_bytes()));
    let answer = app.helper.lock().call(&files, &request, LONG)?;
    finish(&app, &files, &label, changes(answer))
}

                  

#[tauri::command(async)]
pub fn import_names(app: State<App>, path: String) -> Answer<Edit> {
    let data = std::fs::read(&path).map_err(|e| format!("Can't open this file: {e}"))?;
    let (files, names) = app.with(|w| if w.drafts().is_empty() { Ok((w.files(), w.names())) } else { Err(DRAFTS.into()) })?;
    let mapping = app.helper.lock().ask(&[b"mapping.read", &data], Duration::from_secs(60))?;
    let found = rename_classes(&app, &files, &names, &text(mapping.first()))?;
    finish(&app, &files, "Import names", found)
}

#[tauri::command(async)]
pub fn export_names(app: State<App>, path: String, format: String) -> Answer<()> {
    let names = app.with(|w| Ok(w.names()))?;
    if names.is_empty() {
        return Err("Nothing was renamed yet.".into());
    }
    let answer = app.helper.lock().ask(&[b"mapping.export", format.as_bytes(), names.as_bytes()], Duration::from_secs(60))?;
    std::fs::write(path, answer.first().map_or(&[][..], |a| &a[..])).map_err(|e| format!("Could not save: {e}"))
}

                               

#[derive(Serialize)]
pub struct Similar {
    name: String,
    text: String,
}

#[tauri::command(async)]
pub fn similar(app: State<App>, path: String, percent: u32) -> Answer<Similar> {
    let other = prepare(&app, Workspace::open(Path::new(&path))?)?;
    let (files, second) = (app.with(|w| Ok(w.files()))?, other.files());
    let percent = percent.to_string();
    let mut request: Vec<&[u8]> = vec![b"similar", percent.as_bytes()];
    for (name, data) in second.iter().filter(|(n, _)| n.ends_with(".class")) {
        request.push(name.as_bytes());
        request.push(data);
    }
    let answer = app.helper.lock().call(&files, &request, LONG)?;
    *app.other.lock() = Some(second.clone());
    Ok(Similar { name: other.name(), text: text(answer.first()) })
}

                                                           
#[tauri::command(async)]
pub fn other_source(app: State<App>, class: String, engine: String, seconds: u64) -> Answer<String> {
    let other = app.other.lock().clone().ok_or("Compare with another JAR first.")?;
    let end = format!("{class}.class");
    let path = other.keys().find(|p| **p == end).or_else(|| other.keys().find(|p| p.ends_with(&format!("/{end}")))).ok_or("This class is no longer there.")?;
    let mut files = (*app.with(|w| Ok(w.files()))?).clone();
    let family = format!("{}$", path.trim_end_matches(".class"));
    for (name, data) in other.iter().filter(|(n, _)| *n == path || n.starts_with(&family)) {
        files.insert(format!("original!/{name}"), data.clone());
    }
    Ok(crate::decompile_with(&app.helper, &Arc::new(files), &engine, &format!("original!/{path}"), seconds, "")?.0)
}

                    

                                                                                                 
pub fn prepare(app: &App, mut workspace: Workspace) -> Answer<Workspace> {
    for (path, data) in workspace.dex_files() {
        let answer = app.helper.lock().ask(&[b"dex.read", &data], LONG);
        let answer = match answer {
            Ok(answer) => answer,
                                                                               
            Err(_) if !is_dex(&workspace.bytes) => continue,
            Err(error) => return Err(error),
        };
        let mut answer = answer.into_iter();
        let mut classes = Vec::new();
        while let (Some(name), Some(data)) = (answer.next(), answer.next()) {
            classes.push((text(Some(&name)), data));
        }
        workspace.add_dex(&path, classes);
    }
    Ok(workspace)
}

                                                      
pub fn make_dex(app: &App) -> Answer<HashMap<String, Vec<u8>>> {
    let mut made = HashMap::new();
    for (path, data, classes) in app.with(|w| Ok(w.changed_dex()))? {
        let mut request: Vec<&[u8]> = vec![b"dex.write", &data];
        for (name, class) in &classes {
            request.push(name.as_bytes());
            request.push(class);
        }
        let answer = app.helper.lock().ask(&request, LONG)?;
        made.insert(path, answer.into_iter().next().ok_or("The dex file could not be written.")?);
    }
    Ok(made)
}

                                

const MAX_DOWNLOAD: usize = 512 * 1024 * 1024;

fn file_name(url: &reqwest::Url, header: Option<&str>) -> String {
    let named = header.and_then(|h| {
        let at = h.to_ascii_lowercase().find("filename=")?;
        Some(h[at + 9..].split(';').next()?.trim().trim_matches('"').to_owned())
    });
    let name = named.filter(|n| !n.is_empty()).or_else(|| Some(url.path_segments()?.next_back()?.to_owned())).unwrap_or_default();
    let name: String = name.rsplit(['/', '\\']).next().unwrap_or_default().chars().filter(|c| !c.is_control() && !"<>:\"|?*".contains(*c)).take(120).collect();
    if name.is_empty() { "download.jar".into() } else { name }
}

                                                               
#[tauri::command]
pub async fn open_link(app: State<'_, App>, url: String) -> Answer<Tree> {
    let link = reqwest::Url::parse(url.trim()).map_err(|_| "This isn't a link.")?;
    if !matches!(link.scheme(), "https" | "http") {
        return Err("Only links that start with https:// or http:// can be opened.".into());
    }
    let client = reqwest::Client::builder()
        .connect_timeout(Duration::from_secs(20))
        .read_timeout(Duration::from_secs(60))
        .user_agent("Mozilla/5.0")
        .build()
        .map_err(|e| e.to_string())?;
    let mut answer = client.get(link).send().await.map_err(|_| "This link can't be reached.")?;
    if !answer.status().is_success() {
        return Err(format!("The server refused this link ({}).", answer.status().as_u16()));
    }
    let header = answer.headers().get("content-disposition").and_then(|h| h.to_str().ok());
    let name = file_name(answer.url(), header);
    let mut bytes = Vec::new();
    while let Some(part) = answer.chunk().await.map_err(|_| "The connection was lost. Try again.")? {
        bytes.extend_from_slice(&part);
        if bytes.len() > MAX_DOWNLOAD {
            return Err("This file is over 512 MB.".into());
        }
    }
    if bytes.iter().find(|b| !b.is_ascii_whitespace()) == Some(&b'<') {
        return Err("This link leads to a web page, not to a file. Use the link of the download itself.".into());
    }
    let url = url.trim().to_owned();
    let handle = app.inner().clone();
    tauri::async_runtime::spawn_blocking(move || show(&handle, Workspace::from_bytes(PathBuf::from(url), name, bytes.into())?))
        .await
        .map_err(|e| e.to_string())?
}

                                      
pub fn show(app: &App, opened: Workspace) -> Answer<Tree> {
    let opened = prepare(app, opened)?;
    let tree = opened.tree();
    let before = app.workspace.lock().replace(opened);
    if before.is_some_and(|w| w.is_live()) {
        let _ = app.helper.lock().ask(&[b"attach.close"], Duration::from_secs(10));
    }
    Ok(tree)
}

                             

#[tauri::command(async)]
pub fn programs(app: State<App>) -> Answer<Vec<(String, String)>> {
    let answer = app.helper.lock().ask(&[b"attach.list"], Duration::from_secs(20))?;
    Ok(text(answer.first()).lines().filter_map(|l| l.split_once('\t')).map(|(a, b)| (a.to_owned(), b.to_owned())).collect())
}

#[tauri::command(async)]
pub fn open_program(app: State<App>, id: String, name: String) -> Answer<Tree> {
    let mut answer = app.helper.lock().ask(&[b"attach.open", id.as_bytes()], Duration::from_secs(180))?.into_iter();
    let _missing = answer.next();
    let zip: Data = answer.next().ok_or("This program did not answer.")?.into();
    let mut opened = Workspace::from_bytes(PathBuf::from(format!("program {id}")), name, zip)?;
    opened.set_live();
    let tree = opened.tree();
                                                                          
    *app.workspace.lock() = Some(opened);
    Ok(tree)
}

                                                  
#[tauri::command(async)]
pub fn send_changes(app: State<App>) -> Answer<Edit> {
    let (files, classes) = app.with(|w| if w.drafts().is_empty() { Ok((w.files(), w.unsent())) } else { Err(DRAFTS.into()) })?;
    if classes.is_empty() {
        return Err("The program already has all changes.".into());
    }
    let mut request: Vec<&[u8]> = vec![b"attach.send"];
    for (path, data) in &classes {
        request.push(path.as_bytes());
        request.push(data);
    }
    app.helper.lock().ask(&request, Duration::from_secs(60))?;
    app.with(|w| {
        w.mark_sent(files);
        let note = format!("{} class{} changed in the running program", classes.len(), if classes.len() == 1 { "" } else { "es" });
        Ok(Edit { path: String::new(), note, tree: w.tree() })
    })
}

                                

#[derive(Serialize)]
pub struct Script {
    name: String,
    code: String,
}

fn folder(app: &AppHandle) -> Answer<PathBuf> {
    Ok(app.path().app_config_dir().map_err(|e| e.to_string())?.join(if cfg!(debug_assertions) { "scripts-dev" } else { "scripts" }))
}

fn script_file(app: &AppHandle, name: &str) -> Answer<PathBuf> {
    if name.trim().is_empty() || name.starts_with('.') || name.chars().any(|c| c.is_control() || "\\/:*?\"<>|".contains(c)) {
        return Err("This name can't be used.".into());
    }
    Ok(folder(app)?.join(format!("{}.java", name.trim())))
}

#[tauri::command(async)]
pub fn scripts(app: AppHandle) -> Answer<Vec<Script>> {
    let Ok(files) = std::fs::read_dir(folder(&app)?) else { return Ok(Vec::new()) };
    let mut found: Vec<Script> = files
        .flatten()
        .filter(|f| f.path().extension().is_some_and(|e| e == "java"))
        .filter_map(|f| Some(Script { name: f.path().file_stem()?.to_string_lossy().into_owned(), code: std::fs::read_to_string(f.path()).ok()? }))
        .collect();
    found.sort_by_key(|s| s.name.to_lowercase());
    Ok(found)
}

#[tauri::command(async)]
pub fn save_script(app: AppHandle, name: String, code: String) -> Answer<()> {
    let file = script_file(&app, &name)?;
    let write = || {
        std::fs::create_dir_all(file.parent().unwrap_or(Path::new(".")))?;
        std::fs::write(&file, code)
    };
    write().map_err(|e: std::io::Error| format!("Could not save: {e}"))
}

#[tauri::command(async)]
pub fn delete_script(app: AppHandle, name: String) -> Answer<()> {
    std::fs::remove_file(script_file(&app, &name)?).map_err(|e| format!("Could not delete: {e}"))
}

fn run(app: &App, kind: &str, what: &str, number: &str, label: &str) -> Answer<Edit> {
    let (files, names) = app.with(|w| if w.drafts().is_empty() { Ok((w.files(), w.names())) } else { Err(DRAFTS.into()) })?;
    if app.running.lock().is_some() {
        return Err("Another script is still running.".into());
    }
    let mut request: Vec<&[u8]> = vec![kind.as_bytes(), names.as_bytes(), what.as_bytes(), number.as_bytes()];
    for (path, data) in files.iter() {
        request.push(path.as_bytes());
        request.push(data);
    }
    let answer = run_once(&app.folder, &app.running, &request)?;
    finish(app, &files, label, changes(answer))
}

#[tauri::command(async)]
pub fn run_script(app: State<App>, name: String, code: String) -> Answer<Edit> {
    run(&app, "script", &code, "", &format!("Script {name}"))
}

#[tauri::command(async)]
pub fn run_plugin(app: State<App>, path: String, number: u32, name: String) -> Answer<Edit> {
    run(&app, "plugin", &path, &number.to_string(), &format!("Plugin {name}"))
}

                                                          
#[tauri::command(async)]
pub fn plugins(app: State<App>, path: String) -> Answer<Vec<Vec<String>>> {
    let answer = run_once(&app.folder, &Default::default(), &[b"plugins", b"", path.as_bytes(), b""])?;
    Ok(text(answer.first()).lines().map(|l| l.split('\t').map(str::to_owned).collect()).collect())
}

#[tauri::command(async)]
pub fn stop_script(app: State<App>) {
    if let Some(mut child) = app.running.lock().take() {
        let _ = child.kill();
        let _ = child.wait();
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn downloads_get_a_safe_name() {
        let url = |u: &str| reqwest::Url::parse(u).unwrap();
        assert_eq!(file_name(&url("https://a.b/c/mod-1.0.jar?x=1"), None), "mod-1.0.jar");
        assert_eq!(file_name(&url("https://a.b/get"), Some("attachment; filename=\"x/../real.jar\"; a=b")), "real.jar");
        assert_eq!(file_name(&url("https://a.b/"), None), "download.jar");
    }

    #[test]
    fn answers_of_tools_are_read() {
        let found = changes(vec![b"note".to_vec(), b"a\tb\n".to_vec(), b"c\ta\tb\n".to_vec(), b"a.class".to_vec(), vec![], b"b.class".to_vec(), vec![1]]);
        assert_eq!((found.note.as_str(), found.table["a"].as_str(), found.files.len()), ("note", "b", 2));
    }
}
