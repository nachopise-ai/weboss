const messages = {
  es: {
    page: 'Invitación de WeBoss',
    title: 'Invitación de amistad',
    description: 'Abre la invitación en WeBoss o introduce este ID en Amigos.',
    idLabel: 'ID de amigo',
    open: 'Abrir WeBoss',
    copy: 'Copiar ID',
    copied: 'ID copiado.',
    copyUnavailable: 'Selecciona el ID para copiarlo.',
    invalid: 'El enlace de invitación no es válido. Pide a tu amigo que te envíe su ID.',
  },
  en: {
    page: 'WeBoss invitation',
    title: 'Friend invitation',
    description: 'Open the invitation in WeBoss or enter this ID in Friends.',
    idLabel: 'Friend ID',
    open: 'Open WeBoss',
    copy: 'Copy ID',
    copied: 'ID copied.',
    copyUnavailable: 'Select the ID to copy it.',
    invalid: 'This invitation link is invalid. Ask your friend to send you their ID.',
  },
};
const language = navigator.language.toLowerCase().startsWith('es') ? 'es' : 'en';
const labels = messages[language];
const element = (id) => document.getElementById(id);
const path = location.pathname;
const id = /^\/friends\/add\/([1-9][0-9]{9})$/.exec(path)?.[1];

document.documentElement.lang = language;
document.title = labels.page;
for (const name of ['title', 'description', 'open', 'copy', 'invalid']) {
  element(name).textContent = labels[name];
}

if (id) {
  element('invitation').hidden = false;
  element('friend-id').textContent = id;
  element('friend-id').setAttribute('aria-label', labels.idLabel);
  const open = element('open');
  if (/Android/i.test(navigator.userAgent)) {
    const fallback = encodeURIComponent(`https://${location.host}${path}#friend-id`);
    open.href = `intent://${location.host}${path}#Intent;scheme=https;package=${window.weBossPackage};S.browser_fallback_url=${fallback};end`;
  } else {
    open.hidden = true;
  }
  element('copy').addEventListener('click', async () => {
    try {
      await navigator.clipboard.writeText(id);
      element('status').textContent = labels.copied;
    } catch {
      const selection = window.getSelection();
      const range = document.createRange();
      range.selectNodeContents(element('friend-id'));
      selection.removeAllRanges();
      selection.addRange(range);
      element('status').textContent = labels.copyUnavailable;
    }
  });
} else {
  element('invalid').hidden = false;
}
