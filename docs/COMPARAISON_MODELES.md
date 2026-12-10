# Sélection du modèle multimodal — 8 décembre 2026

**Modèle retenu : `qwen3-vl:4b-instruct`, désormais configuré par défaut.** Il correspond au meilleur score selon la règle annoncée, réussit le comptage structuré du burger et utilise moins de mémoire que la 8B, pour un rappel global égal. La pile Spring Boot / Spring AI / Ollama / Spring Data JPA / H2 / Swagger est conservée.

[Rapport visuel avec toutes les réponses](../jeu_de_test/resultats/2026-12-08_comparaison_finale/rapport.html) · [Données et traces](../jeu_de_test/resultats/2026-12-08_comparaison_finale/resultats.json) · [Décision détaillée](../jeu_de_test/resultats/2026-12-08_comparaison_finale/selection.json).

## Résultats observés

Trois modèles, onze photos distinctes, deux passages par photo : **66 analyses réussies, aucune erreur technique dans la série finale**. Les colonnes de rappel portent sur les dix photos publiques ; le burger privé est un diagnostic séparé. Les deux passages ne sont pas indépendants.

| Modèle | Groupes principaux retrouvés | Images avec tous les groupes | Rappel sur les 5 nouvelles photos | Burger structuré exact | Vision médiane | Mémoire déclarée Ollama | Erreurs |
| --- | ---: | ---: | ---: | ---: | ---: | ---: | ---: |
| `gemma3:4b` | 28/40 (70 %) | 10/20 | 55.6 % | 0/2 | 13.8 s | 2.34 Go | 0/22 |
| `qwen3-vl:4b-instruct` | 30/40 (75 %) | 12/20 | 77.8 % | 2/2 | 15.5 s | 4.34 Go | 0/22 |
| `qwen3-vl:8b-instruct` | 30/40 (75 %) | 10/20 | 77.8 % | 0/2 | 27.9 s | 6.27 Go | 0/22 |

Le rappel mesure des mentions lexicales de groupes prédéfinis ; ce n’est pas un taux de fiabilité générale. Une préparation comme « omelette » peut ne pas être créditée comme mention explicite de l’œuf. Les sources et poids réels servent uniquement à l’évaluation nutritionnelle, jamais au prompt.

La 4B retrouve le tofu sur la photo où Gemma propose du poulet et reconnaît le quinoa que la 8B décrit comme couscous. Elle manque encore le brocoli / les blancs d’œufs du bol, décrit parfois des pois chiches comme fèves ou des fraises comme cerises. Ces erreurs restent visibles dans les réponses brutes et dans le rapport.

Sur le burger, Gemma produit trois steaks. La 8B mentionne deux steaks dans les détails d’une unique entrée « Pain burger », sans fournir une entrée de steak comptée. La 4B renvoie séparément un pain, deux steaks et le fromage ; le backend peut conserver ces unités et adapter la recette. Ce burger était déjà connu et le prompt contient un exemple de deux steaks : ce contrôle ne démontre pas une généralisation du comptage.

Les médianes excluent le chargement textuel initial mais incluent le traitement des images. Le premier traitement de la grande photo du burger a pris environ 62 s en 4B et 100 s en 8B ; les passages suivants étaient plus rapides. Le temps global inclut aussi les recherches de recettes et leurs caches. La charge du Mac et la taille des photos influencent ces délais.

## Contrat corrigé avant la comparaison finale

La première série utilisait un JSON Schema généré qui imposait un entier pour `count`, malgré une instruction demandant `null` pour un nombre inconnu. Cela forçait des comptages. Les descriptions non bornées faisaient aussi boucler Qwen jusqu’au plafond de tokens.

Le schéma commun est maintenant explicite et stable entre JVM : `integer | null` pour le compte, tailles de champs bornées, une entrée par type d’aliment et noms culinaires. Le schéma est aussi donné dans le prompt, conformément aux [conseils officiels Ollama sur les sorties structurées](https://docs.ollama.com/capabilities/structured-outputs). Swagger indique lui aussi que le nombre d’unités peut être null.

Les trois modèles ont été relancés avec le même JAR de comparaison, le même prompt et le même schéma. L’empreinte du contrat est vérifiée à chaque appel. Les séries préliminaires (défaut du proxy HTTP, puis ancien contrat JSON) sont archivées et exclues de ce classement. Les résultats avant/après correction ne sont pas mélangés.

## Protocole et reproductibilité

- Mac14,9, 16 Go de mémoire, Java 21, Spring Boot 3.5.16, Spring AI 1.1.8 et Ollama 0.40.21.
- Versions instruct Q4_K_M des deux Qwen ; modèles, tailles et digests exacts consignés dans `resultats.json`.
- Photos seules, nom de fichier neutre, aucun titre ni ingrédient attendu transmis. Le proxy observateur vérifie les empreintes des images et retire leur base64 des traces enregistrées.
- Température 0, seed 42, contexte 8 192, maximum 1 800 tokens. Même contrat de vision vérifié par empreinte.
- Une instance Spring Boot et une base H2 en mémoire par modèle, `-Xmx512m` pour le serveur de test. Chaque appel passe par le vrai POST de création de repas et par Spring AI ; Python orchestre et mesure uniquement.
- Cinq photos du jeu déjà utilisé en développement, cinq nouvelles photos Nutrition5k et un burger privé local. Les nouvelles images deviennent un corpus de sélection ; aucune validation indépendante générale n’est revendiquée.
- Score de sélection : 70 % rappel lexical, 20 % cas sans assertion de viande/poisson/œuf/tofu non étayée par les annotations, 10 % contrôles prédéfinis des comptages. Éligibilité ≥ 95 % de succès techniques, intégrité des chiffres et aucune portion inventée. La médiane de vision départage les égalités ; les réponses sont relues avant configuration.

Les annotations, URL, lignes CSV et empreintes des images sont dans le manifeste archivé. Le script réellement utilisé est conservé dans `comparer_modeles_archive.py`, et le JAR exact de comparaison dans `.runtime/backups/selection-modeles-20261208/itadaki-contrat-corrige-gemma.jar`. Le JAR de livraison diffère ensuite par le modèle par défaut, le seed par défaut et la documentation Swagger du champ nullable ; le contrat de vision reste le même.

Le manifeste réutilisable pointe désormais vers la copie privée stable `.runtime/model-benchmark/burger.jpg`, hors Git. L’archive du protocole conserve le chemin utilisé lors de l’essai et la même empreinte de photo. Les photos publiques Nutrition5k restent sous CC BY 4.0, avec attribution et sources dans le corpus.

## Limites nutritionnelles

Les chiffres fournis restent fidèles aux fiches consultées et aucune masse consommée n’est devinée. Avec la 4B, 12/20 analyses publiques ont une réponse chiffrée, mais seulement 2/20 respectent simultanément les seuils de l’énergie et des trois macros : une photo réussie, répétée deux fois, sur dix photos publiques distinctes. Les autres cas nécessitent de préciser les ingrédients, la recette, la cuisson ou les quantités. Une amélioration d’identification ne valide pas automatiquement le choix de référence ni la densité nutritionnelle.

La photo ne permet pas de confirmer tous les ingrédients cachés ni de compter les unités entières à partir de morceaux. Les références et adaptations restent à valider avant sauvegarde d’une recette personnelle.

## Livraison

Le modèle par défaut est aligné dans l’application, le lanceur et le benchmark pour 100 g. `OLLAMA_MODEL` permet toujours une sélection explicite. Le lanceur signale une instance qui utilise un autre modèle et exécute une copie du JAR identifiée par son SHA-256, afin qu’une compilation ne modifie pas le fichier utilisé par un serveur déjà actif.

**30 tests logiciels passent**, dont le nouveau contrôle du schéma nullable et de ses bornes, ainsi que l’assertion Swagger. Les bases arrêtées ont été sauvegardées dans `.runtime/backups/selection-modeles-20261208/h2-avant-redemarrage/`. Le journal HTTP avant/après redémarrage est identique. Les essais ont utilisé des bases éphémères et n’ont créé aucun repas dans le journal personnel.

Après configuration, un essai supplémentaire en base H2 éphémère, sans forcer le nom du modèle ni donner d’indices sur le plat, confirme le modèle 4B par défaut, deux steaks et un pain structurés, une adaptation Marmiton de 100 à 200 g de viande de référence, aucune portion inventée et aucune recette automatiquement enregistrée. L’API Swagger réelle documente le compte nullable. Le lanceur relancé reconnaît l’instance 4B existante sans créer de second serveur.

Vérification finale dans le navigateur : rapport complet lisible, application rechargée, journal et cinq versions du burger conservés. Les serveurs temporaires de test et de rapport ont été arrêtés ; seule l’application réelle reste disponible sur le port 8080.
