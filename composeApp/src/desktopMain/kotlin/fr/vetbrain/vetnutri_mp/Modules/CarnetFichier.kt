package fr.vetbrain.vetnutri_mp.Modules

import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/** Texte gardé dans [fichier], à côté de la base. */
internal class CarnetFichier(private val fichier: File) : Carnet {
    override val nom: String get() = fichier.path

    @Synchronized
    override fun lire(): String? = if (fichier.isFile) fichier.readText() else null

    override fun date(): Long = fichier.lastModified()

    @Synchronized
    override fun ecrire(texte: String) {
        fichier.absoluteFile.parentFile.mkdirs()
        // À côté puis à sa place : une coupure ne laisse pas un fichier à moitié écrit
        val provisoire = File(fichier.path + ".nouveau")
        provisoire.writeText(texte)
        Files.move(provisoire.toPath(), fichier.toPath(), StandardCopyOption.REPLACE_EXISTING)
    }
}
