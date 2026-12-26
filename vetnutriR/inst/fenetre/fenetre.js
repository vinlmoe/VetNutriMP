(function () {
  const $id = (id) => document.getElementById(id);
  const genre = () => (document.querySelector('.nav-tabs .active a') || {}).dataset?.value;
  const code = () => document.querySelector('.codes pre[data-format="' + $id('format').value + '"]');

  function montrer() {
    if (!$id('format')) return;
    document.querySelectorAll('.codes pre').forEach((p) => p.classList.toggle('montre', p === code() && p.textContent !== ''));
    document.querySelector('.enregistrer').style.visibility = genre() === 'figure' ? '' : 'hidden';
  }

  // L'image, le tableau ou le texte lui-même ; sinon la commande du format choisi
  function contenu() {
    if ($id('format').value !== 'direct' || genre() === 'valeur') return navigator.clipboard.writeText(code().textContent);
    if (genre() === 'figure') {
      const image = document.querySelector('.apercu img');
      return navigator.clipboard.write([new ClipboardItem({ 'image/png': fetch(image.src).then((r) => r.blob()) })]);
    }
    const table = document.querySelector('.apercu table');
    const lignes = [...table.rows].map((l) => [...l.cells].map((c) => c.textContent).join('\t')).join('\n');
    return navigator.clipboard.write([new ClipboardItem({
      'text/html': new Blob([table.outerHTML], { type: 'text/html' }), 'text/plain': new Blob([lignes], { type: 'text/plain' })
    })]);
  }

  document.addEventListener('click', (e) => {
    const bouton = e.target.closest('#copier');
    if (!bouton) return;
    const dire = (t) => { bouton.textContent = t; setTimeout(() => { bouton.textContent = 'Copier'; }, 1500); };
    try { contenu().then(() => dire('Copié'), () => dire('Copie refusée')); } catch (erreur) { dire('Copie impossible'); }
  });
  document.addEventListener('change', (e) => { if (e.target.id === 'format') montrer(); });
  document.addEventListener('dblclick', (e) => { if (e.target.closest('#valeur')) ($id('valider') || $id('copier')).click(); });
  document.addEventListener('keydown', (e) => { if (e.key === 'Escape' && !e.target.closest('.selectize-control')) $id('fermer').click(); });

  document.addEventListener('DOMContentLoaded', () => {
    $id('cherche').focus();
    window.jQuery(document).on('shiny:value shiny:visualchange shown.bs.tab', () => setTimeout(montrer, 0));
    window.Shiny.addCustomMessageHandler('fermer', (m) => {
      document.body.innerHTML = '<p class="fini"></p>';
      document.querySelector('.fini').textContent = (m.fait ? 'C’est fait. ' : '') + 'Vous pouvez fermer cette fenêtre.';
      window.close();
    });
  });
})();
