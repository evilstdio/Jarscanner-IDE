                                                                         

use crate::workspace::Data;
use std::{
    collections::HashMap,
    io::{Cursor, Read, Write},
};
use zip::{write::SimpleFileOptions, ZipArchive, ZipWriter};

const MAX_FILE: u64 = 512 * 1024 * 1024;
const MAX_TOTAL: usize = 2 * 1024 * 1024 * 1024;
const MAX_ENTRIES: usize = 100_000;

                                                                                                              
pub fn open(bytes: &Data) -> Option<ZipArchive<Cursor<Data>>> {
    if let Ok(zip) = ZipArchive::new(Cursor::new(bytes.clone())) {
        if !zip.is_empty() || !bytes.starts_with(b"PK\x03\x04") {
            return Some(zip);
        }
    }
    let mut found = listed(bytes);
    if found.is_empty() {
        found = scanned(bytes);
    }
    if found.is_empty() {
        return None;
    }
    let mut zip = ZipWriter::new(Cursor::new(Vec::new()));
    for (name, data) in found {
        zip.start_file(name, SimpleFileOptions::default()).ok()?;
        zip.write_all(&data).ok()?;
    }
    ZipArchive::new(Cursor::new(Data::from(zip.finish().ok()?.into_inner()))).ok()
}

fn u2(b: &[u8], at: usize) -> Option<usize> {
    Some(u16::from_le_bytes(b.get(at..at + 2)?.try_into().ok()?) as usize)
}

fn u4(b: &[u8], at: usize) -> Option<usize> {
    Some(u32::from_le_bytes(b.get(at..at + 4)?.try_into().ok()?) as usize)
}

                                                                                          
#[derive(Default)]
struct Found {
    files: Vec<(String, Vec<u8>)>,
    places: HashMap<String, usize>,
    total: usize,
}

impl Found {
    fn add(&mut self, name: &[u8], data: Vec<u8>) {
        self.total += data.len();
        if self.total > MAX_TOTAL || self.files.len() >= MAX_ENTRIES {
            return;
        }
        let name = String::from_utf8_lossy(name).into_owned();
        if let Some(place) = self.places.get(&name) {
            self.files[*place].1 = data;
        } else {
            self.places.insert(name.clone(), self.files.len());
            self.files.push((name, data));
        }
    }
}

                                                                                                              
fn listed(b: &[u8]) -> Vec<(String, Vec<u8>)> {
    let mut found = Found::default();
    let lowest = b.len().saturating_sub(22 + 0xFFFF);
    let Some(end) = (lowest..b.len().saturating_sub(21)).rev().find(|i| b[*i..].starts_with(b"PK\x05\x06")) else {
        return found.files;
    };
    let mut read = || {
        let size = u4(b, end + 12)?;
        let mut at = end.checked_sub(size)?;
        let shift = at.wrapping_sub(u4(b, end + 16)?);
        while b.get(at..at + 4)? == b"PK\x01\x02" {
            let (method, packed) = (u2(b, at + 10)?, u4(b, at + 20)?);
            let (name, extra, comment) = (u2(b, at + 28)?, u2(b, at + 30)?, u2(b, at + 32)?);
            let local = u4(b, at + 42)?.wrapping_add(shift);
            let label = b.get(at + 46..at + 46 + name)?;
            let start = local.checked_add(30).filter(|s| *s < b.len()).and_then(|s| Some(s + u2(b, local + 26)? + u2(b, local + 28)?));
            if let Some(data) = start.and_then(|s| unpack(b, s, packed, method)) {
                found.add(label, data.0);
            }
            at += 46 + name + extra + comment;
        }
        Some(())
    };
    let _ = read();
    found.files
}

                                                                   
fn scanned(b: &[u8]) -> Vec<(String, Vec<u8>)> {
    let mut found = Found::default();
    let mut at = 0;
    while let Some(next) = b.get(at..).and_then(|rest| rest.windows(4).position(|w| w == b"PK\x03\x04")) {
        at += next;
        let read = || {
            let (flags, method, packed) = (u2(b, at + 6)?, u2(b, at + 8)?, u4(b, at + 18)?);
            let name = u2(b, at + 26)?;
            let start = at + 30 + name + u2(b, at + 28)?;
            let label = b.get(at + 30..at + 30 + name)?;
            let packed = if packed == 0 && flags & 8 != 0 { b.len().checked_sub(start)? } else { packed };
            if method == 0 && flags & 8 != 0 {
                return None;                               
            }
            unpack(b, start, packed, method).map(|(data, used)| (label, data, start + used))
        };
        match read() {
            Some((label, data, end)) => {
                found.add(label, data);
                at = end.max(at + 4);
            }
            None => at += 4,
        }
    }
    found.files
}

                                                          
fn unpack(b: &[u8], start: usize, packed: usize, method: usize) -> Option<(Vec<u8>, usize)> {
    let raw = b.get(start..start.checked_add(packed)?.min(b.len()))?;
    if method == 0 {
        return Some((raw.to_vec(), raw.len()));
    }
    if method != 8 {
        return None;
    }
    let mut data = Vec::new();
    let mut stream = flate2::bufread::DeflateDecoder::new(raw);
    let failed = stream.by_ref().take(MAX_FILE).read_to_end(&mut data).is_err();
    let used = stream.total_in() as usize;
    (!failed || !data.is_empty()).then_some((data, used))
}

#[cfg(test)]
mod tests {
    use super::*;

    fn sample() -> Vec<u8> {
        let mut zip = ZipWriter::new(Cursor::new(Vec::new()));
        for (name, text) in [("a.txt", "hello hello hello hello"), ("b/c.txt", "second file, second file")] {
            zip.start_file(name, SimpleFileOptions::default()).unwrap();
            zip.write_all(text.as_bytes()).unwrap();
        }
        zip.finish().unwrap().into_inner()
    }

    fn read(bytes: Vec<u8>) -> Vec<String> {
        let mut zip = open(&bytes.into()).unwrap();
        (0..zip.len()).map(|i| std::io::read_to_string(zip.by_index(i).unwrap()).unwrap()).collect()
    }

    #[test]
    fn damaged_archives_open() {
        let all = ["hello hello hello hello", "second file, second file"];
        assert_eq!(read(sample()), all);
                                                                   
        let mut bytes = sample();
        let end = bytes.len() - 22;
        bytes[end + 16..end + 20].copy_from_slice(&[0xFF, 0xFF, 0xFF, 0x7F]);
        assert_eq!(read(bytes), all);
                          
        let mut bytes = sample();
        let list = bytes.windows(4).position(|w| w == b"PK\x01\x02").unwrap();
        bytes.truncate(list);
        assert_eq!(read(bytes), all);
                                                      
        let mut bytes = b"PK\x03\x04junk".to_vec();
        bytes.extend(sample());
        bytes.truncate(list + 8);
        bytes.extend(b"PK\x05\x06\0\0\0\0\0\0\0\0\0\0\0\0\0\0\0\0\0\0");
        assert_eq!(read(bytes), all);
        assert!(open(&Data::from(b"PK\x03\x04nothing here".to_vec())).is_none());
    }
}
