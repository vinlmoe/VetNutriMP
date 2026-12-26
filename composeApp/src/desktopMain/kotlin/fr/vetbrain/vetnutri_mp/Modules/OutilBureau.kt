package fr.vetbrain.vetnutri_mp.Modules

import androidx.compose.runtime.Composable
import fr.vetbrain.vetnutri_mp.Components.OutilDocuments

/** Outil des documents de l'application de bureau. [lancer] : travail qui survit à l'écran d'où il part. */
internal class OutilBureau(
    private val lien: LienDocuments, private val installation: InstallationModules, private val lancer: (suspend () -> Unit) -> Unit
) : OutilDocuments {
    @Composable
    override fun Reglages() = OngletDocuments(lien, installation)

    override fun montrerAnimal(animal: String, consultation: String?, ration: String?, enTableau: Boolean) =
        montrer(DemandeChoix(ModeChoix.LIBRE, animal, consultation, ration = ration, onglet = if (enTableau) OngletChoix.TABLEAU else OngletChoix.FIGURE))

    /** Remplace la fenêtre ouverte de cette façon ; celle qu'un document attend reste devant. */
    private fun montrer(demande: DemandeChoix) {
        if (lien.fenetre.value.let { it == null || it.mode == ModeChoix.LIBRE }) lancer { lien.choisir(demande) }
    }
}
