const notes = [
  {id:1,title:"Groceries",body:"Milk, eggs, coffee beans, and the dark bread from the corner shop.",pinned:true,time:"2m"},
  {id:2,title:"Voice idea",body:"Record a voice note about the onboarding flow, then draw the three screens.",pinned:false,time:"1h"},
  {id:3,title:"Trip list",body:"Charger, passport, headphones, the blue notebook.",pinned:false,time:"Yesterday"}
];
const list = document.getElementById('list');
function render(){
  list.innerHTML = '';
  for (const n of notes){
    const b = document.createElement('button');
    b.className = 'card';
    b.innerHTML = `<h3>${n.title}</h3><p>${n.body}</p>
      <div class="meta">${n.pinned?'<span class="pill">Pinned</span>':''}<span>${n.time}</span></div>`;
    b.onclick = () => openEditor(n);
    list.appendChild(b);
  }
}
function openEditor(n){
  document.getElementById('title').value = n.title;
  document.getElementById('body').value = n.body;
  document.getElementById('editor').classList.add('on');
}
document.getElementById('closeEditor').onclick = () =>
  document.getElementById('editor').classList.remove('on');
document.getElementById('newNote').onclick = () => openEditor({title:'',body:''});

const sheet = document.getElementById('sheet'), scrim = document.getElementById('scrim');
function toggleSheet(on){
  sheet.classList.toggle('on', on);
  scrim.classList.toggle('on', on);
  sheet.setAttribute('aria-hidden', String(!on));
}
document.getElementById('newNote').addEventListener('contextmenu', e => { e.preventDefault(); toggleSheet(true); });
scrim.onclick = () => toggleSheet(false);
document.querySelectorAll('.row').forEach(r => r.onclick = () => toggleSheet(false));

// connection dot: green when the event stream is open, grey while connecting, red when it drops
const dot = document.getElementById('dot'), statusText = document.getElementById('statusText');
function setStatus(state){
  dot.className = 'dot' + (state === 'ok' ? ' ok' : state === 'bad' ? ' bad' : '');
  statusText.textContent = state === 'ok' ? 'Connected' : state === 'bad' ? 'Offline' : 'Connecting';
}
setStatus('ok');

render();
