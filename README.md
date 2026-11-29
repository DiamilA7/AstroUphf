# AstroUPHF

TP Programmation Orientée Objet Avancée — L3 Informatique
Binôme : **RIBEAUCOUP Raphaël** et **FALL Diamil**

Librairie Java de planification, de simulation et d'archivage de missions d'exploration spatiale (rovers et drones sur Mars, la Lune…).

## Prérequis

- JDK 17 ou supérieur
- Maven 3.9 ou supérieur

Aucune installation de base de données : H2 est embarquée et crée son fichier toute seule.

## Lancer les tests

```bash
mvn clean test
```

16 tests JUnit 5 (dont 6 cas d'un test paramétré) : tests simples, test paramétré (`@ParameterizedTest`), tests d'exception (`assertThrows`), `@BeforeEach` / `@AfterEach`, et un test de concurrence (plusieurs demandes de lancement simultanées ne dépassent jamais 3 missions en cours).

## Lancer la démonstration (`main`)

```bash
mvn compile exec:java
```

La classe principale est `fr.astrouphf.Main` (elle peut aussi être lancée depuis l'IDE). La démonstration :

1. crée Mars (6×6, avec atmosphère) et la Lune (5×5, sans atmosphère), des directeurs, opérateurs, cadets et 4 engins ;
2. planifie 5 missions et montre le refus d'une mission avec un drone sur la Lune ;
3. lance les missions : 3 tournent en parallèle, les suivantes attendent une place ;
4. affiche les listes demandées : missions planifiées et terminées, engins par état, opérateurs disponibles/occupés, zones explorées, échantillons par type, taux d'exploration, budgets, promotion d'un cadet ;
5. lit les rapports archivés en base.

Le hasard utilise une graine fixe : la démonstration donne le même résultat à chaque exécution.

Les rapports sont enregistrés dans une base H2 fichier `./data/astrouphf`. Supprimer le dossier `data/` remet la base à zéro.

## Organisation du code (`src/main/java/fr/astrouphf`)

| Package | Contenu |
|---|---|
| `personnes` | `Personne` (abstraite), `DirecteurMission`, `Operateur`, `Cadet`, `Genre`, `Competence` |
| `engins` | `Engin` (abstraite), `Rover`, `Drone`, interfaces `Deplacable`, `Preleveur`, `Cartographe`, `EtatEngin` |
| `monde` | `CorpsCeleste`, `Carte`, `Zone`, `Position`, `TypeTerrain`, `NiveauDanger` |
| `exploration` | `ResultatExploration`, `Echantillon`, `TypeEchantillon`, `TypeActionExploration` |
| `missions` | `Mission`, `RapportMission` (entité JPA), `EtatMission` |
| `gestion` | `AgenceSpatiale` : règles globales, planification, lancement, clôture, promotion |
| `simulation` | `SimulateurMission` (pool de threads), `ConfigurationSimulation` |
| `persistance` | `RapportMissionRepository` (JPA / H2) |

## Documents

- `Dossier_de_conception.pdf` : diagramme de classes, collections, design patterns, threads (2 pages).
- `CHOIX_DE_CONCEPTION.md` : nos écarts au sujet et le détail de nos choix.
- `GUIDE_CODE.md` : explication fichier par fichier.
- `docs/diagramme-vue-ensemble.svg` : diagramme de classes lisible (celui du dossier).
- `docs/diagramme-main.svg` : diagramme complet, avec attributs et méthodes.

![Diagramme de classes](docs/diagramme-vue-ensemble.svg)
