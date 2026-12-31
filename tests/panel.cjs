// node tests/panel.cjs · requires Playwright and Chromium (or set CHROME_PATH).
const assert = require('node:assert/strict');
const { readFileSync } = require('node:fs');
const { join } = require('node:path');
const { gunzipSync } = require('node:zlib');
const { chromium } = require('playwright');

// Test the assets the Android workflow ships, including the native bridge.
const read = name => readFileSync(join(__dirname, '../overrides', name), 'utf8');
const data = [1, 2, 3, 4, 5, 6].map(n => read('vox_panel.segment0' + n)).join('');
const html = gunzipSync(Buffer.from(data, 'base64')).toString();
assert.equal(html, read('vox_panel.html').replace(/\r\n/g, '\n'), 'Repack the WebView HTML before testing');
const tag = '<script src="vox_panel_bridge.js"></script>';
const panel = html.includes(tag) ? html : html.replace('</body>', tag + '\n</body>');

async function checkControls(page, selectors, count) {
  const issues = await page.locator(selectors).evaluateAll(async elements => {
    // Measure final hit areas after the menu or tray has opened.
    const transitions = document.querySelector('.dock').getAnimations({ subtree: true });
    await Promise.allSettled(transitions.filter(a => a instanceof CSSTransition).map(a => a.finished));
    const errors = [];
    const boxes = [];
    for (const el of elements) {
      const { left, top, right, bottom, width, height } = el.getBoundingClientRect();
      const label = el.id || el.getAttribute('aria-label');
      const min = 44;
      if (width < min || height < min || left < 0 || top < 0 || right > innerWidth || bottom > innerHeight)
        errors.push([label, 'size or bounds', left, top, width, height]);
      if (!el.contains(document.elementFromPoint(left + width / 2, top + height / 2)))
        errors.push([label, 'covered']);
      for (const box of boxes) {
        if (box.left < right && box.right > left && box.top < bottom && box.bottom > top)
          errors.push([label, 'overlaps', box.label]);
      }
      boxes.push({ left, top, right, bottom, label });
    }
    return { count: boxes.length, errors };
  });
  assert.deepEqual(issues, { count, errors: [] }, selectors);
}

async function run(browser, width, height, reducedMotion) {
  const page = await browser.newPage({ viewport: { width, height }, hasTouch: true, isMobile: true, reducedMotion });
  page.setDefaultTimeout(5000);
  const errors = [];
  page.on('pageerror', error => errors.push(error.message));
  await page.route('**/*', route => {
    switch (route.request().url()) {
      case 'https://vox.test/': return route.fulfill({ contentType: 'text/html', body: panel });
      case 'https://vox.test/vox_panel_bridge.js':
        return route.fulfill({ contentType: 'text/javascript', body: read('vox_panel_bridge.js') });
      default: return route.abort();
    }
  });
  await page.addInitScript(() => {
    window.calls = [];
    window.readyCount = 0;
    const saved = [{id:'a', title:'Встреча'}], deleted = [];
    window.VOX = {
      ready() { readyCount++; },
      getChats: () => JSON.stringify(saved), getTrash: () => JSON.stringify(deleted),
      trashChat: id => { if (id === 'a') deleted.push(saved.pop()); },
      restoreChat: id => { if (id === 'a') saved.push(deleted.pop()); },
      quickReply: text => text === 'Привет' ? 'Привет!' : '',
      submitQuickReply: (text, reply) => calls.push([text, reply]),
      submitCommand: text => calls.push([text]),
      startVoice: () => calls.push(['mic']),
      showModels: () => calls.push(['models']),
      showChains: () => calls.push(['chains']),
      createCommand: () => calls.push(['create']),
      attachFile: (name, type, size, text) => calls.push(['file', name, text]),
      showOptions: () => calls.push(['options']),
      navigate: key => calls.push(['navigate', key])
    };
    const frame = window.requestAnimationFrame.bind(window);
    window.frameCount = 0;
    window.requestAnimationFrame = fn => { window.frameCount++; return frame(fn); };
  });
  await page.goto('https://vox.test/');
  const input = page.locator('#text');
  const main = '#main .base button';
  const buttons = page.locator(main);
  assert.equal(await page.evaluate(() => readyCount), 1);
  if (width < 820) await page.tap('#burger');
  await page.waitForSelector('#chats .del');
  await page.tap('#chats .del');
  assert.equal(await page.locator('#chats .chat').count(), 1);
  if (width === 320) {
    await page.locator('#chats .del').focus();
    await page.keyboard.down('Space');
    await page.waitForSelector('#chats .chat', { state:'detached' });
    await page.keyboard.up('Space');
    await page.tap('#openBin');
    await page.tap('#bin .back');
    await page.tap('#openBin');
    await page.waitForSelector('#chats .del');
  }
  if (width < 820) {
    await page.tap('#burger');
    await page.waitForSelector('#side', { state:'hidden' });
  }
  await input.fill('Черновик');
  await page.tap('#plus');
  for (const id of ['#clear','#send','#text']) assert.ok(await page.locator(id).isHidden());
  await page.tap('#plus');
  assert.equal(await input.inputValue(), 'Черновик');
  await page.tap('#clear');
  assert.equal(await input.inputValue(), '');
  await input.fill('Привет');
  await checkControls(page, main + ', #plus, #text, #clear, #send', 9);
  await input.press('Enter');
  assert.equal(await page.locator('.vox-thinking').count(), 0);
  await input.fill('Планы на завтра');
  await page.tap('#send');
  assert.equal(await input.inputValue(), '');
  await page.waitForSelector('.vox-thinking');
  if (reducedMotion === 'reduce')
    assert.equal(await page.locator('.vox-thinking').evaluate(el => el.getAnimations({ subtree: true })
      .some(a => a.effect.getTiming().iterations === Infinity)), false, 'looping thinking animation');
  await page.evaluate(() => voxEndThinking());

  await page.tap('#plus');
  await checkControls(page, main + ', #plus, #menu button', 9);
  await page.tap('#menu [data-k="mic"]');
  await page.evaluate(() => voxVoiceState(true));
  await page.evaluate(() => voxSetInput('Распознанный текст'));
  assert.ok(await page.locator('#menu [data-k="mic"]').isVisible());
  assert.equal(await page.getAttribute('#menu [data-k="mic"]', 'aria-pressed'), 'true');
  await page.evaluate(() => voxVoiceState(false));
  await page.tap('#plus');
  assert.equal(await input.inputValue(), 'Распознанный текст');
  await page.tap('#clear');
  await page.evaluate(() => voxAppendMessage('assistant', 'ДлиннаяСтрока'.repeat(140)));
  await buttons.nth(4).tap();
  await page.waitForSelector('#more[aria-hidden="false"]');
  await checkControls(page, main + ', #more .base button, #plus, #text', 10);
  assert.ok(await page.evaluate(() => {
    const feed = document.querySelector('.feed');
    return feed.scrollWidth <= feed.clientWidth &&
      document.querySelector('#feedInner p:last-child').getBoundingClientRect().bottom <=
      document.getElementById('more').getBoundingClientRect().top;
  }), 'last message should fit above the expanded tray');
  await page.tap('#more .base button[aria-label="Опции"]');
  await page.waitForSelector('#more[aria-hidden="true"]', { state: 'attached' });
  await page.evaluate(() => voxSetNativeScreen(true));
  assert.ok(await input.isHidden() && await page.locator('.feed').isHidden());
  await checkControls(page, main, 5);
  await buttons.nth(1).tap();
  await buttons.first().tap();
  await page.evaluate(() => voxSetNativeScreen(false));
  assert.ok(await input.isVisible() && await page.locator('.feed').isVisible());
  assert.deepEqual(await page.evaluate(() => calls), [
    ['Привет', 'Привет!'], ['Планы на завтра'], ['mic'], ['options'], ['navigate', 'cmd'], ['navigate', 'chat']
  ]);
  const dock = await page.locator('#main').boundingBox();
  await page.mouse.move(dock.x + dock.width / 10, dock.y + dock.height / 2);
  await page.mouse.down();
  await page.mouse.move(dock.x + dock.width / 2, dock.y + dock.height / 2, {steps: 4});
  await page.mouse.up();
  assert.deepEqual(await page.evaluate(() => calls.at(-1)), ['navigate', 'plan']);
  await buttons.nth(4).press('Enter');
  await page.waitForSelector('#more[aria-hidden="false"]');
  await page.keyboard.press('Escape');
  assert.equal(await buttons.nth(2).getAttribute('aria-current'), 'page');
  if (width === 390) {
    await page.evaluate(() => { calls.length = 0; });
    await page.tap('#plus');
    await page.tap('#menu [data-k="smart"]');
    await page.tap('#plus');
    const chooser = page.waitForEvent('filechooser');
    await page.tap('#menu [data-k="file"]');
    await (await chooser).setFiles({ name: 'test.txt', mimeType:'text/plain', buffer: Buffer.from('текст') });
    await page.waitForFunction(() => calls.some(([key]) => key === 'file'));
    for (const index of [0, 1]) {
      await buttons.last().tap();
      await page.locator('#more .base button').nth(index).tap();
    }
    assert.deepEqual(await page.evaluate(() => calls), [
      ['models'], ['file', 'test.txt', 'текст'], ['chains'], ['create']
    ]);
    await page.evaluate(() => {
      const buttons = document.querySelectorAll('#main .base button');
      for (let i=0; i<40; i++) buttons[i % 4].click();
    });
    assert.equal(await buttons.nth(3).getAttribute('aria-current'), 'page');
    assert.deepEqual(await page.evaluate(() => calls.at(-1)), ['navigate','smart']);
  }
  if (reducedMotion === 'reduce') assert.equal(await page.locator('.nav.moving').count(), 0);
  await page.waitForFunction(() => !document.querySelector('.nav.moving'));
  // Sample several 140ms cycles of the original lens timer after the spring settles.
  await page.waitForTimeout(800);
  const frames = await page.evaluate(() => frameCount);
  await page.waitForTimeout(500);
  assert.equal(await page.evaluate(() => frameCount), frames, 'dock continues repainting while idle');
  assert.deepEqual(errors, []);
  await page.close();
  console.log('OK', width, height, reducedMotion);
}

(async () => {
  const browser = await chromium.launch({ executablePath: process.env.CHROME_PATH });
  try {
    await run(browser, 320, 640, 'no-preference');
    await run(browser, 390, 780, 'reduce');
    await run(browser, 740, 360, 'reduce');
    await run(browser, 1024, 768, 'no-preference');
  } finally {
    await browser.close();
  }
})().catch(error => { console.error(error); process.exitCode = 1; });
