<?php

declare(strict_types=1);

namespace VetNutri\Catalog;

/**
 * Lecture en flux d'un gros document JSON (fichier de lignes du catalogue,
 * ~60 Mo) sans le charger en mémoire : le lecteur parcourt la structure
 * (objets, tableaux) et ne décode avec json_decode que les valeurs demandées,
 * une à une (une ligne de table à la fois).
 *
 * La mémoire reste bornée par la taille du tampon (quelques Mo) plus la plus
 * grande valeur décodée. Les positions (tell/seek) sont des positions
 * d'octets dans le fichier : l'importateur repère d'abord le début de chaque
 * table, puis les relit dans l'ordre des clés étrangères.
 *
 * Toute erreur de syntaxe lève CatalogImportException (message en français,
 * avec la position).
 */
final class JsonStreamReader
{
    private const TAILLE_LECTURE = 1 << 20;
    private const ESPACES = " \t\n\r";
    private const STRUCTURE = '{}[]"';

    /** @var resource */
    private $fichier;

    private string $tampon = '';

    /** Position dans le tampon. */
    private int $pos = 0;

    /** Position dans le fichier du premier octet du tampon. */
    private int $base = 0;

    private bool $finFichier = false;

    public function __construct(string $chemin)
    {
        $fichier = is_file($chemin) && is_readable($chemin) ? @fopen($chemin, 'rb') : false;
        if ($fichier === false) {
            throw new CatalogImportException('Fichier illisible : ' . $chemin);
        }
        $this->fichier = $fichier;
    }

    public function __destruct()
    {
        if (is_resource($this->fichier)) {
            fclose($this->fichier);
        }
    }

    /** Position (octets depuis le début du fichier) du prochain caractère lu. */
    public function tell(): int
    {
        return $this->base + $this->pos;
    }

    public function seek(int $position): void
    {
        if (fseek($this->fichier, $position) !== 0) {
            throw new CatalogImportException('Fichier illisible (déplacement impossible).');
        }
        $this->tampon = '';
        $this->pos = 0;
        $this->base = $position;
        $this->finFichier = false;
    }

    /** Prochain caractère significatif (sans le consommer), '' en fin de fichier. */
    public function peek(): string
    {
        $this->sauterEspaces();
        return $this->pos < strlen($this->tampon) ? $this->tampon[$this->pos] : '';
    }

    /** Consomme le caractère significatif attendu. */
    public function expect(string $caractere): void
    {
        $lu = $this->peek();
        if ($lu !== $caractere) {
            throw $this->erreur(sprintf('« %s » attendu, « %s » trouvé', $caractere, $lu === '' ? 'fin du fichier' : $lu));
        }
        $this->pos++;
    }

    /**
     * Après un élément d'objet ou de tableau : consomme la virgule et renvoie
     * vrai, ou renvoie faux devant le caractère fermant (consommé).
     */
    public function nextOrClose(string $fermant): bool
    {
        $lu = $this->peek();
        if ($lu === ',') {
            $this->pos++;
            return true;
        }
        if ($lu === $fermant) {
            $this->pos++;
            return false;
        }
        throw $this->erreur(sprintf('« , » ou « %s » attendu', $fermant));
    }

    /**
     * Ouvre un objet ou un tableau ; renvoie faux s'il est vide (fermant consommé).
     */
    public function open(string $ouvrant): bool
    {
        $this->expect($ouvrant);
        $fermant = $ouvrant === '{' ? '}' : ']';
        if ($this->peek() === $fermant) {
            $this->pos++;
            return false;
        }
        return true;
    }

    /** Lit une clé d'objet et le deux-points qui la suit. */
    public function readKey(): string
    {
        if ($this->peek() !== '"') {
            throw $this->erreur('nom de champ attendu');
        }
        $cle = $this->decoder($this->lireBrut(), 1);
        if (!is_string($cle)) {
            throw $this->erreur('nom de champ invalide');
        }
        $this->expect(':');
        return $cle;
    }

    /**
     * Lit et décode la valeur suivante (tableaux associatifs).
     *
     * @param int $profondeur profondeur maximale acceptée par json_decode
     */
    public function readValue(int $profondeur = 2): mixed
    {
        return $this->decoder($this->lireBrut(), $profondeur);
    }

    /** Saute la valeur suivante sans la décoder (structure seulement). */
    public function skipValue(): void
    {
        $this->lireBrut(false);
    }

    private function decoder(string $brut, int $profondeur): mixed
    {
        try {
            return json_decode($brut, true, $profondeur + 1, JSON_THROW_ON_ERROR);
        } catch (\JsonException) {
            throw $this->erreur('valeur JSON invalide');
        }
    }

    /**
     * Texte de la valeur suivante (objet, tableau, chaîne ou scalaire) ; le
     * curseur passe après elle.
     */
    private function lireBrut(bool $garder = true): string
    {
        $this->sauterEspaces();
        $this->compacter();
        $debut = $this->pos;
        if ($debut >= strlen($this->tampon)) {
            throw $this->erreur('valeur attendue');
        }
        $c = $this->tampon[$debut];
        if ($c === '{' || $c === '[') {
            $fin = $this->finComposite($debut);
        } elseif ($c === '"') {
            $fin = $this->finChaine($debut);
        } else {
            $fin = $this->finScalaire($debut);
        }
        $this->pos = $fin;
        return $garder ? substr($this->tampon, $debut, $fin - $debut) : '';
    }

    /** Position qui suit l'objet ou le tableau commençant en $i. */
    private function finComposite(int $i): int
    {
        $profondeur = 0;
        while (true) {
            if ($i >= strlen($this->tampon)) {
                if (!$this->remplir()) {
                    throw $this->erreur('fin du fichier inattendue');
                }
                continue;
            }
            $c = $this->tampon[$i];
            if ($c === '"') {
                $i = $this->finChaine($i);
            } else {
                if ($c === '{' || $c === '[') {
                    $profondeur++;
                } elseif ($c === '}' || $c === ']') {
                    $profondeur--;
                    if ($profondeur === 0) {
                        return $i + 1;
                    }
                }
                $i++;
            }
            $i += strcspn($this->tampon, self::STRUCTURE, $i);
        }
    }

    /** Position qui suit la chaîne commençant (guillemet ouvrant) en $i. */
    private function finChaine(int $i): int
    {
        $j = $i + 1;
        while (true) {
            $q = strpos($this->tampon, '"', $j);
            if ($q === false) {
                $j = max($j, strlen($this->tampon));
                if (!$this->remplir()) {
                    throw $this->erreur('chaîne non terminée');
                }
                continue;
            }
            // Guillemet échappé si précédé d'un nombre impair de barres obliques inverses.
            $barres = 0;
            for ($k = $q - 1; $k > $i && $this->tampon[$k] === '\\'; $k--) {
                $barres++;
            }
            if ($barres % 2 === 0) {
                return $q + 1;
            }
            $j = $q + 1;
        }
    }

    private function finScalaire(int $i): int
    {
        while (true) {
            $n = strcspn($this->tampon, ",}] \t\n\r", $i);
            if ($i + $n < strlen($this->tampon) || !$this->remplir()) {
                if ($n === 0) {
                    throw $this->erreur('valeur attendue');
                }
                return $i + $n;
            }
        }
    }

    private function sauterEspaces(): void
    {
        while (true) {
            $this->pos += strspn($this->tampon, self::ESPACES, $this->pos);
            if ($this->pos < strlen($this->tampon) || !$this->remplir()) {
                return;
            }
        }
    }

    /** Ajoute un bloc du fichier au tampon ; faux en fin de fichier. */
    private function remplir(): bool
    {
        if ($this->finFichier) {
            return false;
        }
        $bloc = fread($this->fichier, self::TAILLE_LECTURE);
        if ($bloc === false || $bloc === '') {
            $this->finFichier = true;
            return false;
        }
        $this->tampon .= $bloc;
        return true;
    }

    /** Libère la partie déjà lue du tampon (entre deux valeurs). */
    private function compacter(): void
    {
        if ($this->pos >= self::TAILLE_LECTURE) {
            $this->tampon = substr($this->tampon, $this->pos);
            $this->base += $this->pos;
            $this->pos = 0;
        }
    }

    private function erreur(string $detail): CatalogImportException
    {
        return new CatalogImportException(sprintf('JSON invalide à l\'octet %d : %s.', $this->tell(), $detail));
    }
}
