                                                                                                         

use crate::{classfile::is_class, workspace::Files};
use std::{
    io::{BufReader, BufWriter, Read, Write},
    path::PathBuf,
    process::{Child, ChildStdin, Command, Stdio},
    sync::{
        mpsc::{channel, Receiver, RecvTimeoutError},
        Arc,
    },
    time::Duration,
};

type Answer = (i32, bool, Vec<Vec<u8>>);

struct Process {
    child: Child,
    input: BufWriter<ChildStdin>,
    answers: Receiver<Answer>,
}

impl Drop for Process {
    fn drop(&mut self) {
        let _ = self.child.kill();
        let _ = self.child.wait();
    }
}

pub struct Helper {
    folder: PathBuf,
    process: Option<Process>,
    next: i32,
    synced: Arc<Files>,
    libraries: Vec<Vec<u8>>,
}

                                                             
pub type Running = Arc<parking_lot::Mutex<Option<Child>>>;

                                                                                           
pub fn run_once(folder: &std::path::Path, running: &Running, request: &[&[u8]]) -> Result<Vec<Vec<u8>>, String> {
    let mut child = java(folder, "org.jarscanner.ide.Runner").spawn().map_err(|e| format!("Java could not start: {e}"))?;
    let mut input = BufWriter::new(child.stdin.take().ok_or("Java could not start.")?);
    let mut output = BufReader::new(child.stdout.take().ok_or("Java could not start.")?);
    *running.lock() = Some(child);
    let sent = write_request(&mut input, 1, request);
    drop(input);
    let answer = sent.and_then(|()| read_answer(&mut output));
                                                     
    let stopped = running.lock().take().map(|mut child| child.wait()).is_none();
    match answer {
        Ok((_, true, blobs)) => Ok(blobs),
        Ok((_, false, blobs)) => Err(text(blobs.first())),
        Err(_) if stopped => Err("Stopped.".into()),
        Err(_) => Err("The script ended Java before it was done.".into()),
    }
}

fn java(folder: &std::path::Path, class: &str) -> Command {
    let mut command = Command::new(folder.join("runtime").join("bin").join(if cfg!(windows) { "java.exe" } else { "java" }));
    command
        .args(["-Xmx2g", "-XX:+UseSerialGC", "-XX:TieredStopAtLevel=1", "-Dfile.encoding=UTF-8", "-cp"])
        .arg(folder.join("helper").join("*"))
        .arg(class)
        .env_remove("JAVA_TOOL_OPTIONS")
        .env_remove("_JAVA_OPTIONS")
        .env_remove("JDK_JAVA_OPTIONS")
        .env_remove("CLASSPATH")
        .stdin(Stdio::piped())
        .stdout(Stdio::piped())
        .stderr(Stdio::null());
    #[cfg(windows)]
    {
        use std::os::windows::process::CommandExt;
        command.creation_flags(0x0800_0000);                      
    }
    command
}

fn write_request(output: &mut impl Write, id: i32, request: &[&[u8]]) -> std::io::Result<()> {
    output.write_all(&id.to_be_bytes())?;
    output.write_all(&(request.len() as i32).to_be_bytes())?;
    for blob in request {
        output.write_all(&(blob.len() as i32).to_be_bytes())?;
        output.write_all(blob)?;
    }
    output.flush()
}

const SYNC_TIME: Duration = Duration::from_secs(120);
const CHUNK: usize = 32 * 1024 * 1024;

impl Helper {
    pub fn new(folder: PathBuf) -> Self {
        Self { folder, process: None, next: 0, synced: Arc::default(), libraries: Vec::new() }
    }

    pub fn start(&mut self) -> Result<(), String> {
        if self.process.is_some() {
            return Ok(());
        }
        let mut child = java(&self.folder, "org.jarscanner.ide.Main").spawn().map_err(|e| format!("The decompiler could not start: {e}"))?;
        let input = BufWriter::new(child.stdin.take().ok_or("The decompiler could not start.")?);
        let mut output = BufReader::new(child.stdout.take().ok_or("The decompiler could not start.")?);
        let (send, answers) = channel();
        std::thread::spawn(move || {
            while let Ok(answer) = read_answer(&mut output) {
                if send.send(answer).is_err() {
                    break;
                }
            }
        });
        self.process = Some(Process { child, input, answers });
        self.synced = Arc::default();
        if !self.libraries.is_empty() {
            let libraries = self.libraries.clone();
            self.send_libraries(&libraries)?;
        }
        Ok(())
    }

    fn send_libraries(&mut self, jars: &[Vec<u8>]) -> Result<String, String> {
        let mut request: Vec<&[u8]> = vec![b"libs"];
        request.extend(jars.iter().map(|j| &j[..]));
        let answer = self.exchange(&request, SYNC_TIME)?;
        Ok(text(answer.first()))
    }

                                                                                                         
    pub fn set_libraries(&mut self, jars: Vec<Vec<u8>>) -> Result<String, String> {
        self.start()?;
        let count = self.send_libraries(&jars)?;
        self.libraries = jars;
        Ok(count)
    }

                                                                
    pub fn ask(&mut self, request: &[&[u8]], limit: Duration) -> Result<Vec<Vec<u8>>, String> {
        self.start()?;
        self.exchange(request, limit)
    }

                                                                                                       
    pub fn call(&mut self, files: &Arc<Files>, request: &[&[u8]], limit: Duration) -> Result<Vec<Vec<u8>>, String> {
        self.start()?;
        self.sync(files)?;
        self.exchange(request, limit)
    }

    fn sync(&mut self, files: &Arc<Files>) -> Result<(), String> {
        if Arc::ptr_eq(&self.synced, files) {
            return Ok(());
        }
        let old = self.synced.clone();
        let gone: Vec<&[u8]> = old.iter().filter(|(p, d)| is_class(d) && !files.get(*p).is_some_and(|n| is_class(n))).map(|(p, _)| p.as_bytes()).collect();
        if !gone.is_empty() {
            let mut request: Vec<&[u8]> = vec![b"del"];
            request.extend(gone);
            self.exchange(&request, SYNC_TIME)?;
        }
        let mut request: Vec<&[u8]> = vec![b"put"];
        let mut size = 0;
        for (path, data) in files.iter() {
            if !is_class(data) || old.get(path).is_some_and(|o| Arc::ptr_eq(o, data)) {
                continue;
            }
            request.push(path.as_bytes());
            request.push(data);
            size += data.len();
            if size > CHUNK {
                self.exchange(&request, SYNC_TIME)?;
                request.truncate(1);
                size = 0;
            }
        }
        if request.len() > 1 {
            self.exchange(&request, SYNC_TIME)?;
        }
        self.synced = files.clone();
        Ok(())
    }

    fn exchange(&mut self, request: &[&[u8]], limit: Duration) -> Result<Vec<Vec<u8>>, String> {
        self.next += 1;
        let id = self.next;
        let process = self.process.as_mut().ok_or("The decompiler is not running.")?;
        let sent = write_request(&mut process.input, id, request);
        let result = match sent {
            Err(_) => Err("The decompiler stopped unexpectedly. Try again.".to_owned()),
            Ok(()) => match process.answers.recv_timeout(limit) {
                Ok((answer, ok, blobs)) if answer == id => {
                    return if ok { Ok(blobs) } else { Err(text(blobs.first())) };
                }
                Ok(_) => Err("The decompiler gave a wrong answer. Try again.".to_owned()),
                Err(RecvTimeoutError::Timeout) => Err(format!("Stopped after {} seconds.", limit.as_secs())),
                Err(RecvTimeoutError::Disconnected) => Err("The decompiler stopped unexpectedly. Try again.".to_owned()),
            },
        };
        self.process = None;
        self.synced = Arc::default();
        result
    }
}

pub fn text(blob: Option<&Vec<u8>>) -> String {
    blob.map(|b| String::from_utf8_lossy(b).into_owned()).unwrap_or_default()
}

fn read_answer(input: &mut impl Read) -> std::io::Result<Answer> {
    let mut four = [0u8; 4];
    let mut number = |input: &mut dyn Read| -> std::io::Result<i32> {
        input.read_exact(&mut four)?;
        Ok(i32::from_be_bytes(four))
    };
    let id = number(input)?;
    let mut ok = [0u8; 1];
    input.read_exact(&mut ok)?;
    let count = number(input)?;
    let mut blobs = Vec::new();
    for _ in 0..count {
        let length = number(input)? as usize;
        let mut blob = vec![0; length];
        input.read_exact(&mut blob)?;
        blobs.push(blob);
    }
    Ok((id, ok[0] == 1, blobs))
}
