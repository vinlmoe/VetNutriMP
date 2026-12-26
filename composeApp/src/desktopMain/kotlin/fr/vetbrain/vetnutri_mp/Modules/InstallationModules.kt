package fr.vetbrain.vetnutri_mp.Modules

import fr.vetbrain.vetnutri_mp.Localization.translate
import fr.vetbrain.vetnutri_mp.Utils.AppLog
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit

internal enum class Poste { WINDOWS, MAC, AUTRE }

/**
 * Pose les compléments de Word et de PowerPoint là où ces logiciels les chargent d'eux-mêmes, dans le compte de
 * l'utilisateur : aucun droit d'administrateur. Rien n'est écrit dans le registre de Windows.
 */
internal class InstallationModules(
    val poste: Poste = posteActuel(),
    private val maison: File = File(System.getProperty("user.home")),
    private val reglages: File = System.getenv("APPDATA")?.let { File(it) } ?: File(maison, "AppData/Roaming"),
    private val demarrageChoisi: () -> File? = ::dossierDemarrageDuRegistre
) {
    /** Word et PowerPoint existent pour ce système. */
    val disponible: Boolean get() = poste != Poste.AUTRE

    /** Dossier où ce module se charge. */
    private fun dossier(module: ModuleOffice): File? = when (poste) {
        Poste.WINDOWS -> if (module == ModuleOffice.POWERPOINT) File(reglages, "Microsoft/AddIns") else demarrageChoisi()
            // « Démarrage » : d'anciennes versions françaises de Word
            ?: File(reglages, "Microsoft/Word/Démarrage").takeIf { it.isDirectory } ?: File(reglages, "Microsoft/Word/STARTUP")
        Poste.MAC -> File(maison, GROUPE_OFFICE + if (module == ModuleOffice.WORD) "Startup.localized/Word" else "Add-Ins.localized")
        Poste.AUTRE -> null
    }

    /** Script par lequel Office pour Mac atteint le dossier d'échange. */
    private fun script(module: ModuleOffice): File? = if (poste != Poste.MAC) null
    else File(maison, "Library/Application Scripts/com.microsoft.${if (module == ModuleOffice.WORD) "Word" else "Powerpoint"}/$SCRIPT")

    fun fichier(module: ModuleOffice): File? = dossier(module)?.let { File(it, module.fichier) }

    fun installe(module: ModuleOffice): Boolean = fichier(module)?.isFile == true

    /** Installe, ou met à jour. Office garde le fichier ouvert tant qu'il tourne sous Windows : l'erreur le dit. */
    fun installer(module: ModuleOffice): File {
        val fichier = fichier(module) ?: throw ErreurModule(translate("documents.installation.sansOffice"))
        try {
            script(module)?.let { ecrireSiDifferent(it, ressourceModule(SCRIPT).toByteArray()) }
            ecrireSiDifferent(fichier, module.complement())
        } catch (e: IOException) {
            AppLog.w("Modules", "${module.fichier} non écrit : ${e.message}")
            throw ErreurModule(translate("documents.installation.ouvert", module.nom))
        }
        return fichier
    }

    fun retirer(module: ModuleOffice) {
        val fichier = fichier(module) ?: return
        if (fichier.exists() && !fichier.delete()) throw ErreurModule(translate("documents.installation.ouvert", module.nom))
        script(module)?.delete()
    }

    /** Au démarrage et au changement de langue : les modules déjà installés suivent la version du logiciel. */
    fun mettreAJour() = ModuleOffice.entries.filter { installe(it) }.forEach {
        try {
            installer(it)
        } catch (e: ErreurModule) {
            // Office ouvert : au prochain démarrage du logiciel
            AppLog.d("Modules", e.message.orEmpty())
        }
    }

    companion object {
        const val SCRIPT = "VetNutri.applescript"
        const val STYLE = "vetnutri.sty"
        private const val GROUPE_OFFICE = "Library/Group Containers/UBF8T346G9.Office/User Content.localized/"

        fun posteActuel(): Poste {
            val nom = System.getProperty("os.name").lowercase()
            return if (nom.startsWith("windows")) Poste.WINDOWS else if (nom.startsWith("mac")) Poste.MAC else Poste.AUTRE
        }

        private fun ecrireSiDifferent(fichier: File, contenu: ByteArray) {
            if (fichier.isFile && fichier.readBytes().contentEquals(contenu)) return
            fichier.parentFile.mkdirs()
            fichier.writeBytes(contenu)
        }

        /** Les mêmes fichiers, pour les poser soi-même sur un autre poste ou les confier au service informatique. */
        fun enregistrerDans(dossier: File): List<File> {
            val fichiers = ModuleOffice.entries.map { it.fichier to it.complement() } + listOf(
                STYLE to ressourceModule(STYLE).toByteArray(), SCRIPT to ressourceModule(SCRIPT).toByteArray(),
                "LISEZMOI.txt" to translate("documents.installation.lisezmoi").replace("\n", "\r\n").toByteArray()
            )
            dossier.mkdirs()
            return fichiers.map { (nom, contenu) -> File(dossier, nom).also { it.writeBytes(contenu) } }
        }

        /** Dossier de démarrage choisi dans les options de Word (Emplacement des fichiers) ; null s'il est resté par défaut. */
        private fun dossierDemarrageDuRegistre(): File? = try {
            val p = ProcessBuilder("reg", "query", "HKCU\\Software\\Microsoft\\Office\\16.0\\Word\\Options", "/v", "STARTUP-PATH").redirectErrorStream(true).start()
            val texte = p.inputStream.use { it.readBytes().toString(Charsets.ISO_8859_1) }
            if (!p.waitFor(5, TimeUnit.SECONDS)) null
            else Regex("""STARTUP-PATH\s+REG_\w+\s+(.+)""").find(texte)?.groupValues?.get(1)?.trim()
                ?.let { chemin -> Regex("%([^%]+)%").replace(chemin) { System.getenv(it.groupValues[1]) ?: it.value } }
                ?.let { File(it) }?.takeIf { it.isDirectory }
        } catch (e: IOException) {
            AppLog.d("Modules", "Registre : ${e.message}")
            null
        }
    }
}
