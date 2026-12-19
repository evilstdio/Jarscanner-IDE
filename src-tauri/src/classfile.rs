                                                                     

enum Const<'a> {
    Utf8(&'a [u8]),
    Class(u16),
    Text(u16),
    Member(u16, u16),
    NameType(u16, u16),
    Other,
}

pub struct Pool<'a> {
    items: Vec<Const<'a>>,
    this: u16,
}

fn u2(data: &[u8], at: usize) -> Option<u16> {
    Some(u16::from_be_bytes([*data.get(at)?, *data.get(at + 1)?]))
}

pub fn is_class(data: &[u8]) -> bool {
    data.starts_with(&[0xCA, 0xFE, 0xBA, 0xBE])
}

impl<'a> Pool<'a> {
    pub fn read(data: &'a [u8]) -> Option<Self> {
        if !is_class(data) {
            return None;
        }
        let count = u2(data, 8)? as usize;
        let mut items = vec![Const::Other];
        let mut at = 10;
        while items.len() < count {
            let (item, size) = match *data.get(at)? {
                1 => {
                    let length = u2(data, at + 1)? as usize;
                    (Const::Utf8(data.get(at + 3..at + 3 + length)?), 3 + length)
                }
                7 => (Const::Class(u2(data, at + 1)?), 3),
                8 => (Const::Text(u2(data, at + 1)?), 3),
                9..=11 => (Const::Member(u2(data, at + 1)?, u2(data, at + 3)?), 5),
                12 => (Const::NameType(u2(data, at + 1)?, u2(data, at + 3)?), 5),
                3 | 4 | 17 | 18 => (Const::Other, 5),
                5 | 6 => {
                                                      
                    items.push(Const::Other);
                    (Const::Other, 9)
                }
                15 => (Const::Other, 4),
                16 | 19 | 20 => (Const::Other, 3),
                _ => return None,
            };
            items.push(item);
            at += size;
        }
        Some(Self { items, this: u2(data, at + 2)? })
    }

    fn utf8(&self, index: u16) -> Option<String> {
        match self.items.get(index as usize)? {
            Const::Utf8(raw) => Some(decode(raw)),
            _ => None,
        }
    }

    fn class(&self, index: u16) -> Option<String> {
        match self.items.get(index as usize)? {
            Const::Class(name) => self.utf8(*name),
            _ => None,
        }
    }

    pub fn this_name(&self) -> Option<String> {
        self.class(self.this)
    }

                                        
    pub fn strings(&self) -> Vec<String> {
        self.items.iter().filter_map(|c| if let Const::Text(i) = c { self.utf8(*i) } else { None }).collect()
    }

    pub fn classes(&self) -> Vec<String> {
        self.items.iter().filter_map(|c| if let Const::Class(i) = c { self.utf8(*i) } else { None }).collect()
    }

                                                                          
    pub fn members(&self) -> Vec<(String, String, String)> {
        self.items
            .iter()
            .filter_map(|c| {
                let Const::Member(owner, pair) = c else { return None };
                let Const::NameType(name, kind) = self.items.get(*pair as usize)? else { return None };
                Some((self.class(*owner)?, self.utf8(*name)?, self.utf8(*kind)?))
            })
            .collect()
    }
}

                                                                                                 
fn decode(raw: &[u8]) -> String {
    if let Ok(text) = std::str::from_utf8(raw) {
        return text.to_owned();
    }
    let mut units = Vec::with_capacity(raw.len());
    let mut i = 0;
    while i < raw.len() {
        let a = raw[i] as u16;
        let next = |n: usize| raw.get(i + n).map(|b| (*b & 0x3F) as u16).unwrap_or(0);
        if a < 0x80 {
            units.push(a);
            i += 1;
        } else if a >> 5 == 6 {
            units.push((a & 0x1F) << 6 | next(1));
            i += 2;
        } else {
            units.push((a & 0x0F) << 12 | next(1) << 6 | next(2));
            i += 3;
        }
    }
    String::from_utf16_lossy(&units)
}
