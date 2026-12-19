                                                                                                                      
                                                                       

use crate::{
    classfile::{is_class, Pool},
    salvage,
};
use regex::{Regex, RegexBuilder};
use serde::Serialize;
use std::{
    collections::{BTreeMap, BTreeSet, HashMap},
    io::{Cursor, Read, Write},
    path::{Path, PathBuf},
    sync::Arc,
};
use zip::{write::SimpleFileOptions, CompressionMethod, ZipArchive, ZipWriter};

pub type Data = Arc<[u8]>;
pub type Files = BTreeMap<String, Data>;

const MAX_ENTRIES: usize = 100_000;
const MAX_TOTAL: u64 = 2 * 1024 * 1024 * 1024;
const MAX_FILE: u64 = 512 * 1024 * 1024;
const MAX_DEPTH: usize = 4;
const MAX_UNDO: usize = 50;
const MAX_HITS: usize = 2000;
const MAX_TEXT: usize = 8 * 1024 * 1024;

struct Origin {
    data: Data,
    index: usize,
    stored: bool,
}

#[derive(Clone)]
pub struct Source {
    pub text: String,
                                                                                      
    built: Option<Data>,
}

#[derive(Clone)]
struct State {
    files: Arc<Files>,
    folders: Arc<BTreeSet<String>>,
    sources: BTreeMap<String, Source>,
                                                                                        
    names: Arc<String>,
}

                                                                       
#[derive(Default)]
pub struct Changes {
    pub note: String,
                                                             
    pub table: BTreeMap<String, String>,
    pub names: String,
    pub files: Vec<(String, Vec<u8>)>,
}

struct Cached {
    class: Data,
    engine: String,
    source: String,
    lines: String,
}

pub struct Workspace {
                                                       
    pub path: PathBuf,
    title: String,
    pub bytes: Data,
                                                      
    sent: Option<Arc<Files>>,
    state: State,
    original_folders: Arc<BTreeSet<String>>,
    originals: BTreeMap<String, Origin>,
    containers: BTreeSet<String>,
    undo: Vec<(String, State)>,
                                      
    steps: usize,
    cache: HashMap<String, Cached>,
    unreadable: Vec<String>,
    saved: State,
}

#[derive(Serialize)]
pub struct Entry {
    path: String,
    size: usize,
                                                                                            
    state: &'static str,
}

#[derive(Serialize)]
pub struct Tree {
    name: String,
    path: String,
    size: usize,
    entries: Vec<Entry>,
    folders: Vec<String>,
    containers: Vec<String>,
    unreadable: Vec<String>,
    changes: Vec<Change>,
    unsaved: bool,
    undo: Option<String>,
    steps: usize,
                                                          
    live: bool,
                                                                   
    unsent: usize,
                                                                    
    named: bool,
    android: bool,
}

#[derive(Serialize, Debug, PartialEq)]
pub struct Change {
    pub path: String,
    pub kind: &'static str,
}

#[derive(Serialize)]
pub struct Hit {
    path: String,
    kind: &'static str,
    text: String,
    line: usize,
}

#[derive(Serialize)]
pub struct TextUse {
    text: String,
    files: Vec<String>,
}

#[derive(Serialize)]
#[serde(tag = "kind", rename_all = "lowercase")]
pub enum Content {
    Text { text: String, readonly: bool },
    Image { url: String },
    Binary { hex: String, size: usize },
}

pub fn archive_of(path: &str) -> &str {
    path.rfind("!/").map_or("", |end| &path[..end + 2])
}

fn inner(path: &str) -> &str {
    &path[archive_of(path).len()..]
}

fn stem(path: &str) -> &str {
    path.strip_suffix(".class").unwrap_or(path)
}

                                      
fn outer(path: &str) -> Option<String> {
    let name = path.rfind('/').map_or(0, |i| i + 1);
    let dollar = path[name..].find('$').filter(|i| *i > 0)?;
    path.ends_with(".class").then(|| format!("{}.class", &path[..name + dollar]))
}

                                                                                        
fn clean(raw: &str) -> String {
    raw.replace('\\', "/")
        .split('/')
        .filter(|part| !part.is_empty() && *part != ".")
        .map(|part| part.chars().map(|c| if c.is_control() { '\u{FFFD}' } else { c }).collect::<String>())
        .collect::<Vec<_>>()
        .join("/")
}

struct Loader {
    files: Files,
    folders: BTreeSet<String>,
    originals: BTreeMap<String, Origin>,
    containers: BTreeSet<String>,
    unreadable: Vec<String>,
    total: u64,
}

impl Loader {
    fn load(&mut self, prefix: &str, bytes: &Data, depth: usize) -> Result<(), String> {
        let mut zip = salvage::open(bytes).ok_or("damaged")?;
        for index in 0..zip.len() {
            if self.files.len() >= MAX_ENTRIES {
                return Err(format!("This JAR has more than {MAX_ENTRIES} files."));
            }
            let (raw, folder, method) = match zip.by_index_raw(index) {
                Ok(entry) => (entry.name().to_owned(), is_folder_entry(&entry), entry.compression()),
                Err(_) => continue,
            };
            let name = clean(&raw);
            if name.is_empty() {
                continue;
            }
            let mut key = format!("{prefix}{name}");
            if folder {
                self.folders.insert(key);
                continue;
            }
            while self.files.contains_key(&key) {
                key.push('\'');
            }
            let data: Data = match read_entry(&mut zip, index, (MAX_TOTAL - self.total).min(MAX_FILE)) {
                Ok(data) => data.into(),
                Err(Problem::TooBig) => return Err("This JAR unpacks to more than 2 GB, or has a file over 512 MB.".into()),
                Err(Problem::Damaged) => {
                    self.unreadable.push(key);
                    continue;
                }
            };
            self.total += data.len() as u64;
            let nested = data.starts_with(b"PK\x03\x04") && depth < MAX_DEPTH && {
                let lower = name.to_ascii_lowercase();
                [".jar", ".war", ".zip", ".ear", ".jmod"].iter().any(|end| lower.ends_with(end))
            };
            self.originals.insert(key.clone(), Origin { data: data.clone(), index, stored: method == CompressionMethod::Stored });
            self.files.insert(key.clone(), data.clone());
            if nested {
                let before = self.files.len();
                match self.load(&format!("{key}!/"), &data, depth + 1) {
                    Ok(()) => {
                        self.containers.insert(key);
                    }
                    Err(error) if self.files.len() > before => return Err(error),
                    Err(_) => {}                                                     
                }
            }
        }
        Ok(())
    }
}

                                                                                                                              
fn is_folder_entry<R: Read>(entry: &zip::read::ZipFile<R>) -> bool {
    entry.name().ends_with('/') && entry.size() == 0 && entry.compressed_size() <= 2
}

pub fn is_dex(data: &[u8]) -> bool {
    data.starts_with(b"dex\n")
}

                                     
pub fn is_axml(data: &[u8]) -> bool {
    data.starts_with(&[3, 0, 8, 0])
}

enum Problem {
    TooBig,
    Damaged,
}

                                                                                                             
fn read_entry(zip: &mut ZipArchive<Cursor<Data>>, index: usize, limit: u64) -> Result<Vec<u8>, Problem> {
    let mut raw = Vec::new();
    let method = {
        let mut entry = zip.by_index_raw(index).map_err(|_| Problem::Damaged)?;
        let method = entry.compression();
        entry.by_ref().take(limit + 1).read_to_end(&mut raw).map_err(|_| Problem::Damaged)?;
        method
    };
    let mut data = Vec::new();
    match method {
        CompressionMethod::Stored => data = raw,
        CompressionMethod::Deflated => {
            let result = flate2::read::DeflateDecoder::new(&raw[..]).take(limit + 1).read_to_end(&mut data);
            if result.is_err() && data.is_empty() {
                return Err(Problem::Damaged);
            }
        }
        _ => {
            let entry = zip.by_index(index).map_err(|_| Problem::Damaged)?;
            entry.take(limit + 1).read_to_end(&mut data).map_err(|_| Problem::Damaged)?;
        }
    }
    if data.len() as u64 > limit {
        return Err(Problem::TooBig);
    }
    Ok(data)
}

impl Workspace {
    pub fn open(path: &Path) -> Result<Self, String> {
        let size = std::fs::metadata(path).map_err(|e| format!("Can't open this file: {e}"))?.len();
        if size > MAX_TOTAL {
            return Err("This file is over 2 GB.".into());
        }
        let bytes: Data = std::fs::read(path).map_err(|e| format!("Can't open this file: {e}"))?.into();
        let name = path.file_name().map_or_else(String::new, |n| n.to_string_lossy().into_owned());
        Self::from_bytes(path.to_owned(), name, bytes)
    }

    pub fn from_bytes(path: PathBuf, title: String, bytes: Data) -> Result<Self, String> {
        let mut loader = Loader {
            files: Files::new(),
            folders: BTreeSet::new(),
            originals: BTreeMap::new(),
            containers: BTreeSet::new(),
            unreadable: Vec::new(),
            total: 0,
        };
        if is_class(&bytes) {
            let name = Pool::read(&bytes).and_then(|p| p.this_name()).map_or(title.clone(), |n| format!("{}.class", clean(&n)));
            loader.originals.insert(name.clone(), Origin { data: bytes.clone(), index: 0, stored: false });
            loader.files.insert(name, bytes.clone());
        } else if is_dex(&bytes) {
            loader.originals.insert("classes.dex".into(), Origin { data: bytes.clone(), index: 0, stored: true });
            loader.files.insert("classes.dex".into(), bytes.clone());
        } else {
            loader.load("", &bytes, 0).map_err(|e| match e.as_str() {
                text if text.starts_with("This JAR") => e,
                _ => "This isn't a JAR or ZIP file, or it is too damaged to open.".to_owned(),
            })?;
        }
        let state = State { files: Arc::new(loader.files), folders: Arc::new(loader.folders), sources: BTreeMap::new(), names: Arc::default() };
        Ok(Self {
            path,
            title,
            sent: None,
            bytes,
            saved: state.clone(),
            original_folders: state.folders.clone(),
            state,
            originals: loader.originals,
            containers: loader.containers,
            undo: Vec::new(),
            steps: 0,
            cache: HashMap::new(),
            unreadable: loader.unreadable,
        })
    }

    pub fn name(&self) -> String {
        self.title.clone()
    }

    pub fn names(&self) -> Arc<String> {
        self.state.names.clone()
    }

                                                                
    pub fn dex_files(&self) -> Vec<(String, Data)> {
        self.state.files.iter().filter(|(_, d)| is_dex(d)).map(|(p, d)| (p.clone(), d.clone())).collect()
    }

                                                                   
    pub fn add_dex(&mut self, path: &str, classes: Vec<(String, Vec<u8>)>) {
        for (name, data) in classes {
            let data: Data = data.into();
            let key = format!("{path}!/{}", clean(&name));
            self.originals.insert(key.clone(), Origin { data: data.clone(), index: usize::MAX, stored: false });
            self.files_mut().insert(key, data);
        }
        self.containers.insert(path.to_owned());
        self.saved = self.state.clone();
    }

                                                                                                                
    pub fn changed_dex(&self) -> Vec<(String, Data, Vec<(String, Data)>)> {
        let mut found = Vec::new();
        for (path, data) in self.dex_files() {
            let prefix = format!("{path}!/");
            if !self.containers.contains(&path) || !self.changed_inside(&prefix) {
                continue;
            }
            let mut classes = Vec::new();
            for (file, now) in self.state.files.range(prefix.clone()..).take_while(|(p, _)| p.starts_with(&prefix)) {
                if is_class(now) && !self.originals.get(file).is_some_and(|o| same(&o.data, now)) {
                    classes.push((file[prefix.len()..].to_owned(), now.clone()));
                }
            }
            for (file, _) in self.originals.range(prefix.clone()..).take_while(|(p, _)| p.starts_with(&prefix)) {
                if !self.state.files.contains_key(file) {
                    classes.push((file[prefix.len()..].to_owned(), Data::from([])));
                }
            }
            found.push((path, data, classes));
        }
        found
    }

    pub fn set_live(&mut self) {
        self.sent = Some(self.files());
    }

    pub fn is_live(&self) -> bool {
        self.sent.is_some()
    }

    pub fn mark_sent(&mut self, files: Arc<Files>) {
        self.sent = Some(files);
    }

                                                              
    pub fn unsent(&self) -> Vec<(String, Data)> {
        let Some(sent) = &self.sent else { return Vec::new() };
        if Arc::ptr_eq(sent, &self.state.files) {
            return Vec::new();
        }
        self.state
            .files
            .iter()
            .filter(|(p, d)| is_class(d) && !sent.get(*p).is_some_and(|old| same(old, d)))
            .map(|(p, d)| (p.clone(), d.clone()))
            .collect()
    }

    pub fn files(&self) -> Arc<Files> {
        self.state.files.clone()
    }

    fn files_mut(&mut self) -> &mut Files {
        Arc::make_mut(&mut self.state.files)
    }

    pub fn tree(&self) -> Tree {
        let mut entries: Vec<Entry> = self
            .state
            .files
            .iter()
            .map(|(path, data)| Entry {
                path: path.clone(),
                size: data.len(),
                state: if self.draft(path).is_some() {
                    "edited"
                } else {
                    match self.originals.get(path) {
                        None => "added",
                        Some(origin) if same(&origin.data, data) => "",
                        Some(_) => "modified",
                    }
                },
            })
            .collect();
        for (path, source) in &self.state.sources {
            if !self.state.files.contains_key(path) {
                entries.push(Entry { path: path.clone(), size: source.text.len(), state: "added" });
            }
        }
        Tree {
            name: self.name(),
            path: self.path.to_string_lossy().into_owned(),
            size: self.bytes.len(),
            entries,
            folders: self.state.folders.iter().cloned().collect(),
            containers: self.containers.iter().cloned().collect(),
            unreadable: self.unreadable.clone(),
            changes: self.changes(),
            unsaved: self.unsaved(),
            undo: self.undo.last().map(|u| u.0.clone()),
            steps: self.steps,
            live: self.sent.is_some(),
            unsent: self.unsent().len(),
            named: !self.state.names.is_empty(),
            android: self.state.files.values().any(|d| is_dex(d)),
        }
    }

                                                          
    fn unsaved(&self) -> bool {
        self.state.sources.values().any(|s| s.built.is_none())
            || (!Arc::ptr_eq(&self.state.files, &self.saved.files) && self.state.files != self.saved.files)
            || self.state.folders != self.saved.folders
    }

    pub fn mark_saved(&mut self) {
        self.saved = self.state.clone();
    }

    pub fn changes(&self) -> Vec<Change> {
        let mut found: BTreeMap<String, &'static str> = BTreeMap::new();
        for (path, data) in self.state.files.iter() {
            match self.originals.get(path) {
                None => drop(found.insert(path.clone(), "added")),
                Some(origin) if !same(&origin.data, data) => drop(found.insert(path.clone(), "modified")),
                _ => {}
            }
        }
        for path in self.originals.keys() {
            if !self.state.files.contains_key(path) {
                found.insert(path.clone(), "deleted");
            }
        }
        for (path, source) in &self.state.sources {
            if source.built.is_none() {
                found.insert(path.clone(), if self.state.files.contains_key(path) { "edited" } else { "new" });
            }
        }
                                                              
        let hidden: Vec<String> =
            found.keys().filter(|p| outer(p).is_some_and(|o| found.contains_key(&o))).cloned().collect();
        for path in hidden {
            found.remove(&path);
        }
        found.into_iter().map(|(path, kind)| Change { path, kind }).collect()
    }

    fn remember(&mut self, label: String) {
        self.steps += 1;
        self.undo.push((label, self.state.clone()));
        if self.undo.len() > MAX_UNDO {
            self.undo.remove(0);
        }
    }

    pub fn undo(&mut self) -> Result<String, String> {
        let (label, mut state) = self.undo.pop().ok_or("There is nothing to undo.")?;
                                                                              
        for (path, source) in &self.state.sources {
            if state.sources.contains_key(path) || state.files.contains_key(path) {
                state.sources.insert(path.clone(), source.clone());
            }
        }
        self.state = state;
        Ok(label)
    }

                        

                                                                            
    pub fn source(&self, path: &str) -> Option<&str> {
        let source = self.state.sources.get(path)?;
        match &source.built {
            None => Some(&source.text),
            Some(class) => self.state.files.get(path).filter(|now| Arc::ptr_eq(now, class)).map(|_| source.text.as_str()),
        }
    }

    pub fn draft(&self, path: &str) -> Option<&str> {
        self.state.sources.get(path).filter(|s| s.built.is_none()).map(|s| s.text.as_str())
    }

    pub fn drafts(&self) -> Vec<(String, String)> {
        self.state.sources.iter().filter(|(_, s)| s.built.is_none()).map(|(p, s)| (p.clone(), s.text.clone())).collect()
    }

    pub fn cached(&self, path: &str, engine: &str) -> Option<(String, String)> {
        let class = self.state.files.get(path)?;
        let hit = self.cache.get(path).filter(|c| c.engine == engine && Arc::ptr_eq(&c.class, class))?;
        Some((hit.source.clone(), hit.lines.clone()))
    }

    pub fn remember_source(&mut self, path: &str, class: Data, engine: &str, source: &str, lines: &str) {
        let entry = Cached { class, engine: engine.into(), source: source.into(), lines: lines.into() };
        self.cache.insert(path.to_owned(), entry);
    }

                                                                             
    pub fn original_family(&self, path: &str) -> Vec<(String, Data)> {
        let inner = format!("{}$", stem(path));
        self.originals
            .iter()
            .filter(|(p, _)| *p == path || (p.starts_with(&inner) && p.ends_with(".class") && !p[inner.len()..].contains('/')))
            .map(|(p, o)| (p.clone(), o.data.clone()))
            .collect()
    }

    pub fn original_text(&self, path: &str) -> Option<String> {
        self.originals.get(path).map(|o| decode_text(&o.data).unwrap_or_default().0)
    }

    pub fn read(&self, path: &str) -> Result<Content, String> {
        let data = self.state.files.get(path).ok_or("This file is no longer in the JAR.")?;
        let lower = path.to_ascii_lowercase();
        let image = [(".png", "png"), (".jpg", "jpeg"), (".jpeg", "jpeg"), (".gif", "gif"), (".webp", "webp"), (".bmp", "bmp"), (".ico", "x-icon")]
            .iter()
            .find(|(end, _)| lower.ends_with(end));
        if let Some((_, kind)) = image.filter(|_| data.len() < 32 * 1024 * 1024) {
            use base64::{engine::general_purpose::STANDARD, Engine};
            return Ok(Content::Image { url: format!("data:image/{kind};base64,{}", STANDARD.encode(data)) });
        }
        if data.len() <= MAX_TEXT {
            if let Some((text, utf8)) = decode_text(data) {
                return Ok(Content::Text { text, readonly: !utf8 });
            }
        }
        Ok(Content::Binary { hex: hex_view(&data[..data.len().min(64 * 1024)]), size: data.len() })
    }

                        

    pub fn write_text(&mut self, path: &str, text: String) -> Result<(), String> {
        if !self.state.files.contains_key(path) {
            return Err("This file is no longer in the JAR.".into());
        }
        let original = self.originals.get(path).filter(|o| *o.data == *text.as_bytes()).map(|o| o.data.clone());
        let data = original.unwrap_or_else(|| text.into_bytes().into());
        self.files_mut().insert(path.to_owned(), data);
        Ok(())
    }

    pub fn write_source(&mut self, path: &str, text: String) {
                                                             
        let unchanged = self.state.files.get(path).is_some_and(|class| {
            self.cache.get(path).is_some_and(|c| Arc::ptr_eq(&c.class, class) && c.source == text)
        });
        if unchanged {
            self.state.sources.remove(path);
        } else {
            self.state.sources.insert(path.to_owned(), Source { text, built: None });
        }
    }

    fn exists(&self, path: &str) -> bool {
        self.state.files.contains_key(path) || self.state.sources.contains_key(path) || self.is_folder(path)
    }

    fn is_folder(&self, path: &str) -> bool {
        let prefix = format!("{path}/");
        self.state.folders.contains(path)
            || self.state.files.range(prefix.clone()..).next().is_some_and(|(p, _)| p.starts_with(&prefix))
            || self.state.folders.range(prefix.clone()..).next().is_some_and(|p| p.starts_with(&prefix))
            || self.state.sources.range(prefix.clone()..).next().is_some_and(|(p, _)| p.starts_with(&prefix))
    }

    fn check_name(&self, path: &str) -> Result<(), String> {
        let name = inner(path);
        if name.is_empty() || name.split('/').any(|part| part.trim().is_empty()) {
            return Err("Type a name.".into());
        }
        if name.split('/').any(|part| part == "." || part == ".." || part.ends_with('.') || part.trim() != part) {
            return Err("That name isn't allowed.".into());
        }
        if let Some(bad) = name.chars().find(|c| "\\:*?\"<>|!".contains(*c) || c.is_control()) {
            return Err(format!("A name can't contain {bad}"));
        }
        if self.exists(path) {
            return Err(format!("{} already exists here.", name.rsplit('/').next().unwrap_or(name)));
        }
        Ok(())
    }

                                                                                                      
    pub fn create(&mut self, path: &str) -> Result<String, String> {
        if let Some(folder) = path.strip_suffix('/') {
            self.check_name(folder)?;
            self.remember(format!("New folder {}", inner(folder)));
            Arc::make_mut(&mut self.state.folders).insert(folder.to_owned());
            return Ok(folder.to_owned());
        }
        if let Some(base) = path.strip_suffix(".java").or_else(|| path.strip_suffix(".class")) {
            let class = format!("{base}.class");
            self.check_name(&class)?;
            let name = inner(base);
            if let Some(part) = name.split('/').find(|part| !is_identifier(part)) {
                return Err(format!("{part} isn't a valid Java name."));
            }
            let (package, simple) = name.rsplit_once('/').unwrap_or(("", name));
            let mut text = String::new();
            if !package.is_empty() {
                text = format!("package {};\n\n", package.replace('/', "."));
            }
            text += &format!("public class {simple} {{\n}}\n");
            self.remember(format!("New file {simple}.java"));
            self.state.sources.insert(class.clone(), Source { text, built: None });
            return Ok(class);
        }
        self.check_name(path)?;
        self.remember(format!("New file {}", inner(path)));
        self.files_mut().insert(path.to_owned(), Vec::new().into());
        Ok(path.to_owned())
    }

                                                                                                          
    fn covers(&self, path: &str) -> Vec<String> {
        let folder = format!("{path}/");
        let nested = format!("{path}!/");
        let inner = path.ends_with(".class").then(|| format!("{}$", stem(path)));
        self.state
            .files
            .keys()
            .chain(self.state.sources.keys())
            .filter(|p| {
                *p == path
                    || p.starts_with(&folder)
                    || p.starts_with(&nested)
                    || inner.as_ref().is_some_and(|i| p.starts_with(i) && p.ends_with(".class") && !p[i.len()..].contains('/'))
            })
            .cloned()
            .collect::<BTreeSet<_>>()
            .into_iter()
            .collect()
    }

    pub fn delete(&mut self, paths: &[String]) -> Result<(), String> {
        let label = match paths {
            [one] => format!("Delete {}", display(one)),
            many => format!("Delete {} items", many.len()),
        };
        self.remember(label);
        for path in paths {
            for file in self.covers(path) {
                self.files_mut().remove(&file);
                self.state.sources.remove(&file);
            }
            let folder = format!("{path}/");
            Arc::make_mut(&mut self.state.folders).retain(|f| f != path && !f.starts_with(&folder));
        }
        Ok(())
    }

    pub fn duplicate(&mut self, path: &str) -> Result<String, String> {
        if path.ends_with(".class") {
            return Err("Duplicate a class from its source instead.".into());
        }
        let data = self.state.files.get(path).cloned().ok_or("Only files can be duplicated.")?;
        let cut = path[path.rfind('/').map_or(0, |i| i + 1)..].rfind('.').filter(|i| *i > 0);
        let cut = cut.map_or(path.len(), |i| i + path.rfind('/').map_or(0, |s| s + 1));
        let copy = (1..)
            .map(|n| if n == 1 { format!("{}-copy{}", &path[..cut], &path[cut..]) } else { format!("{}-copy{n}{}", &path[..cut], &path[cut..]) })
            .find(|p| !self.exists(p))
            .unwrap_or_default();
        self.remember(format!("Duplicate {}", display(path)));
        self.files_mut().insert(copy.clone(), data);
        Ok(copy)
    }

                                                                      
    pub fn duplicate_class(&mut self, path: &str, source: &str) -> Result<String, String> {
        let base = stem(path);
        let simple = &base[base.rfind('/').map_or(0, |i| i + 1)..];
        let copy = (1..)
            .map(|n| if n == 1 { format!("{base}Copy") } else { format!("{base}Copy{n}") })
            .find(|b| !self.exists(&format!("{b}.class")))
            .unwrap_or_default();
        let new = &copy[copy.rfind('/').map_or(0, |i| i + 1)..];
        let word = Regex::new(&format!(r"(^|[^\w$]){}([^\w$]|$)", regex::escape(simple))).map_err(|e| e.to_string())?;
                                                                                
        let swap = |text: &str| word.replace_all(text, |c: &regex::Captures| format!("{}{new}{}", &c[1], &c[2])).into_owned();
        let text = swap(&swap(source));
        self.remember(format!("Duplicate {simple}.java"));
        let class = format!("{copy}.class");
        self.state.sources.insert(class.clone(), Source { text, built: None });
        Ok(class)
    }

                                                                                              
    pub fn rename_table(&self, from: &str, to: &str) -> Result<BTreeMap<String, String>, String> {
        let mut to = to.to_owned();
        if from.ends_with(".class") {
            to = to.strip_suffix(".java").map_or(to.clone(), |base| format!("{base}.class"));
            if !to.ends_with(".class") {
                return Err("A class has to keep the .java ending.".into());
            }
        }
        if archive_of(from) != archive_of(&to) {
            return Err("A file can't be moved to a different JAR.".into());
        }
        self.check_name(&to)?;
        let mut table = BTreeMap::new();
        let container = self.containers.contains(from);
        let prefix_from = format!("{}/", inner(from));
        for path in self.covers(from) {
            if !path.ends_with(".class") || container || archive_of(&path) != archive_of(from) {
                continue;
            }
            let Some(name) = self.state.files.get(&path).and_then(|d| Pool::read(d)).and_then(|p| p.this_name()) else { continue };
            let new = if from.ends_with(".class") {
                let Some(rest) = name.strip_prefix(stem(inner(from))) else { continue };
                format!("{}{rest}", stem(inner(&to)))
            } else {
                let Some(rest) = name.strip_prefix(&prefix_from) else { continue };
                format!("{}/{rest}", inner(&to))
            };
            table.insert(name, new);
        }
        let java = from.ends_with(".class") || !table.is_empty();
        if let Some(part) = inner(&to).split('/').map(stem).find(|part| java && !is_identifier(part)) {
            return Err(format!("{part} isn't a valid Java name."));
        }
        Ok(table)
    }

                                                                                                                      
    pub fn rename(&mut self, from: &str, to: &str, changes: Changes) -> Result<(String, usize), String> {
        let to = if from.ends_with(".class") { format!("{}.class", to.strip_suffix(".java").unwrap_or(stem(to))) } else { to.to_owned() };
        self.remember(format!("Rename {}", display(from)));
        let count = self.put(changes);
                                                                              
        let moved = self.covers(from);
        let target = |path: &str| match path.strip_prefix(stem(from)) {
            Some(rest) if from.ends_with(".class") => format!("{}{rest}", stem(&to)),
            _ => format!("{to}{}", &path[from.len()..]),
        };
        for path in moved {
            if let Some(data) = self.files_mut().remove(&path) {
                self.files_mut().entry(target(&path)).or_insert(data);
            }
            if let Some(source) = self.state.sources.remove(&path).filter(|s| s.built.is_none()) {
                self.state.sources.insert(target(&path), source);
            }
        }
        let folder = format!("{from}/");
        let folders = Arc::make_mut(&mut self.state.folders);
        *folders = folders.iter().map(|f| if f == from || f.starts_with(&folder) { target(f) } else { f.clone() }).collect();
        if self.containers.remove(from) {
            self.containers.insert(to.clone());
        }
        Ok((to, count))
    }

                                                                                                                       
    pub fn apply(&mut self, label: &str, changes: Changes) -> usize {
        if changes.files.is_empty() && changes.table.is_empty() {
            return 0;
        }
        self.remember(label.to_owned());
        self.put(changes)
    }

    fn put(&mut self, changes: Changes) -> usize {
        for (path, _) in changes.files.iter().filter(|(_, data)| data.is_empty()) {
            self.files_mut().remove(path);
        }
        for (path, data) in changes.files.into_iter().filter(|(_, data)| !data.is_empty()) {
            let before = self.originals.get(&path).filter(|o| *o.data == *data).map(|o| o.data.clone());
            self.files_mut().insert(path, before.unwrap_or_else(|| data.into()));
        }
        if !changes.names.is_empty() {
            self.state.names = Arc::new(changes.names);
        }
        let files = &self.state.files;
        self.state.sources.retain(|path, source| source.built.is_none() || files.contains_key(path));
        if changes.table.is_empty() { 0 } else { self.update_mentions(&changes.table) }
    }

                                                                                                  
    fn update_mentions(&mut self, table: &BTreeMap<String, String>) -> usize {
        let names: Regex = Regex::new(r"[\w$]+(?:[./][\w$]+)*").expect("fixed pattern");
        let endings = [".json", ".yml", ".yaml", ".toml", ".properties", ".xml", ".mf", ".cfg", ".txt", ".accesswidener"];
        let mut updates = Vec::new();
        for (path, data) in self.state.files.iter() {
            let lower = path.to_ascii_lowercase();
            let service = lower.contains("meta-inf/services/");
            if !(service || endings.iter().any(|end| lower.ends_with(end))) || data.len() > MAX_TEXT {
                continue;
            }
            let Ok(text) = std::str::from_utf8(data) else { continue };
            let new = names.replace_all(text, |found: &regex::Captures| {
                let word = &found[0];
                let dotted = word.contains('.');
                match table.get(&word.replace('.', "/")) {
                    Some(name) if dotted => name.replace('/', "."),
                    Some(name) if word.contains('/') => name.clone(),
                    _ => word.to_owned(),
                }
            });
            if new != text {
                updates.push((path.clone(), new.into_owned()));
            }
        }
        let count = updates.len();
        for (path, text) in updates {
            self.files_mut().insert(path, text.into_bytes().into());
        }
        count
    }

                                                                                             
    pub fn apply_build(&mut self, drafts: &[(String, String)], classes: Vec<(String, Vec<u8>)>) {
        for (path, _) in drafts {
            for old in self.covers(path) {
                self.files_mut().remove(&old);
            }
        }
        for (path, data) in classes {
            self.files_mut().insert(path, data.into());
        }
        for (path, text) in drafts {
                                                                            
            if let Some(source) = self.state.sources.get_mut(path).filter(|s| s.text == *text) {
                source.built = self.state.files.get(path).cloned();
            }
        }
    }

    pub fn revert(&mut self, path: &str) -> Result<(), String> {
        self.remember(format!("Restore {}", display(path)));
        for file in self.covers(path) {
            self.files_mut().remove(&file);
            self.state.sources.remove(&file);
        }
        let nested = format!("{path}!/");
        let mut back = self.original_family(path);
        back.extend(self.originals.iter().filter(|(p, _)| p.starts_with(&nested)).map(|(p, o)| (p.clone(), o.data.clone())));
        for (file, data) in back {
            self.files_mut().insert(file, data);
        }
        Ok(())
    }

                          

    pub fn search(&self, query: &str, case: bool, word: bool, regex: bool) -> Result<Vec<Hit>, String> {
        let pattern = if regex { query.to_owned() } else { regex::escape(query) };
        let pattern = if word { format!(r"\b(?:{pattern})\b") } else { pattern };
        let find = RegexBuilder::new(&pattern)
            .case_insensitive(!case)
            .size_limit(4 << 20)
            .build()
            .map_err(|_| "That pattern isn't valid.".to_owned())?;
        let mut hits = Vec::new();
        let lines = |hits: &mut Vec<Hit>, path: &str, text: &str| {
            for (number, line) in text.lines().enumerate() {
                if let Some(at) = find.find(line) {
                    hits.push(Hit { path: path.to_owned(), kind: "line", text: excerpt(line, at.start()), line: number + 1 });
                    if hits.len() >= MAX_HITS {
                        return;
                    }
                }
            }
        };
        for (path, source) in &self.state.sources {
            if !self.state.files.contains_key(path) {
                lines(&mut hits, path, &source.text);
            }
        }
        for (path, data) in self.state.files.iter() {
            if hits.len() >= MAX_HITS {
                break;
            }
            if self.containers.contains(path) {
                continue;
            }
            if !is_class(data) {
                if data.len() <= MAX_TEXT {
                    if let Some((text, _)) = decode_text(data) {
                        lines(&mut hits, path, &text);
                    }
                }
                continue;
            }
            let shown = self.source(path).map(str::to_owned).or_else(|| {
                self.cache.get(path).filter(|c| Arc::ptr_eq(&c.class, data)).map(|c| c.source.clone())
            });
            if let Some(text) = shown {
                lines(&mut hits, path, &text);
                continue;
            }
                                                                                                             
            let parent = outer(path).filter(|o| self.state.files.contains_key(o));
            if parent.as_ref().is_some_and(|o| self.source(o).is_some() || self.cache.contains_key(o)) {
                continue;
            }
            let Some(pool) = Pool::read(data) else { continue };
            let target = parent.unwrap_or_else(|| path.clone());
            let mut seen = BTreeSet::new();
            let mut add = |kind: &'static str, text: String| {
                if let Some(at) = find.find(&text) {
                    let text = excerpt(&text, at.start());
                    if seen.insert(text.clone()) && hits.len() < MAX_HITS {
                        hits.push(Hit { path: target.clone(), kind, text, line: 0 });
                    }
                }
            };
            for text in pool.strings() {
                add("string", text);
            }
            for (class, name, _) in pool.members() {
                add("call", format!("{}.{name}", class.replace('/', ".")));
            }
            for class in pool.classes() {
                add("class", class.replace('/', "."));
            }
        }
        Ok(hits)
    }

                                                                 
    pub fn usages(&self, name: &str) -> Vec<Hit> {
        let mut hits = Vec::new();
        for (path, data) in self.state.files.iter() {
            let Some(pool) = Pool::read(data) else { continue };
            let target = outer(path).filter(|o| self.state.files.contains_key(o)).unwrap_or_else(|| path.clone());
            let own = pool.this_name();
            let mut found = BTreeSet::new();
            for (class, member, kind) in pool.members() {
                if member == name {
                    let owner = class.rsplit('/').next().unwrap_or(&class).replace('$', ".");
                    found.insert((if kind.starts_with('(') { "method" } else { "field" }, format!("{owner}.{member}")));
                }
            }
            for class in pool.classes() {
                let simple = class.rsplit(['/', '$']).next().unwrap_or(&class).trim_end_matches(';');
                if simple == name && Some(&class) != own.as_ref() {
                    found.insert(("class", class.trim_start_matches(['[', 'L']).trim_end_matches(';').replace('/', ".")));
                }
            }
            hits.extend(found.into_iter().map(|(kind, text)| Hit { path: target.clone(), kind, text, line: 0 }));
            if hits.len() >= MAX_HITS {
                break;
            }
        }
        hits
    }

                                                                     
    pub fn strings(&self) -> Vec<TextUse> {
        let mut all: BTreeMap<String, BTreeSet<String>> = BTreeMap::new();
        for (path, data) in self.state.files.iter() {
            let Some(pool) = Pool::read(data) else { continue };
            let target = outer(path).filter(|o| self.state.files.contains_key(o)).unwrap_or_else(|| path.clone());
            for text in pool.strings() {
                if !text.trim().is_empty() {
                    let text = if text.chars().count() > 2000 { text.chars().take(2000).collect() } else { text };
                    all.entry(text).or_default().insert(target.clone());
                }
            }
        }
        all.into_iter().take(100_000).map(|(text, files)| TextUse { text, files: files.into_iter().take(50).collect() }).collect()
    }

                       

    pub fn signed(&self) -> bool {
        self.state.files.keys().any(|p| is_signature(p))
    }

                                                                         
    pub fn export(&self, drop_signatures: bool, dex: &HashMap<String, Vec<u8>>) -> Result<Vec<u8>, String> {
        if is_class(&self.bytes) {
            let mut files = self.state.files.values();
            if let (Some(data), None) = (files.next(), files.next()) {
                return Ok(data.to_vec());
            }
            return Err("Open this class inside a JAR to add more files.".into());
        }
        if is_dex(&self.bytes) {
            if self.state.files.keys().any(|p| archive_of(p).is_empty() && p != "classes.dex") {
                return Err("A dex file can only hold classes.".into());
            }
            let data = self.state.files.get("classes.dex").ok_or("The dex file was deleted.")?;
            return Ok(dex.get("classes.dex").cloned().unwrap_or_else(|| data.to_vec()));
        }
        let drop_signatures = drop_signatures && !self.changes().is_empty();
        self.pack("", &self.bytes, drop_signatures, dex)
    }

    fn changed_inside(&self, prefix: &str) -> bool {
        let files = self.state.files.range(prefix.to_owned()..).take_while(|(p, _)| p.starts_with(prefix));
        let before = self.originals.range(prefix.to_owned()..).take_while(|(p, _)| p.starts_with(prefix));
        let folders = |set: &BTreeSet<String>| set.iter().filter(|p| p.starts_with(prefix)).cloned().collect::<Vec<_>>();
        !files.map(|(p, d)| (p, &d[..])).eq(before.map(|(p, o)| (p, &o.data[..])))
            || folders(&self.state.folders) != folders(&self.original_folders)
    }

    fn pack(&self, prefix: &str, base: &Data, drop_signatures: bool, dex: &HashMap<String, Vec<u8>>) -> Result<Vec<u8>, String> {
        let problem = |e: zip::result::ZipError| format!("Could not write the JAR: {e}");
                                                                                               
        let moved = !prefix.is_empty() && !self.originals.keys().any(|p| p.starts_with(prefix));
        let empty: Data = b"PK\x05\x06\0\0\0\0\0\0\0\0\0\0\0\0\0\0\0\0\0\0".to_vec().into();
        let base = if moved { &empty } else { base };
        let mut source = salvage::open(base).ok_or("Could not write the JAR: the original is too damaged.")?;
                                                                                               
        let android = prefix.is_empty() && self.state.files.values().any(|d| is_dex(d));
        let names: HashMap<usize, &String> =
            self.originals.iter().filter(|(p, _)| archive_of(p) == prefix).map(|(p, o)| (o.index, p)).collect();
        let mut out = ZipWriter::new(Cursor::new(Vec::with_capacity(base.len())));
        let write = |out: &mut ZipWriter<Cursor<Vec<u8>>>, key: &str, name: &str, data: &[u8], stored: bool| {
            let nested;
            let mut data = data;
            if let Some(made) = dex.get(key) {
                data = made;
            } else if self.containers.contains(key) && self.changed_inside(&format!("{key}!/")) {
                let base: Data = data.into();
                nested = self.pack(&format!("{key}!/"), &base, drop_signatures, dex)?;
                data = &nested;
            }
            let method = if stored { CompressionMethod::Stored } else { CompressionMethod::Deflated };
            let options = SimpleFileOptions::default().compression_method(method).large_file(data.len() > 0xFFFF_0000);
            let options = if android && stored { options.with_alignment(if name.ends_with(".so") { 16384 } else { 4 }) } else { options };
            out.start_file(name, options).map_err(problem)?;
            out.write_all(data).map_err(|e| format!("Could not write the JAR: {e}"))
        };
        for index in 0..source.len() {
            let Some(key) = names.get(&index) else {
                                                                                                       
                let Ok(entry) = source.by_index_raw(index) else { continue };
                let name = format!("{prefix}{}", clean(entry.name()));
                let folder = is_folder_entry(&entry);
                if !folder || self.state.folders.contains(&name) {
                    out.raw_copy_file(entry).map_err(problem)?;
                }
                continue;
            };
            let Some(data) = self.state.files.get(*key) else { continue };
            if drop_signatures && is_signature(key) {
                continue;
            }
            let origin = &self.originals[*key];
            let nested = self.containers.contains(*key) && self.changed_inside(&format!("{key}!/"));
            if same(&origin.data, data) && !nested && !(android && origin.stored) {
                let entry = source.by_index_raw(index).map_err(problem)?;
                out.raw_copy_file(entry).map_err(problem)?;
            } else {
                write(&mut out, key, inner(key), data, origin.stored)?;
            }
        }
        for folder in self.state.folders.iter().filter(|f| archive_of(f) == prefix && !self.original_folders.contains(*f)) {
            out.add_directory(inner(folder), SimpleFileOptions::default()).map_err(problem)?;
        }
        for (key, data) in self.state.files.iter().filter(|(p, _)| archive_of(p) == prefix) {
            if !self.originals.contains_key(key) && !(drop_signatures && is_signature(key)) {
                write(&mut out, key, inner(key), data, false)?;
            }
        }
        Ok(out.finish().map_err(problem)?.into_inner())
    }
}

fn same(a: &Data, b: &Data) -> bool {
    Arc::ptr_eq(a, b) || a == b
}

fn is_signature(path: &str) -> bool {
    let name = inner(path).to_ascii_uppercase();
    name.strip_prefix("META-INF/")
        .is_some_and(|n| !n.contains('/') && [".SF", ".RSA", ".DSA", ".EC"].iter().any(|end| n.ends_with(end)))
}

fn display(path: &str) -> String {
    let name = path.rsplit('/').next().unwrap_or(path);
    name.strip_suffix(".class").map_or(name.to_owned(), |base| format!("{base}.java"))
}

fn is_identifier(text: &str) -> bool {
    const WORDS: &[&str] = &[
        "abstract", "assert", "boolean", "break", "byte", "case", "catch", "char", "class", "const", "continue", "default",
        "do", "double", "else", "enum", "extends", "false", "final", "finally", "float", "for", "goto", "if", "implements",
        "import", "instanceof", "int", "interface", "long", "native", "new", "null", "package", "private", "protected",
        "public", "return", "short", "static", "strictfp", "super", "switch", "synchronized", "this", "throw", "throws",
        "transient", "true", "try", "void", "volatile", "while", "_",
    ];
    let mut chars = text.chars();
    chars.next().is_some_and(|c| c.is_alphabetic() || c == '_' || c == '$')
        && chars.all(|c| c.is_alphanumeric() || c == '_' || c == '$')
        && !WORDS.contains(&text)
}

                                                                                        
fn decode_text(data: &[u8]) -> Option<(String, bool)> {
    if data.iter().take(8192).any(|b| *b == 0) {
        return None;
    }
    if let Ok(text) = std::str::from_utf8(data) {
        return Some((text.to_owned(), true));
    }
    let odd = data.iter().take(8192).filter(|b| **b < 9 || (14..32).contains(*b)).count();
    (odd == 0).then(|| (data.iter().map(|b| *b as char).collect(), false))
}

fn excerpt(line: &str, at: usize) -> String {
    let before = line[..at].chars().count();
    let skip = if before > 60 { before - 40 } else { 0 };
    let text: String = line.chars().skip(skip).take(240).map(|c| if c.is_control() { ' ' } else { c }).collect();
    if skip > 0 { format!("…{text}") } else { text.trim_start().to_owned() }
}

fn hex_view(data: &[u8]) -> String {
    let mut out = String::with_capacity(data.len() * 5);
    for (row, chunk) in data.chunks(16).enumerate() {
        out += &format!("{:08X}  ", row * 16);
        for i in 0..16 {
            out += &chunk.get(i).map_or("   ".into(), |b| format!("{b:02X} "));
            if i == 7 {
                out.push(' ');
            }
        }
        out.push(' ');
        out.extend(chunk.iter().map(|b| if (32..127).contains(b) { *b as char } else { '.' }));
        out.push('\n');
    }
    out
}

#[cfg(test)]
mod tests {
    use super::*;

    fn jar(files: &[(&str, &[u8])]) -> Vec<u8> {
        let mut zip = ZipWriter::new(Cursor::new(Vec::new()));
        for (name, data) in files {
            if name.ends_with('/') {
                zip.add_directory(*name, SimpleFileOptions::default()).unwrap();
                continue;
            }
            zip.start_file(*name, SimpleFileOptions::default()).unwrap();
            zip.write_all(data).unwrap();
        }
        zip.finish().unwrap().into_inner()
    }

    fn open(bytes: Vec<u8>) -> Workspace {
        Workspace::from_bytes("test.jar".into(), "test.jar".into(), bytes.into()).unwrap()
    }

    fn names(w: &Workspace) -> Vec<String> {
        w.files().keys().cloned().collect()
    }

    #[test]
    fn unchanged_jar_is_saved_with_the_same_files() {
        let bytes = jar(&[("a/", b""), ("a/x.txt", b"hello"), ("META-INF/T.SF", b"sig")]);
        let again = open(open(bytes).export(true, &HashMap::new()).unwrap());
        assert_eq!(names(&again), ["META-INF/T.SF", "a/x.txt"]);
        assert!(again.state.folders.contains("a"));
    }

    #[test]
    fn edits_survive_a_round_trip_and_drop_signatures() {
        let mut w = open(jar(&[("a/x.txt", b"hello"), ("b.txt", b"b"), ("META-INF/T.SF", b"sig")]));
        w.write_text("a/x.txt", "changed".into()).unwrap();
        w.create("new/y.json").unwrap();
        w.create("empty/").unwrap();
        w.delete(&["b.txt".into()]).unwrap();
        assert!(w.tree().unsaved);
        let again = open(w.export(true, &HashMap::new()).unwrap());
        assert_eq!(names(&again), ["a/x.txt", "new/y.json"]);
        assert_eq!(&*again.files()["a/x.txt"], b"changed");
        assert!(again.state.folders.contains("empty"));
        assert!(names(&open(w.export(false, &HashMap::new()).unwrap())).contains(&"META-INF/T.SF".to_string()));
        w.mark_saved();
        assert!(!w.tree().unsaved);
    }

    #[test]
    fn nested_jars_are_repacked() {
        let inner_jar = jar(&[("c/z.txt", b"deep"), ("k.txt", b"keep")]);
        let mut w = open(jar(&[("lib/in.jar", &inner_jar), ("r.txt", b"r")]));
        assert_eq!(names(&w), ["lib/in.jar", "lib/in.jar!/c/z.txt", "lib/in.jar!/k.txt", "r.txt"]);
        w.write_text("lib/in.jar!/c/z.txt", "new".into()).unwrap();
        let again = open(w.export(true, &HashMap::new()).unwrap());
        assert_eq!(&*again.files()["lib/in.jar!/c/z.txt"], b"new");
        assert_eq!(&*again.files()["lib/in.jar!/k.txt"], b"keep");
        w.delete(&["lib".into()]).unwrap();
        assert_eq!(names(&w), ["r.txt"]);
        w.undo().unwrap();
        assert_eq!(names(&w).len(), 4);
        let (to, _) = w.rename("lib/in.jar", "lib/out.jar", Changes::default()).unwrap();
        assert_eq!(to, "lib/out.jar");
        let again = open(w.export(true, &HashMap::new()).unwrap());
        assert_eq!(&*again.files()["lib/out.jar!/c/z.txt"], b"new");
    }

    #[test]
    fn changes_undo_and_restore() {
        let mut w = open(jar(&[("a.txt", b"1"), ("d/b.txt", b"2")]));
        w.write_text("a.txt", "x".into()).unwrap();
        w.create("d/New.java").unwrap();
        w.delete(&["d/b.txt".into()]).unwrap();
        let kinds: Vec<_> = w.changes().into_iter().map(|c| (c.path, c.kind)).collect();
        assert_eq!(kinds, [("a.txt".into(), "modified"), ("d/New.class".into(), "new"), ("d/b.txt".into(), "deleted")]);
        assert!(w.draft("d/New.class").unwrap().starts_with("package d;"));
        w.revert("d/b.txt").unwrap();
        w.revert("a.txt").unwrap();
        w.revert("d/New.class").unwrap();
        assert!(w.changes().is_empty());
        w.undo().unwrap();
        assert_eq!(w.changes().len(), 1);
    }

    #[test]
    fn names_are_checked() {
        let mut w = open(jar(&[("a/b.txt", b"1")]));
        for bad in ["a/b.txt", "a", "", "x/../y", "q?.txt", "a/ x", "1x.java", "class.java", "a//b"] {
            assert!(w.create(bad).is_err(), "{bad}");
        }
        assert_eq!(w.create("a/c.java").unwrap(), "a/c.class");
        assert_eq!(w.duplicate("a/b.txt").unwrap(), "a/b-copy.txt");
        assert_eq!(w.duplicate("a/b.txt").unwrap(), "a/b-copy2.txt");
    }

    #[test]
    fn renames_update_text_files() {
        let mut w = open(jar(&[("fabric.mod.json", br#"{"main":["a.b.Main","a.b.MainX","a.b.Main::run","a/b/Main"]}"#), ("a/b/Main.class", b"x")]));
        let table = BTreeMap::from([("a/b/Main".to_string(), "a/b/Start".to_string())]);
        let (to, count) = w.rename("a/b/Main.class", "a/b/Start.java", Changes { table, ..Changes::default() }).unwrap();
        assert_eq!((to.as_str(), count), ("a/b/Start.class", 1));
        let text = String::from_utf8(w.files()["fabric.mod.json"].to_vec()).unwrap();
        assert_eq!(text, r#"{"main":["a.b.Start","a.b.MainX","a.b.Start::run","a/b/Start"]}"#);
    }

    #[test]
    fn search_finds_lines_and_checks_patterns() {
        let w = open(jar(&[("a.txt", b"one\nTwo words\n"), ("b.bin", b"\0two")]));
        let hits = w.search("two", false, true, false).unwrap();
        assert_eq!((hits.len(), hits[0].line), (1, 2));
        assert!(w.search("two", true, false, false).unwrap().is_empty());
        assert!(w.search("(", false, false, true).is_err());
        assert!(w.search("(", false, false, false).unwrap().is_empty());
    }

    #[test]
    fn hostile_archives_do_not_break_it() {
        assert!(Workspace::from_bytes("x.jar".into(), "x.jar".into(), b"not a zip".to_vec().into()).is_err());
        let w = open(jar(&[("../../evil.txt", b"1"), ("/abs.txt", b"2"), ("x.jar", b"PK\x03\x04junk")]));
        assert_eq!(names(&w), ["../../evil.txt", "abs.txt", "x.jar"]);
                                                                
        let mut bytes = jar(&[("A.class", b"data data data data")]);
        for (mark, at) in [(b"PK\x03\x04", 6), (b"PK\x01\x02", 8)] {
            let start = bytes.windows(4).position(|w| w == mark).unwrap();
            bytes[start + at] |= 1;
        }
        assert_eq!(&*open(bytes).files()["A.class"], b"data data data data");
    }

    #[test]
    fn tools_change_files_in_one_step() {
        let mut w = open(jar(&[("a/A.class", b"x"), ("plugin.yml", b"main: a.A")]));
        let changes = Changes {
            table: BTreeMap::from([("a/A".to_string(), "a/Main".to_string())]),
            names: "c\ta/A\ta/Main\n".into(),
            files: vec![("a/A.class".into(), vec![]), ("a/Main.class".into(), b"y".to_vec())],
            ..Changes::default()
        };
        assert_eq!(w.apply("Names", changes), 1);
        assert_eq!(names(&w), ["a/Main.class", "plugin.yml"]);
        assert_eq!(&*w.files()["plugin.yml"], b"main: a.Main");
        assert!(w.tree().named);
        w.undo().unwrap();
        assert!(w.changes().is_empty() && !w.tree().named);
    }

    #[test]
    fn android_classes_are_handed_out_for_saving() {
        let mut w = open(jar(&[("classes.dex", b"dex\n035\0"), ("a.txt", b"1")]));
        let class = [0xCA, 0xFE, 0xBA, 0xBE, 0];
        w.add_dex("classes.dex", vec![("a/B.class".into(), class.to_vec()), ("a/C.class".into(), class.to_vec())]);
        assert!(w.changes().is_empty() && w.changed_dex().is_empty() && w.tree().android);
        w.delete(&["classes.dex!/a/B.class".into()]).unwrap();
        let changed = w.changed_dex();
        assert_eq!((changed.len(), changed[0].2.len()), (1, 1));
        let made = HashMap::from([("classes.dex".to_string(), b"dex\nnew".to_vec())]);
        let again = open(w.export(true, &made).unwrap());
        assert_eq!(&*again.files()["classes.dex"], b"dex\nnew");
        assert_eq!(names(&again), ["a.txt", "classes.dex"]);
    }
}
