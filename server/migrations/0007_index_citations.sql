-- 0007 : index des citations de fiches versionnées (règle des versions, Citations::count).
-- Écrite à la main (0003 reste générée). Détail : docs/schema-donnees.md (§ 5 « Index »).

-- Valeurs nutritionnelles qui citent un nutriment personnalisé (étiquette, dans sa portée) :
-- la clé primaire commence par refAliment, aucun index ne commençait par nutrientLabel.
CREATE INDEX idx_NUTRIENT_VALUES_nutrientLabel ON NUTRIENT_VALUES (nutrientLabel, workspace_scope);

-- Consultations qui citent un référentiel (referenceGeneraleId, TEXT dans Room) : index sur
-- un préfixe (identifiants uuid de 36 caractères ; l'égalité relit la valeur complète).
-- referencesMaladiesJson (liste) reste lue par balayage, seulement si l'égalité ne suffit pas.
CREATE INDEX idx_CONSULTATIONS_referenceGeneraleId ON CONSULTATIONS (referenceGeneraleId(64));
