package fr.vetbrain.vetnutri_mp.Data

import fr.vetbrain.vetnutri_mp.Data.PoidsChien.SelectionRationsPrevision
import fr.vetbrain.vetnutri_mp.Utils.genUUID
import kotlinx.datetime.LocalDate

/**
 * Copie indépendante d'une consultation : nouveaux identifiants pour la consultation, ses rations et
 * leurs lignes. Les liens entre rations (étapes d'un plan évolutif), les rations de l'ordonnance et
 * celles de la prévision du poids désignent les rations de la copie, jamais celles de l'original.
 */
fun ConsultationEv.dupliquer(dateCopie: LocalDate): ConsultationEv {
    val nouvelId = genUUID()
    val idsRations = rations.associate { it.uuid to genUUID() }
    fun List<String>.traduits() = mapNotNull { idsRations[it] }
    return copy(
            uuid = nouvelId,
            date = dateCopie,
            suppVarp = suppVarp.toMutableList(),
            referencesMaladies = referencesMaladies.toMutableList(),
            keywordIds = keywordIds.toMutableList(),
            prescriptionSelectedConseilIds = prescriptionSelectedConseilIds.toMutableList(),
            prescriptionLocalHtmlSections = prescriptionLocalHtmlSections.toMutableList(),
            parametresTroupeau = parametresTroupeau.toMutableList(),
            prescriptionSelectedRationIds = prescriptionSelectedRationIds.traduits().toMutableList(),
            selectionPrevisionPoids =
                    selectionPrevisionPoids?.let {
                        SelectionRationsPrevision(it.actuelles.traduits(), it.proposees.traduits(), it.debutSuivi)
                    },
            // Nouvelles lignes : la version lue sur le serveur est celle de l'original
            versionEnLigne = null,
            versionsLignesEnLigne = null,
            rations =
                    rations.map { ration ->
                        val nouvelleRation = idsRations.getValue(ration.uuid)
                        ration.copy(
                                uuid = nouvelleRation,
                                idConsult = nouvelId,
                                refRationParente = ration.refRationParente?.let { idsRations[it] },
                                suppVarp = ration.suppVarp.toMutableList(),
                                alimentMutableList =
                                        ration.alimentMutableList
                                                .map { it.copy(uuid = genUUID(), refRation = nouvelleRation) }
                                                .toMutableList()
                        )
                    }.toMutableList()
    )
}

/**
 * Consultation de suivi tirée de celle-ci : même référentiel, même poids idéal, mêmes coefficients et
 * rations ; ce qui se mesure ou s'observe le jour même (poids, notes d'état, eau, masse grasse,
 * observation, compte rendu, examen) est à ressaisir.
 */
fun ConsultationEv.consultationDeSuivi(dateSuivi: LocalDate): ConsultationEv =
        dupliquer(dateSuivi).copy(
                weight = null,
                BCS = null,
                MCS = null,
                water = null,
                bodyFat = null,
                observation = "",
                cRendu = "",
                prescriptionAnamnese = "",
                prescriptionExamenClinique = ""
        )
