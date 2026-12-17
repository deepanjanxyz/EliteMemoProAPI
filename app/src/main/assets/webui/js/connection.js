// One event stream carries note changes and a heartbeat. When it closes, the
// dot turns red and the stream reconnects on its own after a short pause.
const dot = document.getElementById('dot');
const statusText = document.getElementById('statusText');
let source = null;

function setStatus(state){
  dot.className = 'dot ' + state;
  statusText.textContent = state === 'ok' ? 'Connected' : state === 'bad' ? 'Offline' : 'Connecting';
}

function connect(){
  setStatus('');
  source = new EventSource('/events');
  source.onopen = () => setStatus('ok');
  source.onerror = () => setStatus('bad');
  source.addEventListener('notes', event => {
    const payload = JSON.parse(event.data);
    if (typeof replaceNotes === 'function') replaceNotes(payload.notes || []);
  });
  source.addEventListener('ping', () => setStatus('ok'));
}

window.addEventListener('offline', () => setStatus('bad'));
window.addEventListener('online', connect);
connect();
