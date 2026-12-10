# Données nutritionnelles

Source : Anses, **Table de composition nutritionnelle des aliments Ciqual 2025**, Du Chaffaut, Oseredczuk et Gauvreau-Béziat (2025), Recherche Data Gouv, V1. [DOI : 10.57745/RDMHWY](https://doi.org/10.57745/RDMHWY).

Réutilisation sous [Licence Ouverte / Open Licence Etalab 2.0](https://www.etalab.gouv.fr/licence-ouverte-open-licence/). Données téléchargées le 7 décembre 2026 ; attribution, identifiants de fichiers, MD5 du dépôt et SHA-256 sont conservés dans `ciqual-2025-provenance.json`.

L’extrait fourni contient les 3 484 aliments et quatre constituants pour 100 g de partie comestible : énergie UE (328), protéines N × facteur de Jones (25000), glucides (31000), lipides (40000). Les groupes et intitulés français/anglais servent à la recherche.

Transformations : virgules décimales converties en nombres ; valeurs absentes et bornées telles que « < 0,5 » laissées à null ; « traces » approximées à 0 g avec une note visible pour chaque aliment concerné. Sur cet extrait, 3 149 fiches ont les quatre valeurs utilisables. Aucune valeur manquante n’est remplacée silencieusement par zéro.

L’importateur reproductible `../outils/import_ciqual.py` vérifie les empreintes des XML avant transformation. Le JSON compact est dans `../itadaki/src/main/resources/nutrition/ciqual-2025.json`. Il est importé dans H2 au démarrage ; aucune API Ciqual externe n’est nécessaire à chaque analyse.

Les valeurs sont des compositions moyennes. Elles ne garantissent pas la composition exacte d’une photo, d’une marque, d’une cuisson ou d’une recette personnelle. Les nutriments des ingrédients et le poids final de préparation déterminent le résultat d’une recette.

Les recettes publiques sont consultées à la demande : leur éditeur, URL, auteur disponible et date de consultation sont affichés. L’application ne republie pas leurs instructions de préparation ni leurs photos et ne reprend pas leurs agrégats nutritionnels. Les photos du jeu de test ont leur attribution CC BY 4.0 séparée dans `../jeu_de_test/sources/ATTRIBUTION.md`.
