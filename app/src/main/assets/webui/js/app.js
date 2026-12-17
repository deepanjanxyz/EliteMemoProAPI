const sheet = document.getElementById('sheet');
const scrim = document.getElementById('scrim');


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
