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

  function loadMessages(raw) {
    const feed = $('feedInner');
    if (!feed) return;
    let messages = [];
    try { messages = JSON.parse(raw || '[]'); } catch (_) {}
    feed.replaceChildren();
    messages.forEach(message => {
      const item = document.createElement('p');
      item.className = message.role === 'user' ? 'me' : 'answer';
      item.textContent = String(message.text || '');
      feed.append(item);
    });
    const scroller = document.querySelector('.feed');
    if (scroller) scroller.scrollTop = scroller.scrollHeight;
  }

  window.voxLoadMessages = loadMessages;
  window.voxAppendMessage = (role, text) => {
    const feed = $('feedInner');
    if (!feed) return;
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

  const mainSelect = mainCtrl.select.bind(mainCtrl);
  mainCtrl.select = index => {
    mainSelect(index);
    const key = ['chat', 'cmd', 'plan', 'smart', 'more'][index];
    if (key && key !== 'more' && api()) api().navigate(key);
  };
  const moreSelect = moreCtrl.select.bind(moreCtrl);
  moreCtrl.select = index => {
    moreSelect(index);
    const key = ['chain', 'add', 'gear'][index];
    if (!api()) return;
    if (key === 'chain') api().showChains();
    else if (key === 'add') api().createCommand();
    else if (key === 'gear') api().showOptions();
  };

  $('send').onclick = () => {
    const text = $('text').value.trim();
    if (!text) return;
    if (api()) api().submitCommand(text);
    else toast('VOX недоступен');
    $('text').value = '';
    $('send').hidden = true;
    $('clear').hidden = true;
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
    menu(false);
    const action = button.dataset.k;
    if (!api()) return toast('VOX недоступен');
    if (action === 'mic') api().startVoice();
    else if (action === 'smart') api().showModels();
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
      const data = String(reader.result || '');
      $('app').style.backgroundImage = 'url(' + data + ')';
      try { localStorage.setItem('vox_panel_bg', data); } catch (_) { toast('Не удалось сохранить фон: недостаточно места'); }
      $('bgReset').hidden = false;
      $('bgPop').classList.remove('open');
      $('bgBtn').setAttribute('aria-expanded', 'false');
      toast('Фон установлен');
    };
    reader.readAsDataURL(file);
    event.target.value = '';
  };
  $('bgReset').onclick = () => {
    $('app').style.backgroundImage = 'none';
    $('app').style.backgroundColor = '#000';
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
      $('app').style.backgroundImage = 'url(' + background + ')';
      $('bgReset').hidden = false;
    }
  } catch (_) {}

  refreshChats();
  if (api()) api().ready();
})();