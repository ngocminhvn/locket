use std::fs::File;
use std::io::{Read, Seek, SeekFrom};

const MAX_VIDEO: u64 = 100_000_000;

/// The MotionPhoto item must be the final item, and begin with an MP4 ftyp box.
/// Never infer video from a filename or an XMP flag alone.
pub(crate) fn video_offset(path: &str, length: u64) -> Option<u64> {
    if !(16..=MAX_VIDEO).contains(&length) {
        return None;
    }
    let mut file = File::open(path).ok()?;
    let size = file.metadata().ok()?.len();
    let start = size.checked_sub(length)?;
    if start < 4 {
        return None;
    }
    let mut soi = [0; 2];
    file.read_exact(&mut soi).ok()?;
    if soi != [0xff, 0xd8] {
        return None;
    }
    // Confirm complete ISO BMFF boxes, including ftyp and actual movie/media data.
    let mut at = start;
    let mut ftyp = false;
    let mut moov = false;
    let mut mdat = false;
    while at < size {
        if size - at < 8 {
            return None;
        }
        file.seek(SeekFrom::Start(at)).ok()?;
        let mut header = [0; 8];
        file.read_exact(&mut header).ok()?;
        let mut box_len = u32::from_be_bytes(header[..4].try_into().ok()?) as u64;
        let typ = &header[4..];
        let mut minimum = 8;
        if box_len == 1 {
            let mut ext = [0; 8];
            file.read_exact(&mut ext).ok()?;
            box_len = u64::from_be_bytes(ext);
            minimum = 16;
        } else if box_len == 0 {
            box_len = size - at;
        }
        if box_len < minimum || box_len > size - at {
            return None;
        }
        if at == start && (typ != b"ftyp" || box_len < minimum + 8) {
            return None;
        }
        ftyp |= typ == b"ftyp";
        moov |= typ == b"moov";
        mdat |= typ == b"mdat" && box_len > minimum;
        at += box_len;
    }
    (ftyp && moov && mdat).then_some(start)
}
#[cfg(test)]
mod tests {
    use super::*;
    #[test]
    fn rejects_missing_file_and_invalid_length() {
        assert_eq!(video_offset("", 32), None);
        assert_eq!(video_offset("", MAX_VIDEO + 1), None);
        assert_eq!(video_offset("", 0), None);
    }
}
