package fr.vetbrain.vetnutri_mp.Modules

import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.charset.Charset

/** Module d'un projet VBA ; [document] : celui du document lui-même (« ThisDocument » de Word). */
internal class ModuleVba(val nom: String, val source: String, val document: Boolean = false)

private val CP1252: Charset = Charset.forName("windows-1252")

/** Identifiant fixe : le même projet donne toujours le même fichier, ce qui permet de voir qu'un module installé est à jour. */
private const val IDENTIFIANT = "{5B6E1C1A-3E0B-4B0F-9C39-6D3B6A0F7E21}"

/**
 * Fichier `vbaProject.bin` d'un document Office, d'après [MS-OVBA] et [MS-CFB]. Le code n'y est pas compilé
 * (« _VBA_PROJECT » sans cache) : Office le compile à la première ouverture.
 */
internal fun projetVba(modules: List<ModuleVba>): ByteArray {
    val flux = buildMap {
        put("PROJECT", texteProjet(modules).toByteArray(CP1252))
        put("PROJECTwm", nomsDesModules(modules))
        put("VBA/_VBA_PROJECT", byteArrayOf(0xCC.toByte(), 0x61, 0xFF.toByte(), 0xFF.toByte(), 0, 0, 0))
        put("VBA/dir", compresserVba(repertoire(modules)))
        modules.forEach { put("VBA/${it.nom}", compresserVba(it.source.toByteArray(CP1252))) }
    }
    return fichierCompose(flux)
}

private fun texteProjet(modules: List<ModuleVba>): String = buildList {
    add("ID=\"$IDENTIFIANT\"")
    modules.forEach { add(if (it.document) "Document=${it.nom}/&H00000000" else "Module=${it.nom}") }
    add("Name=\"VetNutriMP\"")
    add("HelpContextID=\"0\"")
    add("VersionCompatible32=\"393222000\"")
    // Projet non protégé, sans mot de passe, visible
    add("CMG=\"${chiffrer(0x1D, byteArrayOf(0, 0, 0, 0))}\"")
    add("DPB=\"${chiffrer(0x3B, byteArrayOf(0))}\"")
    add("GC=\"${chiffrer(0x59, byteArrayOf(-1))}\"")
    add("")
    add("[Host Extender Info]")
    add("&H00000001={3832D640-CF90-11CF-8E43-00A0C911005A};VBE;&H00000000")
    add("")
    add("[Workspace]")
    modules.forEach { add("${it.nom}=0, 0, 0, 0, C") }
}.joinToString("\r\n", postfix = "\r\n")

/** [MS-OVBA] 2.4.3.2 : ces trois champs sont brouillés à partir de l'identifiant du projet. */
private fun chiffrer(graine: Int, donnees: ByteArray): String {
    val cle = IDENTIFIANT.sumOf { it.code } and 0xFF
    val sortie = mutableListOf(graine, graine xor 2, graine xor cle)
    var clair = cle
    var avant1 = graine xor cle
    var avant2 = graine xor 2
    val longueur = donnees.size
    val suite = List((graine and 6) / 2) { 7 } + List(4) { longueur ushr (8 * it) and 0xFF } + donnees.map { it.toInt() and 0xFF }
    suite.forEach { octet ->
        val chiffre = octet xor ((avant2 + clair) and 0xFF)
        sortie += chiffre
        avant2 = avant1
        avant1 = chiffre
        clair = octet
    }
    return sortie.joinToString("") { "%02X".format(it) }
}

private fun nomsDesModules(modules: List<ModuleVba>): ByteArray = Octets().apply {
    modules.forEach { octets(it.nom.toByteArray(CP1252)); octets(byteArrayOf(0)); octets(it.nom.toByteArray(Charsets.UTF_16LE)); u16(0) }
    u16(0)
}.tout()

/** Flux « dir » : réglages du projet, bibliothèques, liste des modules. [MS-OVBA] 2.3.4.2. */
private fun repertoire(modules: List<ModuleVba>): ByteArray = Octets().apply {
    fun texte(numero: Int, unicode: Int, valeur: String) {
        enregistrement(numero, valeur.toByteArray(CP1252)); enregistrement(unicode, valeur.toByteArray(Charsets.UTF_16LE))
    }
    entier(0x01, 1)
    entier(0x02, 0x409)
    entier(0x14, 0x409)
    enregistrement(0x03, deuxOctets(1252))
    enregistrement(0x04, "VetNutriMP".toByteArray(CP1252))
    texte(0x05, 0x40, "")
    enregistrement(0x06, ByteArray(0)); enregistrement(0x3D, ByteArray(0))
    entier(0x07, 0)
    entier(0x08, 0)
    u16(0x09); u32(4); u32(1); u16(0)
    texte(0x0C, 0x3C, "")
    listOf(
        "stdole" to "*\\G{00020430-0000-0000-C000-000000000046}#2.0#0#C:\\Windows\\System32\\stdole2.tlb#OLE Automation",
        "Office" to "*\\G{2DF8D04C-5BFA-101B-BDE5-00AA0044DE52}#2.0#0#C:\\Program Files\\Common Files\\Microsoft Shared\\OFFICE16\\MSO.DLL#Microsoft Office 16.0 Object Library"
    ).forEach { (nom, bibliotheque) ->
        texte(0x16, 0x3E, nom)
        enregistrement(0x0D, Octets().apply { u32(bibliotheque.length); octets(bibliotheque.toByteArray(CP1252)); u32(0); u16(0) }.tout())
    }
    enregistrement(0x0F, deuxOctets(modules.size))
    enregistrement(0x13, deuxOctets(0xFFFF))
    modules.forEach {
        texte(0x19, 0x47, it.nom)
        texte(0x1A, 0x32, it.nom)
        texte(0x1C, 0x48, "")
        entier(0x31, 0)
        entier(0x1E, 0)
        enregistrement(0x2C, deuxOctets(0xFFFF))
        enregistrement(if (it.document) 0x22 else 0x21, ByteArray(0))
        enregistrement(0x2B, ByteArray(0))
    }
    enregistrement(0x10, ByteArray(0))
}.tout()

private fun deuxOctets(x: Int) = byteArrayOf(x.toByte(), (x ushr 8).toByte())

private class Octets {
    private val sortie = ByteArrayOutputStream()
    fun octets(x: ByteArray) = sortie.write(x, 0, x.size)
    fun u16(x: Int) = octets(deuxOctets(x))
    fun u32(x: Int) = repeat(4) { sortie.write(x ushr (8 * it)) }
    fun enregistrement(numero: Int, contenu: ByteArray) { u16(numero); u32(contenu.size); octets(contenu) }
    fun entier(numero: Int, x: Int) { u16(numero); u32(4); u32(x) }
    fun tout(): ByteArray = sortie.toByteArray()
}

/** Compression des flux VBA, par blocs de 4096 octets. [MS-OVBA] 2.4.1. */
internal fun compresserVba(donnees: ByteArray): ByteArray {
    val sortie = Octets()
    sortie.octets(byteArrayOf(1))
    for (debut in donnees.indices step 4096) {
        val fin = minOf(debut + 4096, donnees.size)
        val bloc = ByteArrayOutputStream()
        var i = debut
        while (i < fin) {
            var drapeaux = 0
            val jetons = Octets()
            for (rang in 0 until 8) {
                if (i >= fin) break
                // Plus le bloc avance, plus un renvoi a besoin de bits pour sa distance, et moins il en reste pour sa longueur
                val bits = maxOf(4, 32 - Integer.numberOfLeadingZeros(maxOf(i - debut - 1, 0)))
                val longueurMax = minOf((0xFFFF ushr bits) + 3, fin - i)
                var longueur = 0
                var distance = 0
                for (j in i - 1 downTo debut) {
                    if (longueur == longueurMax) break
                    var l = 0
                    while (l < longueurMax && donnees[j + l] == donnees[i + l]) l++
                    if (l > longueur) { longueur = l; distance = i - j }
                }
                if (longueur >= 3) {
                    drapeaux = drapeaux or (1 shl rang)
                    jetons.u16(((distance - 1) shl (16 - bits)) or (longueur - 3))
                    i += longueur
                } else jetons.octets(byteArrayOf(donnees[i++]))
            }
            bloc.write(drapeaux)
            jetons.tout().let { bloc.write(it, 0, it.size) }
        }
        check(bloc.size() <= 4096) { "Bloc non compressible" }
        sortie.u16(0xB000 or (bloc.size() - 1))
        sortie.octets(bloc.toByteArray())
    }
    return sortie.tout()
}

private const val SECTEUR = 512
private const val PETIT_SECTEUR = 64
private const val PETIT_FLUX = 4096
private const val FIN = -2
private const val LIBRE = -1

private class Entree(val nom: String, val genre: Int, val contenu: ByteArray = ByteArray(0)) {
    var gauche = -1
    var droite = -1
    var enfant = -1
    var noir = true
    var debut = if (genre == 1) 0 else FIN
    var taille = contenu.size
}

/** « Compound File » (version 3) : un petit système de fichiers dans un fichier. Chemins à un dossier au plus. [MS-CFB]. */
private fun fichierCompose(flux: Map<String, ByteArray>): ByteArray {
    val entrees = mutableListOf(Entree("Root Entry", 5))
    val racine = mutableListOf<Int>()
    flux.keys.groupBy { it.substringBeforeLast('/', "") }.forEach { (dossier, chemins) ->
        val siens = chemins.map { chemin -> entrees += Entree(chemin.substringAfterLast('/'), 2, flux.getValue(chemin)); entrees.lastIndex }
        if (dossier.isEmpty()) racine += siens else {
            entrees += Entree(dossier, 1).also { it.enfant = arbre(entrees, siens) }
            racine += entrees.lastIndex
        }
    }
    entrees[0].enfant = arbre(entrees, racine)

    val secteurs = ByteArrayOutputStream()
    val chaine = mutableListOf<Int>()
    fun ecrire(contenu: ByteArray): Int {
        if (contenu.isEmpty()) return FIN
        val debut = chaine.size
        val n = (contenu.size + SECTEUR - 1) / SECTEUR
        repeat(n) { chaine += if (it == n - 1) FIN else debut + it + 1 }
        secteurs.write(contenu.copyOf(n * SECTEUR), 0, n * SECTEUR)
        return debut
    }

    val petits = ByteArrayOutputStream()
    val petiteChaine = mutableListOf<Int>()
    entrees.filter { it.genre == 2 && it.taille > 0 }.forEach { e ->
        if (e.taille >= PETIT_FLUX) e.debut = ecrire(e.contenu) else {
            e.debut = petiteChaine.size
            val n = (e.taille + PETIT_SECTEUR - 1) / PETIT_SECTEUR
            repeat(n) { petiteChaine += if (it == n - 1) FIN else e.debut + it + 1 }
            petits.write(e.contenu.copyOf(n * PETIT_SECTEUR), 0, n * PETIT_SECTEUR)
        }
    }
    entrees[0].debut = ecrire(petits.toByteArray())
    entrees[0].taille = petits.size()
    val parSecteur = SECTEUR / 4
    fun table(x: List<Int>): ByteArray {
        val rempli = x + List((parSecteur - x.size % parSecteur) % parSecteur) { LIBRE }
        return ByteBuffer.allocate(rempli.size * 4).order(ByteOrder.LITTLE_ENDIAN).apply { rempli.forEach { putInt(it) } }.array()
    }
    val petiteTable = ecrire(table(petiteChaine))
    val debutRepertoire = ecrire(repertoireCompose(entrees))
    // La table des secteurs se décrit elle-même
    var n = 1
    while (chaine.size + n > n * parSecteur) n++
    val debutTable = chaine.size
    repeat(n) { chaine += -3 }
    check(n <= 109) { "Projet trop grand" }
    val finale = table(chaine)
    secteurs.write(finale, 0, finale.size)

    val entete = ByteBuffer.allocate(SECTEUR).order(ByteOrder.LITTLE_ENDIAN).apply {
        put(byteArrayOf(0xD0.toByte(), 0xCF.toByte(), 0x11, 0xE0.toByte(), 0xA1.toByte(), 0xB1.toByte(), 0x1A, 0xE1.toByte()))
        position(24)
        putShort(0x3E); putShort(3); putShort(-2); putShort(9); putShort(6)
        position(44)
        putInt(n); putInt(debutRepertoire); putInt(0); putInt(PETIT_FLUX)
        putInt(petiteTable); putInt((petiteChaine.size + parSecteur - 1) / parSecteur)
        putInt(FIN); putInt(0)
        repeat(109) { putInt(if (it < n) debutTable + it else LIBRE) }
    }.array()
    return entete + secteurs.toByteArray()
}

/** Arbre rouge-noir équilibré des [indices], dans l'ordre du format : par longueur de nom, puis par nom en capitales. Rend sa racine. */
private fun arbre(entrees: List<Entree>, indices: List<Int>): Int {
    val tries = indices.sortedWith(compareBy({ entrees[it].nom.length }, { entrees[it].nom.uppercase() }))
    val profondeur = 32 - Integer.numberOfLeadingZeros(tries.size)
    fun placer(de: Int, a: Int, niveau: Int): Int {
        if (de >= a) return -1
        val milieu = (de + a) / 2
        entrees[tries[milieu]].apply {
            gauche = placer(de, milieu, niveau + 1)
            droite = placer(milieu + 1, a, niveau + 1)
            // Le dernier niveau, incomplet, est rouge : chaque chemin compte autant de noirs
            noir = niveau < profondeur || niveau == 1
        }
        return tries[milieu]
    }
    return placer(0, tries.size, 1)
}

private fun repertoireCompose(entrees: List<Entree>): ByteArray {
    val total = (entrees.size + 3) / 4 * 4
    return ByteBuffer.allocate(total * 128).order(ByteOrder.LITTLE_ENDIAN).apply {
        repeat(total) { i ->
            val e = entrees.getOrNull(i)
            position(i * 128)
            if (e != null) {
                put(e.nom.toByteArray(Charsets.UTF_16LE))
                position(i * 128 + 64)
                putShort((e.nom.length * 2 + 2).toShort())
                put(e.genre.toByte()); put(if (e.noir) 1 else 0)
                putInt(e.gauche); putInt(e.droite); putInt(e.enfant)
                position(i * 128 + 116)
                putInt(e.debut); putInt(e.taille); putInt(0)
            } else {
                position(i * 128 + 68)
                putInt(-1); putInt(-1); putInt(-1)
            }
        }
    }.array()
}
