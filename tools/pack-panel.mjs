// Both Android workflows concatenate these six files. Keep the HTML reviewable
// and check its decoded bytes, independent of zlib version and Git line endings.
import { readFileSync, writeFileSync } from 'node:fs';
import { gzipSync, gunzipSync } from 'node:zlib';
import { strict as assert } from 'node:assert';

const file = name => new URL('../overrides/vox_panel.' + name, import.meta.url);
const parts = Array.from({length: 6}, (_, i) => file('segment0' + (i + 1)));
const source = readFileSync(file('html'), 'utf8').replace(/\r\n/g, '\n');
if (process.argv[2] === '--write') {
  const packed = gzipSync(source, {level: 9}).toString('base64');
  const size = Math.ceil(packed.length / parts.length / 4) * 4;
  parts.forEach((part, i) => writeFileSync(part, packed.slice(i * size, (i + 1) * size)));
}
const payload = parts.map(part => readFileSync(part, 'utf8')).join('');
assert.equal(gunzipSync(Buffer.from(payload, 'base64')).toString(), source,
  'HTML differs from the APK payload. Run node tools/pack-panel.mjs --write');
console.log('VOX panel matches the Android payload.');
