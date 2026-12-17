const notes = [
  {id:1,title:'Groceries',body:'Milk, eggs, coffee beans, and the dark bread from the corner shop.',pinned:true,time:'2m'},
  {id:2,title:'Voice idea',body:'Record a voice note about the onboarding flow, then draw the three screens.',time:'1h'},
  {id:3,title:'Trip list',body:'Charger, passport, headphones, the blue notebook.',time:'Yesterday'}
];
const list = document.getElementById('list');
const editor = document.getElementById('editor');

function card(note){
  const b = document.createElement('button');
  b.className = 'card';
  b.innerHTML = `<h3></h3><p></p><div class="meta">${note.pinned ? '<span class="pill">Pinned</span>' : ''}<span></span></div>`;
  b.querySelector('h3').textContent = note.title;
  b.querySelector('p').textContent = note.body;
  b.querySelector('.meta span:last-child').textContent = note.time;
  b.onclick = () => open(note);
  return b;
}

function render(){
  list.replaceChildren(...notes.map(card));
}

function open(note){
  document.getElementById('title').value = note.title || '';
  document.getElementById('body').value = note.body || '';
  editor.classList.add('on');
  document.getElementById('title').focus();
}

document.getElementById('closeEditor').onclick = () => editor.classList.remove('on');
document.getElementById('newNote').onclick = () => open({title:'',body:''});
render();
