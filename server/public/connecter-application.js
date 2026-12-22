/* Page /connecter-application : voir connecter-application.html et ExternalLoginController::appLink. */
(function () {
    'use strict';

    var langue = (navigator.language || 'fr').toLowerCase().slice(0, 2);
    var t = {
        fr: { incomplet: 'Ce lien est incomplet : recommencez depuis l\'application (« Se connecter avec le navigateur »).', envoi: 'Envoi…', reseau: 'Le serveur ne répond pas. Vérifiez votre connexion et réessayez.', erreur: 'L\'opération a échoué. Réessayez plus tard.', fait: 'C\'est fait : revenez dans l\'application, elle est connectée. Vous pouvez fermer cette page.' },
        en: { incomplet: 'This link is incomplete: start again from the application (“Sign in with the browser”).', envoi: 'Sending…', reseau: 'The server is not responding. Check your connection and try again.', erreur: 'The operation failed. Try again later.', fait: 'Done: go back to the application, it is connected. You can close this page.',
            invalid_credentials: 'Wrong email address or password.', totp_required: 'Enter the code from your authentication app, or a recovery code.', invalid_totp: 'Wrong two-factor code.', invalid_code: 'This is not the code shown by the application. Check it and try again.', external_login_expired: 'This connection has expired: start again from the application.', too_many_requests: 'Too many attempts. Try again later.' },
        zh: { incomplet: '链接不完整：请从应用程序重新开始（“通过浏览器登录”）。', envoi: '正在发送…', reseau: '服务器没有响应。请检查网络后重试。', erreur: '操作失败，请稍后再试。', fait: '完成：请返回应用程序，已连接。您可以关闭此页面。',
            invalid_credentials: '电子邮箱或密码错误。', totp_required: '请输入身份验证应用中的代码或恢复代码。', invalid_totp: '双重身份验证码错误。', invalid_code: '该代码与应用程序显示的不一致，请核对后重试。', external_login_expired: '连接已过期：请从应用程序重新开始。', too_many_requests: '尝试次数过多，请稍后再试。' }
    };
    if (langue !== 'zh' && langue !== 'fr') langue = 'en';
    var textes = t[langue];
    document.documentElement.lang = langue;
    if (langue !== 'fr') {
        document.querySelectorAll('[data-en]').forEach(function (e) { e.textContent = e.getAttribute('data-' + langue); });
    }

    function el(id) { return document.getElementById(id); }
    var etat = el('etat');
    function montrer(message, classe) { etat.textContent = message || ''; etat.className = classe || ''; }

    var trouve = /(?:^#|&)h=([0-9a-f]{64})(?:&|$)/.exec(location.hash);
    var empreinte = trouve ? trouve[1] : '';
    // Gardée le temps de l'onglet : recharger la page ne perd pas la connexion en cours.
    try {
        if (empreinte) sessionStorage.setItem('vn-app', empreinte); else empreinte = sessionStorage.getItem('vn-app') || '';
    } catch (e) { /* stockage refusé par le navigateur */ }
    if (location.hash && history.replaceState) history.replaceState(null, '', location.pathname);
    if (!empreinte) { montrer(textes.incomplet, 'erreur'); return; }

    var csrf = '';
    function appel(methode, chemin, corps) {
        var entetes = {};
        if (corps) entetes['Content-Type'] = 'application/json';
        if (csrf) entetes['X-CSRF-Token'] = csrf;
        return fetch('/api/v1' + chemin, { method: methode, headers: entetes, credentials: 'same-origin', body: corps ? JSON.stringify(corps) : undefined })
            .then(function (r) {
                return r.json().catch(function () { return {}; }).then(function (d) { return { ok: r.ok, statut: r.status, d: d }; });
            });
    }
    function echec(r) { montrer(textes[r.d.error] || (langue === 'fr' && r.d.message) || textes.erreur, 'erreur'); }

    function etapeCompte() {
        csrf = '';
        el('lier').hidden = true;
        el('connexion').hidden = false;
        el('email').focus();
    }
    function etapeCode(profil) {
        csrf = profil.csrfToken || '';
        el('compte').textContent = (profil.user && profil.user.email) || '';
        el('mdp').value = '';
        el('totp').value = '';
        el('connexion').hidden = true;
        el('lier').hidden = false;
        montrer('');
        el('code').focus();
    }

    // Envoi d'un formulaire : bouton bloqué pendant l'appel, panne de réseau dite.
    function soumettre(formulaire, bouton, faire) {
        el(formulaire).addEventListener('submit', function (evenement) {
            evenement.preventDefault();
            el(bouton).disabled = true;
            montrer(textes.envoi);
            faire().catch(function () { montrer(textes.reseau, 'erreur'); }).then(function () { el(bouton).disabled = false; });
        });
    }

    soumettre('connexion', 'entrer', function () {
        var corps = { email: el('email').value.trim(), password: el('mdp').value };
        var code = el('totp').value.replace(/\s/g, '');
        if (code) corps.totp = code;
        return appel('POST', '/auth/login', corps).then(function (r) {
            if (r.ok) { etapeCode(r.d); return; }
            echec(r);
            if (r.d.error === 'totp_required' || r.d.error === 'invalid_totp') {
                el('totp-bloc').hidden = false;
                el('totp').focus();
            }
        });
    });

    soumettre('lier', 'valider', function () {
        return appel('POST', '/auth/app-link', { handoff: empreinte, code: el('code').value }).then(function (r) {
            if (r.statut === 401) { etapeCompte(); echec(r); return; }
            if (!r.ok) { echec(r); el('code').select(); return; }
            try { sessionStorage.removeItem('vn-app'); } catch (e) { /* stockage refusé */ }
            el('lier').hidden = true;
            montrer(textes.fait, 'succes');
        });
    });

    el('autre').addEventListener('click', function () {
        el('autre').disabled = true;
        appel('POST', '/auth/logout', {}).then(function (r) {
            if (r.ok || r.statut === 401) { montrer(''); etapeCompte(); } else echec(r);
        }).catch(function () { montrer(textes.reseau, 'erreur'); }).then(function () { el('autre').disabled = false; });
    });

    appel('GET', '/auth/me').then(function (r) {
        if (r.ok) etapeCode(r.d); else etapeCompte();
    }).catch(function () { etapeCompte(); montrer(textes.reseau, 'erreur'); });
})();
