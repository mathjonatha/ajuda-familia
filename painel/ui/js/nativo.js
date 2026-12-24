addEventListener('contextmenu', (e) => e.preventDefault());
addEventListener('dragstart', (e) => e.preventDefault());
addEventListener('keydown', (e) => {
  const k = e.key.toLowerCase(), ctrl = e.ctrlKey && !e.altKey;
  const doNavegador = /^f(3|5|7|12)$/.test(k) || (ctrl && 'fgjprsu+-=0'.includes(k)) || (ctrl && e.shiftKey && 'cijr'.includes(k))
    || (e.altKey && (k === 'arrowleft' || k === 'arrowright'));
  if (doNavegador) e.preventDefault();
}, true);
