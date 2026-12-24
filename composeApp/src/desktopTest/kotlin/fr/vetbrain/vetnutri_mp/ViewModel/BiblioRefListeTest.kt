package fr.vetbrain.vetnutri_mp.ViewModel

import fr.vetbrain.vetnutri_mp.Data.BiblioRef
import fr.vetbrain.vetnutri_mp.Repository.DatabaseBiblioRefRepository
import fr.vetbrain.vetnutri_mp.Sync.BaseDeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout

/** Liste des références bibliographiques : à jour après chaque écriture, sans quitter l'écran. */
class BiblioRefListeTest {

    private fun ref(id: String, auteur: String, annee: Int) =
            BiblioRef(uuid = id, firstAuthor = auteur, year = annee, completeRef = "$auteur $annee")

    @Test
    fun suppressionEtDuplicationVuesAussitot() = runBlocking {
        // Base laissée ouverte : le dépôt et le ViewModel lisent encore en arrière-plan
        val base = BaseDeTest()
        val depot = DatabaseBiblioRefRepository(base.db.biblioRefDao())
        depot.insertBiblioRef(ref("b", "Zeyner", 2002))
        depot.insertBiblioRef(ref("a", "Élan", 2019))
        depot.insertBiblioRef(ref("c", "Élan", 2006))
        // Première lecture : la base, jamais un cache encore vide
        assertEquals(3, depot.getAllBiblioRefs().first().size)

        val vm = BiblioRefViewModel(depot)
        val ecran = launch { vm.allBiblioRefs.collect {} }
        suspend fun attendre(vararg attendues: String) = withTimeout(10_000) {
            vm.allBiblioRefs.first { l -> l.map { "${it.firstAuthor} ${it.year}" } == attendues.toList() }
        }
        attendre("Élan 2006", "Élan 2019", "Zeyner 2002")
        vm.deleteBiblioRef(ref("c", "Élan", 2006))
        attendre("Élan 2019", "Zeyner 2002")
        vm.saveBiblioRefDuplicated(ref("b", "Zeyner", 2002))
        attendre("Élan 2019", "Zeyner 2002", "Zeyner (Copie) 2002")
        ecran.cancel()
    }
}
