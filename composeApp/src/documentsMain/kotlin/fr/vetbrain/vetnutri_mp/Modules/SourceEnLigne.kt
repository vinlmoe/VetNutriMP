package fr.vetbrain.vetnutri_mp.Modules

import fr.vetbrain.vetnutri_mp.EnLigne.CodecsEnLigne
import fr.vetbrain.vetnutri_mp.EnLigne.ConteneurWeb

/** Espace ouvert dans la version web, lu pour les documents : tout est déjà dans la page, sauf les teneurs des aliments partagés. */
internal class SourceEnLigne(conteneur: ConteneurWeb) : SourceModules(
    DepotsDocuments(conteneur.animaux, conteneur.consultations, conteneur.aliments, conteneur.referentiels, conteneur.equations, conteneur.conseils)
) {
    private val base = conteneur.base

    override suspend fun etat(): String = base.magasin.version.value.toString()

    override suspend fun lireAnimaux(): List<AnimalResume> {
        val dates = base.toutes(CodecsEnLigne.CONSULTATIONS).groupBy({ it.idAnim }) { dateDe(it.date.orEmpty()) }
        return base.toutes(CodecsEnLigne.ANIMALS).map { a ->
            val siennes = dates[a.uuid].orEmpty()
            AnimalResume(
                a.uuid, a.nom.orEmpty(), a.id.orEmpty(), a.race.orEmpty(), a.ownerName.orEmpty(), a.herdTypesJson != null, siennes.size,
                siennes.filterNotNull().maxOrNull()
            )
        }
    }

    override suspend fun lireConsultations(animalId: String): List<ConsultationResume> =
        base.enfants(CodecsEnLigne.CONSULTATIONS, animalId).map { c ->
            ConsultationResume(c.uuid, dateDe(c.date.orEmpty()), c.objectConsult.orEmpty(), base.enfants(CodecsEnLigne.RATIONS, c.uuid).size)
        }

    override suspend fun lireRations(): List<RationResume> {
        val animaux = base.toutes(CodecsEnLigne.ANIMALS).filter { it.herdTypesJson == null }.associateBy { it.uuid }
        val consultations = base.toutes(CodecsEnLigne.CONSULTATIONS).filter { it.idAnim in animaux }.associateBy { it.uuid }
        val lignes = base.toutes(CodecsEnLigne.ALIMENTS).groupBy({ it.refRation }) { it.refAlimUnif }
        val utiles = lignes.values.flatMapTo(HashSet()) { it }
        val noms = base.toutes(CodecsEnLigne.FOOD).filter { it.uuid in utiles }.associate { it.uuid to it.nameDef }
        return base.toutes(CodecsEnLigne.RATIONS).mapNotNull { r ->
            val c = consultations[r.idConsult] ?: return@mapNotNull null
            RationResume(
                r.uuid, c.uuid, c.idAnim, animaux.getValue(c.idAnim).nom.orEmpty(), dateDe(c.date.orEmpty()), r.name.orEmpty(),
                lignes[r.uuid].orEmpty().mapNotNull { noms[it] }.joinToString(" ")
            )
        }
    }
}
