//! Canon EOS event stream. After SetRemoteMode(1) + SetEventMode(1) the camera queues
//! events that the host fetches with GetEvent (0x9116). The reply is a list of records
//! `[u32 size][u32 type][payload...]`, terminated by a record of type 0.
//! Offsets follow libgphoto2 (camlibs/ptp2/ptp.c, ptp_unpack_CANON_changes).

pub const EOS_OBJECT_ADDED_EX: u32 = 0xC181;
pub const EOS_REQUEST_OBJECT_TRANSFER: u32 = 0xC186;
pub const EOS_OBJECT_ADDED_EX64: u32 = 0xC1A7;
pub const EOS_REQUEST_OBJECT_TRANSFER64: u32 = 0xC1A9;
pub const EOS_SHUTDOWN_TIMER_UPDATED: u32 = 0xC18E;

#[derive(Debug, Clone, PartialEq)]
pub enum EosEvent {
    /// A new file on the card (or in camera RAM).
    ObjectAdded { handle: u32, format: u16, size: u64, parent: u32, name: String },
    /// The camera holds a shot in RAM and wants the host to take it (capture target = PC).
    RequestTransfer { handle: u32, size: u64, name: String },
    Other(u32),
}

fn u16_at(d: &[u8], o: usize) -> Option<u16> {
    d.get(o..o + 2).map(|b| u16::from_le_bytes(b.try_into().unwrap()))
}
fn u32_at(d: &[u8], o: usize) -> Option<u32> {
    d.get(o..o + 4).map(|b| u32::from_le_bytes(b.try_into().unwrap()))
}
fn u64_at(d: &[u8], o: usize) -> Option<u64> {
    d.get(o..o + 8).map(|b| u64::from_le_bytes(b.try_into().unwrap()))
}
fn cstr_at(d: &[u8], o: usize) -> String {
    let Some(s) = d.get(o..) else { return String::new() };
    let end = s.iter().position(|&c| c == 0).unwrap_or(s.len());
    String::from_utf8_lossy(&s[..end]).trim().to_string()
}

pub fn parse_events(data: &[u8]) -> Vec<EosEvent> {
    let mut out = Vec::new();
    let mut pos = 0usize;
    while pos + 8 <= data.len() {
        let size = u32_at(data, pos).unwrap_or(0) as usize;
        let typ = u32_at(data, pos + 4).unwrap_or(0);
        if size < 8 || typ == 0 || pos + size > data.len() {
            break;
        }
        let rec = &data[pos..pos + size];
        let ev = match typ {
            EOS_OBJECT_ADDED_EX => EosEvent::ObjectAdded {
                handle: u32_at(rec, 0x08).unwrap_or(0),
                format: u16_at(rec, 0x10).unwrap_or(0),
                size: u32_at(rec, 0x1c).unwrap_or(0) as u64,
                parent: u32_at(rec, 0x20).unwrap_or(0),
                name: cstr_at(rec, 0x28),
            },
            EOS_OBJECT_ADDED_EX64 => EosEvent::ObjectAdded {
                handle: u32_at(rec, 0x08).unwrap_or(0),
                format: u16_at(rec, 0x10).unwrap_or(0),
                size: u64_at(rec, 0x1c).unwrap_or(0),
                parent: u32_at(rec, 0x24).unwrap_or(0),
                name: cstr_at(rec, 0x2c),
            },
            EOS_REQUEST_OBJECT_TRANSFER => EosEvent::RequestTransfer {
                handle: u32_at(rec, 0x08).unwrap_or(0),
                size: u32_at(rec, 0x1c).unwrap_or(0) as u64,
                name: cstr_at(rec, 0x28),
            },
            EOS_REQUEST_OBJECT_TRANSFER64 => EosEvent::RequestTransfer {
                handle: u32_at(rec, 0x08).unwrap_or(0),
                size: u64_at(rec, 0x1c).unwrap_or(0),
                name: cstr_at(rec, 0x2c),
            },
            t => EosEvent::Other(t),
        };
        out.push(ev);
        pos += size;
    }
    out
}

#[cfg(test)]
mod tests {
    use super::*;

    fn rec(typ: u32, fields: &[(usize, &[u8])], name_at: usize, name: &str) -> Vec<u8> {
        let mut r = vec![0u8; name_at];
        r[4..8].copy_from_slice(&typ.to_le_bytes());
        for (o, b) in fields {
            r[*o..*o + b.len()].copy_from_slice(b);
        }
        r.extend_from_slice(name.as_bytes());
        r.push(0);
        let n = r.len() as u32;
        r[0..4].copy_from_slice(&n.to_le_bytes());
        r
    }

    #[test]
    fn parses_object_added_variants() {
        let mut d = Vec::new();
        // a property change record
        d.extend_from_slice(&16u32.to_le_bytes());
        d.extend_from_slice(&0xC189u32.to_le_bytes());
        d.extend_from_slice(&[0u8; 8]);
        d.extend(rec(
            EOS_OBJECT_ADDED_EX,
            &[(8, &0x1234u32.to_le_bytes()), (0x10, &0xB108u16.to_le_bytes()), (0x1c, &5000u32.to_le_bytes())],
            0x28,
            "IMG_0001.CR3",
        ));
        d.extend(rec(
            EOS_OBJECT_ADDED_EX64,
            &[(8, &0x1235u32.to_le_bytes()), (0x10, &0x3801u16.to_le_bytes()), (0x1c, &6_000_000_000u64.to_le_bytes())],
            0x2c,
            "IMG_0001.JPG",
        ));
        d.extend_from_slice(&8u32.to_le_bytes());
        d.extend_from_slice(&0u32.to_le_bytes());
        let ev = parse_events(&d);
        assert_eq!(ev.len(), 3);
        assert_eq!(ev[0], EosEvent::Other(0xC189));
        assert_eq!(
            ev[1],
            EosEvent::ObjectAdded { handle: 0x1234, format: 0xB108, size: 5000, parent: 0, name: "IMG_0001.CR3".into() }
        );
        match &ev[2] {
            EosEvent::ObjectAdded { handle, size, name, .. } => {
                assert_eq!(*handle, 0x1235);
                assert_eq!(*size, 6_000_000_000);
                assert_eq!(name, "IMG_0001.JPG");
            }
            e => panic!("{e:?}"),
        }
    }

    #[test]
    fn tolerates_garbage() {
        assert!(parse_events(&[]).is_empty());
        assert!(parse_events(&[1, 2, 3]).is_empty());
        let mut d = Vec::new();
        d.extend_from_slice(&1000u32.to_le_bytes()); // size beyond buffer
        d.extend_from_slice(&EOS_OBJECT_ADDED_EX.to_le_bytes());
        assert!(parse_events(&d).is_empty());
    }
}
