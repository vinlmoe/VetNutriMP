/* Page /telecharger : langue, appareil reconnu en premier, adresses des magasins (GET /api/v1/downloads). */
(function () {
    'use strict';

    var langue = (navigator.language || 'fr').toLowerCase().slice(0, 2);
    if (langue !== 'fr') {
        var cle = langue === 'zh' ? 'data-zh' : 'data-en';
        document.documentElement.lang = langue === 'zh' ? 'zh' : 'en';
        document.title = langue === 'zh' ? '下载 VetNutri' : 'Download VetNutri';
        document.querySelectorAll('[data-en]').forEach(function (e) { e.textContent = e.getAttribute(cle); });
        document.querySelectorAll('[data-href-en]').forEach(function (e) { e.href = e.getAttribute('data-href-en'); });
    }

    function lien(id, adresse) {
        if (typeof adresse !== 'string' || adresse.indexOf('https://') !== 0) return false;
        document.getElementById(id).href = adresse;
        return true;
    }

    // L'appareil du visiteur en premier. Un iPad se présente comme un Mac : l'écran tactile le distingue.
    var agent = navigator.userAgent || '';
    var appareil = /android/i.test(agent) ? 'android'
        : /iphone|ipad|ipod/i.test(agent) || (/mac/i.test(agent) && navigator.maxTouchPoints > 1) ? 'ios' : 'ordinateur';
    function placer() {
        var section = document.querySelector('[data-appareil="' + appareil + '"]');
        var premiere = document.querySelector('section');
        if (section && !section.hidden && section !== premiere) premiere.parentNode.insertBefore(section, premiere);
    }

    fetch('/api/v1/downloads', { credentials: 'omit' }).then(function (r) { return r.ok ? r.json() : {}; }).then(function (d) {
        lien('ordinateur', d.latest);
        lien('versions', d.releases);
        if (lien('ios', d.appStore)) document.getElementById('bloc-ios').hidden = false;
        if (lien('android', d.googlePlay)) document.getElementById('bloc-android').hidden = false;
        placer();
    }).catch(function () { /* adresses de la page */ });
})();
