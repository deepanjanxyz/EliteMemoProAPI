// The browser only hands over the microphone on a secure origin (https or localhost).
async function askMicrophone(){
  try {
    const stream = await navigator.mediaDevices.getUserMedia({audio:true});
    stream.getTracks().forEach(track => track.stop());
    return 'allowed';
  } catch (error) {
    return error.name;
  }
}

function micRow(){
  const row = document.querySelector('[data-act="mic"]');
  row.onclick = async () => {
    const result = await askMicrophone();
    row.textContent = result === 'allowed' ? 'Microphone ready' : `Microphone: ${result}`;
  };
}
micRow();
