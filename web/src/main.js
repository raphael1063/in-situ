import { ZipReader, BlobReader, TextWriter, BlobWriter } from '@zip.js/zip.js';
import sample from '../../android/app/src/main/assets/sample_guide.json';
import { CLOUD_MODEL, chromeModelStatus, guideContext, recheck, writeGuide } from './ai.js';

const $ = (s, el = document) => el.querySelector(s);
const h = (tag, attrs = {}, ...kids) => {
  const e = document.createElement(tag);
  for (const [k, v] of Object.entries(attrs)) {
    if (k.startsWith('on')) e.addEventListener(k.slice(2), v); else if (v !== false && v != null) e.setAttribute(k, v === true ? '' : v);
  }
  for (const k of kids.flat()) if (k != null && k !== false) e.append(k.nodeType ? k : String(k));
  return e;
};
const SHOT = { find: 'Find in situ', pre: 'Context · pre-ex', mid: 'Context · mid-ex', post: 'Context · post-ex', section: 'Section', working: 'Working shot' };
const compass8 = (d) => (d < 0 ? '—' : ['N', 'NE', 'E', 'SE', 'S', 'SW', 'W', 'NW'][Math.floor(((d + 22) % 360) / 45)]);
const pad4 = (n) => String(n).padStart(4, '0');
const label = (r) => r.shot > 0 ? '#' + (r.shotPrefix ? r.shotPrefix + '-' : '') + pad4(r.shot) : '—';
document.querySelectorAll('.cloud-model').forEach((e) => (e.textContent = CLOUD_MODEL));

// ---------- tabs ----------
document.querySelectorAll('.tab').forEach((b) => b.addEventListener('click', () => {
  document.querySelectorAll('.tab').forEach((x) => x.classList.toggle('active', x === b));
  document.querySelectorAll('.panel').forEach((p) => p.classList.toggle('active', p.id === b.dataset.tab));
}));

chromeModelStatus().then((s) => {
  const el = $('#chrome-status');
  el.textContent = 'Chrome model: ' + (s ?? 'not in this browser');
  el.classList.add(s === 'available' ? 'ok' : 'warn');
  el.title = s === 'available' ? 'Gemini Nano runs in this Chrome: rechecks stay on this computer.'
    : 'Rechecks use the cloud (only for sites that allowed it). Desktop Chrome with the built-in model is needed for on-device rechecks.';
});

function confirmDialog(title, text) {
  $('#confirm-title').textContent = title; $('#confirm-text').textContent = text;
  const d = $('#confirm'); d.returnValue = ''; d.showModal();
  return new Promise((r) => d.addEventListener('close', () => r(d.returnValue === 'ok'), { once: true }));
}

// ---------- 1. prepare ----------
const DEFAULT_SHOTS = {
  find: { scale: 'required', board: 'optional', north: 'optional' },
  pre: { scale: 'required', board: 'required', north: 'required' },
  mid: { scale: 'required', board: 'required', north: 'required' },
  post: { scale: 'required', board: 'required', north: 'required' },
  section: { scale: 'required', board: 'required', north: 'optional' },
  working: { scale: 'off', board: 'off', north: 'off' },
};
const defaultProject = () => ({ shots: structuredClone(DEFAULT_SHOTS), shotPrefix: '', keepHumanRemainsOnDevice: true });
let guide = structuredClone(sample);
guide.project ??= defaultProject();

function renderRules() {
  const p = guide.project;
  p.shots = { ...structuredClone(DEFAULT_SHOTS), ...(p.shots ?? {}) };
  const body = $('#rules tbody'); body.replaceChildren();
  for (const [id, label] of Object.entries(SHOT)) {
    const sel = (k) => {
      const e = h('select', { 'aria-label': `${label} ${k}`, onchange: (ev) => (p.shots[id][k] = ev.target.value) },
        ['required', 'optional', 'off'].map((v) => h('option', { value: v }, v)));
      e.value = p.shots[id][k]; return h('td', {}, e);
    };
    body.append(h('tr', {}, h('td', {}, label), sel('scale'), sel('board'), sel('north')));
  }
  $('#prefix').value = p.shotPrefix ?? '';
  $('#human-remains').checked = p.keepHumanRemainsOnDevice !== false;
  $('#site-lat').value = p.siteLat ?? ''; $('#site-lon').value = p.siteLon ?? '';
}
const num = (v, lim) => { const n = parseFloat(v); return Number.isFinite(n) && Math.abs(n) <= lim ? n : null; };
$('#site-lat').addEventListener('input', (e) => (guide.project.siteLat = num(e.target.value, 90)));
$('#site-lon').addEventListener('input', (e) => (guide.project.siteLon = num(e.target.value, 180)));
$('#prefix').addEventListener('input', (e) => { e.target.value = e.target.value.toUpperCase().replace(/[^A-Z0-9]/g, '').slice(0, 4); guide.project.shotPrefix = e.target.value; });
$('#human-remains').addEventListener('change', (e) => (guide.project.keepHumanRemainsOnDevice = e.target.checked));
guide.types.forEach((t) => (t.status = 'sample'));
const refs = {}; // typeId -> { find: File[], empty: File[] }

function renderGuide() {
  $('#site').value = guide.site;
  const box = $('#types'); box.replaceChildren();
  for (const t of guide.types) {
    refs[t.id] ??= { find: [], empty: [] };
    const r = refs[t.id];
    const status = h('span', { class: 'badge ' + t.status }, { sample: 'Sample text', draft: 'Cloud draft — review', approved: 'Approved', edited: 'Edited' }[t.status] ?? t.status);
    const thumbs = (files, kind) => h('div', { class: 'thumbs' }, files.map((f, i) => h('figure', {},
      h('img', { src: URL.createObjectURL(f), alt: f.name }),
      h('button', { class: 'x', title: 'Remove', onclick: () => { r[kind].splice(i, 1); renderGuide(); } }, '×'))));
    const picker = (kind, max, label) => {
      const inp = h('input', { type: 'file', accept: 'image/*', multiple: true, hidden: true,
        onchange: (e) => { r[kind] = [...r[kind], ...e.target.files].slice(0, max); renderGuide(); } });
      const zone = h('div', { class: 'zone', ondragover: (e) => { e.preventDefault(); zone.classList.add('over'); }, ondragleave: () => zone.classList.remove('over'),
        ondrop: (e) => { e.preventDefault(); r[kind] = [...r[kind], ...[...e.dataTransfer.files].filter((f) => f.type.startsWith('image/'))].slice(0, max); renderGuide(); } },
        h('div', { class: 'zone-head' }, h('span', {}, label), h('button', { class: 'link', onclick: () => inp.click() }, 'add photos'), inp),
        thumbs(r[kind], kind));
      return zone;
    };
    const sentence = h('textarea', { rows: 2, oninput: (e) => { t.userSentence = e.target.value; } }); sentence.value = t.userSentence;
    const text = h('textarea', { rows: 9, class: 'guide-text', oninput: (e) => { t.appearance = e.target.value; t.status = 'edited'; status.textContent = 'Edited'; status.className = 'badge edited'; } });
    text.value = t.appearance;
    const msg = h('span', { class: 'muted' });
    const gen = h('button', { class: 'primary', disabled: r.find.length < 2, onclick: async () => {
      const n = r.find.length + r.empty.length;
      if (!(await confirmDialog(`Send ${n} reference photos to the cloud?`,
        `The ${n} reference photos and your sentence go to Google's cloud model (${CLOUD_MODEL}) to write the ${t.label} guide. Field photos are never sent from here.`))) return;
      gen.disabled = true; msg.textContent = 'Writing…';
      try {
        const d = await writeGuide(r.find, r.empty, t.label, t.userSentence);
        t.appearance = d.text; t.status = 'draft'; t.source = `${CLOUD_MODEL}, ${r.find.length}+${r.empty.length} reference photos`;
        renderGuide();
        $(`#type-${t.id} .muted`).textContent = `Draft written in ${(d.ms / 1000).toFixed(1)} s. Read it, edit if needed, then approve.`;
      } catch (e) { msg.textContent = 'Could not write the guide: ' + e.message; gen.disabled = false; }
    } }, 'Write with cloud…');
    box.append(h('article', { class: 'type', id: `type-${t.id}` },
      h('header', {}, h('h2', {}, t.label), status),
      h('div', { class: 'cols' },
        h('div', {},
          h('label', {}, 'Your sentence about these finds', sentence),
          picker('find', 6, `Reference photos of ${t.label.toLowerCase()} (2–6)`),
          picker('empty', 3, 'Photos from this site with no find (optional, up to 3)'),
          h('div', { class: 'row' }, gen, msg)),
        h('div', {},
          h('label', {}, 'What Gemini Nano will be told about this find type', text),
          h('div', { class: 'row' },
            h('button', { class: t.status === 'approved' ? 'ghost' : 'primary', disabled: t.status === 'approved',
              onclick: () => { t.status = 'approved'; renderGuide(); } }, t.status === 'approved' ? 'Approved ✓' : 'Approve'),
            h('span', { class: 'muted' }, t.source ? `Source: ${t.source}` : 'Source: bundled sample'))))));
  }
}
$('#site').addEventListener('input', (e) => (guide.site = e.target.value));
$('#download-guide').addEventListener('click', () => {
  const pending = guide.types.filter((t) => t.status === 'draft');
  if (pending.length && !confirm(`${pending.map((t) => t.label).join(', ')} still has an unapproved cloud draft. Download anyway?`)) return;
  const out = { site: guide.site, source: `In Situ Desk · ${guide.types.map((t) => `${t.id}: ${t.source ?? 'sample'}`).join('; ')}`,
    createdAt: new Date().toISOString().slice(0, 10), version: Date.now(),
    types: guide.types.map(({ id, label, appearance, userSentence }) => ({ id, label, appearance, userSentence })),
    project: guide.project };
  const a = h('a', { href: URL.createObjectURL(new Blob([JSON.stringify(out, null, 1)], { type: 'application/json' })), download: 'guide.json' });
  a.click();
});
$('#load-guide').addEventListener('click', () => $('#guide-file').click());
$('#guide-file').addEventListener('change', async (e) => {
  const g = JSON.parse(await e.target.files[0].text()); g.types.forEach((t) => (t.status = 'approved')); g.project ??= defaultProject(); guide = g; renderGuide(); renderRules();
});
renderGuide();
renderRules();

// ---------- 2. review ----------
let pack = null; // { records, guide, photos: Map(name -> Blob), notes }
let filter = 'review';
let selected = null;
// Warnings nobody has answered yet (the phone stores a person's verdict per check in r.human: "wrong" / "right").
const issues = (r) => r.checks.filter((c) => (c.status === 'WARN' || c.status === 'UNKNOWN') && !(r.human ?? {})[c.key]);
const state = (r) => r.decision === 'VOID' ? 'void' : r._reviewed ? 'reviewed' : r.decision === 'RETAKE' ? 'retaken' : r.decision === 'KEPT' ? 'reviewed'
  : issues(r).length ? 'review' : 'ok';

// The export is read in place (zip.js reads only the central directory and the entries asked for), so a
// multi-gigabyte export from a long season opens without loading every photo into memory.
async function openZip(file) {
  const msg = $('#drop-msg'); msg.textContent = 'Opening…';
  try {
    const entries = new Map((await new ZipReader(new BlobReader(file)).getEntries()).map((e) => [e.filename, e]));
    const read = async (n) => entries.has(n) ? entries.get(n).getData(new TextWriter()) : null;
    const records = JSON.parse(await read('records.json'));
    const g = JSON.parse((await read('guide.json')) ?? 'null');
    const photos = new Map([...entries].filter(([n, e]) => n.startsWith('photos/') && !e.directory).map(([n, e]) => [n.slice(7), e]));
    if (!Array.isArray(records)) throw new Error('records.json is missing');
    pack = { records: records.sort((a, b) => (b.shot - a.shot) || (b.createdAt - a.createdAt)), guide: g, photos, name: file.name };
  } catch (err) {
    msg.textContent = `This file is not an In Situ export (${err.message}). Choose the in-situ-….zip made by Register → Export.`;
    return;
  }
  msg.textContent = '';
  $('#drop').hidden = true; $('#review-body').hidden = false;
  renderReview();
}
$('#pick-zip').addEventListener('click', () => $('#zip-file').click());
$('#zip-file').addEventListener('change', (e) => openZip(e.target.files[0]));
const drop = $('#drop');
drop.addEventListener('dragover', (e) => { e.preventDefault(); drop.classList.add('over'); });
drop.addEventListener('dragleave', () => drop.classList.remove('over'));
drop.addEventListener('drop', (e) => { e.preventDefault(); drop.classList.remove('over'); openZip(e.dataTransfer.files[0]); });
$('#filter').addEventListener('click', (e) => {
  if (!e.target.dataset.f) return; filter = e.target.dataset.f;
  $('#filter').querySelectorAll('button').forEach((b) => b.classList.toggle('on', b === e.target)); renderReview();
});

// Photos are extracted only when their thumbnail scrolls into view (or the detail opens), and object URLs are cached.
const thumbUrl = new Map();
const photoBlob = async (name) => pack.photos.has(name) ? pack.photos.get(name).getData(new BlobWriter('image/jpeg')) : null;
async function photoUrl(name) {
  if (!thumbUrl.has(name)) thumbUrl.set(name, photoBlob(name).then((b) => (b ? URL.createObjectURL(b) : '')));
  return thumbUrl.get(name);
}
const lazy = new IntersectionObserver((seen) => seen.forEach((en) => {
  if (!en.isIntersecting) return; lazy.unobserve(en.target);
  photoUrl(en.target.dataset.name).then((u) => { if (u) en.target.src = u; });
}), { rootMargin: '300px' });
const lazyImg = (name, alt) => { const i = h('img', { alt, 'data-name': name }); lazy.observe(i); return i; };

function renderReview() {
  const all = pack.records;
  const n = (s) => all.filter((r) => state(r) === s).length;
  $('#summary').textContent = `${pack.records[0]?.site ?? ''} · ${all.length} photos · ${n('review')} need review · ${n('reviewed')} reviewed · ${n('retaken')} retaken · ${n('void')} void`;
  const shown = all.filter((r) => filter === 'all' || state(r) === 'review');
  const groups = Map.groupBy(shown, (r) => r.context || '');
  const list = $('#list'); list.replaceChildren();
  if (!shown.length) list.append(h('p', { class: 'muted' }, filter === 'review' ? 'Nothing left to review.' : 'No photos.'));
  for (const [ctx, rows] of groups) {
    list.append(h('h3', {}, ctx ? `Context ${ctx}` : 'No context', h('span', { class: 'muted' }, ` · ${rows.length}`)));
    for (const r of rows) {
      const is = issues(r);
      list.append(h('button', { class: 'item' + (selected === r ? ' sel' : ''), onclick: () => { selected = r; renderReview(); } },
        lazyImg(r.file, ''),
        h('div', {},
          h('div', { class: 'l1' }, (r.shot ? `${label(r)} · ` : '') + (SHOT[r.shotType] ?? 'Photo') + (r.bearing >= 0 ? ` · ${compass8(r.bearing)} ${String(r.bearing).padStart(3, '0')}°${r.bearingTrue ? 'T' : 'M'}${r.bearingReliable === false && !r.bearingEdited ? '?' : ''}` : '')),
          h('div', { class: 'l2' }, { review: 'Needs review', reviewed: 'Reviewed', retaken: 'Retaken', ok: 'Looks good', void: 'Void' + (r.voidReason ? ': ' + r.voidReason : '') }[state(r)] +
            (r._note ? ' · note' : '')),
          is.length && state(r) === 'review' ? h('div', { class: 'chips' }, h('span', { class: 'chip ' + is[0].status }, is[0].text), is.length > 1 ? h('span', { class: 'muted' }, ` +${is.length - 1}`) : null) : null)));
    }
  }
  renderDetail();
}

function renderDetail() {
  const d = $('#detail'); d.replaceChildren();
  const r = selected; if (!r) { d.append(h('p', { class: 'muted' }, 'Select a photo.')); return; }
  const type = pack.guide?.types?.find((t) => t.id === r.type);
  const fig = h('div', { class: 'photo' }, pack.photos.has(r.file) ? lazyImg(r.file, `Shot ${r.shot}`)
    : h('p', { class: 'muted', style: 'color:#ccc;padding:24px' }, r.imageDeleted ? 'Image deleted on the phone after the shot was voided; the register line is kept.' : 'Image not in this export.'));
  const box = (b, cls) => h('div', { class: 'box ' + cls, style: `top:${b[0] / 10}%;left:${b[1] / 10}%;height:${(b[2] - b[0]) / 10}%;width:${(b[3] - b[1]) / 10}%` });
  if (r.shotType === 'find') { (r.findBoxes ?? []).forEach((b) => fig.append(box(b, 'find'))); fig.append(h('div', { class: 'safe' })); }
  if (r.scaleBox) fig.append(box(r.scaleBox, 'scale'));
  const note = h('textarea', { rows: 2, placeholder: 'Note for the register', oninput: (e) => (r._note = e.target.value) }); note.value = r._note ?? '';
  const out = h('div', { class: 'recheck' });
  const canCloud = !!r.cloudAllowed;
  d.append(...[
    h('h2', {}, (r.shot ? `${label(r)} · ` : '') + (SHOT[r.shotType] ?? '')),
    h('p', { class: 'muted' }, `Context ${r.context || '—'} · ${type?.label ?? r.type} · ${new Date(r.createdAt).toLocaleString()} · ${r.file}`),
    r.origin === 'camera' ? h('p', { class: 'muted' }, `Camera photo · original ${r.originalName}${r.camera ? ' · ' + r.camera : ''}${r.imageSize ? ' · ' + r.imageSize : ''} · phone checks ran on smaller copies`) : null,
    h('p', {}, [r.bearing >= 0 ? `Facing ${compass8(r.bearing)} ${r.bearing}° ${r.bearingTrue ? 'true' : 'magnetic'} north${r.bearingEdited ? '' : r.bearingReliable === false ? ' (compass not calibrated, check it)' : ' (phone sensor, suggested)'}` : 'Direction not set',
      r.photographer ? `by ${r.photographer}` : null, r.caption || null].filter(Boolean).join(' · ')),
    fig,
    r.decision === 'VOID' ? h('p', { class: 'warn' }, 'Void' + (r.voidReason ? `: ${r.voidReason}` : '') + ' · number kept in the register') : null,
    h('div', { class: 'checks' }, [...r.checks].map((c) => h('div', { class: 'check' },
      h('span', { class: 'chip ' + ((r.human ?? {})[c.key] ? 'OK' : c.status) }, c.text),
      (r.human ?? {})[c.key] ? h('span', { class: 'src' }, { wrong: 'person: check was wrong', right: 'person: confirmed' }[r.human[c.key]] ?? 'person: checked by eye')
        : c.source === 'NONE' && (c.status === 'WARN' || c.status === 'UNKNOWN') ? h('span', {},
          h('button', { class: 'link', onclick: () => { r.human = { ...(r.human ?? {}), [c.key]: 'checked by eye' }; renderReview(); } }, 'Checked by eye'))
        : (c.status === 'WARN' || c.status === 'UNKNOWN') ? h('span', {},
          h('button', { class: 'link', onclick: () => { r.human = { ...(r.human ?? {}), [c.key]: 'wrong' }; renderReview(); } }, 'Check is wrong'), ' ',
          h('button', { class: 'link', onclick: () => { r.human = { ...(r.human ?? {}), [c.key]: 'right' }; renderReview(); } }, 'Right')) : null,
      h('span', { class: 'src' }, `${c.title} · ${{ RULE: 'Rule · on phone', NANO: 'Nano · on phone', CLOUD: 'Cloud', NONE: 'Not checked' }[c.source] ?? c.source}${c.ms ? ` · ${(c.ms / 1000).toFixed(1)} s` : ''}`),
      c.detail ? h('div', { class: 'det' }, c.detail) : null))),
    note,
    h('div', { class: 'row' },
      h('button', { class: 'primary', onclick: () => { r._reviewed = true; selectNext(); } }, 'Mark reviewed'),
      h('button', { class: 'ghost', onclick: async (e) => {
        e.target.disabled = true; out.replaceChildren(h('p', { class: 'muted' }, 'Checking…'));
        try {
          const blob = await photoBlob(r.file);
          const res = await recheck(blob, type ? guideContext(type) : '', canCloud);
          const j = res.json;
          out.replaceChildren(h('p', {}, h('strong', {}, res.source === 'on_device' ? 'Gemini Nano in Chrome (this computer)' : 'Cloud (' + CLOUD_MODEL + ')'),
            ` · ${(res.ms / 1000).toFixed(1)} s`),
            j ? h('ul', {}, h('li', {}, `Find: ${j.find_present ? j.main_find : 'not confirmed'}`), h('li', {}, `Scale: ${j.scale_visible ? 'seen' : 'not confirmed'}`),
              h('li', {}, `Cut off: ${j.object_cut_off ? 'possibly' : 'no'}`)) : h('pre', {}, res.text));
        } catch (err) {
          out.replaceChildren(h('p', { class: 'warn' }, canCloud ? 'Recheck failed: ' + err.message
            : 'This site does not allow cloud checks, and Chrome on this computer could not run the on-device model. ' + err.message));
        }
        e.target.disabled = false;
      } }, canCloud ? 'Recheck on this computer' : 'Recheck on this computer (on-device only)')),
    out].filter(Boolean)); // append() would print a skipped (null) block as the text 'null'
}
function selectNext() {
  const shown = pack.records.filter((x) => filter === 'all' || state(x) === 'review');
  selected = shown.find((x) => x !== selected && state(x) === 'review') ?? null; renderReview();
}

$('#export-csv').addEventListener('click', () => {
  const q = (s) => `"${String(s ?? '').replaceAll('"', '""')}"`;
  const head = 'shot,file,site,context,shot_type,find_type,bearing_deg,direction,taken_at,status,warnings,human_review,void_reason,note,caption,photographer,origin,original_file,camera';
  const rows = [...pack.records].sort((a, b) => a.shot - b.shot).map((r) => [q(label(r).replace('#', '')), q(r.file), q(r.site), q(r.context), q(SHOT[r.shotType]),
    q(pack.guide?.types?.find((t) => t.id === r.type)?.label ?? r.type), r.bearing >= 0 ? r.bearing : '', compass8(r.bearing),
    new Date(r.createdAt).toISOString(), state(r), q(r.checks.filter((c) => c.status === 'WARN' || c.status === 'UNKNOWN').map((c) => c.text).join('; ')),
    q(Object.entries(r.human ?? {}).map(([k, v]) => `${r.checks.find((c) => c.key === k)?.text ?? k}: ${v}`).join('; ')), q(r.voidReason), q(r._note), q(r.caption), q(r.photographer),
    r.origin ?? 'phone', q(r.originalName), q(r.camera)].join(','));
  h('a', { href: URL.createObjectURL(new Blob([[head, ...rows].join('\n')], { type: 'text/csv' })), download: 'photo-register-reviewed.csv' }).click();
});
