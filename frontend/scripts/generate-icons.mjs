// Generates the PWA icons in public/: three pillars in the colours of the three rooms, on ink.
// Dependency-free (only node:zlib), so it runs offline: `node scripts/generate-icons.mjs`.
// The output is committed; the build does not run this script.
import { writeFileSync } from 'node:fs';
import { deflateSync } from 'node:zlib';
import { dirname, join } from 'node:path';
import { fileURLToPath } from 'node:url';

const INK = [0x17, 0x18, 0x1d];
const PUBLIC_DIR = join(dirname(fileURLToPath(import.meta.url)), '..', 'public');

// The pillars in a unit box (x right, y down), one for each room: Oggi, Entrate e uscite, Investimenti.
const PILLARS = [
    { x: 0, y: 0.42, w: 0.28, h: 0.58, color: [0x8f, 0xb4, 0xff] },
    { x: 0.36, y: 0.2, w: 0.28, h: 0.8, color: [0xf7, 0xcf, 0x4d] },
    { x: 0.72, y: 0, w: 0.28, h: 1, color: [0x6f, 0xdd, 0x9f] },
];
/** Corner radius of a pillar, as a fraction of its width. */
const PILLAR_CORNER = 0.36;

function insideRoundedRect(x, y, width, height, radius) {
    if (x < 0 || y < 0 || x > width || y > height) return false;
    const cx = Math.min(Math.max(x, radius), width - radius);
    const cy = Math.min(Math.max(y, radius), height - radius);
    return (x - cx) ** 2 + (y - cy) ** 2 <= radius ** 2;
}

/**
 * @param size   width and height in pixels
 * @param glyph  side of the pillars' box as a fraction of the icon
 * @param corner corner radius as a fraction of the icon (0: square, for maskable and apple-touch icons)
 */
function render(size, glyph, corner) {
    const SAMPLES = 4;
    const box = size * glyph;
    const offset = (size - box) / 2;
    const radius = size * corner;
    const rows = [];
    for (let py = 0; py < size; py++) {
        const row = Buffer.alloc(1 + size * 4); // filter byte 0 (none) + RGBA
        for (let px = 0; px < size; px++) {
            const sum = [0, 0, 0];
            let covered = 0;
            for (let sy = 0; sy < SAMPLES; sy++) {
                for (let sx = 0; sx < SAMPLES; sx++) {
                    const x = px + (sx + 0.5) / SAMPLES;
                    const y = py + (sy + 0.5) / SAMPLES;
                    if (!insideRoundedRect(x, y, size, size, radius)) continue;
                    covered++;
                    const pillar = PILLARS.find(({ x: left, y: top, w, h }) =>
                        insideRoundedRect(x - offset - left * box, y - offset - top * box, w * box, h * box, w * box * PILLAR_CORNER),
                    );
                    (pillar?.color ?? INK).forEach((c, i) => (sum[i] += c));
                }
            }
            const i = 1 + px * 4;
            for (let c = 0; c < 3; c++) row[i + c] = covered === 0 ? 0 : Math.round(sum[c] / covered);
            row[i + 3] = Math.round((covered / SAMPLES ** 2) * 255);
        }
        rows.push(row);
    }
    return png(size, Buffer.concat(rows));
}

const CRC_TABLE = Array.from({ length: 256 }, (_, n) => {
    let c = n;
    for (let k = 0; k < 8; k++) c = c & 1 ? 0xedb88320 ^ (c >>> 1) : c >>> 1;
    return c >>> 0;
});

function crc32(buffer) {
    let c = 0xffffffff;
    for (const byte of buffer) c = CRC_TABLE[(c ^ byte) & 0xff] ^ (c >>> 8);
    return (c ^ 0xffffffff) >>> 0;
}

function chunk(type, data) {
    const length = Buffer.alloc(4);
    length.writeUInt32BE(data.length);
    const body = Buffer.concat([Buffer.from(type, 'ascii'), data]);
    const crc = Buffer.alloc(4);
    crc.writeUInt32BE(crc32(body));
    return Buffer.concat([length, body, crc]);
}

function png(size, raw) {
    const header = Buffer.alloc(13);
    header.writeUInt32BE(size, 0);
    header.writeUInt32BE(size, 4);
    header[8] = 8; // bit depth
    header[9] = 6; // RGBA
    return Buffer.concat([
        Buffer.from([0x89, 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a]),
        chunk('IHDR', header),
        chunk('IDAT', deflateSync(raw, { level: 9 })),
        chunk('IEND', Buffer.alloc(0)),
    ]);
}

const hex = color => `#${color.map(c => c.toString(16).padStart(2, '0')).join('')}`;

function svg() {
    const box = 64 * 0.54;
    const offset = (64 - box) / 2;
    const rects = PILLARS.map(({ x, y, w, h, color }) => {
        const [left, top, width, height, corner] = [offset + x * box, offset + y * box, w * box, h * box, w * box * PILLAR_CORNER].map(n => n.toFixed(2));
        return `<rect x="${left}" y="${top}" width="${width}" height="${height}" rx="${corner}" fill="${hex(color)}"/>`;
    });
    return `<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 64 64"><rect width="64" height="64" rx="14" fill="${hex(INK)}"/>${rects.join('')}</svg>\n`;
}

const outputs = {
    'pwa-192x192.png': render(192, 0.54, 0.22),
    'pwa-512x512.png': render(512, 0.54, 0.22),
    // Maskable: full bleed, glyph inside the 80% safe circle.
    'maskable-icon-512x512.png': render(512, 0.42, 0),
    // iOS rounds the corners itself.
    'apple-touch-icon.png': render(180, 0.5, 0),
    'favicon.svg': Buffer.from(svg()),
};
for (const [name, data] of Object.entries(outputs)) {
    writeFileSync(join(PUBLIC_DIR, name), data);
    console.log(`public/${name} (${data.length} bytes)`);
}
