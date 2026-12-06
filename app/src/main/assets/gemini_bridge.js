/*
 * Bridge between the app and the Gemini web page loaded in the in-app WebView.
 *
 * The app injects this file before every step and then calls the small, synchronous
 * functions on window.__gb one at a time, polling between them. Every function returns
 * a string, because WebView.evaluateJavascript does not wait for promises.
 *
 * All knowledge of Gemini's page structure lives here. When Google changes the page and
 * a step stops working, this is the only file to update.
 */
(function () {
  if (window.__gb && window.__gb.v === 17) return 'present';

  var q = function (s, r) { return (r || document).querySelector(s); };
  var qa = function (s, r) { return Array.prototype.slice.call((r || document).querySelectorAll(s)); };
  var visible = function (e) { return !!e && e.getClientRects().length > 0; };
  var aria = function (e) { return (e && e.getAttribute('aria-label')) || ''; };

  function editor() {
    return q('rich-textarea .ql-editor[contenteditable="true"]') ||
      q('div.ql-editor[role="textbox"]') ||
      q('[contenteditable="true"][role="textbox"]') ||
      q('textarea');
  }

  /* Controls are found by test ids and icon names first, English labels second, so the
     page still works when Google shows it in another language. */
  function iconButton(name, scope) {
    return qa('button', scope).find(function (b) {
      var i = q('mat-icon', b);
      return i && (i.getAttribute('fonticon') === name || i.getAttribute('data-mat-icon-name') === name ||
        (i.textContent || '').trim() === name);
    }) || null;
  }

  function signedIn() {
    return !!(q('a[href*="SignOutOptions"]') || q('[aria-label^="Google Account"]'));
  }

  function signInVisible() {
    if (qa('a[href*="ServiceLogin"], a[href*="accounts.google.com/signin"]').some(visible)) return true;
    return qa('a,button').some(function (e) {
      return visible(e) && (/^\s*sign in\s*$/i.test(e.textContent || '') || /^sign in/i.test(aria(e)));
    });
  }

  function sendButton() {
    var area = q('input-area-v2') || q('input-container') || document;
    return q('button[aria-label="Send message"]') ||
      q('button.send-button') ||
      iconButton('arrow_upward', area) || iconButton('send', area) ||
      qa('button').find(function (b) { return /^send/i.test(aria(b)); }) ||
      null;
  }

  function stopButton() {
    var area = q('input-area-v2') || q('input-container') || document;
    var b = qa('button').find(function (x) { return visible(x) && /^stop/i.test(aria(x)); }) ||
      iconButton('stop', area) || q('button.stop', area);
    return b && visible(b) ? b : null;
  }

  function newQueries() {
    return qa('user-query').filter(function (u) { return !u.hasAttribute('data-gb-seen'); });
  }

  function responses() {
    var r = qa('model-response');
    return r.length ? r : qa('message-content');
  }

  /* Reply text without the citation chips Gemini appends (they repeat the file name). */
  var NOISE = 'sources-carousel-inline, source-inline-chip, source-footnote, .hide-from-message-actions, button, .code-block-decoration';
  function responseText(el) {
    if (!el) return '';
    var md = q('message-content .markdown', el) || q('.markdown', el) || q('message-content', el) || el;
    var clone = md.cloneNode(true);
    qa(NOISE, clone).forEach(function (n) { n.remove(); });
    // Tables become "a | b | c" rows (with a dashed line under the header) instead of
    // tab-separated text that runs together in the app's answer card.
    qa('table', clone).forEach(function (t) {
      var rows = qa('tr', t).map(function (tr) {
        return qa('th,td', tr).map(function (c) { return (c.textContent || '').replace(/\s+/g, ' ').trim(); }).join(' | ');
      }).filter(function (r) { return r.replace(/[| ]/g, '') !== ''; });
      if (rows.length > 1 && qa('th', t).length) rows.splice(1, 0, rows[0].replace(/[^|]/g, '-'));
      var block = document.createElement('div');
      block.style.whiteSpace = 'pre-wrap';
      block.textContent = rows.join('\n');
      t.parentNode.replaceChild(block, t);
    });
    var holder = document.createElement('div');
    holder.style.cssText = 'position:fixed;left:-99999px;top:0;width:600px;';
    holder.appendChild(clone);
    document.body.appendChild(holder);
    var text = (clone.innerText || '').replace(/[ \t]+\n/g, '\n').trim();
    holder.remove();
    return text;
  }

  function inputArea() {
    return q('input-area-v2') || q('input-container') || (editor() && editor().closest('form')) || document.body;
  }

  /* One preview per attached file. Gemini shortens long names on the chip
     ("employee_d...61203_1510"), so chips are counted rather than matched by name. */
  function chips() {
    var area = inputArea();
    var c = qa('uploader-file-preview', area);
    return c.length ? c : qa('gem-attachment', area);
  }

  function uploadMenuButton() {
    return q('button[aria-label="Upload & tools"]') ||
      iconButton('plus', inputArea()) || iconButton('add', inputArea()) ||
      qa('button').find(function (b) { return /upload/i.test(aria(b)); }) || null;
  }

  function fileInput() {
    return q('images-files-uploader input.hidden-file-input') ||
      qa('input[type=file]').find(function (i) {
        var a = i.getAttribute('accept') || '';
        return a.indexOf('.json') >= 0 || a.indexOf('.txt') >= 0;
      }) || null;
  }

  function closeMenus() {
    ['keydown', 'keyup'].forEach(function (t) {
      document.body.dispatchEvent(new KeyboardEvent(t, { key: 'Escape', code: 'Escape', keyCode: 27, bubbles: true }));
    });
    var backdrop = q('.cdk-overlay-backdrop');
    if (backdrop) backdrop.click();
  }

  /* Model picker ("Gemini Auto" button). Its options come from the page, so whatever the
     signed-in plan offers (Fast, Pro, Ultra, ...) shows up; options the plan lacks carry
     "upsell" in their id and open an upgrade offer instead of switching. */
  function modeButton() {
    var t = q('[data-test-id="bard-mode-menu-button"]');
    if (t) return t.tagName === 'BUTTON' ? t : (q('button', t) || t);
    return qa('button').find(function (b) { return /mode picker/i.test(aria(b)); }) ||
      q('bard-mode-switcher button') || null;
  }

  function modeItems() { return qa('[data-test-id^="bard-mode-option"]'); }

  function modeInfo(e) {
    var id = e.getAttribute('data-test-id') || '';
    var label = q('.label', e), sub = q('.sublabel', e);
    var lines = (e.innerText || '').split('\n').map(function (t) { return t.trim(); }).filter(Boolean);
    return {
      id: id,
      label: label ? label.textContent.trim() : (lines[0] || ''),
      model: sub ? sub.textContent.trim() : (lines[1] || ''),
      selected: e.getAttribute('aria-checked') === 'true',
      locked: /upsell/i.test(id) || e.getAttribute('aria-disabled') === 'true'
    };
  }

  function currentMode() {
    var b = modeButton();
    if (!b) return '';
    var m = /currently\s+(.+)$/i.exec(aria(b));
    return m ? m[1].trim() : (b.innerText || '').replace(/\s+/g, ' ').trim();
  }

  function closeModes() {
    if (!modeItems().length) return;
    closeMenus();
    if (modeItems().length) { var b = modeButton(); if (b) b.click(); }
  }

  /* ---- Files in answers ----
     Gemini returns files three ways: Canvas documents (exported to PDF by its server; the PDF
     arrives base64-encoded inside a batchexecute response, and the page never offers it as a
     download a WebView could catch), generated images (shown from in-memory blob URLs that are
     released right away, so they are copied from the displayed picture), and code blocks
     (plain text). Everything handed to the app goes through a store and is read in chunks,
     because one evaluateJavascript result should not carry megabytes. */
  var BS = String.fromCharCode(92), ESC = BS + BS;
  var MAGIC = [['JVBERi0', 'application/pdf', 'pdf'], ['UEsDB', 'application/zip', 'zip'],
    ['iVBORw0KGgo', 'image/png', 'png'], ['/9j/', 'image/jpeg', 'jpg']];

  function store() { return window.__gbStore || (window.__gbStore = { seq: 0, items: {} }); }

  function keep(mime, ext, b64, kind) {
    var st = store();
    var id = 'f' + (++st.seq);
    st.items[id] = { mime: mime, ext: ext, b64: b64, kind: kind, at: Date.now() };
    // Keep memory bounded: drop items older than 10 minutes.
    Object.keys(st.items).forEach(function (k) { if (Date.now() - st.items[k].at > 600000) delete st.items[k]; });
    return id;
  }

  function scanForFiles(text) {
    MAGIC.forEach(function (m) {
      var head = m[0].split('/').join(ESC + '?/');
      var re = new RegExp(head + '(?:[A-Za-z0-9+=]|' + ESC + '?/|' + ESC + 'u003d|' + ESC + 'u002b){200,}', 'g');
      var x;
      while ((x = re.exec(text))) {
        var b64 = x[0].replace(new RegExp(ESC + 'u003d', 'g'), '=').replace(new RegExp(ESC + 'u002b', 'g'), '+')
          .replace(new RegExp(ESC + '/', 'g'), '/');
        keep(m[1], m[2], b64, 'captured');
      }
    });
  }

  function hookFetch() {
    if (window.__gbFetchHooked) return;
    window.__gbFetchHooked = true;
    var orig = window.fetch;
    window.fetch = function (u) {
      var url = String((u && u.url) || u);
      var p = orig.apply(this, arguments);
      if (/batchexecute/.test(url)) {
        p.then(function (r) { return r.clone().text(); }).then(scanForFiles).catch(function () {});
      }
      return p;
    };
  }

  function answerFor(promptHead) {
    var norm = function (t) { return (t || '').replace(/\s+/g, ' ').trim(); };
    var head = norm(promptHead).slice(0, 40);
    var mine = null;
    if (head) qa('user-query').forEach(function (u) { if (norm(u.innerText).indexOf(head) >= 0) mine = u; });
    var all = responses();
    if (mine) {
      return all.find(function (r) { return mine.compareDocumentPosition(r) & Node.DOCUMENT_POSITION_FOLLOWING; }) || null;
    }
    return all[all.length - 1] || null;
  }

  function canvases(r) { return r ? qa('immersive-entry-chip', r) : []; }
  function images(r) {
    return r ? qa('generated-image img, single-image img', r).filter(function (i) { return i.naturalWidth > 100; }) : [];
  }
  function codeBlocks(r) { return r ? qa('code-block', r) : []; }

  function b64ToBytes(b64) {
    var bin = atob(b64), out = new Uint8Array(bin.length);
    for (var i = 0; i < bin.length; i++) out[i] = bin.charCodeAt(i);
    return out;
  }

  var gb = {
    v: 17,

    status: function () {
      return JSON.stringify({
        url: location.href,
        signedIn: signedIn(),
        signInVisible: signInVisible(),
        hasEditor: !!editor(),
        generating: !!stopButton(),
        responses: responses().length,
        mode: currentMode(),
        // A dialog only a person can answer (e.g. Gemini's first-time terms): the app shows the page.
        dialog: qa('mat-dialog-container, [role=dialog], [role=alertdialog]').some(visible)
      });
    },

    openModes: function () {
      if (modeItems().length) return 'open';
      var b = modeButton();
      if (!b) return 'no-picker';
      b.click();
      return modeItems().length ? 'open' : 'opening';
    },

    listModes: function () {
      return JSON.stringify({ current: currentMode(), items: modeItems().map(modeInfo) });
    },

    /* Picks an option by id, else by its label. Locked options are not clicked. */
    pickMode: function (id, label) {
      var items = modeItems();
      var e = items.find(function (x) { return x.getAttribute('data-test-id') === id; }) ||
        items.find(function (x) { return modeInfo(x).label === label; });
      if (!e) { closeModes(); return 'not-found'; }
      if (modeInfo(e).locked) { closeModes(); return 'locked'; }
      if (modeInfo(e).selected) { closeModes(); return 'ok'; }
      e.click();
      return 'ok';
    },

    closeModes: function () { closeModes(); return modeItems().length ? 'open' : 'closed'; },

    currentMode: function () { return currentMode(); },

    /* Step 1 of attaching: open the upload menu so Gemini renders its hidden file input. */
    openUploadMenu: function () {
      if (fileInput()) return 'ready';
      var b = uploadMenuButton();
      if (!b) return 'no-button';
      b.click();
      return fileInput() ? 'ready' : 'opening';
    },

    hasFileInput: function () { return fileInput() ? 'yes' : 'no'; },

    /* Step 2: hand the file to the hidden input directly. No file picker opens. */
    setFile: function (name, mime, b64) {
      var input = fileInput();
      if (!input) return 'no-input';
      var file = new File([b64ToBytes(b64)], name, { type: mime, lastModified: Date.now() });
      window.__gbChipBase = chips().length;
      var dt = new DataTransfer();
      dt.items.add(file);
      input.files = dt.files;
      input.dispatchEvent(new Event('input', { bubbles: true }));
      input.dispatchEvent(new Event('change', { bubbles: true }));
      closeMenus();
      return 'ok';
    },

    /* Step 3: has the file appeared in the prompt box, and has it finished uploading? */
    attachmentState: function (name) {
      var list = chips();
      var base = typeof window.__gbChipBase === 'number' ? window.__gbChipBase : 0;
      var stem = name.replace(/\.[^.]+$/, '');
      var byName = (inputArea().innerText || '').indexOf(stem) >= 0;
      if (list.length <= base && !byName) return 'none';
      var newest = list.length ? list[list.length - 1] : inputArea();
      var busy = qa('mat-spinner, mat-progress-spinner, mat-progress-bar, [role=progressbar]', newest).some(visible);
      return busy ? 'uploading' : 'ready';
    },

    /* Takes attached files back out of the prompt box (used when an upload never finishes,
       e.g. when not signed in, so the message is not sent with a stuck file). */
    removeAttachments: function () {
      var buttons = qa('uploader-file-preview button, gem-attachment button', inputArea()).filter(function (b) {
        return /^(close|remove|delete)/i.test(aria(b));
      });
      buttons.forEach(function (b) { b.click(); });
      return String(buttons.length);
    },

    setPrompt: function (text) {
      var ed = editor();
      if (!ed) return 'no-editor';
      // Preferred: Gemini's prompt box is a Quill editor; setting text through it keeps
      // every line (typing multi-line text into the DOM loses all but the first line).
      var host = q('rich-textarea.ql-container') || q('.ql-container');
      var quill = host && host.__quill;
      if (quill && typeof quill.setText === 'function') {
        quill.setText(text, 'user');
        quill.setSelection(quill.getLength(), 0, 'user');
        return 'ok';
      }
      ed.focus();
      if (ed.tagName === 'TEXTAREA') {
        ed.value = text;
        ed.dispatchEvent(new Event('input', { bubbles: true }));
        return 'ok';
      }
      document.execCommand('selectAll', false, null);
      document.execCommand('delete', false, null);
      var ok = document.execCommand('insertText', false, text);
      if (!ok || !(ed.innerText || '').trim()) {
        ed.innerHTML = '';
        text.split('\n').forEach(function (line) {
          var p = document.createElement('p');
          p.textContent = line || '​';
          ed.appendChild(p);
        });
        ed.dispatchEvent(new InputEvent('input', { bubbles: true, inputType: 'insertText', data: text }));
      }
      return 'ok';
    },

    canSend: function () {
      var b = sendButton();
      if (!b) return 'no-button';
      var off = b.disabled || b.getAttribute('aria-disabled') === 'true';
      return off ? 'disabled' : 'yes';
    },

    send: function () {
      var b = sendButton();
      if (!b) return 'no-button';
      b.click();
      return 'ok';
    },

    /* Did the message leave the box? Yes once it shows as a sent message, or the box emptied. */
    wasSent: function (promptHead) {
      var norm = function (t) { return (t || '').replace(/\s+/g, ' ').trim(); };
      var head = norm(promptHead).slice(0, 40);
      var shown = !!head && newQueries().some(function (u) { return norm(u.innerText).indexOf(head) >= 0; });
      var ed = editor();
      var empty = !!ed && norm(ed.innerText || ed.value) === '';
      return (shown || empty) ? 'yes' : 'no';
    },

    /* Before sending: tag every reply already on the page, return the last one's text.
       The new answer is then the reply without the tag, even if Gemini re-renders or
       starts a fresh conversation (so counting replies is not enough). */
    /* Before sending: tag every question and reply already on the page. Only untagged ones
       count afterwards, so asking the same question twice can never match the old answer. */
    markSeen: function () {
      qa('user-query').forEach(function (e) { e.setAttribute('data-gb-seen', '1'); });
      var r = responses();
      r.forEach(function (e) { e.setAttribute('data-gb-seen', '1'); });
      return responseText(r[r.length - 1]);
    },

    /* Polled after sending. The answer is the first reply after the app's own message
       (found by its opening words), so a re-rendered chat or a reply identical to an
       earlier one is still read correctly. Falls back to the newest untagged reply. */
    read: function (promptHead) {
      var norm = function (t) { return (t || '').replace(/\s+/g, ' ').trim(); };
      var head = norm(promptHead).slice(0, 40);
      var mine = null;
      if (head) {
        newQueries().forEach(function (u) { if (norm(u.innerText).indexOf(head) >= 0) mine = u; });
      }
      var answer = null, all = responses();
      if (mine) {
        answer = all.find(function (r) {
          return !r.hasAttribute('data-gb-seen') && (mine.compareDocumentPosition(r) & Node.DOCUMENT_POSITION_FOLLOWING);
        }) || null;
      } else {
        var fresh = all.filter(function (e) { return !e.hasAttribute('data-gb-seen'); });
        answer = fresh[fresh.length - 1] || null;
      }
      return JSON.stringify({
        fresh: answer ? 1 : 0,
        anchored: !!mine,
        generating: !!stopButton(),
        text: responseText(answer)
      });
    },

    /* What the reply to promptHead offers as files. */
    offers: function (promptHead) {
      var r = answerFor(promptHead);
      return JSON.stringify({
        canvases: canvases(r).map(function (c, i) {
          var title = (c.innerText || '').split('\n').map(function (t) { return t.trim(); }).filter(Boolean)[0] || ('Document ' + (i + 1));
          return { index: i, title: title };
        }),
        images: images(r).map(function (img, i) { return { index: i, alt: (img.alt || '').replace(/,?\s*AI generated$/i, '').trim() }; }),
        code: codeBlocks(r).map(function (b, i) {
          var deco = q('.code-block-decoration', b);
          var code = q('code[data-test-id="code-content"]', b) || q('code', b) || b;
          return { index: i, label: deco ? deco.innerText.trim() : '', text: code.innerText };
        })
      });
    },

    /* Canvas PDF, step 1: open the document's Export menu. */
    openExport: function (promptHead, index) {
      hookFetch();
      var c = canvases(answerFor(promptHead))[index];
      if (!c) return 'no-canvas';
      var b = qa('button', c).find(function (x) { return aria(x) === 'Export'; }) || iconButton('file_export', c);
      if (!b) return 'no-export';
      b.click();
      return 'ok';
    },

    /* Canvas PDF, step 2: choose PDF. The app then waits for takeCapture(). */
    chooseExportPdf: function () {
      var item = qa('gem-menu-item, [role=menuitem]').find(function (e) {
        var i = q('mat-icon', e);
        return (i && i.getAttribute('fonticon') === 'drive_pdf') || /^\s*pdf\s*$/i.test(e.innerText || '');
      });
      if (!item) return 'no-pdf';
      window.__gbExportAt = Date.now();
      item.click();
      return 'ok';
    },

    /* Newest captured file since the last export click, as {id, mime, ext, size}. */
    takeCapture: function (mime) {
      var st = store(), since = window.__gbExportAt || 0, best = null;
      Object.keys(st.items).forEach(function (k) {
        var it = st.items[k];
        if (it.kind === 'captured' && it.at >= since && (!mime || it.mime === mime) && (!best || it.at > st.items[best].at)) best = k;
      });
      if (!best) return '';
      var it = st.items[best];
      return JSON.stringify({ id: best, mime: it.mime, ext: it.ext, size: it.b64.length });
    },

    /* Generated image: copy the displayed picture into the store as PNG. */
    grabImage: function (promptHead, index) {
      var img = images(answerFor(promptHead))[index];
      if (!img) return '';
      try {
        var c = document.createElement('canvas');
        c.width = img.naturalWidth; c.height = img.naturalHeight;
        c.getContext('2d').drawImage(img, 0, 0);
        var b64 = c.toDataURL('image/png').split(',')[1];
        var id = keep('image/png', 'png', b64, 'image');
        return JSON.stringify({ id: id, mime: 'image/png', ext: 'png', size: b64.length });
      } catch (e) {
        return 'error:' + e;
      }
    },

    /* Download the page tried to start (blob: or data: URL): copy it into the store. */
    grabUrl: function (url) {
      var token = 'g' + Date.now();
      window.__gbGrab = window.__gbGrab || {};
      window.__gbGrab[token] = 'pending';
      fetch(url).then(function (r) { return r.blob(); }).then(function (blob) {
        var fr = new FileReader();
        fr.onload = function () {
          var b64 = String(fr.result).split(',')[1] || '';
          var id = keep(blob.type || 'application/octet-stream', '', b64, 'download');
          window.__gbGrab[token] = JSON.stringify({ id: id, mime: blob.type || 'application/octet-stream', size: b64.length });
        };
        fr.onerror = function () { window.__gbGrab[token] = 'error'; };
        fr.readAsDataURL(blob);
      }).catch(function (e) { window.__gbGrab[token] = 'error:' + e; });
      return token;
    },

    grabState: function (token) { return (window.__gbGrab && window.__gbGrab[token]) || 'unknown'; },

    chunk: function (id, start, len) {
      var it = store().items[id];
      return it ? it.b64.substr(start, len) : '';
    },

    release: function (id) { delete store().items[id]; return 'ok'; },

    newChat: function () {
      var b = q('[data-test-id="new-chat-button"] a, [data-test-id="new-chat-button"] button, a[data-test-id="new-chat-button"], button[data-test-id="new-chat-button"]') ||
        q('[data-test-id="side-nav-sparkle-button"]') ||
        qa('a,button').find(function (e) { return /new chat/i.test(aria(e)) || /^\s*new chat\s*$/i.test(e.textContent || ''); });
      if (b) { window.__gbNewChatAt = Date.now(); b.click(); return 'ok'; }
      location.href = 'https://gemini.google.com/app?hl=en';
      return 'navigated';
    },

    /* Logged out, Gemini asks "Clear current chat & create new one?" after New chat. Press its
       confirm button (the filled one of exactly two), and only right after the app's own click,
       so no other dialog is ever answered on the user's behalf. */
    confirmNewChat: function () {
      if (!window.__gbNewChatAt || Date.now() - window.__gbNewChatAt > 8000) return 'none';
      var d = qa('mat-dialog-container, [role=dialog], [role=alertdialog]').filter(visible)[0];
      if (!d) return 'none';
      var bs = qa('button', d).filter(visible);
      if (bs.length !== 2) return 'unknown-dialog';
      var b = bs.find(function (x) { return /unelevated|mat-flat|mat-primary/.test(x.className.toString()); }) ||
        bs.find(function (x) { return /new chat/i.test(x.innerText || ''); }) || bs[1];
      b.click();
      window.__gbNewChatAt = 0;
      return 'confirmed';
    }
  };

  hookFetch();
  window.__gb = gb;
  return 'installed';
})();
