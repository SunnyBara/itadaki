# Itadaki

POC de journal alimentaire : analyse de photos avec Spring AI/Ollama, références nutritionnelles pour 100 g, portions déclarées et historique des repas. Java 21, Spring Boot 3.5.16, Spring AI 1.1.8, Spring Data JPA et H2.

## Prérequis

- Un JDK **Java 21** : vérifier avec `java -version`.
- [Ollama](https://ollama.com/download) pour l’analyse réelle ; modèle **`qwen3-vl:4b-instruct`**, environ 3,3 Go à télécharger.
- Internet pour la première construction, le téléchargement du modèle et la recherche facultative de recettes TheMealDB.
- **Python 3.10+** uniquement pour les tests réels et le jeu de photos.

Les commandes ci-dessous partent de la racine du dépôt, qui contient ce README. Maven est fourni par le wrapper : aucune installation séparée n’est nécessaire.

## Construire et lancer

Construire le JAR et exécuter les tests logiciels :

```sh
cd itadaki
./mvnw clean verify
cd ..
```

Sous Windows, utiliser `mvnw.cmd` à la place de `./mvnw`.

Démarrer Ollama avec son application ou `ollama serve`, puis installer le modèle :

```sh
ollama pull qwen3-vl:4b-instruct
```

Dans un autre terminal, lancer l’application :

```sh
cd itadaki
java -jar target/itadaki-1.0.0-SNAPSHOT.jar
```

- Application : [http://localhost:8080](http://localhost:8080).
- Swagger : [http://localhost:8080/swagger-ui.html](http://localhost:8080/swagger-ui.html).
- Configuration active : [http://localhost:8080/api/config](http://localhost:8080/api/config).
- Arrêt : `Ctrl+C` dans le terminal Java.

### Mode démo sans modèle

Depuis le dossier `itadaki/` :

```sh
java -jar target/itadaki-1.0.0-SNAPSHOT.jar --spring.profiles.active=demo
```

Arrêter l’autre instance avant de réutiliser le port 8080. L’identification est simulée et signalée ; ce mode ne teste pas la reconnaissance visuelle.

## Tests

### Tests logiciels

Depuis le dossier `itadaki/` :

```sh
./mvnw clean verify
```

Les tests utilisent des mocks ou des serveurs simulés selon les cas : aucun véritable modèle Ollama ni accès à TheMealDB n’est nécessaire. Ils ne valident pas la précision réelle de l’IA.

### Vérifier le jeu de photos sans appeler le modèle

Depuis la racine :

```sh
python3 jeu_de_test/benchmark_per100g.py --validate-only
```

### Tests avec Ollama réel

Le JAR doit être construit, Ollama démarré et Qwen3-VL installé. Les scripts actuels sont prévus pour macOS et utilisent une instance Spring Boot/H2 temporaire.

Depuis la racine :

```sh
# Photos, références, portions, correction et historique
python3 jeu_de_test/valider_rendu.py

# Recherche de recettes avec tools et API TheMealDB : Internet requis
python3 jeu_de_test/valider_api_recettes.py --output /tmp/itadaki-test-recettes

# Comparaison nutritionnelle des cinq photos de référence
python3 jeu_de_test/benchmark_per100g.py
```

Le dossier passé à `--output` doit être neuf ou vide. Les autres sorties sont horodatées dans `jeu_de_test/resultats/`. Les écarts, abstentions et échecs doivent être lus dans les résultats ; ces petits corpus ne prouvent pas la fiabilité générale du modèle. La recherche de recettes dépend aussi de la disponibilité de TheMealDB.

## Données et configuration

Configuration : `itadaki/src/main/resources/application.properties`. Variables principales : `PORT`, `OLLAMA_BASE_URL`, `OLLAMA_MODEL`, `DATABASE_URL`.

La base H2 persistante et les photos du journal sont dans `itadaki/data/`, ignoré par Git. La démo utilise une base séparée. Le catalogue Ciqual est embarqué et chargé au démarrage ; aucune clé d’API d’IA n’est nécessaire. Les calories consommées nécessitent une référence compatible et une portion déclarée par l’utilisateur.

## Sources et choix du modèle

- [Comparaison des modèles et limites](docs/COMPARAISON_MODELES.md).
- [Ciqual 2025 — attribution et transformations](sources/ATTRIBUTION_CIQUAL.md), Licence Ouverte Etalab 2.0.
- [Nutrition5k — attribution des données et photos de test](jeu_de_test/sources/ATTRIBUTION.md), CC BY 4.0.
