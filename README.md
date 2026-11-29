# AstroUPHF

TP Programmation Orientée Objet Avancée — L3 Informatique
Binôme : **RIBEAUCOUP Raphaël** et **FALL Diamil**

Librairie Java de planification, de simulation et d'archivage de missions d'exploration spatiale (rovers et drones sur Mars, la Lune…).

## Avant de commencer : se placer dans le bon dossier

Toutes les commandes se lancent **depuis le dossier qui contient `pom.xml`** (la racine du projet, avec `README.md` et `src/`).

Prérequis : **Java 17 ou plus**. Maven 3.9 ou plus pour la ligne de commande (facultatif avec VS Code). Aucune base de données à installer : H2 est embarquée et crée son fichier toute seule.

## Méthode 1 : avec VS Code (la plus simple)

1. **File > Open Folder…** et choisir le dossier du projet (celui qui contient `pom.xml`).
2. Attendre que **« Java: Ready »** s'affiche en bas à gauche.
3. **Démonstration** : ouvrir `src/main/java/fr/astrouphf/Main.java` et cliquer sur **Run** au-dessus de `public static void main`.
4. **Tests** : cliquer sur l'icône **fiole** (Testing) dans la barre de gauche, puis sur ▶ en haut. Les tests s'affichent comme une liste de contrôle en français.

## Méthode 2 : dans un terminal

1. Ouvrir le dossier du projet dans l'Explorateur Windows, cliquer dans la barre d'adresse, taper `cmd` puis **Entrée** : un terminal s'ouvre directement au bon endroit.
2. Vérifier les outils : `java -version` puis `mvn -version`.
3. Lancer les tests :
   ```
   mvn clean test
   ```
4. Lancer la démonstration :
   ```
   mvn compile exec:java
   ```

La première fois, Maven télécharge les bibliothèques (un peu long, c'est normal). Les lignes `WARN: HHH...` viennent de Hibernate : ce ne sont pas des erreurs.

## Ce que montre la démonstration

1. création de Mars (6×6, avec atmosphère), de la Lune (5×5, sans atmosphère), de directeurs, opérateurs, cadets et 4 engins ;
2. planification de 5 missions et refus d'une mission avec un drone sur la Lune ;
3. lancement : 3 missions tournent en parallèle, les suivantes attendent une place ;
4. listes demandées : missions planifiées et terminées, engins par état, opérateurs disponibles/occupés, zones explorées, échantillons par type, taux d'exploration, budgets, promotion d'un cadet ;
5. lecture des rapports archivés en base.

Le hasard utilise une graine fixe : la démonstration donne le même résultat à chaque exécution. Les rapports sont enregistrés dans `./data/astrouphf` ; supprimer le dossier `data/` remet la base à zéro.

## Ce que vérifient les tests (99 tests JUnit 5)

`ScenariosCompletsTest` raconte des missions de A à Z, rangées par thème :

| Thème | Exemples de cas vérifiés |
|---|---|
| Personnes et carrières | compétences 1 à 3, cadet sans tuteur, identifiant en double, budget du directeur (missions réussies seulement), cadet promu opérateur après 3 réussites, changement de tuteur |
| Engins et pannes | **drone en panne de A à Z** : la mission suivante est refusée, puis repart après remise en service |
| Règles de démarrage | drone sur la Lune, opérateur incompétent, opérateur ou engin déjà engagé, zone trop dangereuse, mission incomplète, directeur sur plusieurs missions |
| Lancement | la mission la plus proche part d'abord, état consultable pendant la simulation, délai maximal d'attente, durée = zones × temps ÷ engins |
| Exploration | prélèvement (rover), cartographie (drone), mission ratée, réexploration avec ou sans confirmation, même graine = même résultat |
| Listes | missions par budget, zones triées, échantillons par type, taux d'exploration |
| Persistance | rapport archivé en base H2 et retrouvé par corps céleste |
| **8. Cas limites** | tous les cas d'erreur et tous les accesseurs, même les plus simples : champ vide, identifiant négatif, carte non rectangulaire, masse nulle, probabilité hors de [0, 1], mission annulée en plein vol, simulateur fermé, enregistrement en double dans la base… |

Avec ces tests, **99 % des lignes du code métier** sont exécutées (VS Code : bouton « Run Tests with Coverage » du panneau Testing ; seul `Main`, la démonstration, reste en rouge). Les autres classes de test couvrent chaque classe isolément, avec un test paramétré (`@ParameterizedTest`), des tests d'exception (`assertThrows`), `@BeforeEach` / `@AfterEach`, et un test de concurrence (5 demandes de lancement simultanées : jamais plus de 3 missions en cours).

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
