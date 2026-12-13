<?php

declare(strict_types=1);

namespace VetNutri\Schema;

/**
 * Règles du schéma serveur des données de l'application (migration 0003).
 *
 * Les tables reprennent le schéma Room exporté (composeApp/schemas/…/43.json) :
 * mêmes noms de tables et de colonnes, pour que la synchronisation copie les
 * lignes telles quelles. Ces règles disent ce qui change côté serveur ; elles
 * servent au générateur (RoomSchemaConverter) et au module de synchronisation
 * (colonnes chiffrées, portée de chaque table). Explications : docs/schema-donnees.md.
 */
final class DataSchema
{
    /**
     * Version du schéma Room dont la migration 0003 est générée (la v43 ajoute
     * WEIGHT_FORECAST_LOGS et CONSULTATIONS.weightForecastJson à la v42).
     */
    public const ROOM_VERSION = 43;

    /** Migration générée (dans migrations/). */
    public const MIGRATION = '0003_donnees';

    /**
     * Tables du catalogue : workspace_id NULL = base partagée, sinon base
     * personnelle d'un espace. Ce sont les tables dont l'export initial
     * (vetnutri_export_init.json) contient des lignes.
     */
    public const CATALOG_TABLES = [
        'FOOD', 'NUTRIENT_VALUES', 'ENERGY_PER_SPECIES', 'ESPECES_ALIMENTS', 'INDICATIONS_ALIMENTS',
        'ALIMENT_BIBLIO_REFS', 'BIBLIO_REFS', 'EQUATIONS',
        'REFERENCE_EV', 'REFERENCE_EV_EQUATIONS', 'REFERENCE_EV_COEFFICIENTS', 'REFERENCE_EV_NUTRIENTS',
        'CUSTOM_NUTRIENTS', 'RECETTES', 'ALIMENTS_RECETTES',
        'HTML_SECTIONS', 'HTML_SECTION_LIBRARIES', 'CONSULTATION_KEYWORDS',
    ];

    /** Tables de données d'un espace : workspace_id toujours renseigné. */
    public const WORKSPACE_TABLES = [
        'ANIMALS', 'CONSULTATIONS', 'WEIGHT', 'RATIONS', 'ALIMENTS',
        'SUPPLEMENTAL_VARIABLES', 'RATION_SUPPLEMENTAL_VARIABLES',
        'EXAM_GRADING_RULES', 'EXAM_GRADES', 'MULTI_RATION_EXPLORATIONS', 'WEIGHT_FORECAST_LOGS',
    ];

    /**
     * Colonne de portée des tables du catalogue : identifiant de l'espace, ou
     * chaîne vide pour la base partagée. Toujours égale à COALESCE(workspace_id, '')
     * (tenue par le code). Elle entre dans les clés que workspace_id, nullable,
     * ne peut pas porter.
     */
    public const CATALOG_SCOPE_COLUMN = 'workspace_scope';

    /** Portée des tables de données d'un espace. */
    public const WORKSPACE_SCOPE_COLUMN = 'workspace_id';

    /**
     * Colonnes personnelles stockées chiffrées (FieldCipher) sous le nom
     * <colonne>_enc. Valeur : type SQL de la colonne chiffrée.
     */
    public const ENCRYPTED_COLUMNS = [
        'ANIMALS' => [
            'ownerName' => 'TEXT',
            'nom' => 'TEXT',
            'summary' => 'MEDIUMTEXT',
            'examStudentId' => 'TEXT',
            'examStudentNumber' => 'TEXT',
        ],
        'CONSULTATIONS' => [
            'observation' => 'MEDIUMTEXT',
            'cRendu' => 'MEDIUMTEXT',
            'prescriptionAnamnese' => 'MEDIUMTEXT',
            'prescriptionExamenClinique' => 'MEDIUMTEXT',
            'prescriptionFacteurNutritionnelClef' => 'MEDIUMTEXT',
            'prescriptionAdditionalText' => 'MEDIUMTEXT',
        ],
        'RATIONS' => [
            'description' => 'MEDIUMTEXT',
        ],
        'EXAM_GRADES' => [
            'studentId' => 'TEXT',
            'animalName' => 'TEXT',
        ],
    ];

    /** Suffixe des colonnes chiffrées. */
    public const ENCRYPTED_SUFFIX = '_enc';

    /**
     * Colonnes chiffrées qui font partie d'une clé : elles sont doublées d'un
     * index aveugle <colonne>_bidx (HMAC-SHA256 hexadécimal) qui les remplace
     * dans la clé primaire.
     */
    public const BLIND_INDEXED_COLUMNS = [
        'EXAM_GRADES' => ['studentId'],
    ];

    /** Suffixe des index aveugles. */
    public const BLIND_INDEX_SUFFIX = '_bidx';

    /**
     * Tables dont la clé primaire Room est naturelle ou faible (étiquette,
     * identifiant choisi par l'utilisateur ou horodatage) : elle entrerait en
     * collision entre espaces, on la préfixe par la portée.
     */
    public const SCOPED_PRIMARY_KEYS = [
        'CUSTOM_NUTRIENTS', 'HTML_SECTIONS', 'HTML_SECTION_LIBRARIES', 'EXAM_GRADING_RULES', 'EXAM_GRADES',
    ];

    /**
     * Clés primaires auto-incrémentées de Room remplacées par une clé
     * naturelle (deux appareils produiraient les mêmes numéros). L'ancienne
     * colonne est gardée, nullable et sans signification côté serveur.
     */
    public const NATURAL_PRIMARY_KEYS = [
        'ESPECES_ALIMENTS' => ['refAliment', 'espece'],
    ];

    /**
     * Fiches versionnées du catalogue : une modification publiée crée une
     * nouvelle fiche et l'ancienne pointe vers elle par remplacePar.
     */
    public const VERSIONED_TABLES = ['FOOD', 'REFERENCE_EV', 'EQUATIONS', 'BIBLIO_REFS', 'CUSTOM_NUTRIENTS'];

    /**
     * Clés étrangères Room en CASCADE qui ne sont PAS un lien d'appartenance :
     * la ligne enfant cite une fiche qui peut appartenir à une autre base
     * (une équation ou une référence bibliographique partagée citée par une
     * fiche personnelle). Elles restent de simples clés étrangères.
     */
    public const REFERENCE_FOREIGN_KEYS = [
        'REFERENCE_EV_EQUATIONS.equationId',
        'ALIMENT_BIBLIO_REFS.biblioRefUuid',
    ];

    /** Colonnes INTEGER de Room qui sont des Boolean Kotlin. */
    public const BOOLEAN_COLUMNS = [
        'ANIMALS' => ['dead', 'exam'],
        'RATIONS' => ['actual', 'recette', 'etapeEvolutive'],
        'EQUATIONS' => ['consistent', 'ratio'],
        'REFERENCE_EV' => ['maladie'],
        'HTML_SECTIONS' => ['isTemplate', 'isActive'],
    ];

    /** Colonnes INTEGER de Room qui sont des Long Kotlin (horodatages en ms). */
    public const BIGINT_COLUMNS = [
        'EXAM_GRADING_RULES' => ['updatedAtEpochMs'],
        'EXAM_GRADES' => ['updatedAtEpochMs'],
        'HTML_SECTIONS' => ['createdAt', 'updatedAt', 'lastUsed'],
        'HTML_SECTION_LIBRARIES' => ['createdAt', 'updatedAt'],
        'MULTI_RATION_EXPLORATIONS' => ['updatedAt'],
        'WEIGHT_FORECAST_LOGS' => ['createdAt'],
    ];

    /** Opposition du client à la réutilisation pour la recherche. */
    public const RESEARCH_OPT_OUT_COLUMN = 'research_opt_out';

    /** Colonnes de synchronisation ajoutées à chaque table, dans l'ordre. */
    public const SYNC_COLUMNS = [
        'workspace_id', 'created_by', 'updated_by', 'created_at', 'updated_at',
        'row_version', 'deleted', 'server_revision',
    ];

    /**
     * Préfixe des tables LOCALES de l'application (schéma Room v44 et suivants : SYNC_STATE,
     * SYNC_PENDING, SYNC_ROW_META, SYNC_CONFLICTS) : suivi de la synchronisation propre à chaque
     * appareil, jamais échangé. Le générateur et les tests du schéma les ignorent.
     */
    public const LOCAL_TABLE_PREFIX = 'SYNC_';

    public static function isLocalOnly(string $table): bool
    {
        return str_starts_with($table, self::LOCAL_TABLE_PREFIX);
    }

    /** @return list<string> */
    public static function tables(): array
    {
        return [...self::WORKSPACE_TABLES, ...self::CATALOG_TABLES];
    }

    public static function isCatalog(string $table): bool
    {
        return in_array($table, self::CATALOG_TABLES, true);
    }

    public static function isKnown(string $table): bool
    {
        return in_array($table, self::CATALOG_TABLES, true) || in_array($table, self::WORKSPACE_TABLES, true);
    }

    /** Colonne de portée (non nulle) de la table : workspace_id ou workspace_scope. */
    public static function scopeColumn(string $table): string
    {
        return self::isCatalog($table) ? self::CATALOG_SCOPE_COLUMN : self::WORKSPACE_SCOPE_COLUMN;
    }

    public static function isEncrypted(string $table, string $roomColumn): bool
    {
        return isset(self::ENCRYPTED_COLUMNS[$table][$roomColumn]);
    }

    public static function isBlindIndexed(string $table, string $roomColumn): bool
    {
        return in_array($roomColumn, self::BLIND_INDEXED_COLUMNS[$table] ?? [], true);
    }

    /**
     * Nom de la colonne serveur qui stocke une colonne Room (suffixe _enc si chiffrée).
     */
    public static function storedColumn(string $table, string $roomColumn): string
    {
        return self::isEncrypted($table, $roomColumn) ? $roomColumn . self::ENCRYPTED_SUFFIX : $roomColumn;
    }

    /**
     * Usage de l'index aveugle d'une colonne : HMAC de « usage \0 espace:valeur »
     * (BlindIndex::compute). L'espace entre dans la valeur : un même
     * identifiant d'étudiant donne des empreintes différentes d'un espace à l'autre.
     */
    public static function blindIndexInput(string $workspaceId, string $valeur): string
    {
        return $workspaceId . ':' . $valeur;
    }

    public static function blindIndexUsage(string $table, string $roomColumn): string
    {
        return $table . '.' . $roomColumn;
    }

    /**
     * Identifiant de ligne des données associées du chiffrement
     * (« table.colonne.idLigne ») : la clé primaire Room, ou pour EXAM_GRADES
     * l'examen, l'exercice et l'index aveugle de l'étudiant (JSON).
     *
     * @param array<string, mixed> $ligne ligne serveur
     */
    public static function cipherRowId(string $table, array $ligne): string
    {
        return match ($table) {
            'EXAM_GRADES' => json_encode(
                [(string) $ligne['examId'], (string) $ligne['exerciseId'], (string) $ligne['studentId_bidx']],
                JSON_UNESCAPED_UNICODE | JSON_UNESCAPED_SLASHES | JSON_THROW_ON_ERROR
            ),
            default => (string) $ligne['uuid'],
        };
    }
}
