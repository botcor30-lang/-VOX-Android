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
    window.panelStyle = { order:['chat','cmd','plan','smart','chain','open','add','gear'], hidden:['open'] };
    const saved = [{id:'a', title:'Встреча',active:true}], deleted = [];
    window.addTestChats = () => {
      for (let i=0; i<36; i++) saved.push({id:String(i),title:'Очень длинное название переписки '.repeat(3) + i});
      refreshChats();
    };
    window.VOX = {
      ready() { readyCount++; },
      getPanelStyle: () => JSON.stringify(panelStyle),
      setMoreOpen: open => { window.trayOpen = open; },
      newChat() {
        saved.forEach(item => item.active = false);
        saved.unshift({id:'new', title:'Новый чат',active:true});
        refreshChats();
      },
      openChat(id) {
        saved.forEach(item => item.active = item.id === id);
        refreshChats();
      },
      openApps: () => calls.push(['apps']),
      getChats: () => JSON.stringify(saved), getTrash: () => JSON.stringify(deleted),
      trashChats(raw) {
        for (const id of JSON.parse(raw)) deleted.push(saved.splice(saved.findIndex(item => item.id === id), 1)[0]);
      },
      restoreChat: id => saved.push(deleted.splice(deleted.findIndex(item => item.id === id),1)[0]),
      emptyTrash: () => { deleted.length = 0; },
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
  assert.equal(await buttons.first().locator('svg').evaluate(el => el.clientWidth), 20);
  assert.equal(await page.locator('#main').evaluate(el => el.clientHeight), 58);
  assert.equal(await page.locator('#main .lens').evaluate(el => getComputedStyle(el).opacity), '0');
  if (width === 390) {
    assert.equal(await page.locator('#voiceLens').count(),0,'no centered microphone');
    assert.equal(await page.locator('#composer').evaluate(e=>e.clientHeight),50);
    const mic = page.locator('#menu [data-k="mic"]');
    await page.tap('#plus');
    await mic.tap();
    assert.deepEqual(await page.evaluate(() => calls.at(-1)), ['mic']);
    await page.evaluate(() => voxVoiceState(true));
    assert.equal(await page.getAttribute('#plus','aria-label'),'Остановить голосовой ввод');
    await page.tap('#plus');
    assert.deepEqual(await page.evaluate(() => calls.splice(0)), [['mic'],['mic']]);
    await page.evaluate(() => voxVoiceState(false));
    await input.fill('Не отправлять');
    await input.dispatchEvent('keydown', {key:'Enter',isComposing:true});
    assert.equal(await input.inputValue(), 'Не отправлять', 'IME composition must not submit');
    await page.tap('#clear');
    await input.blur();
    await page.evaluate(() => {panelStyle.hidden.push('mic'); voxApplyStyle()});
    assert.equal(await mic.evaluate(b=>b.hidden),true);
    await page.evaluate(() => {panelStyle.hidden.pop(); voxApplyStyle()});
    assert.equal(await mic.evaluate(b=>b.hidden),false);
    await page.locator('#plus').press('Enter');
    assert.equal(await page.evaluate(()=>document.activeElement.dataset.k),'mic');
    await page.keyboard.press('Escape');
    assert.equal(await page.evaluate(()=>document.activeElement.id),'plus');
    await input.fill('Не терять при открытии Ещё');
    await buttons.last().tap();
    assert.ok(await input.isHidden());
    await page.mouse.click(180, 125);
    assert.ok(await input.isVisible());
    assert.equal(await input.inputValue(),'Не терять при открытии Ещё');
    await page.tap('#clear');
    await input.blur();
    await buttons.first().press('ArrowRight');
    assert.equal(await page.evaluate(() => document.activeElement.dataset.key),'cmd');
    await page.keyboard.press('End');
    assert.equal(await page.evaluate(() => document.activeElement.dataset.key),'more');
    await page.keyboard.press('Enter');
    assert.equal(await page.evaluate(() => document.activeElement.dataset.key),'chain');
    await page.keyboard.press('Escape');
    assert.equal(await page.evaluate(() => document.activeElement.dataset.key),'more');
  }
  if (width < 820) await page.tap('#burger');
  await page.waitForSelector('#chats .del');
  await page.tap('#chats .del');
  assert.equal(await page.locator('#chats .chat').count(), 1);
  await page.tap('#cancelSelection');
  if (width === 320) {
    await page.tap('#newChat');
    await input.fill('Неотправленный текст');
    await page.tap('#burger');
    await page.tap('[data-chat-id="a"] .chat-name');
    assert.equal(await input.inputValue(), '');
    await page.tap('#burger');
    await page.tap('[data-chat-id="new"] .chat-name');
    assert.equal(await input.inputValue(), 'Неотправленный текст');
    await page.tap('#burger');
    await page.evaluate(() => addTestChats());
    await page.waitForSelector('#chats [data-chat-id="0"]');
    await page.locator('#side').evaluate(el => Promise.all(el.getAnimations().map(anim => anim.finished)));
    const metrics = await page.evaluate(() => {
      const box = id => document.getElementById(id).getBoundingClientRect();
      const rows = [...document.querySelectorAll('#chats .chat')];
      return rows.every(row => {
        const label = row.querySelector('.chat-name').getBoundingClientRect();
        const icon = row.querySelector('.del').getBoundingClientRect();
        return label.right <= icon.left && icon.right <= box('side').right &&
          Math.abs((icon.top+icon.bottom) - (label.top+label.bottom)) < 2;
      }) && box('title').left >= box('burger').right && box('openBin').bottom <= innerHeight &&
        box('chats').bottom < box('openBin').top && document.getElementById('chats').scrollHeight > innerHeight;
    });
    assert.equal(metrics,true,'drawer list, hit areas and controls must align');
    await page.locator('[data-chat-id="a"] .chat-name').click({ delay:720 });
    await page.tap('[data-chat-id="0"] .chat-name');
    assert.equal(await page.locator('.selected').count(),2);
    await page.tap('#deleteSelected');
    assert.equal(await page.locator('#chats .chat').count(),36);
    assert.equal(await page.locator('#openBin').innerText(),'Корзина · 2');
    await page.tap('#openBin');
    await page.tap('#bin [data-chat-id="a"] .back');
    assert.equal(await page.locator('#bin .chat').count(),1);
    await page.tap('#empty');
    assert.equal(await page.locator('#bin .chat').count(),1);
    await page.tap('#empty');
    assert.equal(await page.locator('#bin .chat').count(),0);
    assert.equal(await page.evaluate(() => voxHandleBack()), true);
    await page.waitForSelector('#chats [data-chat-id="a"] .del');
  }
  if (width < 820) {
    await page.tap('#burger');
    await page.waitForSelector('#side', { state:'hidden' });
  }
  await input.fill('Черновик');
  await page.tap('#plus');
  await checkControls(page, main + ',#text,#clear,#send,#plus,#menu button',12);
  assert.equal(await page.locator('#menu button').first().innerText(),'Голосовой ввод');
  await page.tap('#plus');
  assert.equal(await input.inputValue(), 'Черновик');
  await page.tap('#clear');
  assert.equal(await input.inputValue(), '');
  await input.fill('Привет');
  await checkControls(page, main + ', #plus, #text, #clear, #send', 9);
  assert.deepEqual(await page.evaluate(() => {
    const buttons = Array.from(document.querySelectorAll('#composer .round'));
    return [getComputedStyle(document.querySelector('.nav-glass-layer')).backgroundColor,
            ...buttons.map(button => getComputedStyle(button, '::before').width)];
  }), ['rgba(255, 255, 255, 0.05)', '36px', '36px', '36px']);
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
  await page.locator('#menu').waitFor({state:'hidden',timeout:1500});
  assert.equal(await page.getAttribute('#plus','aria-label'), 'Остановить голосовой ввод');
  await page.evaluate(() => voxVoiceState(false));
  assert.equal(await page.getAttribute('#plus','aria-label'), 'Добавить');
  assert.equal(await input.inputValue(), 'Распознанный текст');
  await page.tap('#clear');
  await page.evaluate(() => voxAppendMessage('assistant', 'ДлиннаяСтрока'.repeat(140)));
  assert.ok(await page.locator('#voiceLens').isHidden());
  if (width < 820) {
    assert.equal(await page.evaluate(() => {
      const menu = document.getElementById('burger').getBoundingClientRect();
      const feed = document.querySelector('.feed').getBoundingClientRect();
      return menu.bottom <= feed.top || menu.right <= feed.left + parseFloat(getComputedStyle(document.querySelector('.feed')).paddingLeft);
    }), true, 'scrolled messages must never overlap the menu button');
  }
  assert.ok(await page.evaluate(() => {
    const feed = document.querySelector('.feed');
    const before = feed.scrollTop;
    feed.scrollTop = feed.scrollHeight / 2;
    const visible = feed.getBoundingClientRect().bottom <= document.querySelector('#composer').getBoundingClientRect().top;
    feed.scrollTop = before;
    return visible;
  }), 'long messages must not show through the gaps between floating controls');
  await buttons.nth(4).tap();
  await page.waitForSelector('#more[aria-hidden="false"]');
  assert.ok(await input.isHidden(), 'More must occupy the composer slot');
  await checkControls(page, main + ', #more .base button', 8);
  assert.deepEqual(await page.locator('#more').evaluate(el => [el.clientWidth, el.clientHeight]), [210,46]);
  assert.equal(await page.locator('#more .items svg').first().evaluate(el => el.clientWidth), 17);
  assert.ok(await page.evaluate(() => {
    const feed = document.querySelector('.feed');
    return feed.scrollWidth <= feed.clientWidth &&
      feed.getBoundingClientRect().bottom <= document.getElementById('more').getBoundingClientRect().top &&
      document.querySelector('#feedInner p:last-child').getBoundingClientRect().bottom <=
      document.getElementById('more').getBoundingClientRect().top;
  }), 'last message should fit above the expanded tray');
  await page.tap('#more .base button[aria-label="Опции"]');
  await page.waitForSelector('#more[aria-hidden="true"]', { state: 'attached' });
  await page.evaluate(() => voxSetNativeScreen(true,'options'));
  assert.ok(await input.isHidden() && await page.locator('.feed').isHidden());
  await checkControls(page, main, 5);
  await buttons.last().tap();
  await page.waitForSelector('#more.open');
  assert.equal(await page.evaluate(() => trayOpen),true);
  assert.equal(await page.locator('#more .base .act').getAttribute('data-key'),'gear');
  assert.ok(await input.isHidden());
  await checkControls(page, main + ', #more .base button', 8);
  assert.equal(await page.evaluate(() => voxHandleBack()),true);
  assert.equal(await page.evaluate(() => trayOpen),false);
  await page.evaluate(() => voxSetNativeScreen(true,'plans'));
  assert.equal(await buttons.nth(2).getAttribute('aria-current'),'page');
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
  assert.equal(await page.locator('#main .base').evaluate(el => getComputedStyle(el).maskImage), 'none',
    'the moving lens must not mask text or icons on Android');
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
    // A provider can revoke access after the chooser returns. Never report
    // unreadable text as an attachment, and leave the draft available for retry.
    await input.fill('Сравни с прошлой версией');
    await page.tap('#plus');
    await page.evaluate(() => {
      const read = FileReader.prototype.readAsText;
      FileReader.prototype.readAsText = function () {
        FileReader.prototype.readAsText = read;
        queueMicrotask(() => this.dispatchEvent(new ProgressEvent('error')));
      };
    });
    const retry = page.waitForEvent('filechooser');
    await page.tap('#menu [data-k="file"]');
    await (await retry).setFiles({ name:'test.txt', mimeType:'text/plain', buffer:Buffer.from('текст') });
    await page.waitForFunction(() => calls.some(([key]) => key === 'file') ||
      document.getElementById('toast').textContent.includes('прочитать файл'));
    assert.deepEqual(await page.evaluate(() => calls), [['models']], 'read failure must not attach metadata');
    assert.match(await page.locator('#toast').innerText(), /прочитать файл/);
    assert.equal(await input.inputValue(), 'Сравни с прошлой версией');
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
    for (const [tab,key,destination] of [['commands','chain','chains'],['plans','add','create'],['smart_planner','gear','options']]) {
      await page.evaluate(tab => voxSetNativeScreen(true,tab),tab);
      await buttons.last().tap();
      await page.tap('#more .base [data-key="'+key+'"]');
      assert.deepEqual(await page.evaluate(() => calls.at(-1)), [destination]);
      assert.equal(await page.getAttribute('#more','aria-hidden'),'true');
      assert.ok(await input.isHidden());
    }
    await page.evaluate(() => {
      panelStyle = {
        order:['smart','cmd','plan','chat','chain','open','add','gear'], hidden:['mic','model','send'],
        lightBackdrop:true, userBubble:'#f0f0f0', voxBubble:'#131f33', chatTextScale:140,
        fontFamily:'monospace', fontScale:145, fontStyle:3, buttonScale:140, animations:false
      };
      document.documentElement.style.backgroundColor = 'white';
      voxSetNativeScreen(false,'conversation');
      voxAppendMessage('user','Тест');
    });
    assert.equal(await buttons.first().getAttribute('data-key'),'smart');
    assert.equal(await buttons.nth(3).getAttribute('aria-current'),'page');
    assert.equal(await page.locator('#main .base svg').first().evaluate(el => el.clientWidth),28);
    assert.equal(await page.locator('#main .nav-glass-layer').evaluate(el => getComputedStyle(el).backgroundColor),'rgba(15, 18, 24, 0.87)');
    assert.deepEqual(await page.locator('.feed .me').last().evaluate(el => {
      const style = getComputedStyle(el);
      return [style.fontFamily, style.fontWeight, style.fontStyle, style.color, parseFloat(style.fontSize) > 30];
    }), ['monospace','700','italic','rgb(0, 0, 0)',true]);
    await page.tap('#plus');
    await checkControls(page, '#menu button:visible, #plus', 2);
    await page.tap('#plus');
    await input.fill('Тест');
    assert.ok(await page.locator('#send').isHidden());
    await page.setViewportSize({width:320,height:304});
    await input.focus();
    await checkControls(page, main + ',#text,#clear,#plus',8);
    await buttons.last().tap();
    assert.ok(await input.evaluate(field => document.activeElement !== field));
    await checkControls(page, main + ',#more .base button',9);
    assert.equal(await page.locator('#more').evaluate(el => el.clientWidth), 280);
    await page.tap('#more [data-key="open"]');
    assert.deepEqual(await page.evaluate(() => calls.at(-1)),['apps']);
    await page.setViewportSize({width:390,height:900});
    await checkControls(page, main + ',#text,#clear,#plus',8);
    await page.evaluate(() => {
      panelStyle = { order:['gear','chat','cmd','smart','chain','plan','add'] };
      voxApplyStyle();
    });
    assert.equal(await buttons.first().getAttribute('data-key'),'gear');
    await buttons.first().tap();
    assert.deepEqual(await page.evaluate(() => calls.at(-1)),['options']);
    await page.evaluate(() => {
      panelStyle = { hidden:['gear','chat','cmd','plan','smart','chain','add'] };
      voxApplyStyle();
    });
    await buttons.last().tap();
    assert.equal(await page.locator('#more .base button').count(),1);
    await page.tap('#more .base [data-key="gear"]');
    assert.deepEqual(await page.evaluate(() => calls.at(-1)),['options']);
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
