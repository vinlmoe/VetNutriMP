/*
 * Erreurs de démarrage : sans ce script, un navigateur qui ne peut pas lancer l'application
 * (WebAssembly refusé, fichier manquant, erreur au chargement) laisse une page blanche sans
 * explication. Pendant la première minute, toute erreur non interceptée est montrée dans un
 * bandeau en bas de page, avec son texte, pour pouvoir être signalée.
 * Fichier à part (CSP du site : script-src 'self'), chargé avant vetnutri.js.
 */
(function () {
    'use strict';
    var debut = Date.now();
    var DUREE = 60000;

    function montrer(texte) {
        if (Date.now() - debut > DUREE || !document.body) { return; }
        var bandeau = document.getElementById('erreur-demarrage');
        if (!bandeau) {
            bandeau = document.createElement('div');
            bandeau.id = 'erreur-demarrage';
            bandeau.setAttribute('role', 'alert');
            bandeau.style.cssText = 'position:fixed;left:0;right:0;bottom:0;z-index:2147483647;padding:12px 16px;' +
                'background:#fff4f2;color:#8c1d18;border-top:1px solid #b3261e;font:14px/1.4 sans-serif;' +
                'white-space:pre-wrap;max-height:40%;overflow:auto;';
            var titre = document.createElement('strong');
            titre.textContent = 'VetNutri n\'a pas pu démarrer correctement dans ce navigateur. ' +
                'Rechargez la page ; si le problème persiste, signalez le message ci-dessous.\n';
            bandeau.appendChild(titre);
            document.body.appendChild(bandeau);
        }
        if (texte.indexOf('DIAGNOSTIC') === 0) { bandeau.style.maxHeight = '90%'; }
        bandeau.appendChild(document.createTextNode(texte + '\n'));
    }

    function decrire(erreur) {
        if (!erreur) { return 'Erreur inconnue'; }
        if (typeof erreur === 'string') { return erreur; }
        var nom = erreur.name ? erreur.name + ' : ' : '';
        return nom + (erreur.message || String(erreur));
    }

    window.addEventListener('error', function (evt) {
        var cible = evt.target;
        if (cible && cible !== window && (cible.src || cible.href)) {
            // Une image absente (logo, icône) n'empêche pas l'application de démarrer.
            if (cible.tagName === 'IMG' || cible.tagName === 'LINK') { return; }
            montrer('Fichier illisible : ' + (cible.src || cible.href));
            return;
        }
        // Laisse aux autres écouteurs le temps d'écarter une erreur déjà montrée à l'utilisateur.
        setTimeout(function () {
            if (!evt.defaultPrevented) {
                montrer(decrire(evt.error || evt.message) + (evt.filename ? ' (' + evt.filename + ':' + evt.lineno + ')' : ''));
            }
        }, 0);
    }, true);

    window.addEventListener('unhandledrejection', function (evt) {
        setTimeout(function () {
            if (!evt.defaultPrevented) { montrer(decrire(evt.reason)); }
        }, 0);
    });

    // Diagnostic à la demande (adresse suivie de ?diagnostic) : messages de la console et état
    // de la page dix secondes après l'ouverture, pour un navigateur où rien ne s'affiche.
    if (location.search.indexOf('diagnostic') >= 0) {
        DUREE = 600000;
        ['error', 'warn'].forEach(function (niveau) {
            var origine = console[niveau];
            console[niveau] = function () {
                try {
                    montrer('console.' + niveau + ' : ' + Array.prototype.map.call(arguments, decrire).join(' '));
                } catch (e) { /* le diagnostic ne doit rien casser */ }
                return origine.apply(console, arguments);
            };
        });
        var contexte = function (type) {
            try { return document.createElement('canvas').getContext(type) ? 'oui' : 'non'; }
            catch (e) { return 'erreur (' + decrire(e) + ')'; }
        };
        var decrireNoeud = function (noeud, retrait, lignes) {
            if (!noeud || lignes.length > 40) { return; }
            var r = noeud.getBoundingClientRect ? noeud.getBoundingClientRect() : null;
            var ligne = retrait + (noeud.nodeName || '?').toLowerCase() + (noeud.id ? '#' + noeud.id : '');
            if (r) { ligne += ' ' + Math.round(r.width) + 'x' + Math.round(r.height) + ' @' + Math.round(r.left) + ',' + Math.round(r.top); }
            if (noeud.nodeName === 'CANVAS') { ligne += ' tampon ' + noeud.width + 'x' + noeud.height; }
            if (noeud.style && noeud.style.cssText) { ligne += ' style[' + noeud.style.cssText + ']'; }
            lignes.push(ligne);
            if (noeud.shadowRoot) {
                lignes.push(retrait + '  (shadow)');
                Array.prototype.forEach.call(noeud.shadowRoot.children, function (e) { decrireNoeud(e, retrait + '    ', lignes); });
            }
            Array.prototype.forEach.call(noeud.children || [], function (e) { decrireNoeud(e, retrait + '  ', lignes); });
        };
        setTimeout(function () {
            var lignes = [
                'DIAGNOSTIC',
                navigator.userAgent,
                'fenêtre ' + window.innerWidth + 'x' + window.innerHeight + ', densité ' + window.devicePixelRatio,
                'WebAssembly : ' + (typeof WebAssembly === 'object' ? 'oui' : 'non') +
                    ', webgl2 : ' + contexte('webgl2') + ', webgl : ' + contexte('webgl'),
                'message d\'attente : ' + (document.getElementById('attente') ? 'encore affiché' : 'retiré')
            ];
            decrireNoeud(document.body, '', lignes);
            montrer(lignes.join('\n'));
        }, 10000);
    }
})();
