/*
 * Pages ouvertes par les liens des courriels (MailTemplates::lien) :
 * /confirmer-adresse#jeton=…, /confirmer-changement#jeton=… et /nouveau-mot-de-passe#jeton=…
 * Le jeton est dans le fragment : il n'est jamais envoyé au serveur dans l'adresse.
 * Rien n'est fait au chargement (un antivirus de messagerie qui ouvre le lien ne
 * consomme pas le jeton) : la personne appuie sur le bouton.
 */
(function () {
    'use strict';

    var francais = (navigator.language || 'fr').toLowerCase().indexOf('fr') === 0;
    var textes = francais ? {
        lienIncomplet: 'Ce lien est incomplet. Ouvrez le lien du courriel en entier, ou refaites la demande.',
        envoi: 'Envoi…',
        reseau: 'Le serveur ne répond pas. Vérifiez votre connexion et réessayez.',
        erreur: 'L\'opération a échoué. Réessayez plus tard.',
        differents: 'Les deux mots de passe sont différents.',
        motDePasseChange: 'Mot de passe modifié. Vous pouvez vous connecter.',
        ouvrir: 'Ouvrir VetNutri'
    } : {
        lienIncomplet: 'This link is incomplete. Open the full link from the email, or make the request again.',
        envoi: 'Sending…',
        reseau: 'The server is not responding. Check your connection and try again.',
        erreur: 'The operation failed. Try again later.',
        differents: 'The two passwords are different.',
        motDePasseChange: 'Password changed. You can now sign in.',
        ouvrir: 'Open VetNutri',
        invalid_token: 'This link is invalid or has expired. Make the request again.',
        validation_error: 'The password must be at least 12 characters long.',
        too_many_requests: 'Too many attempts. Try again later.',
        email_taken: 'Another account already uses this address.',
        email_changed: 'Address changed. Sign in again with your new address.',
        active: 'Address confirmed: your account is active.',
        pending_validation: 'Address confirmed: your registration is awaiting validation by an administrator.'
    };

    document.documentElement.lang = francais ? 'fr' : 'en';
    document.querySelectorAll('[data-en]').forEach(function (element) {
        if (!francais) element.textContent = element.getAttribute('data-en');
    });

    var correspondance = /(?:^#|&)jeton=([^&]+)/.exec(location.hash);
    var jeton = correspondance ? decodeURIComponent(correspondance[1]) : '';
    // Le jeton ne reste ni dans la barre d'adresse ni dans l'historique.
    if (jeton && history.replaceState) history.replaceState(null, '', location.pathname);

    var etat = document.getElementById('etat');
    var formulaire = document.getElementById('formulaire');
    var bouton = document.getElementById('valider');
    var page = document.body.getAttribute('data-page');

    function montrer(message, classe) {
        etat.textContent = message;
        etat.className = classe || '';
    }

    function terminer(message) {
        formulaire.hidden = true;
        montrer(message, 'succes');
        var lien = document.createElement('a');
        lien.href = '/';
        lien.className = 'bouton';
        lien.textContent = textes.ouvrir;
        etat.parentNode.appendChild(lien);
    }

    if (!jeton) {
        formulaire.hidden = true;
        montrer(textes.lienIncomplet, 'erreur');
        return;
    }

    formulaire.addEventListener('submit', function (evenement) {
        evenement.preventDefault();
        var chemin, corps;
        if (page === 'mot-de-passe') {
            var nouveau = document.getElementById('nouveau').value;
            if (nouveau !== document.getElementById('confirmation').value) {
                montrer(textes.differents, 'erreur');
                return;
            }
            chemin = '/api/v1/auth/password/reset';
            corps = { token: jeton, newPassword: nouveau };
        } else if (page === 'changement') {
            chemin = '/api/v1/auth/confirm-email-change';
            corps = { token: jeton };
        } else {
            chemin = '/api/v1/auth/verify-email';
            corps = { token: jeton };
        }
        bouton.disabled = true;
        montrer(textes.envoi);
        fetch(chemin, {
            method: 'POST',
            headers: { 'Content-Type': 'application/json' },
            credentials: 'same-origin',
            body: JSON.stringify(corps)
        }).then(function (reponse) {
            return reponse.json().catch(function () { return {}; }).then(function (donnees) {
                if (reponse.ok) {
                    terminer(page === 'mot-de-passe'
                        ? textes.motDePasseChange
                        : (textes[donnees.status] || donnees.message || ''));
                    return;
                }
                bouton.disabled = false;
                montrer(textes[donnees.error] || (francais && donnees.message) || textes.erreur, 'erreur');
            });
        }).catch(function () {
            bouton.disabled = false;
            montrer(textes.reseau, 'erreur');
        });
    });
})();
