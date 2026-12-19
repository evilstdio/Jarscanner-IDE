mod api;
mod classfile;
mod helper;
mod salvage;
mod tools;
mod workspace;

use helper::{text, Helper, Running};
use parking_lot::Mutex;
use serde::Serialize;
use serde_json::Value;
use std::{
    collections::HashMap,
    path::{Path, PathBuf},
    sync::Arc,
    time::Duration,
};
use tauri::{AppHandle, Manager, State};
use workspace::{is_axml, Changes, Content, Files, Hit, TextUse, Tree, Workspace};

type Answer<T> = Result<T, String>;

#[derive(Clone)]
struct App {
    workspace: Arc<Mutex<Option<Workspace>>>,
    helper: Arc<Mutex<Helper>>,
                                                  
    folder: PathBuf,
                                       
    other: Arc<Mutex<Option<Arc<Files>>>>,
    running: Running,
}

impl App {
    fn with<T>(&self, work: impl FnOnce(&mut Workspace) -> Answer<T>) -> Answer<T> {
        work(self.workspace.lock().as_mut().ok_or("Open a JAR first.")?)
    }
}

const BUILD_TIME: Duration = Duration::from_secs(180);

#[derive(Serialize)]
struct Code {
    text: String,
    lines: String,
    engine: String,
                                                    
    edited: bool,
    note: String,
}

#[derive(Serialize)]
struct Issue {
    severity: String,
    path: String,
    line: u32,
    from: u32,
    to: u32,
    message: String,
}

#[derive(Serialize)]
struct Build {
    ok: bool,
    issues: Vec<Issue>,
    built: usize,
    guessed: String,
    java: String,
    tree: Option<Tree>,
}

#[derive(Serialize)]
struct Edit {
    path: String,
    note: String,
    tree: Tree,
}

#[tauri::command(async)]
fn open_jar(app: State<App>, path: String) -> Answer<Tree> {
    tools::show(&app, Workspace::open(Path::new(&path))?)
}

#[tauri::command(async)]
fn close_jar(app: State<App>) {
    *app.workspace.lock() = None;
}

fn decompile_with(helper: &Mutex<Helper>, files: &Arc<Files>, engine: &str, path: &str, seconds: u64, options: &str) -> Answer<(String, String)> {
    let request: [&[u8]; 4] = [b"decompile", engine.as_bytes(), path.as_bytes(), options.as_bytes()];
    let answer = helper.lock().call(files, &request, Duration::from_secs(seconds.clamp(5, 600)))?;
    Ok((text(answer.first()), text(answer.get(1))))
}

#[tauri::command(async)]
fn decompile(app: State<App>, path: String, engine: String, fallback: bool, seconds: u64, options: HashMap<String, String>) -> Answer<Code> {
    let chosen = |name: &str| options.get(name).map_or("", String::as_str);
                                     
    let key = format!("{engine}\n{}", chosen(&engine));
    let (files, class) = {
        let guard = app.workspace.lock();
        let workspace = guard.as_ref().ok_or("Open a JAR first.")?;
        if let Some(source) = workspace.source(&path) {
            return Ok(Code { text: source.into(), lines: String::new(), engine: String::new(), edited: true, note: String::new() });
        }
        if let Some((text, lines)) = workspace.cached(&path, &key) {
            return Ok(Code { text, lines, engine, edited: false, note: String::new() });
        }
        let files = workspace.files();
        let class = files.get(&path).cloned().ok_or("This class is no longer in the JAR.")?;
        (files, class)
    };
    let mut engines = vec![engine.as_str()];
    if fallback {
        engines.extend(["Vineflower", "CFR", "Procyon"].into_iter().filter(|e| *e != engine));
    }
    let mut first = None;
    for name in engines {
        match decompile_with(&app.helper, &files, name, &path, seconds, chosen(name)) {
            Ok((source, lines)) => {
                if let Some(workspace) = app.workspace.lock().as_mut() {
                    workspace.remember_source(&path, class, &key, &source, &lines);
                }
                let note = first.map_or(String::new(), |e| format!("{engine} failed, so {name} was used. {e}"));
                return Ok(Code { text: source, lines, engine: name.into(), edited: false, note });
            }
            Err(error) => {
                first.get_or_insert(error);
            }
        }
    }
    Err(first.unwrap_or_default())
}

#[tauri::command(async)]
fn bytecode(app: State<App>, path: String) -> Answer<Code> {
    let files = app.with(|w| Ok(w.files()))?;
    if !files.contains_key(&path) {
        return Err("Build this class first to see its bytecode.".into());
    }
    let answer = app.helper.lock().call(&files, &[b"bytecode", path.as_bytes()], Duration::from_secs(60))?;
    Ok(Code { text: text(answer.first()), lines: text(answer.get(1)), engine: String::new(), edited: false, note: String::new() })
}

                                                             
#[tauri::command(async)]
fn original(app: State<App>, path: String, engine: String, seconds: u64) -> Answer<String> {
    if !path.ends_with(".class") {
        return app.with(|w| Ok(w.original_text(&path).unwrap_or_default()));
    }
    let family = app.with(|w| Ok(w.original_family(&path)))?;
    if family.is_empty() {
        return Ok(String::new());
    }
                                                                             
    let mut files = (*app.with(|w| Ok(w.files()))?).clone();
    for (name, data) in family {
        files.insert(format!("original!/{name}"), data);
    }
    Ok(decompile_with(&app.helper, &Arc::new(files), &engine, &format!("original!/{path}"), seconds, "")?.0)
}

#[tauri::command(async)]
fn read_file(app: State<App>, path: String) -> Answer<Content> {
    let files = app.with(|w| Ok(w.files()))?;
    if let Some(data) = files.get(&path).filter(|d| is_axml(d)) {
        if let Ok(answer) = app.helper.lock().ask(&[b"axml", data], Duration::from_secs(30)) {
            return Ok(Content::Text { text: text(answer.first()), readonly: true });
        }
    }
    app.with(|w| w.read(&path))
}

#[tauri::command(async)]
fn write_file(app: State<App>, path: String, text: String) -> Answer<Tree> {
    app.with(|w| {
        if path.ends_with(".class") {
            w.write_source(&path, text);
        } else {
            w.write_text(&path, text)?;
        }
        Ok(w.tree())
    })
}

#[tauri::command(async)]
fn create(app: State<App>, path: String) -> Answer<Edit> {
    app.with(|w| Ok(Edit { path: w.create(&path)?, note: String::new(), tree: w.tree() }))
}

#[tauri::command(async)]
fn delete(app: State<App>, paths: Vec<String>) -> Answer<Tree> {
    app.with(|w| {
        w.delete(&paths)?;
        Ok(w.tree())
    })
}

#[tauri::command(async)]
fn duplicate(app: State<App>, path: String, source: Option<String>) -> Answer<Edit> {
    app.with(|w| {
        let path = match source {
            Some(source) => w.duplicate_class(&path, &source)?,
            None => w.duplicate(&path)?,
        };
        Ok(Edit { path, note: String::new(), tree: w.tree() })
    })
}

#[tauri::command(async)]
fn rename(app: State<App>, from: String, to: String) -> Answer<Edit> {
    let (files, table, names) = app.with(|w| {
        let table = w.rename_table(&from, &to)?;
        if !table.is_empty() && !w.drafts().is_empty() {
            return Err("Build your edits first, so every use of this name can be updated.".into());
        }
        Ok((w.files(), table, w.names()))
    })?;
    let mut changes = Changes::default();
    if !table.is_empty() {
        let list: String = table.iter().map(|(a, b)| format!("c\t{a}\t{b}\n")).collect();
        changes = tools::rename_classes(&app, &files, &names, &list)?;
    }
    app.with(|w| {
        if !Arc::ptr_eq(&w.files(), &files) {
            return Err("The JAR changed while renaming. Try again.".into());
        }
        let mut note = changes.note.trim_end().replace('\n', ", ");
        let (path, mentions) = w.rename(&from, &to, changes)?;
        if mentions > 0 {
            note += &format!(", {mentions} text file{} updated", if mentions == 1 { "" } else { "s" });
        }
        Ok(Edit { path, note, tree: w.tree() })
    })
}

#[tauri::command(async)]
fn undo(app: State<App>) -> Answer<Edit> {
    app.with(|w| Ok(Edit { note: w.undo()?, path: String::new(), tree: w.tree() }))
}

#[tauri::command(async)]
fn revert(app: State<App>, path: String) -> Answer<Tree> {
    app.with(|w| {
        w.revert(&path)?;
        Ok(w.tree())
    })
}

#[tauri::command(async)]
fn build(app: State<App>, java: String) -> Answer<Build> {
    let (files, drafts) = app.with(|w| Ok((w.files(), w.drafts())))?;
    if drafts.is_empty() {
        return Ok(Build { ok: true, issues: vec![], built: 0, guessed: "0".into(), java: String::new(), tree: None });
    }
    let mut request: Vec<&[u8]> = vec![b"compile", java.as_bytes()];
    for (path, source) in &drafts {
        request.push(path.as_bytes());
        request.push(source.as_bytes());
    }
    let mut answer = app.helper.lock().call(&files, &request, BUILD_TIME)?.into_iter();
    let issues: Vec<Issue> = text(answer.next().as_ref())
        .lines()
        .filter_map(|line| {
            let mut part = line.splitn(6, '\t');
            Some(Issue {
                severity: part.next()?.into(),
                path: part.next()?.into(),
                line: part.next()?.parse().ok()?,
                from: part.next()?.parse().ok()?,
                to: part.next()?.parse().ok()?,
                message: part.next()?.into(),
            })
        })
        .collect();
    let guessed = text(answer.next().as_ref());
    let java = text(answer.next().as_ref());
    let mut classes = Vec::new();
    while let (Some(path), Some(data)) = (answer.next(), answer.next()) {
        classes.push((text(Some(&path)), data));
    }
                                                                                             
    let mut issues = issues;
    for (path, _) in &drafts {
        if !issues.iter().any(|i| i.severity == "error") && !classes.iter().any(|c| c.0 == *path) {
            let name = path.trim_end_matches(".class").rsplit('/').next().unwrap_or_default().to_owned();
            let message = format!("This file has to contain a class named {name}. Rename the file to change its name.");
            issues.push(Issue { severity: "error".into(), path: path.clone(), line: 1, from: 1, to: 2, message });
        }
    }
    let ok = !issues.iter().any(|i| i.severity == "error");
    let built = drafts.len();
    let tree = app.with(|w| {
        if ok {
            w.apply_build(&drafts, classes);
        }
        Ok(w.tree())
    })?;
    Ok(Build { ok, issues, built, guessed, java, tree: Some(tree) })
}

#[tauri::command(async)]
fn is_signed(app: State<App>) -> Answer<bool> {
    app.with(|w| Ok(w.signed()))
}

#[tauri::command(async)]
fn save_copy(app: State<App>, path: String, drop_signatures: bool) -> Answer<Tree> {
    let dex = tools::make_dex(&app)?;
    app.with(|w| {
        let target = PathBuf::from(&path);
        let same = match (std::fs::canonicalize(&target), std::fs::canonicalize(&w.path)) {
            (Ok(a), Ok(b)) => a == b,
            _ => false,
        };
        if same {
            return Err("The original file is never overwritten. Choose another name.".into());
        }
        let bytes = w.export(drop_signatures, &dex)?;
        let part = target.with_extension("jar.part");
        let written = std::fs::write(&part, bytes).and_then(|()| std::fs::rename(&part, &target));
        if let Err(error) = written {
            let _ = std::fs::remove_file(&part);
            return Err(format!("Could not save: {error}"));
        }
        w.mark_saved();
        Ok(w.tree())
    })
}

                                                         
#[tauri::command(async)]
fn export_file(app: State<App>, path: String, to: String) -> Answer<()> {
    let files = app.with(|w| Ok(w.files()))?;
    let data = files.get(&path).ok_or("This file is no longer in the JAR.")?;
    std::fs::write(to, data).map_err(|e| format!("Could not save: {e}"))
}

#[tauri::command(async)]
fn search(app: State<App>, query: String, case: bool, word: bool, regex: bool) -> Answer<Vec<Hit>> {
    app.with(|w| w.search(&query, case, word, regex))
}

#[tauri::command(async)]
fn usages(app: State<App>, name: String) -> Answer<Vec<Hit>> {
    app.with(|w| Ok(w.usages(&name)))
}

#[tauri::command(async)]
fn strings(app: State<App>) -> Answer<Vec<TextUse>> {
    app.with(|w| Ok(w.strings()))
}

#[tauri::command(async)]
fn set_libraries(app: State<App>, paths: Vec<String>) -> Answer<String> {
    let jars = paths
        .iter()
        .map(|p| std::fs::read(p).map_err(|e| format!("Can't open {p}: {e}")))
        .collect::<Answer<Vec<_>>>()?;
    app.helper.lock().set_libraries(jars)
}

#[tauri::command]
async fn scan(app: State<'_, App>) -> Answer<Value> {
    let key = api::key().ok_or("Add your Jarscanner API key first.")?;
    let (name, bytes) = app.with(|w| Ok((w.name(), w.bytes.clone())))?;
    api::scan(&key, &name, bytes).await
}

#[tauri::command(async)]
fn has_key() -> bool {
    api::key().is_some()
}

#[tauri::command]
async fn account() -> Answer<Value> {
    api::account(&api::key().ok_or("Add your Jarscanner API key first.")?).await
}

                                                     
#[tauri::command]
async fn save_key(key: String) -> Answer<Value> {
    let key = key.trim();
    let account = api::account(key).await?;
    api::save_key(key)?;
    Ok(account)
}

#[tauri::command(async)]
fn forget_key() -> Answer<()> {
    api::forget_key()
}

fn settings_file(app: &AppHandle) -> Answer<PathBuf> {
    Ok(app.path().app_config_dir().map_err(|e| e.to_string())?.join(if cfg!(debug_assertions) { "settings-dev.json" } else { "settings.json" }))
}

#[tauri::command(async)]
fn load_settings(app: AppHandle) -> Value {
    let read = || serde_json::from_slice(&std::fs::read(settings_file(&app).ok()?).ok()?).ok();
    read().unwrap_or(Value::Null)
}

#[tauri::command(async)]
fn save_settings(app: AppHandle, settings: Value) -> Answer<()> {
    let file = settings_file(&app)?;
    let write = || {
        std::fs::create_dir_all(file.parent().unwrap_or(Path::new(".")))?;
        let part = file.with_extension("part");
        std::fs::write(&part, serde_json::to_vec_pretty(&settings)?)?;
        std::fs::rename(&part, &file)
    };
    write().map_err(|e: std::io::Error| format!("Settings could not be saved: {e}"))
}

                                                                  
#[tauri::command]
fn start_file() -> Option<String> {
    let path = PathBuf::from(std::env::args_os().nth(1)?);
    path.is_file().then(|| std::path::absolute(&path).unwrap_or(path).to_string_lossy().into_owned())
}

#[cfg_attr(mobile, tauri::mobile_entry_point)]
pub fn run() {
    #[cfg(target_os = "linux")]
    if Path::new("/proc/driver/nvidia").exists() && std::env::var_os("WEBKIT_DISABLE_DMABUF_RENDERER").is_none() {
        std::env::set_var("WEBKIT_DISABLE_DMABUF_RENDERER", "1");
    }
    tauri::Builder::default()
        .plugin(tauri_plugin_dialog::init())
        .setup(|app| {
                                                                               
            let folder = dunce::simplified(&app.path().resource_dir()?).to_owned();
            let helper = Arc::new(Mutex::new(Helper::new(folder.clone())));
            app.manage(App { workspace: Arc::default(), helper: helper.clone(), folder, other: Arc::default(), running: Arc::default() });
                                                                                                    
            std::thread::spawn(move || drop(helper.lock().start()));
            Ok(())
        })
        .invoke_handler(tauri::generate_handler![
            open_jar, close_jar, decompile, bytecode, original, read_file, write_file, create, delete, duplicate, rename,
            undo, revert, build, is_signed, save_copy, export_file, search, usages, strings, set_libraries, scan, has_key,
            account, save_key, forget_key, load_settings, save_settings, start_file,
            tools::tool, tools::apply, tools::import_names, tools::export_names, tools::similar, tools::other_source,
            tools::open_link, tools::programs, tools::open_program, tools::send_changes, tools::scripts, tools::save_script,
            tools::delete_script, tools::run_script, tools::run_plugin, tools::plugins, tools::stop_script
        ])
        .run(tauri::generate_context!())
        .expect("the window could not be opened");
}
