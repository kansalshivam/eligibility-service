/*
 * Shared code of the eligibility block's own screens (rules.html for the service designer, result.html for the officer).
 *
 * How a host product shows these screens: it opens the page in a frame (or a new tab), waits for
 * {type: "ELIGIBILITY_READY"}, then sends {type: "ELIGIBILITY_CONTEXT", data: {...}} with what the screen needs:
 *   tenantId, locale, serviceCode, ruleSetCode, ruleSetVersion, token (the signed-in user's DIGIT token, used only
 *   for calls to this block), formFields (the service form's field codes), application ({serviceDetails, address}),
 *   result (a stored plug-in result).
 * The screen answers with ELIGIBILITY_HEIGHT {height}, ELIGIBILITY_RULES_PUBLISHED {ruleSetCode, version} and
 * ELIGIBILITY_OFFICER_NOTE {text}. Messages are accepted only from the parent window and only from origins listed in
 * the block's settings (GET /v1/info), and replies go only to that origin. Opened on its own (not in a frame), a screen
 * reads tenant, service and language from its address and shows its own pickers.
 */
const Block = (() => {
  const BASE = location.pathname.replace(/\/ui\/[^/]*$/, '');
  const T = {
    en: {
      PASS: 'Met', FAIL: 'Not met', NEEDS_CHECK: 'To check', NOT_APPLICABLE: 'Does not apply',
      ANSWER: 'From the form', RECORD: 'Asks a register', PERSON: 'Officer checks',
      and: 'and', or: 'or', not: 'not', today: 'today', yes: 'yes', no: 'no',
      'op.equals': 'is', 'op.notEquals': 'is not', 'op.greaterThan': 'is more than', 'op.greaterThanOrEqual': 'is at least',
      'op.lessThan': 'is less than', 'op.lessThanOrEqual': 'is at most', 'op.between': 'is between', 'op.in': 'is one of',
      'op.notIn': 'is not one of', 'op.contains': 'includes', 'op.isEmpty': 'is not given', 'op.isNotEmpty': 'is given',
      'op.isTrue': 'is yes', 'op.isFalse': 'is no',
      'fn.ageYears': 'age in years from', 'fn.daysSince': 'days since', 'fn.daysUntil': 'days until', 'fn.count': 'number of',
      'fn.sum': 'total of', atLeastOne: 'at least one of', every: 'every one of', where: 'where', onlyWhen: 'Only when',
      registerSays: 'The register {schema} has a matching record', registerSaysNot: 'The register {schema} has no matching record',
      issuedLicence: 'A valid {type} licence issued by this system', noIssuedLicence: 'No valid {type} licence issued by this system', officerOnly: 'An officer checks this; the system never decides it.',
      ifNotMet: 'If not met', next: 'Next step', source: 'Source', item: 'Person', add: 'Add', remove: 'Remove',
      emptyList: 'None (leave empty if there is no one else)', missing: 'missing', used: 'Used',
      bannerELIGIBLE: 'All eligibility conditions are met', bannerNOT_ELIGIBLE: 'Flagged: {n} condition(s) not met',
      bannerNEEDS_CHECK: '{n} point(s) for you to check', flagNote: 'This is a flag for your review. Nothing was refused.',
      notMet: 'Not met', forYou: 'For you to check', met: 'Met', notApplicable: 'Does not apply to this application',
      tickNote: 'Tick each point once you have checked it. The system never decides these.',
      ruleSet: 'Rules', checkedAt: 'Checked', atStep: 'at step', checkedNow: 'Checked now from the application (no stored result).'
    },
    pt: {
      PASS: 'Cumprido', FAIL: 'Não cumprido', NEEDS_CHECK: 'A verificar', NOT_APPLICABLE: 'Não se aplica',
      ANSWER: 'Do formulário', RECORD: 'Consulta um registo', PERSON: 'O funcionário verifica',
      and: 'e', or: 'ou', not: 'não', today: 'hoje', yes: 'sim', no: 'não',
      'op.equals': 'é', 'op.notEquals': 'não é', 'op.greaterThan': 'é maior que', 'op.greaterThanOrEqual': 'é pelo menos',
      'op.lessThan': 'é menor que', 'op.lessThanOrEqual': 'é no máximo', 'op.between': 'está entre', 'op.in': 'é um de',
      'op.notIn': 'não é nenhum de', 'op.contains': 'inclui', 'op.isEmpty': 'não está preenchido', 'op.isNotEmpty': 'está preenchido',
      'op.isTrue': 'é sim', 'op.isFalse': 'é não',
      'fn.ageYears': 'idade em anos a partir de', 'fn.daysSince': 'dias desde', 'fn.daysUntil': 'dias até', 'fn.count': 'número de',
      'fn.sum': 'total de', atLeastOne: 'pelo menos um de', every: 'cada um de', where: 'em que', onlyWhen: 'Só quando',
      registerSays: 'O registo {schema} tem um registo correspondente', registerSaysNot: 'O registo {schema} não tem registo correspondente',
      issuedLicence: 'Uma licença {type} válida emitida por este sistema', noIssuedLicence: 'Nenhuma licença {type} válida emitida por este sistema', officerOnly: 'Um funcionário verifica; o sistema nunca decide.',
      ifNotMet: 'Se não cumprido', next: 'Próximo passo', source: 'Fonte', item: 'Pessoa', add: 'Adicionar', remove: 'Remover',
      emptyList: 'Nenhum (deixe vazio se não houver mais ninguém)', missing: 'em falta', used: 'Usado',
      bannerELIGIBLE: 'Todas as condições de elegibilidade estão cumpridas', bannerNOT_ELIGIBLE: 'Assinalado: {n} condição(ões) não cumprida(s)',
      bannerNEEDS_CHECK: '{n} ponto(s) para verificar', flagNote: 'É um alerta para a sua análise. Nada foi recusado.',
      notMet: 'Não cumprido', forYou: 'Para verificar', met: 'Cumprido', notApplicable: 'Não se aplica a este pedido',
      tickNote: 'Marque cada ponto depois de verificado. O sistema nunca decide estes pontos.',
      ruleSet: 'Regras', checkedAt: 'Verificado', atStep: 'no passo', checkedNow: 'Verificado agora a partir do pedido (sem resultado guardado).'
    }
  };

  const state = { framed: window.parent !== window, hostOrigin: null, allowed: [location.origin], ctx: {}, lang: 'en', info: null };
  const $ = id => document.getElementById(id);
  const esc = s => String(s ?? '').replace(/[&<>"']/g, c => ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;' }[c]));
  const tr = (k, vars) => { let s = T[state.lang]?.[k] ?? T.en[k] ?? k; Object.entries(vars || {}).forEach(([a, b]) => { s = s.replace('{' + a + '}', b); }); return s; };
  const text = t => !t ? '' : (t.text?.[state.lang] ?? t.text?.en ?? (t.text ? Object.values(t.text)[0] : '') ?? t.key ?? '');

  async function api(path, opts = {}) {
    const headers = Object.assign({ 'Content-Type': 'application/json' }, opts.headers || {});
    if (state.ctx.tenantId) headers['X-Tenant-ID'] = state.ctx.tenantId;
    if (state.ctx.token) headers.Authorization = 'Bearer ' + state.ctx.token;
    const r = await fetch(BASE + path, Object.assign({}, opts, { headers }));
    let body = null; try { body = await r.json(); } catch (e) { /* empty */ }
    if (!r.ok) { const err = new Error(body?.Errors?.[0]?.message || ('HTTP ' + r.status)); err.status = r.status; throw err; }
    return body;
  }

  /** Sends a message to the host; only once the host has identified itself from an allowed origin. */
  function send(type, data) {
    if (state.framed && state.hostOrigin) window.parent.postMessage({ type, data }, state.hostOrigin);
  }

  /**
   * Starts a screen: reads the block's settings, then waits for the host's context (framed) or reads it from the
   * address (opened on its own). onContext runs each time a context arrives.
   */
  async function start(onContext) {
    try { state.info = await fetch(BASE + '/v1/info').then(r => r.json()); } catch (e) { state.info = {}; }
    (state.info.allowedHostOrigins || []).forEach(o => state.allowed.push(o));
    if (state.framed) {
      document.body.classList.add('framed');
      window.addEventListener('message', e => {
        if (e.source !== window.parent || !state.allowed.includes(e.origin)) return;
        const m = e.data || {};
        if (m.type !== 'ELIGIBILITY_CONTEXT' || typeof m.data !== 'object') return;
        state.hostOrigin = e.origin;
        state.ctx = Object.assign({}, m.data);
        state.lang = (state.ctx.locale || 'en').slice(0, 2);
        onContext(state.ctx);
      });
      // Tell whichever allowed origin is the parent that the screen is ready; other origins never receive it.
      state.allowed.forEach(o => { try { window.parent.postMessage({ type: 'ELIGIBILITY_READY' }, o); } catch (e) { /* not this one */ } });
      // The content's own height (the document's scroll height never shrinks below the frame), so the frame can grow and shrink.
      new ResizeObserver(() => send('ELIGIBILITY_HEIGHT', { height: Math.ceil(document.body.getBoundingClientRect().height) + 16 })).observe(document.body);
    } else {
      const q = new URLSearchParams(location.search);
      state.ctx = { tenantId: q.get('tenant') || 'DEMO', serviceCode: q.get('service') || null, ruleSetCode: q.get('ruleSet') || null,
        locale: q.get('lang') || 'en' };
      state.lang = state.ctx.locale.slice(0, 2);
      onContext(state.ctx);
    }
  }

  // ---------- rules in plain words ----------
  function fieldLabel(rs, f) {
    const key = String(f || '').replace(/^\$\./, '');
    const q = (rs.questions || {})[key];
    return q?.label ? '"' + text(q.label) + '"' : key;
  }
  function valueText(rs, field, v) {
    if (typeof v === 'string' && v === '$today') return tr('today');
    if (typeof v === 'string' && v.startsWith('$.')) return fieldLabel(rs, v);
    if (v === true) return tr('yes');
    if (v === false) return tr('no');
    const opts = ((rs.questions || {})[String(field || '').replace(/^\$\./, '')] || {}).options || [];
    const one = x => { const o = opts.find(o => o.value === x); return o ? '"' + (text(o.label) || o.value) + '"' : String(x); };
    if (Array.isArray(v)) return v.map(one).join(', ');
    return one(v);
  }
  /** Inside a list condition, fields are the item's own: name them by the list question's options when it has them. */
  function itemScope(rs, list) {
    const q = (rs.questions || {})[String(list || '').replace(/^\$\./, '')] || {};
    const questions = {};
    (q.options || []).forEach(o => { questions[o.value] = { label: o.label }; });
    return Object.assign({}, rs, { questions });
  }
  function describe(rs, c, depth = 0) {
    if (!c) return '';
    const wrap = s => depth > 0 ? '(' + s + ')' : s;
    if (c.all) return wrap(c.all.map(x => describe(rs, x, depth + 1)).join(' ' + tr('and') + ' '));
    if (c.any) return wrap(c.any.map(x => describe(rs, x, depth + 1)).join(' ' + tr('or') + ' '));
    if (c.not) return tr('not') + ' ' + describe(rs, c.not, depth + 1);
    const items = c.anyItem || c.everyItem;
    if (items) {
      const inner = describe(itemScope(rs, items.list), items.where, depth + 1);
      return tr(c.anyItem ? 'atLeastOne' : 'every') + ' ' + fieldLabel(rs, items.list) + ' ' + tr('where') + ' ' + inner;
    }
    let subject = fieldLabel(rs, c.field);
    if (c.fn) subject = tr('fn.' + c.fn) + ' ' + (c.fn === 'sum' ? '"' + c.of + '" / ' : '') + subject
      + (c.where ? ' ' + tr('where') + ' ' + describe(itemScope(rs, c.field), c.where, depth + 1) : '')
      + (c.asOf ? ' (' + valueText(rs, null, c.asOf) + ')' : '');
    const op = tr('op.' + c.op);
    if (['isEmpty', 'isNotEmpty', 'isTrue', 'isFalse'].includes(c.op)) return subject + ' ' + op;
    if (c.op === 'between' && Array.isArray(c.value)) return subject + ' ' + op + ' ' + valueText(rs, c.field, c.value[0]) + ' ' + tr('and') + ' ' + valueText(rs, c.field, c.value[1]);
    return subject + ' ' + op + ' ' + valueText(rs, c.fn ? null : c.field, c.value);
  }
  function describeRule(rs, r) {
    const s = describeRule0(rs, r);
    return s ? s.charAt(0).toUpperCase() + s.slice(1) : s;
  }
  function describeRule0(rs, r) {
    if (r.kind === 'PERSON') return tr('officerOnly');
    if (r.kind === 'RECORD' && r.record) {
      const s = r.record.schema || '';
      if (s.startsWith('lnp:')) return tr(r.record.require === 'NOT_EXISTS' ? 'noIssuedLicence' : 'issuedLicence', { type: s.slice(4) });
      return tr(r.record.require === 'NOT_EXISTS' ? 'registerSaysNot' : 'registerSays', { schema: '"' + s + '"' })
        + ' (' + Object.entries(r.record.match || {}).map(([k, v]) => k + ' = ' + fieldLabel(rs, v)).join(', ') + ')';
    }
    return describe(rs, r.check);
  }

  // ---------- a result, for officers and for trying rules ----------
  function resultItem(x, withTick) {
    const body = '<div><div>' + esc(x.label) + '</div>' + (x.reason ? '<p class="why">' + esc(x.reason) + '</p>' : '')
      + (x.nextStep && x.outcome !== 'NEEDS_CHECK' ? '<p class="next">' + esc(tr('next')) + ': ' + esc(x.nextStep) + '</p>' : '')
      + (x.source ? '<p class="src">' + esc(tr('source')) + ': ' + esc(x.source) + '</p>' : '') + '</div>';
    if (withTick) return '<div class="res"><label class="todo"><input type="checkbox" data-rule="' + esc(x.ruleId) + '">' + body + '</label></div>';
    return '<div class="res"><span class="tag t-' + x.outcome + '">' + esc(tr(x.outcome)) + '</span>' + body + '</div>';
  }
  function renderResult(j, opts = {}) {
    const fail = j.results.filter(x => x.outcome === 'FAIL');
    const open = j.results.filter(x => x.outcome === 'NEEDS_CHECK');
    const pass = j.results.filter(x => x.outcome === 'PASS');
    const na = j.results.filter(x => x.outcome === 'NOT_APPLICABLE');
    const n = j.outcome === 'NOT_ELIGIBLE' ? fail.length : open.length;
    let h = '<div class="banner b-' + j.outcome + '">' + esc(tr('banner' + j.outcome, { n }))
      + (j.outcome !== 'ELIGIBLE' && opts.flag ? '<small>' + esc(tr('flagNote')) + '</small>' : '') + '</div>';
    if (fail.length) h += '<h3>' + esc(tr('notMet')) + ' (' + fail.length + ')</h3>' + fail.map(x => resultItem(x)).join('');
    if (open.length) h += '<h3>' + esc(tr('forYou')) + ' (' + open.length + ')</h3><p class="note">' + esc(tr('tickNote')) + '</p>'
      + open.map(x => resultItem(x, !!opts.ticks)).join('');
    if (pass.length) h += '<h3>' + esc(tr('met')) + ' (' + pass.length + ')</h3>' + pass.map(x => resultItem(x)).join('');
    if (na.length) h += '<details><summary>' + esc(tr('notApplicable')) + ' (' + na.length + ')</summary>' + na.map(x => resultItem(x)).join('') + '</details>';
    const when = j.checkedAt ? new Date(j.checkedAt).toLocaleString(state.lang) : '';
    h += '<p class="foot">' + esc(tr('ruleSet')) + ': ' + esc(j.ruleSet?.code) + ' v' + esc(j.ruleSet?.version)
      + (when ? ' · ' + esc(tr('checkedAt')) + ' ' + esc(when) : '') + (opts.action ? ' ' + esc(tr('atStep')) + ' ' + esc(opts.action) : '') + '</p>';
    return h;
  }

  // ---------- an answer form built from a rule set (for trying rules) ----------
  function fieldsOf(rs) {
    const out = [];
    const add = f => { if (!f || typeof f !== 'string') return; if (!f.startsWith('$.') && f.startsWith('$')) return; f = f.replace(/^\$\./, ''); if (!out.includes(f)) out.push(f); };
    const walk = c => { if (!c) return; add(c.field); [].concat(c.value).forEach(v => { if (typeof v === 'string' && v.startsWith('$.')) add(v); });
      if (typeof c.asOf === 'string' && c.asOf.startsWith('$.')) add(c.asOf);
      if (c.anyItem) add(c.anyItem.list); if (c.everyItem) add(c.everyItem.list);
      (c.all || []).forEach(walk); (c.any || []).forEach(walk); walk(c.not); };
    (rs.rules || []).forEach(r => { walk(r.when); if (r.kind === 'PERSON') return; walk(r.check);
      if (r.record) { Object.values(r.record.match || {}).forEach(add); if (r.record.activeOn && r.record.activeOn !== '$today') add(r.record.activeOn); } });
    return out;
  }
  function setList(box, items) {
    box.innerHTML = '';
    const rows = document.createElement('div'); box.appendChild(rows);
    const hint = document.createElement('p'); hint.className = 'note'; hint.textContent = tr('emptyList'); box.appendChild(hint);
    const number = () => { [...rows.children].forEach((r, i) => { r.firstChild.textContent = tr('item') + ' ' + (i + 1); }); hint.hidden = rows.children.length > 0; };
    const addRow = item => {
      const row = document.createElement('div'); row.className = 'list-item';
      const n = document.createElement('span'); n.className = 'note'; row.appendChild(n);
      (box._opts || []).forEach(o => { const l = document.createElement('label'); const c = document.createElement('input');
        c.type = 'checkbox'; c.dataset.key = o.value; c.checked = !!(item && item[o.value]);
        l.appendChild(c); l.appendChild(document.createTextNode(text(o.label) || o.value)); row.appendChild(l); });
      const rm = document.createElement('button'); rm.type = 'button'; rm.className = 'ghost small'; rm.textContent = tr('remove');
      rm.onclick = () => { row.remove(); number(); }; row.appendChild(rm); rows.appendChild(row); number(); };
    const add = document.createElement('button'); add.type = 'button'; add.className = 'ghost small'; add.textContent = '+ ' + tr('add');
    add.onclick = () => addRow(null); box.appendChild(add);
    (items || []).forEach(addRow); number();
  }
  function buildForm(box, rs, prefix) {
    box.innerHTML = '';
    fieldsOf(rs).forEach(k => {
      const q = (rs.questions || {})[k] || {};
      const lab = document.createElement('label'); lab.htmlFor = prefix + k; lab.textContent = q.label ? text(q.label) : k;
      let inp;
      if (q.type === 'list') {
        inp = document.createElement('div'); inp.dataset.list = '1'; inp.setAttribute('role', 'group'); inp.setAttribute('aria-label', lab.textContent);
        inp._opts = q.options || []; inp.id = prefix + k; box.appendChild(lab); box.appendChild(inp); setList(inp, []); return;
      }
      if (q.type === 'multiselect' && q.options) { inp = document.createElement('select'); inp.multiple = true; inp.size = Math.min(6, q.options.length); }
      else if (q.options) { inp = document.createElement('select'); inp.appendChild(new Option('—', '')); }
      else { inp = document.createElement('input'); inp.autocomplete = 'off'; if (q.type === 'date' || /date/i.test(k)) inp.type = 'date'; }
      (q.options || []).forEach(o => inp.appendChild(new Option(text(o.label) || o.value, o.value)));
      inp.id = prefix + k; box.appendChild(lab); box.appendChild(inp);
    });
  }
  function readForm(rs, prefix) {
    const a = {};
    fieldsOf(rs).forEach(k => { const el = $(prefix + k); if (!el) return;
      let val;
      if (el.dataset.list) val = [...el.querySelectorAll('.list-item')].map(r => Object.fromEntries([...r.querySelectorAll('input[type=checkbox]')].map(c => [c.dataset.key, c.checked])));
      else { val = el.multiple ? [...el.selectedOptions].map(o => o.value) : el.value.trim(); if (el.multiple ? val.length === 0 : !val) return; }
      const parts = k.split('.'); let o = a; parts.slice(0, -1).forEach(p => { o = o[p] = o[p] || {}; }); o[parts.at(-1)] = val; });
    return a;
  }
  function fillForm(rs, prefix, answers) {
    fieldsOf(rs).forEach(k => { const el = $(prefix + k); if (!el) return;
      const v = k.split('.').reduce((o, p) => (o == null ? undefined : o[p]), answers);
      if (el.dataset.list) { setList(el, Array.isArray(v) ? v : []); return; }
      if (v === undefined) { if (el.multiple) [...el.options].forEach(o => { o.selected = false; }); else el.value = ''; return; }
      if (el.multiple) { const want = Array.isArray(v) ? v : String(v).split(','); [...el.options].forEach(o => { o.selected = want.includes(o.value); }); }
      else el.value = v; });
  }

  return { state, $, esc, tr, text, api, send, start, describe, describeRule, renderResult, fieldsOf, buildForm, readForm, fillForm, T };
})();
