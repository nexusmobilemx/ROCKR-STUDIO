// Copia los datos de la cámara (EXIF) de la foto original al JPG guardado, con la orientación en 1
// porque la foto ya se guardó derecha. Si algo no cuadra, se guarda sin esos datos.

function findApp1(view) {
  if (view.getUint16(0) !== 0xFFD8) return null;
  let off = 2;
  while (off + 4 < view.byteLength) {
    const marker = view.getUint16(off);
    if ((marker & 0xFF00) !== 0xFF00) return null;
    const len = view.getUint16(off + 2);
    if (marker === 0xFFE1 && view.getUint32(off + 4) === 0x45786966) return { off, len: len + 2 };   // "Exif"
    if (marker === 0xFFDA) return null;   // empieza la imagen
    off += 2 + len;
  }
  return null;
}

/** Pone Orientation = 1 dentro del bloque EXIF (bytes del segmento APP1 completo). */
function resetOrientation(seg) {
  const v = new DataView(seg.buffer, seg.byteOffset, seg.byteLength);
  const tiff = 10;
  const le = v.getUint16(tiff) === 0x4949;
  const u16 = o => v.getUint16(o, le), u32 = o => v.getUint32(o, le);
  const ifd = tiff + u32(tiff + 4);
  if (ifd + 2 > seg.byteLength) return;
  const n = u16(ifd);
  for (let i = 0; i < n; i++) {
    const e = ifd + 2 + i * 12;
    if (e + 12 > seg.byteLength) return;
    if (u16(e) === 0x0112) { v.setUint16(e + 8, 1, le); return; }
  }
}

export async function withExif(originalFile, jpgBlob) {
  try {
    if (!originalFile || !/jpe?g$/i.test(originalFile.type || originalFile.name || '')) return jpgBlob;
    const src = new Uint8Array(await originalFile.slice(0, 256 * 1024).arrayBuffer());
    const a = findApp1(new DataView(src.buffer));
    if (!a || a.off + a.len > src.length) return jpgBlob;
    const seg = src.slice(a.off, a.off + a.len);
    resetOrientation(seg);
    const out = new Uint8Array(await jpgBlob.arrayBuffer());
    // quita el APP0/APP1 que haya puesto el navegador y pone el de la cámara después de SOI
    let off = 2;
    const ov = new DataView(out.buffer);
    while (off + 4 < out.length) {
      const m = ov.getUint16(off);
      if (m !== 0xFFE0 && m !== 0xFFE1) break;
      off += 2 + ov.getUint16(off + 2);
    }
    return new Blob([out.subarray(0, 2), seg, out.subarray(off)], { type: 'image/jpeg' });
  } catch (e) {
    return jpgBlob;
  }
}
