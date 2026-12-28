/* VOX native integration layer. Keeps the approved HTML/CSS untouched. */
(() => {
  const $ = id => document.getElementById(id);
  const api = () => window.VOX;
  const toast = message => {
    const node = $('toast');
    if (!node) return;
    node.textContent = message;
    node.style.opacity = '1';
    clearTimeout(window.__voxToastTimer);
    window.__voxToastTimer = setTimeout(() => node.style.opacity = '0', 1800);
  };

  // Native Android callbacks use these two public entry points.
  window.voxToast = toast;
  window.voxSetInput = value => {
    const field = $('text');
    if (!field) return;
    field.value = String(value == null ? '' : value);
    field.dispatchEvent(new Event('input', { bubbles: true }));
    field.focus();
  };

  // Native screens are drawn above the WebView. Hide only the chat feed,
  // leaving the approved navigation dock visible and interactive.
  const backdropStyle = document.createElement('style');
  backdropStyle.id = 'vox-native-backdrop';
  backdropStyle.textContent = 'html,body{background:transparent!important;min-height:100%;height:100%}#app,.app{background-color:transparent!important;background-size:cover!important;background-position:center center!important;background-repeat:no-repeat!important;background-attachment:fixed!important;min-height:100%;}#burger{display:flex!important;visibility:visible!important;pointer-events:auto!important;position:absolute!important;top:10px!important;left:12px!important;z-index:10001!important;width:42px!important;height:42px!important;border-radius:50%!important;align-items:center!important;justify-content:center!important;background:rgba(255,255,255,.09)!important;border:1px solid rgba(255,255,255,.16)!important;backdrop-filter:blur(16px)!important;-webkit-backdrop-filter:blur(16px)!important;box-shadow:0 6px 20px rgba(0,0,0,.24)!important}#burger b{left:12px!important}body.vox-native-screen #text,body.vox-native-screen #send,body.vox-native-screen #clear,body.vox-native-screen #menu{visibility:hidden!important;pointer-events:none!important}body.vox-composer-open .feed{transform:translate3d(0,-7vh,0)}.feed{transition:transform .22s cubic-bezier(.2,.7,.2,1);will-change:transform}#menu [data-k="mic"].vox-recording{background:rgba(255,255,255,.16);box-shadow:0 0 0 2px rgba(255,255,255,.34);transform:scale(1.04)}@keyframes voxDotPulse{0%,80%,100%{transform:scale(.55);opacity:.45}40%{transform:scale(1);opacity:1}}.vox-thinking .spin{display:inline-flex;align-items:center;justify-content:center;gap:4px;width:auto;height:16px;animation:none}.vox-thinking .spin i{position:static;display:block;width:5px;height:5px;border-radius:50%;background:#a9c6cc;box-shadow:0 0 7px rgba(169,198,204,.24);animation:voxDotPulse .9s infinite ease-in-out;transform:none;translate:none}.vox-thinking .spin i:nth-child(2){background:#c5b7a5;box-shadow:0 0 7px rgba(197,183,165,.22);animation-delay:.15s}.vox-thinking .spin i:nth-child(3){background:#9fbca9;box-shadow:0 0 7px rgba(159,188,169,.22);animation-delay:.3s}';
  // Scoped optical-glass styling. Keep the chat drawer's original surface untouched.
  backdropStyle.textContent += '#side{transition:transform .32s cubic-bezier(.22,.72,.24,1),opacity .28s ease!important;will-change:transform,opacity;transform-origin:left center;background-color:rgba(13,18,22,.14)!important;background-image:none!important;border-color:rgba(220,238,244,.10)!important;backdrop-filter:blur(20px) saturate(1.08)!important;-webkit-backdrop-filter:blur(20px) saturate(1.08)!important;box-shadow:0 12px 34px rgba(0,0,0,.10)!important}#side:not(.open){opacity:0!important;pointer-events:none!important}#side.open{opacity:1!important;pointer-events:auto!important}body.vox-native-screen #menu button,body.vox-native-screen .get{background-color:rgba(18,24,28,.045)!important;background-image:none!important;border-color:rgba(220,238,244,.10)!important;box-shadow:inset 0 1px 0 rgba(238,248,252,.09),0 3px 12px rgba(0,0,0,.07)!important;backdrop-filter:blur(18px) saturate(1.08)!important;-webkit-backdrop-filter:blur(18px) saturate(1.08)!important;transition:background-color .18s ease,border-color .18s ease,box-shadow .18s ease,transform .18s cubic-bezier(.2,.7,.2,1)!important}#burger:active,#menu button:active,.get:active{transform:scale(.975)!important}#bgBtn,#bgPop{display:none!important;visibility:hidden!important;pointer-events:none!important}';
  document.head.append(backdropStyle);
  // Keep the shipped WebView's original hamburger click handler.
  // Adding a second toggle listener here caused the drawer to open and close
  // during the same tap. Only restore visibility and accessibility.
  const homeMenu = $('burger');
  if (homeMenu) {
    homeMenu.hidden = false;
    homeMenu.removeAttribute('aria-hidden');
    homeMenu.tabIndex = 0;
    homeMenu.setAttribute('aria-label', 'Открыть чаты');
    homeMenu.style.setProperty('display', 'flex', 'important');
    homeMenu.style.setProperty('visibility', 'visible', 'important');
    homeMenu.style.setProperty('pointer-events', 'auto', 'important');
  }
  backdropStyle.textContent += '#side{transition:transform .32s cubic-bezier(.22,.72,.24,1),opacity .28s ease!important;will-change:transform,opacity}#side:not(.open){pointer-events:none!important}#side.open{transform:translateX(0)!important;visibility:visible!important;pointer-events:auto!important}';
  // Own the hamburger's single click handler explicitly. This replaces the
  // page handler rather than stacking a second toggle that can cancel it.
  if (homeMenu) {
    homeMenu.onclick = event => {
      event.preventDefault();
      const drawer = $('side');
      if (!drawer) return;
      const opened = drawer.classList.toggle('open');
      homeMenu.setAttribute('aria-expanded', opened ? 'true' : 'false');
      if (opened && typeof window.refreshChats === 'function') window.refreshChats();
    };
  }
  window.voxSetChatButtonVisible = visible => {
    if (!homeMenu) return;
    const show = !!visible;
    homeMenu.hidden = !show;
    homeMenu.style.setProperty('display', show ? 'flex' : 'none', 'important');
    homeMenu.style.setProperty('visibility', show ? 'visible' : 'hidden', 'important');
    homeMenu.style.setProperty('pointer-events', show ? 'auto' : 'none', 'important');
    if (!show) homeMenu.setAttribute('aria-expanded', 'false');
  };
  window.voxSetChatButtonVisible(true);
  // Close the chat drawer when the user taps outside its actual bounds.
  // Capture phase prevents the outside tap from being retargeted into the drawer.
  document.addEventListener('pointerdown', event => {
    const drawer = $('side');
    if (!drawer || !drawer.classList.contains('open')) return;
    const target = event.target;
    if (drawer.contains(target) || homeMenu?.contains(target)) return;
    drawer.classList.remove('open');
    if (homeMenu) homeMenu.setAttribute('aria-expanded', 'false');
  }, true);

  const composerField = $('text');
  const composer = composerField
    ? (composerField.closest('form,[data-composer],.composer,.input-panel,.inputbar') || composerField.parentElement?.parentElement)
    : null;
  const composerOriginalDisplay = composer ? composer.style.display : '';
  const composerActionNodes = ['send', 'clear', 'menu'].map($).filter(Boolean);
  const composerActionDisplays = composerActionNodes.map(node => node.style.display);

  window.voxSetNativeScreen = active => {
    const feed = document.querySelector('.feed');
    if (feed) {
      feed.style.visibility = active ? 'hidden' : 'visible';
      feed.style.pointerEvents = active ? 'none' : '';
      feed.setAttribute('aria-hidden', active ? 'true' : 'false');
    }
    document.body.classList.toggle('vox-native-screen', !!active);
    const chatsHamburger = $('burger');
    if (chatsHamburger) {
      // The chats drawer belongs to the home/conversation screen only.
      chatsHamburger.style.setProperty('display', active ? 'none' : 'flex', 'important');
      chatsHamburger.style.setProperty('visibility', active ? 'hidden' : 'visible', 'important');
      chatsHamburger.style.setProperty('pointer-events', active ? 'none' : 'auto', 'important');
      chatsHamburger.setAttribute('aria-hidden', active ? 'true' : 'false');
      if (active) chatsHamburger.setAttribute('aria-expanded', 'false');
    }
    document.body.classList.remove('vox-composer-open');
    if (composer && composer !== $('app') && !composer.querySelector('.feed') && !composer.querySelector('nav,[role="navigation"]')) {
      composer.style.display = active ? 'none' : composerOriginalDisplay;
    }
    composerActionNodes.forEach((node, index) => {
      node.style.display = active ? 'none' : composerActionDisplays[index];
    });
  };

  if (composerField) {
    composerField.addEventListener('focus', () => {
      if (document.body.classList.contains('vox-native-screen')) return;
      document.body.classList.add('vox-composer-open');
      const feed = document.querySelector('.feed');
      const scroller = document.querySelector('.feed');
      const nearBottom = scroller && scroller.scrollHeight - scroller.scrollTop - scroller.clientHeight < 90;
      if (feed && nearBottom) requestAnimationFrame(() => { scroller.scrollTop = scroller.scrollHeight; });
    });
    composerField.addEventListener('blur', () => {
      document.body.classList.remove('vox-composer-open');
    });
  }
  window.voxBackdropChanged = () => {
    document.documentElement.style.background = 'transparent';
    document.body.style.background = 'transparent';
    const app = $('app');
    if (app) app.style.backgroundColor = 'transparent';
  };
  window.voxVoiceState = active => {
    const button = $('menu') && $('menu').querySelector('[data-k="mic"]');
    if (!button) return;
    button.classList.toggle('vox-recording', !!active);
    button.setAttribute('aria-pressed', active ? 'true' : 'false');
    button.setAttribute('aria-label', active ? 'Остановить голосовой ввод' : 'Голосовой ввод');
  };
  window.voxBeginThinking = () => {
    window.__voxThinking = true;
    const feed = $('feedInner');
    if (!feed || feed.querySelector('.vox-thinking')) return;
    const item = document.createElement('p');
    item.className = 'think vox-thinking';
    item.setAttribute('role', 'status');
    item.setAttribute('aria-label', 'VOX формирует ответ');
    const spinner = document.createElement('span');
    spinner.className = 'spin';
    for (let i = 0; i < 3; i++) spinner.append(document.createElement('i'));
    item.append(spinner, document.createTextNode('Думаю…'));
    const lastUser = Array.from(feed.querySelectorAll('.me')).pop();
    if (lastUser) feed.insertBefore(item, lastUser.nextSibling);
    else feed.append(item);
    const scroller = document.querySelector('.feed');
    if (scroller) scroller.scrollTop = scroller.scrollHeight;
    clearTimeout(window.__voxThinkingTimer);
    window.__voxThinkingTimer = setTimeout(() => {
      item.remove();
      toast('VOX не получил ответ вовремя');
    }, 90000);
  };
  window.voxEndThinking = () => {
    window.__voxThinking = false;
    clearTimeout(window.__voxThinkingTimer);
    const item = $('feedInner') && $('feedInner').querySelector('.vox-thinking');
    if (item) item.remove();
  };

  function loadMessages(raw) {
    const feed = $('feedInner');
    if (!feed) return;
    let messages = [];
    try { messages = JSON.parse(raw || '[]'); } catch (_) {}
    const scroller = document.querySelector('.feed');
    const wasNearBottom = !!scroller && scroller.scrollHeight - scroller.scrollTop - scroller.clientHeight < 90;
    const existing = Array.from(feed.children).filter(node => !node.classList.contains('vox-thinking'));
    let prefix = 0;
    while (prefix < existing.length && prefix < messages.length) {
      const node = existing[prefix];
      const message = messages[prefix] || {};
      const role = message.role === 'user' ? 'me' : 'answer';
      if (node.className !== role || node.textContent !== String(message.text || '')) break;
      prefix++;
    }
    if (prefix !== existing.length || prefix !== messages.length) {
      existing.slice(prefix).forEach(node => node.remove());
      for (let i = prefix; i < messages.length; i++) {
        const message = messages[i] || {};
        const item = document.createElement('p');
        item.className = message.role === 'user' ? 'me' : 'answer';
        item.textContent = String(message.text || '');
        feed.append(item);
      }
    }
    if (window.__voxThinking) window.voxBeginThinking();
    if (scroller && wasNearBottom && prefix < messages.length) {
      requestAnimationFrame(() => { scroller.scrollTop = scroller.scrollHeight; });
    }
  }

  window.voxLoadMessages = loadMessages;
  window.voxAppendMessage = (role, text) => {
    const feed = $('feedInner');
    if (!feed) return;
    if (role !== 'user') window.voxEndThinking();
    const item = document.createElement('p');
    item.className = role === 'user' ? 'me' : 'answer';
    item.textContent = String(text || '');
    feed.append(item);
    if (role === 'user') {
      const thinking = feed.querySelector('.vox-thinking');
      if (thinking) feed.insertBefore(thinking, item.nextSibling);
    }
    const scroller = document.querySelector('.feed');
    if (scroller) scroller.scrollTop = scroller.scrollHeight;
  };

  window.refreshChats = () => {
    if (!api()) return;
    try { chats = JSON.parse(api().getChats() || '[]'); } catch (_) { chats = []; }
    try { bin = JSON.parse(api().getTrash() || '[]'); } catch (_) { bin = []; }
    draw();
  };

  window.chatRow = item => {
    const rowNode = row(item.title || 'Новый чат', '<button class="del"><i></i>' + ic + '</button>');
    rowNode.dataset.chatId = String(item.id || '');
    const button = rowNode.querySelector('.del');
    button.setAttribute('aria-label', 'Зажмите, чтобы удалить: ' + (item.title || 'Новый чат'));
    rowNode.querySelector('span').onclick = () => {
      if (api()) api().openChat(item.id);
      $('side').classList.remove('open');
      $('burger').setAttribute('aria-expanded', 'false');
    };
    let hold = 0, removed = false;
    const down = () => {
      if (hold || removed) return;
      button.classList.add('down');
      hold = setTimeout(() => {
        removed = true;
        const bounds = rowNode.getBoundingClientRect();
        rowNode.animate(
          [
            { opacity: 1, transform: 'translate3d(0,0,0) scale(1)', filter: 'blur(0px)' },
            { opacity: .92, transform: 'translate3d(0,8px,0) scale(.98)', filter: 'blur(.2px)', offset: .18 },
            { opacity: 0, transform: 'translate3d(0,46px,0) scale(.82)', filter: 'blur(2px)' }
          ],
          { duration: 420, easing: 'cubic-bezier(.22,.72,.24,1)', fill: 'forwards' }
        ).onfinish = () => {
          if (api()) api().trashChat(item.id);
          refreshChats();
          const target = $('openBin');
          if (target) target.animate([{ transform: 'none' }, { transform: 'scale(1.12)' }, { transform: 'none' }], { duration: 260 });
        };
      }, 1200);
    };
    const up = () => { clearTimeout(hold); hold = 0; button.classList.remove('down'); };
    button.onpointerdown = down;
    ['pointerup', 'pointerleave', 'pointercancel', 'blur'].forEach(name => button.addEventListener(name, up));
    button.oncontextmenu = event => event.preventDefault();
    return rowNode;
  };

  window.draw = () => {
    if (!$('chats') || !$('bin')) return;
    const inBin = $('openBin').getAttribute('aria-pressed') === 'true';
    $('title').textContent = inBin ? 'Корзина' : 'Чаты';
    $('hint').textContent = inBin ? 'Чаты можно восстановить' : 'Зажмите корзину у чата, чтобы удалить';
    $('chats').hidden = inBin;
    $('bin').hidden = !inBin;
    $('empty').hidden = !inBin || !bin.length;
    $('openBin').innerHTML = inBin ? '← К чатам' : ic + 'Корзина · ' + bin.length;
    const chatList = $('chats');
    const binList = $('bin');
    const previousTops = new Map(Array.from(chatList.children).filter(node => node.dataset.chatId)
      .map(node => [node.dataset.chatId, node.getBoundingClientRect().top]));
    chatList.replaceChildren();
    binList.replaceChildren();
    if (!chats.length) {
      chatList.textContent = 'Чатов нет';
    } else {
      const fragment = document.createDocumentFragment();
      chats.forEach(item => fragment.append(chatRow(item)));
      chatList.append(fragment);
      Array.from(chatList.children).forEach(node => {
        const oldTop = previousTops.get(node.dataset.chatId);
        if (oldTop == null) return;
        const delta = oldTop - node.getBoundingClientRect().top;
        if (Math.abs(delta) > 1) node.animate(
          [{ transform: 'translate3d(0,' + delta + 'px,0)' }, { transform: 'translate3d(0,0,0)' }],
          { duration: 250, easing: 'cubic-bezier(.2,.7,.2,1)' }
        );
      });
    }
    if (!bin.length) {
      binList.textContent = 'Корзина пуста';
    } else {
      const fragment = document.createDocumentFragment();
      bin.forEach(item => {
        const node = row(item.title || 'Новый чат', '<button class="back">Восстановить</button>');
        node.querySelector('button').onclick = () => {
          node.querySelector('button').disabled = true;
          if (api()) api().restoreChat(item.id);
          refreshChats();
        };
        fragment.append(node);
      });
      binList.append(fragment);
    }
  };

  // The navigation uses pointer capture, so the generated click can be retargeted
  // to the nav container. Listen to pointerup on the actual tray instead.
  const moreTray = $('more');
  const mainTray = $('main');
  const syncMoreState = () => {
    const trigger = mainTray && mainTray.querySelector('.items.base button[aria-label="Ещё"],.items.base button[aria-label="Еще"]');
    if (trigger && moreTray) trigger.setAttribute('aria-expanded', moreTray.classList.contains('open') ? 'true' : 'false');
    if (moreTray) moreTray.setAttribute('aria-hidden', moreTray.classList.contains('open') ? 'false' : 'true');
  };
  if (moreTray) {
    moreTray.style.transform = 'translateY(30px)';
    moreTray.style.willChange = 'transform, opacity';
    moreTray.style.transition = 'transform .26s cubic-bezier(.2,.7,.2,1), opacity .24s ease, visibility .24s ease';
    const trayStyle = document.createElement('style');
    trayStyle.textContent = '#more.open{transform:translateY(0)!important;pointer-events:auto!important}#more:not(.open){transform:translateY(30px)!important;pointer-events:none!important}.nav-refract-rim,.nav.moving .nav-refract-rim{-webkit-backdrop-filter:none!important;backdrop-filter:none!important}';
    document.head.append(trayStyle);
    moreTray.addEventListener('pointerup', () => {
      requestAnimationFrame(() => {
        moreTray.classList.remove('open');
        syncMoreState();
      });
    });
    moreTray.addEventListener('pointercancel', () => {
      requestAnimationFrame(syncMoreState);
    });
  }
  if (mainTray) {
    mainTray.addEventListener('pointerup', () => requestAnimationFrame(syncMoreState));
    mainTray.addEventListener('pointercancel', () => requestAnimationFrame(syncMoreState));
  }
  syncMoreState();

  // The original capsule path used 84 samples and two live SVG filter passes.
  // Keep the same shape while reducing per-frame path generation work.
  if (typeof window.capsulePath === 'function') {
    window.capsulePath = function(w, h, pad, lx, amp, sigma) {
      const r = h / 2, steps = 44, top = [], bot = [];
      for (let i = 0; i <= steps; i++) {
        const px = r + (w - 2 * r) * (i / steps);
        const dx = px - lx;
        const g = amp * Math.exp(-(dx * dx) / (2 * sigma * sigma));
        top.push((i ? 'L' : 'M') + px.toFixed(2) + ',' + (pad - g).toFixed(2));
        bot.unshift('L' + px.toFixed(2) + ',' + (pad + h + g).toFixed(2));
      }
      const gL = amp * Math.exp(-((r - lx) * (r - lx)) / (2 * sigma * sigma));
      const gR = amp * Math.exp(-((w - r - lx) * (w - r - lx)) / (2 * sigma * sigma));
      const rL = r + gL, rR = r + gR;
      return top.join(' ') + ' A' + rR.toFixed(2) + ',' + rR.toFixed(2) + ' 0 0 1 ' +
        (w - r).toFixed(2) + ',' + (pad + h + gR).toFixed(2) + ' ' + bot.join(' ') +
        ' A' + rL.toFixed(2) + ',' + rL.toFixed(2) + ' 0 0 1 ' + r.toFixed(2) + ',' +
        (pad - gL).toFixed(2) + ' Z';
    };
  }

  $('send').onclick = () => {
    const text = $('text').value.trim();
    if (!text) return;
    if (api()) {
      // Exact local small-talk matches bypass the thinking indicator and the AI model.
      const quickAnswer = typeof api().quickReply === 'function' ? api().quickReply(text) : '';
      if (quickAnswer) api().submitQuickReply(text, quickAnswer);
      else {
        window.voxBeginThinking();
        api().submitCommand(text);
      }
    } else {
      window.voxEndThinking();
      toast('VOX недоступен');
    }
    $('text').value = '';
    $('send').hidden = true;
    $('clear').hidden = true;
    $('text').blur();
    document.body.classList.remove('vox-composer-open');
    if (window.innerWidth < 820) $('text').blur();
  };
  $('text').onkeydown = event => {
    if (event.key === 'Enter') {
      event.preventDefault();
      $('send').click();
    }
  };

  $('menu').onclick = event => {
    const button = event.target.closest('button');
    if (!button) return;
    const action = button.dataset.k;
    // Keep the microphone action visible while listening; it also remains the
    // persistent stop control until the user closes the composer menu.
    if (action === 'mic') {
      menu(true);
      if (api()) api().startVoice();
      else toast('VOX недоступен');
      return;
    }
    menu(false);
    if (!api()) return toast('VOX недоступен');
    if (action === 'smart') api().showModels();
    else if (action === 'file') $('file').click();
  };

  $('file').onchange = event => {
    const file = event.target.files && event.target.files[0];
    if (!file) return;
    const send = text => {
      if (api()) api().attachFile(file.name, file.type || '', file.size, text || '');
      else toast('VOX недоступен');
    };
    if (file.size > 2 * 1024 * 1024) {
      send('');
      toast('Файл больше 2 МБ: переданы имя и размер');
    } else if (file.type.startsWith('text/') || /\.(txt|md|json|csv|xml|html|kt|js|css|py|log)$/i.test(file.name)) {
      const reader = new FileReader();
      reader.onload = () => send(String(reader.result || ''));
      reader.onerror = () => send('');
      reader.readAsText(file);
    } else send('');
    event.target.value = '';
  };

  $('bgFile').onchange = event => {
    const file = event.target.files && event.target.files[0];
    if (!file) return;
    const reader = new FileReader();
    reader.onload = () => {
      const source = String(reader.result || '');
      const image = new Image();
      image.onload = () => {
        // Bound stored wallpaper size so high-resolution phone photos do not
        // exceed WebView localStorage quota and disappear after restart.
        const scale = Math.min(1, 1920 / Math.max(image.naturalWidth, image.naturalHeight));
        const canvas = document.createElement('canvas');
        canvas.width = Math.max(1, Math.round(image.naturalWidth * scale));
        canvas.height = Math.max(1, Math.round(image.naturalHeight * scale));
        const context = canvas.getContext('2d');
        if (!context) { toast('Не удалось обработать изображение'); return; }
        context.drawImage(image, 0, 0, canvas.width, canvas.height);
        const data = canvas.toDataURL('image/jpeg', 0.84);
        $('app').style.backgroundImage = 'url("' + data + '")';
        $('app').style.backgroundColor = 'transparent';
        try { localStorage.setItem('vox_panel_bg', data); }
        catch (_) { toast('Не удалось сохранить фон: недостаточно места'); }
        $('bgReset').hidden = false;
        $('bgPop').classList.remove('open');
        $('bgBtn').setAttribute('aria-expanded', 'false');
        toast('Фон установлен');
      };
      image.onerror = () => toast('Не удалось открыть изображение');
      image.src = source;
    };
    reader.onerror = () => toast('Не удалось прочитать изображение');
    reader.readAsDataURL(file);
    event.target.value = '';
  };
  $('bgReset').onclick = () => {
    $('app').style.backgroundImage = 'none';
    $('app').style.backgroundColor = 'transparent';
    try { localStorage.removeItem('vox_panel_bg'); } catch (_) {}
    $('bgFile').value = '';
    $('bgReset').hidden = true;
    $('bgPop').classList.remove('open');
    $('bgBtn').setAttribute('aria-expanded', 'false');
    toast('Фон очищен');
  };

  $('empty').onclick = () => {
    if (api()) api().emptyTrash();
    refreshChats();
  };
  $('openBin').onclick = () => {
    $('openBin').setAttribute('aria-pressed', $('openBin').getAttribute('aria-pressed') !== 'true');
    refreshChats();
    enter($('bin').hidden ? $('chats') : $('bin'));
  };

  document.querySelectorAll('.card .get').forEach(button => {
    button.onclick = () => {
      if (api()) api().showModels();
      else toast('Локальные модели недоступны');
      sheet(false);
    };
  });

  try {
    const background = localStorage.getItem('vox_panel_bg');
    if (background) {
      $('app').style.backgroundImage = 'url("' + background + '")';
      $('app').style.backgroundColor = 'transparent';
      $('bgReset').hidden = false;
    }
  } catch (_) {}

  refreshChats();
  if (api()) api().ready();
})();