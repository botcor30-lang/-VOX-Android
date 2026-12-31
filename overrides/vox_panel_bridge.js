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
    field.focus();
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

  // Close the chat drawer when the user taps outside its actual bounds.
  // Capture phase prevents the outside tap from being retargeted into the drawer.
  document.addEventListener('pointerdown', event => {
    const drawer = $('side');
    if (!drawer || !drawer.classList.contains('open')) return;
    const target = event.target;
    if (drawer.contains(target) || homeMenu?.contains(target)) return;
    setDrawer(false);
  }, true);

  window.voxSetNativeScreen = active => {
    const feed = document.querySelector('.feed');
    const returning = !active && document.body.classList.contains('vox-native-screen');
    feed.style.visibility = active ? 'hidden' : 'visible';
    feed.style.pointerEvents = active ? 'none' : '';
    feed.setAttribute('aria-hidden', String(active));
    document.body.classList.toggle('vox-native-screen', active);
    if (active) {
      menu(false);
      setDrawer(false);
    }
    // MainActivity may have set an inline !important value during page commit.
    homeMenu.style.removeProperty('display');
    homeMenu.style.removeProperty('visibility');
    homeMenu.style.removeProperty('pointer-events');
    homeMenu.hidden = active;
    homeMenu.setAttribute('aria-hidden', String(active));
    $('composer').style.display = active ? 'none' : '';
    if (returning) {
      primary = 0;
      showMore(false);
      mainCtrl.reflect(0);
    }
    mainCtrl.resizeIfNeeded();
  };
  $('text').addEventListener('focus', () => {
    const feed = document.querySelector('.feed');
    if (feed.scrollHeight - feed.scrollTop - feed.clientHeight < 90)
      requestAnimationFrame(() => { feed.scrollTop = feed.scrollHeight; });
  });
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
    const opener = rowNode.querySelector('span');
    opener.tabIndex = 0;
    opener.setAttribute('role', 'button');
    opener.onclick = () => {
      if (api()) api().openChat(item.id);
      setDrawer(false);
    };
    opener.onkeydown = event => {
      if (event.key === 'Enter' || event.key === ' ') {
        event.preventDefault();
        opener.click();
      }
    };
    let hold = 0, removed = false;
    const down = () => {
      if (hold || removed) return;
      button.classList.add('down');
      hold = setTimeout(() => {
        removed = true;
        const finish = () => {
          if (api()) api().trashChat(item.id);
          refreshChats();
        };
        if (reduceMotion.matches) finish();
        else rowNode.animate(
          [{ opacity: 1 }, { opacity: 0, transform: 'translateX(-8px)' }],
          { duration: 160, easing: 'ease-out', fill: 'forwards' }
        ).onfinish = finish;
      }, 1200);
    };
    const up = () => { clearTimeout(hold); hold = 0; button.classList.remove('down'); };
    button.onpointerdown = down;
    button.onkeydown = event => {
      if (event.key === ' ' || event.key === 'Enter') {
        event.preventDefault();
        down();
      }
    };
    ['pointerup', 'pointerleave', 'pointercancel', 'keyup', 'blur'].forEach(name => button.addEventListener(name, up));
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
    chatList.classList.toggle('is-empty', !chats.length);
    binList.classList.toggle('is-empty', !bin.length);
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
        if (!reduceMotion.matches && Math.abs(delta) > 1) node.animate(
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