const dot = document.getElementById('dot');
const statusText = document.getElementById('statusText');
const sheet = document.getElementById('sheet');
const scrim = document.getElementById('scrim');

function setStatus(state){
  dot.className = 'dot ' + state;
  statusText.textContent = state === 'ok' ? 'Connected' : state === 'bad' ? 'Offline' : 'Connecting';
}
setStatus('ok');

function sheetOpen(open){
  sheet.classList.toggle('on', open);
  scrim.classList.toggle('on', open);
}
document.getElementById('newNote').addEventListener('contextmenu', e => {
  e.preventDefault();
  sheetOpen(true);
});
scrim.onclick = () => sheetOpen(false);
document.querySelectorAll('.row').forEach(row => row.addEventListener('click', () => sheetOpen(false)));
