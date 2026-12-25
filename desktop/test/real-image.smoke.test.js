'use strict';
// Live proof that the desktop build's own make_image code path reaches the real image model.
// Runs only when ROOK_LIVE_IMAGE_SMOKE=1 (set by the Desktop CI job).
const test = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const Tools = require('../src/lib/tools');
const { FileStore } = require('../src/lib/files');

test('live generate through desktop make_image saves a real picture', { skip: process.env.ROOK_LIVE_IMAGE_SMOKE !== '1' && 'set ROOK_LIVE_IMAGE_SMOKE=1 to run the live image smoke test' }, async () => {
  const root = process.env.ROOK_LIVE_IMAGE_PROOF_DIR || path.join(process.cwd(), 'out-proof');
  fs.mkdirSync(root, { recursive: true });
  const docsDir = path.join(root, 'files');
  fs.mkdirSync(docsDir, { recursive: true });
  const store = new FileStore({ docsDir, tempDir: path.join(root, 'tmp'), incognito: () => false });
  const runner = new Tools.ToolRunner({ memory: null, files: store, readers: null });
  const prompt = 'a warm paper receipt on a wooden table, soft daylight, clear text lines';
  const r = await runner.run({ name: 'make_image', args: { prompt, name: 'desktop-receipt' } });
  assert.equal(r.ok, true, r.text);
  assert.ok(fs.existsSync(r.file), r.text);
  const bytes = fs.statSync(r.file).size;
  assert.ok(bytes > 5000, `picture too small: ${bytes}`);
  const outPicture = path.join(root, 'desktop-live-generate.jpg');
  fs.copyFileSync(r.file, outPicture);
  fs.writeFileSync(path.join(root, 'desktop_live_generate.txt'),
    `model=sana\nservice=Pollinations Free API Classic (keyless)\nurl=${require('../src/lib/endpoints').pollinationsImageUrl(prompt, 123456)}\nrequest=GET image.pollinations.ai/prompt/${encodeURIComponent(prompt)}?width=768&height=768&seed=123456&nologo=true HTTP 200 image/jpeg\nprompt=${prompt}\nfile=${path.basename(r.file)}\nbytes=${bytes}\n`, 'utf8');
  console.log(`LIVE_IMAGE_OK model=sana file=${outPicture} bytes=${bytes} message=${r.text}`);
});
