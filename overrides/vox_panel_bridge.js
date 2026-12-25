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
  backdropStyle.textContent = 'html,body{background:transparent!important;min-height:100%;height:100%}#app,.app{background-color:transparent!important;background-size:cover!important;background-position:center center!important;background-repeat:no-repeat!important;background-attachment:fixed!important;min-height:100%;}#burger{display:flex!important;visibility:visible!important;pointer-events:auto!important;position:absolute!important;top:10px!important;left:12px!important;z-index:10001!important;width:42px!important;height:42px!important;border-radius:50%!important;align-items:center!important;justify-content:center!important;background:rgba(255,255,255,.09)!important;border:1px solid rgba(255,255,255,.16)!important;backdrop-filter:blur(16px)!important;-webkit-backdrop-filter:blur(16px)!important;box-shadow:0 6px 20px rgba(0,0,0,.24)!important}#burger b{left:12px!important}body.vox-native-screen #text,body.vox-native-screen #send,body.vox-native-screen #clear,body.vox-native-screen #menu{visibility:hidden!important;pointer-events:none!important}body.vox-composer-open .feed{transform:translate3d(0,-7vh,0)}.feed{transition:transform .22s cubic-bezier(.2,.7,.2,1);will-change:transform}#menu [data-k="mic"].vox-recording{background:rgba(255,255,255,.16);box-shadow:0 0 0 2px rgba(255,255,255,.34);transform:scale(1.04)}@keyframes voxDotPulse{0%,80%,100%{transform:scale(.55);opacity:.45}40%{transform:scale(1);opacity:1}}.vox-thinking .spin{display:inline-flex;align-items:center;justify-content:center;gap:4px;width:auto;height:16px;animation:none}.vox-thinking .spin i{position:static;display:block;width:5px;height:5px;border-radius:50%;background:#c9cdd2;animation:voxDotPulse .9s infinite ease-in-out;transform:none;translate:none}.vox-thinking .spin i:nth-child(2){animation-delay:.15s}.vox-thinking .spin i:nth-child(3){animation-delay:.3s}';
  document.head.append(backdropStyle);
  // Keep the original compact menu control, but detach it from the old
  // branded toolbar. The toolbar/logo itself is removed; the menu opens the
  // existing native chat drawer (no extra "ЧАТЫ" button is added).
  const homeMenu = $('burger');
  const appRoot = $('app');
  let oldBrandBar = null;
  for (let node = homeMenu, depth = 0; node && node !== appRoot && depth < 6; node = node.parentElement, depth++) {
    const label = (node.innerText || node.textContent || '').replace(/\s+/g, ' ').trim();
    const rect = node.getBoundingClientRect ? node.getBoundingClientRect() : null;
    const hasNavigation = !!node.querySelector?.('nav,[role="navigation"],.bottom-nav,.dock');
    if (/\bVOX\b/i.test(label) && rect && rect.top < 150 && rect.height <= 120 && !hasNavigation) {
      oldBrandBar = node;
      break;
    }
  }
  if (homeMenu && appRoot) {
    homeMenu.hidden = false;
    homeMenu.removeAttribute('aria-hidden');
    homeMenu.tabIndex = 0;
    homeMenu.setAttribute('aria-label', 'Открыть чаты');
    homeMenu.style.display = 'flex';
    homeMenu.style.visibility = 'visible';
    homeMenu.style.pointerEvents = 'auto';
    // Keep the approved HTML click handler. It toggles #side in-place,
    // preserving the exact left drawer layout and chat list from the HTML.
    appRoot.append(homeMenu);
  }

  const removeOldHomeBranding = () => {
    if (oldBrandBar && oldBrandBar !== homeMenu && !oldBrandBar.contains(homeMenu)) {
      oldBrandBar.style.setProperty('display', 'none', 'important');
      oldBrandBar.setAttribute('aria-hidden', 'true');
    }
    const selectors = [
      '.topbar', '.top-bar', '.app-header', '.brand-header',
      '[data-role="header"]', '#homeHeader', '.home-header'
    ];
    document.querySelectorAll(selectors.join(',')).forEach(node => {
      if (node === homeMenu || node.contains(homeMenu)) return;
      if (node.querySelector('nav,[role="navigation"],.bottom-nav,.dock')) return;
      const label = (node.innerText || node.textContent || '').replace(/\s+/g, ' ').trim();
      if (!label || /\bVOX\b/i.test(label)) {
        node.style.setProperty('display', 'none', 'important');
        node.setAttribute('aria-hidden', 'true');
      }
    });

    // Remove the visible text labels from the old top strip as well.
    // The hamburger is moved to #app above, so it remains independent.
    document.querySelectorAll('body *').forEach(node => {
      if (node === homeMenu || node.contains(homeMenu) || node.children.length > 0) return;
      const label = (node.textContent || '').replace(/\\s+/g, ' ').trim();
      const rect = node.getBoundingClientRect ? node.getBoundingClientRect() : null;
      if (rect && rect.top < 150 && rect.height <= 64 && /^(vox|чаты|vox чаты|чаты vox)$/i.test(label)) {
        node.style.setProperty('display', 'none', 'important');
        node.setAttribute('aria-hidden', 'true');
      }
    });
    // Remove standalone VOX brand marks in the top strip, not app controls.
    document.querySelectorAll('.vox-logo,#vox-logo,[data-brand="vox"],.brand-logo').forEach(node => {
      if (node !== homeMenu && !node.contains(homeMenu)) {
        node.style.setProperty('display', 'none', 'important');
        node.setAttribute('aria-hidden', 'true');
      }
    });
  };
  removeOldHomeBranding();
  document.addEventListener('DOMContentLoaded', removeOldHomeBranding, { once: true });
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
    feed.append(item);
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
          [{ opacity: 1, transform: 'none' }, { opacity: 0, transform: 'translateX(80px) scale(.8)' }],
          { duration: 260, easing: 'ease-in', fill: 'forwards' }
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
    $('chats').textContent = chats.length ? '' : 'Чатов нет';
    $('bin').textContent = bin.length ? '' : 'Корзина пуста';
    chats.forEach(item => $('chats').append(chatRow(item)));
    bin.forEach(item => {
      const node = row(item.title || 'Новый чат', '<button class="back">Восстановить</button>');
      node.querySelector('button').onclick = () => {
        node.querySelector('button').disabled = true;
        if (api()) api().restoreChat(item.id);
        refreshChats();
      };
      $('bin').append(node);
    });
  };

  // Navigation actions are already dispatched by makeNav() in vox_panel.html.
  // Do not wrap select(): doing so dispatches every tab/action twice.
  // Close the "Ещё" tray reliably after a destination is chosen. The old
  // tray could remain layered over the page and intercept every subsequent tap.
  const closeMoreTray = () => {
    const trigger = Array.from(document.querySelectorAll('button,a,[role="button"],[data-more-trigger]'))
      .find(node => /^(ещё|еще|more)$/i.test((node.innerText || node.getAttribute('aria-label') || '').trim()));
    if (trigger) {
      const controlledId = trigger.getAttribute('aria-controls');
      const controlled = controlledId ? document.getElementById(controlledId) : null;
      if (controlled) {
        controlled.hidden = true;
        controlled.setAttribute('aria-hidden', 'true');
        controlled.style.pointerEvents = 'none';
        controlled.style.visibility = 'hidden';
        controlled.style.opacity = '0';
      }
      trigger.setAttribute('aria-expanded', 'false');
    }
    const candidates = new Set(document.querySelectorAll(
      '[data-more-panel],.more-panel,.more-menu,.nav-more-menu,.more-tray,.more-sheet,.more-popup,[role="menu"],[class*="more-panel"],[class*="more-menu"],[class*="more-tray"],[class*="more-sheet"]'
    ));
    document.querySelectorAll('[class*="more"]').forEach(node => {
      if (node === trigger || node.closest('nav,[role="navigation"],.bottom-nav,.dock')) return;
      const name = typeof node.className === 'string' ? node.className : '';
      if (/(panel|menu|tray|sheet|popup|popover)/i.test(name)) candidates.add(node);
    });
    candidates.forEach(node => {
      if (node === trigger || node.closest('nav,[role="navigation"],.bottom-nav,.dock')) return;
      node.classList.remove('open', 'active', 'show', 'visible', 'expanded');
      node.hidden = false;
      node.setAttribute('aria-hidden', 'true');
      node.style.pointerEvents = 'none';
      node.style.visibility = 'hidden';
      node.style.opacity = '0';
      node.style.removeProperty('display');
    });
    document.querySelectorAll('[data-more-trigger],.more-trigger,.nav-more-trigger').forEach(node => {
      node.setAttribute('aria-expanded', 'false');
    });
  };
  document.addEventListener('click', event => {
    const target = event.target && event.target.closest
      ? event.target.closest('button,a,[role="button"],[data-tab],.nav-item')
      : null;
    if (!target) return;
    const label = (target.innerText || target.getAttribute('aria-label') || '').trim().toLowerCase();
    if (label === 'ещё' || label === 'еще' || label === 'more' || target.matches('[data-more-trigger],.more-trigger,.nav-more-trigger')) {
      window.setTimeout(() => {
        const expanded = target.getAttribute('aria-expanded') === 'true' ||
          target.classList.contains('open') || target.classList.contains('active');
        if (expanded) {
          document.querySelectorAll(
            '[data-more-panel],.more-panel,.more-menu,.nav-more-menu,.more-tray,.more-sheet,.more-popup,[role="menu"],[class*="more-panel"],[class*="more-menu"],[class*="more-tray"],[class*="more-sheet"]'
          ).forEach(node => {
            node.hidden = false;
            node.style.removeProperty('pointer-events');
            node.style.removeProperty('visibility');
            node.style.removeProperty('opacity');
            node.style.removeProperty('display');
            node.setAttribute('aria-hidden', 'false');
          });
        }
      }, 0);
      return;
    }
    const inNavigation = target.closest('nav,[role="navigation"],.bottom-nav,.nav-bar,.dock');
    const insideMore = target.closest(
      '[data-more-panel],.more-panel,.more-menu,.nav-more-menu,.more-tray,.more-sheet,[role="menu"],[class*="more-panel"],[class*="more-menu"],[class*="more-tray"],[class*="more-sheet"]'
    );
    if (insideMore || inNavigation) {
      window.setTimeout(closeMoreTray, 40);
    }
  }, true);


  $('send').onclick = () => {
    const text = $('text').value.trim();
    if (!text) return;
    window.voxBeginThinking();
    if (api()) api().submitCommand(text);
    else { window.voxEndThinking(); toast('VOX недоступен'); }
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