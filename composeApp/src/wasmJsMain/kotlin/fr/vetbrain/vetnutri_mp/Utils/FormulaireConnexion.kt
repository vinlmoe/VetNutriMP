package fr.vetbrain.vetnutri_mp.Utils

import fr.vetbrain.vetnutri_mp.Components.EtatFormulaireConnexion
import fr.vetbrain.vetnutri_mp.Components.FormulaireConnexionNavigateur

// Formulaire `#connexion` de index.html : vrais champs, vus par le gestionnaire de mots de passe.

private fun formulairePresentJs(): Boolean = js("!!document.getElementById('connexion')")

/** Branche une fois l'envoi du formulaire et le bouton d'inscription. */
private fun brancherJs(onEnvoi: (String, String, String) -> Unit, onInscription: () -> Unit): Unit = js(
        """{
        const f = document.getElementById('connexion');
        f.addEventListener('submit', (e) => {
            e.preventDefault();
            if (f.dataset.occupe === '1') return;
            const email = document.getElementById('connexion-email').value;
            const mdp = document.getElementById('connexion-mdp').value;
            const code = document.getElementById('connexion-totp').value;
            if (!email || !mdp) return;
            onEnvoi(email, mdp, code);
        });
        document.getElementById('connexion-inscription').addEventListener('click', () => onInscription());
    }"""
)

private fun afficherJs(
        titre: String, intro: String, info: String, libelleEmail: String, libelleMotDePasse: String,
        introTotp: String, libelleTotp: String, totpDemande: Boolean, erreur: String, enCours: Boolean,
        libelleConnexion: String, libelleInscription: String,
        libelleConditions: String, adresseConditions: String, libelleConfidentialite: String, adresseConfidentialite: String,
        libelleGuide: String, adresseGuide: String, libelleTelecharger: String, adresseTelecharger: String,
        libelleOu: String, libelleGoogle: String, adresseGoogle: String, libelleApple: String, adresseApple: String
): Unit = js(
        """{
        const el = (id) => document.getElementById(id);
        const texte = (id, valeur) => { const e = el(id); e.textContent = valeur; e.hidden = !valeur; };
        const f = el('connexion');
        const dejaMontre = !f.hidden;
        texte('connexion-titre', titre);
        texte('connexion-intro', intro);
        texte('connexion-info', info);
        texte('connexion-erreur', erreur);
        el('connexion-email-libelle').textContent = libelleEmail;
        el('connexion-mdp-libelle').textContent = libelleMotDePasse;
        el('connexion-totp-libelle').textContent = libelleTotp;
        texte('connexion-totp-intro', totpDemande ? introTotp : '');
        el('connexion-totp-bloc').hidden = !totpDemande;
        // Code demandé : adresse et mot de passe restent ceux déjà saisis (lecture seule, pour
        // que le navigateur garde le formulaire entier en vue).
        el('connexion-email').readOnly = totpDemande;
        el('connexion-mdp').readOnly = totpDemande;
        el('connexion-envoyer').textContent = libelleConnexion;
        el('connexion-envoyer').disabled = enCours;
        el('connexion-inscription').textContent = libelleInscription;
        el('connexion-inscription').disabled = enCours;
        const lien = (id, libelle, adresse) => { const a = el(id); a.textContent = libelle; a.href = adresse; };
        lien('connexion-conditions', libelleConditions, adresseConditions);
        lien('connexion-confidentialite', libelleConfidentialite, adresseConfidentialite);
        lien('connexion-guide', libelleGuide, adresseGuide);
        lien('connexion-telecharger', libelleTelecharger, adresseTelecharger);
        // Continuer avec Google / Apple : la page part chez le fournisseur (même onglet).
        const externe = (id, libelle, adresse) => {
            const a = el(id);
            a.hidden = !adresse;
            a.textContent = libelle;
            if (adresse) { a.href = adresse; } else { a.removeAttribute('href'); }
            a.setAttribute('aria-disabled', enCours ? 'true' : 'false');
        };
        externe('connexion-google', libelleGoogle, adresseGoogle);
        externe('connexion-apple', libelleApple, adresseApple);
        texte('connexion-ou', (adresseGoogle || adresseApple) ? libelleOu : '');
        f.dataset.occupe = enCours ? '1' : '0';
        f.hidden = false;
        if (totpDemande && !enCours) { el('connexion-totp').focus(); }
        else if (!dejaMontre) { el('connexion-email').focus(); }
    }"""
)

private fun masquerJs(): Unit = js(
        """{
        const f = document.getElementById('connexion');
        if (!f) return;
        f.hidden = true;
        document.getElementById('connexion-mdp').value = '';
        document.getElementById('connexion-totp').value = '';
    }"""
)

/**
 * Connexion acceptée : là où le navigateur le permet (Chrome, Edge), l'identifiant lui est
 * proposé tout de suite ; ailleurs, il le déduit du formulaire envoyé puis retiré.
 */
private fun proposerIdentifiantJs(): Unit = js(
        """{
        const email = document.getElementById('connexion-email');
        const mdp = document.getElementById('connexion-mdp');
        if (!email || !mdp || !email.value || !mdp.value) return;
        try {
            if (window.PasswordCredential && navigator.credentials && navigator.credentials.store) {
                navigator.credentials.store(new PasswordCredential({ id: email.value, password: mdp.value })).catch(() => {});
            }
        } catch (e) { }
    }"""
)

/** Formulaire de connexion de la page, s'il y figure (absent de `?galerie`). */
fun formulaireConnexionDeLaPage(): FormulaireConnexionNavigateur? = if (formulairePresentJs()) FormulairePage() else null

private class FormulairePage : FormulaireConnexionNavigateur {
    private var onConnecter: (String, String, String) -> Unit = { _, _, _ -> }
    private var onInscription: () -> Unit = {}

    init {
        brancherJs({ email, motDePasse, code -> onConnecter(email, motDePasse, code) }, { onInscription() })
    }

    override fun afficher(etat: EtatFormulaireConnexion, onConnecter: (String, String, String) -> Unit, onInscription: () -> Unit) {
        this.onConnecter = onConnecter
        this.onInscription = onInscription
        afficherJs(
                etat.titre, etat.intro, etat.info.orEmpty(), etat.libelleEmail, etat.libelleMotDePasse,
                etat.introTotp, etat.libelleTotp, etat.totpDemande, etat.erreur.orEmpty(), etat.enCours,
                etat.libelleConnexion, etat.libelleInscription,
                etat.libelleConditions, etat.adresseConditions, etat.libelleConfidentialite, etat.adresseConfidentialite,
                etat.libelleGuide, etat.adresseGuide, etat.libelleTelecharger, etat.adresseTelecharger,
                etat.libelleOu, etat.libelleGoogle, etat.adresseGoogle, etat.libelleApple, etat.adresseApple
        )
    }

    override fun masquer() = masquerJs()

    override fun connexionReussie() = proposerIdentifiantJs()
}
