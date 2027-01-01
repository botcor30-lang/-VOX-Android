/* VOX Android integration for vox_panel.html. */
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
    if (!document.body.classList.contains('listening')) field.focus();
  };

  // Native screens are drawn above the WebView. Hide only the chat feed,
  // leaving the approved navigation dock visible and interactive.
  const backdropStyle = document.createElement('style');
  backdropStyle.id = 'vox-native-backdrop';
  backdropStyle.textContent = `
    html,body{background:transparent;height:100%}
    #app{background-color:transparent;min-height:100%}
    #bgBtn,#bgPop{display:none}
    #side:not(.open){pointer-events:none}
    #side.open{pointer-events:auto}
    body.vox-native-screen #side{display:none}
    @media (min-width:820px) {
      body:not(.vox-native-screen) #side{pointer-events:auto}
      body.vox-native-screen #app{display:block}
      body.vox-native-screen .dock{left:0}
    }
  `;
  document.head.append(backdropStyle);
  const homeMenu = $('burger');
  homeMenu.setAttribute('aria-controls', 'side');
  homeMenu.onclick = () => setDrawer(!$('side').classList.contains('open'));
  $('drawerShade').onclick = () => setDrawer(false);

  function setDrawer(open) {
    const restoring = !open && $('side').contains(document.activeElement);
    if (open) {
      menu(false);
      if ($('more').classList.contains('open')) showMore(false);
      $('text').blur();
    } else {
      cancelHold();
      resetSelection();
      $('openBin').setAttribute('aria-pressed', 'false');
      confirmEmpty = false;
    }
    $('side').classList.toggle('open', open);
    homeMenu.setAttribute('aria-expanded', String(open));
    homeMenu.setAttribute('aria-label', open ? 'Закрыть чаты' : 'Открыть чаты');
    document.querySelector('.dock').inert = open;
    document.querySelector('.feed').inert = open;
    if (restoring && innerWidth < 820 && !document.body.classList.contains('vox-native-screen')) {
      homeMenu.focus({preventScroll:true});
    }
    if (open) refreshChats();
  }

  window.voxOpenChats = () => setDrawer(true);
  window.voxHandleBack = () => {
    if (selected.size) resetSelection();
    else if (confirmEmpty) { confirmEmpty = false; updateActions(); }
    else if (inTrash()) $('openBin').click();
    else if ($('side').classList.contains('open')) setDrawer(false);
    else if ($('more').classList.contains('open')) showMore(false);
    else if ($('menu').classList.contains('open')) menu(false);
    else return false;
    return true;
  };

  function readableInk(hex) {
    const channels = hex.slice(1).match(/../g).map(pair => {
      const c = parseInt(pair,16) / 255;
      return c <= .04045 ? c / 12.92 : ((c + .055) / 1.055) ** 2.4;
    });
    return channels[0]*.2126 + channels[1]*.7152 + channels[2]*.0722 > .179 ? '#000000' : '#ffffff';
  }

  // Read only persisted options. A missing value restores the original material.
  window.voxApplyStyle = () => {
    let style;
    try { style = JSON.parse(api()?.getPanelStyle?.() || '{}'); } catch (_) { return; }
    if (!style || typeof style !== 'object') return;
    const valid = color => /^#[0-9a-f]{6}$/i.test(color);
    const set = (name, value) => document.documentElement.style.setProperty('--' + name, value || '');
    const alpha = Math.min(100, Math.max(35, Number(style.bubbleAlpha) || 100));
    const opacity = Math.round(alpha * 2.55).toString(16).padStart(2, '0');
    for (const [prefix, fallback] of [['user','#285fc7'],['vox','#23262b']]) {
      const color = style[prefix+'Bubble'];
      const background = valid(color) ? color : fallback;
      set(prefix+'-bubble', (valid(color) || alpha < 100) ? background + opacity : '');
      set(prefix+'-ink', valid(style.fontColor) ? style.fontColor : valid(color) ? readableInk(color) : '');
    }
    set('action', valid(style.accent) ? style.accent : '');
    set('action-ink', valid(style.accent) ? readableInk(style.accent) : '');
    set('message-font', style.fontFamily === 'sans-serif' ? '' : style.fontFamily);
    const textScale = Math.min(140, Math.max(80, style.chatTextScale || 100)) / 100;
    const fontScale = Math.min(145, Math.max(75, style.fontScale || 100)) / 100;
    set('message-size', textScale * fontScale === 1 ? '' : Math.max(12, 15 * textScale * fontScale) + 'px');
    set('drawer-font', Math.max(13, 15 * fontScale) + 'px');
    set('editor-size', Math.max(16, 16 * fontScale) + 'px');
    set('message-style', style.fontStyle & 2 ? 'italic' : '');
    set('message-weight', style.fontStyle & 1 ? '700' : '');
    set('icon-scale', String(Math.min(140, Math.max(70, style.buttonScale || 100)) / 100));
    document.body.classList.toggle('static-ui', style.animations === false);
    document.body.classList.toggle('light-backdrop', !!style.lightBackdrop || !!$('app').style.backgroundImage);
    const hidden = Array.isArray(style.hidden) ? style.hidden : [];
    $('voiceLens').hidden = hidden.includes('mic') || typeof api()?.startVoice !== 'function';
    document.body.classList.toggle('hide-send', hidden.includes('send'));
    for (const button of $('menu').children) {
      button.hidden = hidden.includes(button.dataset.k === 'smart' ? 'model' : button.dataset.k);
    }
    $('plus').hidden = !Array.from($('menu').children).some(button => !button.hidden);
    if ($('plus').hidden) menu(false);
    configureNav(Array.isArray(style.order) ? style.order : [], hidden);
  };

  window.voxSetNativeScreen = (active, tab) => {
    const feed = document.querySelector('.feed');
    const changed = active !== document.body.classList.contains('vox-native-screen');
    feed.style.visibility = active ? 'hidden' : 'visible';
    feed.style.pointerEvents = active ? 'none' : '';
    feed.setAttribute('aria-hidden', String(active));
    document.body.classList.toggle('vox-native-screen', active);
    if (active) {
      menu(false);
      setDrawer(false);
      $('text').blur();
    }
    homeMenu.style.removeProperty('display');
    homeMenu.style.removeProperty('visibility');
    homeMenu.style.removeProperty('pointer-events');
    homeMenu.hidden = active;
    homeMenu.setAttribute('aria-hidden', String(active));
    if ((changed || active) && $('more').classList.contains('open')) showMore(false);
    window.voxApplyStyle();
    syncRoute(active, tab);
    mainCtrl.resizeIfNeeded();
  };
  const feedViewport = document.querySelector('.feed');
  let readingLatest = true;
  feedViewport.addEventListener('scroll', () => {
    readingLatest = feedViewport.scrollHeight - feedViewport.scrollTop - feedViewport.clientHeight < 90;
  }, {passive:true});
  addEventListener('resize', () => {
    if (readingLatest) feedViewport.scrollTop = feedViewport.scrollHeight;
    if (document.body.classList.contains('listening')) updateVoiceStop();
  });
  $('text').addEventListener('focus', () => {
    document.body.classList.add('is-writing');
    updateVoiceStop();
    if ($('more').classList.contains('open')) showMore(false);
    const feed = document.querySelector('.feed');
    if (feed.scrollHeight - feed.scrollTop - feed.clientHeight < 90)
      requestAnimationFrame(() => { feed.scrollTop = feed.scrollHeight; });
  });
  $('text').addEventListener('blur', () => {
    document.body.classList.remove('is-writing');
    updateVoiceStop();
  });
  window.voxBackdropChanged = () => {
    document.documentElement.style.background = 'transparent';
    document.body.style.background = 'transparent';
    const app = $('app');
    if (app) {
      app.style.backgroundColor = 'transparent';
      app.style.backgroundImage = '';
    }
    window.voxApplyStyle();
  };
  $('voiceLens').onclick = () => api()?.startVoice();
  window.voxVoiceState = active => {
    const body = document.body;
    // Recognition reports volume on every sample. Repaint only on state changes.
    if (body.classList.contains('listening') === !!active) return;
    body.classList.toggle('listening', !!active);
    const button = $('menu') && $('menu').querySelector('[data-k="mic"]');
    if (!button) return;
    for (const control of [button, $('voiceLens')]) {
      control.classList.toggle('vox-recording', !!active);
      control.setAttribute('aria-pressed', String(!!active));
      control.setAttribute('aria-label', active ? 'Остановить голосовой ввод' : 'Голосовой ввод');
    }
    updateVoiceStop();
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
      window.voxEndThinking();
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

  // Android owns the message history. Keep IDs rather than row indexes: the
  // native list can reorder while a reply is arriving or a batch is selected.
  const selected = new Set(), drafts = new Map();
  let chats = [], trash = [], confirmEmpty = false, currentId = null, hold;
  const inTrash = () => $('openBin').getAttribute('aria-pressed') === 'true';
  const marked = '<svg viewBox="0 0 24 24"><circle cx="12" cy="12" r="10"/><path d="M7 12l3 3 7-7"/></svg>';
  function cancelHold() {
    clearTimeout(hold);
    hold = null;
  }

  function updateActions() {
    const picking = selected.size > 0;
    const bin = inTrash();
    $('title').textContent = bin ? 'Корзина' : 'Чаты';
    $('hint').textContent = picking ? 'Выбрано чатов: ' + selected.size :
      confirmEmpty ? 'Удалить все чаты из корзины навсегда?' :
      bin ? 'Здесь можно восстановить чаты' : 'Удерживайте чат, чтобы выбрать';
    $('newChat').hidden = picking || bin;
    $('chats').hidden = bin;
    $('bin').hidden = !bin;
    $('openBin').hidden = picking;
    $('openBin').innerHTML = confirmEmpty ? 'Отмена' : bin ? '← К чатам' : ic + 'Корзина · ' + trash.length;
    $('empty').hidden = !bin || !trash.length;
    $('empty').textContent = confirmEmpty ? 'Удалить всё' : 'Очистить корзину';
    $('deleteSelected').hidden = $('cancelSelection').hidden = !picking;
    $('deleteSelected').innerHTML = ic + 'Удалить · ' + selected.size;
  }

  function markRow(node) {
    const checked = selected.has(node.dataset.chatId);
    node.classList.toggle('selected', checked);
    const button = node.querySelector('.del');
    button.setAttribute('aria-pressed', String(checked));
    button.innerHTML = checked ? marked : ic;
  }
  function toggleRow(node) {
    const id = node.dataset.chatId;
    if (selected.has(id)) selected.delete(id);
    else selected.add(id);
    markRow(node);
    updateActions();
  }
  function resetSelection() {
    if (!selected.size) return;
    selected.clear();
    $('chats').querySelectorAll('.selected').forEach(markRow);
    updateActions();
  }

  function switchChat(id) {
    if (currentId === id) return;
    if (currentId != null) {
      if ($('text').value) drafts.set(currentId, $('text').value);
      else drafts.delete(currentId);
    }
    currentId = id;
    $('text').value = drafts.get(id) || '';
    sync();
    window.voxEndThinking();
    document.querySelector('.feed').scrollTop = document.querySelector('.feed').scrollHeight;
  }

  function chatRow(item, bin) {
    const id = String(item.id);
    const title = String(item.title || 'Новый чат');
    const node = document.createElement('div');
    node.className = 'chat';
    node.dataset.chatId = id;
    const name = document.createElement(bin ? 'span' : 'button');
    name.className = 'chat-name';
    name.textContent = title;
    const action = document.createElement('button');
    node.append(name, action);
    if (bin) {
      action.className = 'back';
      action.textContent = 'Восстановить';
      action.setAttribute('aria-label', 'Восстановить ' + title);
      action.onclick = () => {
        action.disabled = true;
        api().restoreChat(id);
        refreshChats();
      };
      return node;
    }
    if (item.active) {
      name.setAttribute('aria-current', 'true');
      node.classList.add('current');
    }
    action.className = 'del';
    action.setAttribute('aria-label', 'Выбрать для удаления: ' + title);
    markRow(node);

    // Cancel a long press as soon as the gesture becomes a scroll. Suppress
    // only the matching release click, never the next independent tap.
    let origin, held = false;
    node.onpointerdown = event => {
      cancelHold();
      held = false;
      if (!event.isPrimary || event.button !== 0) return;
      origin = event;
      hold = setTimeout(() => {
        if (!node.isConnected) return;
        held = true;
        toggleRow(node);
      }, 650);
    };
    node.onpointermove = event => {
      if (origin && Math.hypot(event.clientX-origin.clientX, event.clientY-origin.clientY) > 8) cancelHold();
    };
    node.onpointerleave = node.onpointercancel = node.onpointerup = cancelHold;
    node.oncontextmenu = event => event.preventDefault();
    action.onclick = event => { if (!held || !event.detail) toggleRow(node); };
    name.onclick = event => {
      if (held && event.detail) return;
      if (selected.size) toggleRow(node);
      else {
        switchChat(id);
        api().openChat(id);
        setDrawer(false);
      }
    };
    return node;
  }

  function fillList(list, data, bin) {
    const fragment = document.createDocumentFragment();
    data.forEach(item => fragment.append(chatRow(item, bin)));
    list.classList.toggle('is-empty', !data.length);
    list.replaceChildren(data.length ? fragment : bin ? 'Здесь появятся удалённые чаты.' : 'Нажмите «Новый чат», чтобы начать переписку.');
  }

  window.refreshChats = () => {
    if (!api()) return;
    cancelHold();
    try { chats = JSON.parse(api().getChats() || '[]'); } catch (_) { chats = []; }
    try { trash = JSON.parse(api().getTrash() || '[]'); } catch (_) { trash = []; }
    const active = chats.find(item => item.active);
    if (active) switchChat(String(active.id));
    const valid = new Set(chats.map(item => String(item.id)));
    selected.forEach(id => { if (!valid.has(id)) selected.delete(id); });
    if (!trash.length) confirmEmpty = false;
    updateActions();
    fillList($('chats'), chats, false);
    fillList($('bin'), trash, true);
  };
  $('newChat').onclick = () => {
    if (!api()) return;
    switchChat(null);
    setDrawer(false);
    api().newChat();
  };
  $('cancelSelection').onclick = resetSelection;
  $('deleteSelected').onclick = () => {
    const ids = Array.from(selected);
    if (!ids.length || !api()) return;
    resetSelection();
    if (typeof api().trashChats === 'function') api().trashChats(JSON.stringify(ids));
    else ids.forEach(id => api().trashChat(id));
    refreshChats();
  };
  $('openBin').onclick = () => {
    if (!confirmEmpty) $('openBin').setAttribute('aria-pressed', String(!inTrash()));
    confirmEmpty = false;
    refreshChats();
    if (!motionOff()) $(inTrash() ? 'bin' : 'chats').animate([{opacity:.55},{opacity:1}], {duration:140});
  };
  $('empty').onclick = () => {
    if (confirmEmpty && api()) {
      confirmEmpty = false;
      for (const item of trash) drafts.delete(String(item.id));
      api().emptyTrash();
      refreshChats();
    } else {
      confirmEmpty = true;
      updateActions();
    }
  };
  $('chats').addEventListener('scroll', cancelHold);
  window.addEventListener('blur', cancelHold);
  window.addEventListener('resize', () => {
    if (innerWidth >= 820 && $('side').classList.contains('open')) setDrawer(false);
  });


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
      return;
    }
    $('text').value = '';
    sync();
    $('text').blur();
  };
  $('text').onkeydown = event => {
    if (event.key === 'Enter' && !event.isComposing && event.keyCode !== 229) {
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
      reader.onerror = () => toast('Не удалось прочитать файл. Выберите его ещё раз.');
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


  try {
    const background = localStorage.getItem('vox_panel_bg');
    if (background && typeof api()?.getPanelStyle !== 'function') {
      $('app').style.backgroundImage = 'url("' + background + '")';
      $('app').style.backgroundColor = 'transparent';
      $('bgReset').hidden = false;
    }
  } catch (_) {}

  window.voxApplyStyle();
  refreshChats();
  if (api()) api().ready();
})();
