// Generates the PWA icons in public/: a white "M" monogram on the theme colour.
// Dependency-free (only node:zlib), so it runs offline: `node scripts/generate-icons.mjs`.
// The output is committed; the build does not run this script.
import { writeFileSync } from 'node:fs';
import { deflateSync } from 'node:zlib';
import { dirname, join } from 'node:path';
import { fileURLToPath } from 'node:url';

const THEME = [0x0c, 0xa6, 0x78]; // Mantine teal.7, also the manifest theme_color
const PUBLIC_DIR = join(dirname(fileURLToPath(import.meta.url)), '..', 'public');

// A block "M" in a unit box (x right, y down).
const M = [
    [0, 1], [0, 0], [0.24, 0], [0.5, 0.5], [0.76, 0], [1, 0],
    [1, 1], [0.79, 1], [0.79, 0.36], [0.5, 0.86], [0.21, 0.36], [0.21, 1],
];

function insidePolygon(x, y, points) {
    let inside = false;
    for (let i = 0, j = points.length - 1; i < points.length; j = i++) {
        const [xi, yi] = points[i];
        const [xj, yj] = points[j];
        if (yi > y !== yj > y && x < ((xj - xi) * (y - yi)) / (yj - yi) + xi) inside = !inside;
    }
    return inside;
}

function insideRoundedRect(x, y, size, radius) {
    const cx = Math.min(Math.max(x, radius), size - radius);
    const cy = Math.min(Math.max(y, radius), size - radius);
    return (x - cx) ** 2 + (y - cy) ** 2 <= radius ** 2;
}

/**
 * @param size   width and height in pixels
 * @param glyph  side of the M's box as a fraction of the icon
 * @param corner corner radius as a fraction of the icon (0: square, for maskable and apple-touch icons)
 */
function render(size, glyph, corner) {
    const SAMPLES = 4;
    const box = size * glyph;
    const offset = (size - box) / 2;
    const glyphPoints = M.map(([x, y]) => [offset + x * box, offset + y * box * 0.86 + box * 0.07]);
    const radius = size * corner;
    const rows = [];
    for (let py = 0; py < size; py++) {
        const row = Buffer.alloc(1 + size * 4); // filter byte 0 (none) + RGBA
        for (let px = 0; px < size; px++) {
            let bg = 0;
            let fg = 0;
            for (let sy = 0; sy < SAMPLES; sy++) {
                for (let sx = 0; sx < SAMPLES; sx++) {
                    const x = px + (sx + 0.5) / SAMPLES;
                    const y = py + (sy + 0.5) / SAMPLES;
                    if (radius === 0 || insideRoundedRect(x, y, size, radius)) {
                        if (insidePolygon(x, y, glyphPoints)) fg++;
                        else bg++;
                    }
                }
            }
            const total = SAMPLES * SAMPLES;
            const alpha = (bg + fg) / total;
            const white = bg + fg === 0 ? 0 : fg / (bg + fg);
            const i = 1 + px * 4;
            for (let c = 0; c < 3; c++) row[i + c] = Math.round(THEME[c] * (1 - white) + 255 * white);
            row[i + 3] = Math.round(alpha * 255);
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

function svg() {
    const hex = `#${THEME.map(c => c.toString(16).padStart(2, '0')).join('')}`;
    const box = 64 * 0.56;
    const offset = (64 - box) / 2;
    const points = M.map(([x, y]) => `${(offset + x * box).toFixed(2)},${(offset + y * box * 0.86 + box * 0.07).toFixed(2)}`);
    return `<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 64 64"><rect width="64" height="64" rx="14" fill="${hex}"/><polygon points="${points.join(' ')}" fill="#fff"/></svg>\n`;
}

const outputs = {
    'pwa-192x192.png': render(192, 0.56, 0.22),
    'pwa-512x512.png': render(512, 0.56, 0.22),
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
