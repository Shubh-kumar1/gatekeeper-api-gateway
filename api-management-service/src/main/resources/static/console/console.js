const byId = id => document.getElementById(id);
let current, loading = true, submitting = false, synced = false;
const api = async (path, options = {}) => {
  const response = await fetch('api/' + path, {cache: 'no-store', ...options});
  if (!response.ok) {
    if (response.status === 409) throw Error('The active release changed. Review the latest version before retrying.');
    throw Error('Request failed (HTTP ' + response.status + ').');
  }
  return response;
};
function message(text) {
  byId('message').textContent = text;
  byId('message').hidden = !text;
}
function controls() {
  const disabled = loading || submitting || !synced;
  byId('publish').disabled = disabled || byId('dest').value === current?.destination;
  byId('undo').disabled = disabled || !(current?.revision > 1);
}
function render(history, instances) {
  current = history[0];
  const count = instances.filter(i => i.revision === current.revision).length;
  synced = count === instances.length && count > 0;
  byId('target').textContent = current.destination;
  byId('summary').textContent = 'Release ' + current.revision + ' · ' + count + '/' + instances.length + ' instances in sync';
  byId('history').replaceChildren(...history.map(r => {
    const row = document.createElement('tr');
    for (const text of ['r' + r.revision, r.destination, r.action, new Date(r.createdAt).toLocaleString()]) row.insertCell().textContent = text;
    return row;
  }));
  byId('instances').replaceChildren(...instances.map(i => {
    const row = document.createElement('li'), link = document.createElement('a'), status = document.createElement('span');
    link.href = i.ordersUrl; link.target = '_blank'; link.rel = 'noopener'; link.textContent = i.name;
    const ready = i.revision === current.revision;
    status.className = ready ? 'state' : 'state pending';
    status.textContent = i.revision == null ? 'Unavailable' : (ready ? 'Synced' : 'Updating') + ' · r' + i.revision;
    row.append(link, status);
    return row;
  }));
}
async function refresh() {
  try {
    const [history, instances] = await Promise.all(['releases','instances'].map(async p => (await api(p)).json()));
    render(history, instances);
    loading = false;
    if (byId('message').dataset.offline) {message(''); delete byId('message').dataset.offline;}
  } catch {
    loading = true;
    byId('message').dataset.offline = 'yes';
    message('Management service unavailable. Reconnecting…');
  }
  controls();
}
async function change(rollback) {
  const expectedRevision = current.revision;
  submitting = true; controls(); message('');
  try {
    const csrf = await (await api('csrf')).text();
    await api(rollback ? 'rollback' : 'releases', {method:'POST',headers:{'Content-Type':'application/json','X-CSRF-TOKEN':csrf},
      body:JSON.stringify({expectedRevision, destination:byId('dest').value})});
    message(rollback ? 'Rollback recorded.' : 'Release published.');
  } catch (error) {message(error.message);}
  finally { await refresh(); submitting = false; controls(); }
}
byId('dest').onchange = controls;
byId('publish').onclick = () => change(false);
byId('undo').onclick = () => change(true);
async function poll() {
  if (!submitting && !document.hidden) await refresh();
  setTimeout(poll, 1800);
}
poll();
