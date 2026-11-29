# Choix de conception et écarts au sujet — AstroUPHF

Binôme : **RIBEAUCOUP Raphaël** et **FALL Diamil**

Ce document complète le dossier de conception (2 pages). Il détaille les points où nous avons volontairement modifié ou précisé le sujet, puis les raisons de nos choix d'objets et les pistes que nous avons écartées.

## 1. Ce que nous avons modifié ou ajouté par rapport au sujet

| Le sujet dit | Ce que nous avons fait | Pourquoi |
|---|---|---|
| Une zone ne peut être explorée qu'une seule fois par type de véhicule. | **Modification :** une nouvelle exploration du même type reste possible, mais seulement après une confirmation explicite : `Mission.confirmerReexploration(zone, typeEngin)`. Sans confirmation, elle est refusée. L'autorisation est consommée par l'exploration réussie suivante. | Une zone d'intérêt peut mériter un second passage (nouveau prélèvement, carte mise à jour). La règle du sujet reste le comportement par défaut ; la répétition est une exception contrôlée. |
| Rien sur le danger des zones. | **Ajout :** chaque `Zone` a un `NiveauDanger` (faible à extrême), chaque `Engin` une résistance. Un engin n'accède qu'aux zones dont le danger ne dépasse pas sa résistance. | Rend le choix des engins plus réaliste (exemple : zone volcanique). Vérifié au démarrage de la mission et lors du choix du véhicule par le simulateur. Pas de sous-classe par niveau de danger : c'est une valeur, pas un comportement. |
| L'intérêt scientifique d'une zone est une valeur de 0 à 10. | **Ajout :** l'intérêt peut augmenter au fil des découvertes, sans dépasser 10 ; une découverte de vie le porte directement à 10. | Les découvertes changent la valeur scientifique d'un lieu. Le rapport de mission fige le total au moment de la clôture : l'archive ne change pas si la zone évolue ensuite. |
| « Explorer une zone » avec un engin. | **Précision :** se déplacer n'est pas explorer. `deplacer()` change seulement la position ; seuls le prélèvement et la cartographie produisent un résultat scientifique. | Traverser une zone ne fournit aucune information scientifique. |
| Une zone tirée au sort est explorée ou non. | **Précision :** une tentative ratée ne modifie rien (ni échantillon, ni historique de la zone). Un nouvel essai reste possible plus tard. | On n'enregistre que ce qui s'est réellement passé. |
| Une mission est réussie si 70 % de ses zones sont explorées. | **Précision :** une zone cartographiée **et** prélevée compte une seule fois dans les 70 %. | Le seuil porte sur des zones, pas sur un nombre d'actions. |
| Trois missions en cours au maximum. | **Conforme (3)**, centralisé dans `AgenceSpatiale.MAX_MISSIONS_SIMULTANEES`. | Une première version utilisait 2, car l'ancienne version du sujet donnait deux valeurs différentes. La V3 fixe 3 ; la constante permet de changer la limite à un seul endroit. |

## 2. Méthode

Nous sommes partis des règles du sujet, puis nous avons repéré les objets qui portent un état et réparti les responsabilités. Une classe existe parce qu'elle représente un concept stable ou une responsabilité cohérente, pas pour multiplier les boîtes UML.

La question posée à chaque fois : **les objets partagent-ils un état, ou seulement un comportement ?**
- État partagé → classe abstraite (`Personne`, `Engin`).
- Comportement partagé par des objets de nature différente → interface (`Deplacable`, `Preleveur`, `Cartographe`).
- Seules les valeurs changent → une seule classe avec des attributs (`CorpsCeleste` pour la Lune, Mars, Europe, Titan).

## 3. Choix par package

### Personnes
- `Personne` est **abstraite** : directeur, opérateur et cadet partagent cinq données (id, nom, prénom, genre, téléphone), stockées et validées une seule fois.
- Le budget de carrière du directeur est **calculé** à partir de ses missions réussies, pas stocké : une copie pourrait devenir fausse.
- Le cadet **ne stocke pas de mission** : il suit celle de son tuteur. Une deuxième référence pourrait devenir incohérente. La mission enregistre les cadets participants au démarrage.
- La liaison cadet → tuteur est faite par l'agence lors de l'enregistrement du cadet, et non dans le constructeur du cadet (on évite de publier `this` avant la fin de sa construction).
- **Promotion :** en Java, un objet ne peut pas changer de classe. L'agence crée donc un `Operateur` de même identifiant, avec les compétences du tuteur, et le substitue au cadet dans son registre.

### Engins
- `Engin` est **abstraite** : identité, position, état, mission en cours et résistance sont communs.
- Les capacités sont des **interfaces** (`Deplacable`, `Preleveur`, `Cartographe`) : un futur engin implémente seulement celles qu'il possède, sans modifier `Mission`, `Zone` ni le simulateur.
- `competenceRequise()` est **abstraite** et `necessiteAtmosphere()` est **redéfinissable** : chaque engin déclare lui-même ses contraintes, au lieu de tests `if (engin instanceof Drone)` dispersés dans le code.
- `deplacer()` aurait pu être mis directement dans `Engin`, puisque nos deux engins se déplacent. Nous l'avons laissé dans une interface pour qu'un futur engin fixe (une station au sol par exemple) n'ait pas à prétendre se déplacer. C'est un compromis d'extensibilité.

### Monde
- `CorpsCeleste` → `Carte` → `Zone` : **composition**. Le corps décrit le lieu ; la carte organise ses zones dans une grille `Zone[][]`, naturelle pour une carte rectangulaire.
- `Position` est un **record** : une valeur immuable (x, y).
- Pas d'état unique de zone (`EXPLOREE`, `CARTOGRAPHIEE`, `PRELEVEE`) : cartographie et prélèvement peuvent coexister, un seul état aurait perdu de l'information.
- La zone garde un **compteur d'explorations par classe d'engin** (`Map<Class<? extends Engin>, Integer>`) : ajouter un type d'engin ne demande pas de modifier un enum central.

### Exploration
- `ResultatExploration` et `Echantillon` sont des **records** immuables : un résultat ne change plus une fois produit.
- Le résultat appartient à l'historique **d'une mission**, pas à la zone : plusieurs missions utilisent les mêmes zones.

### Missions et gestion
- `Mission` possède ses ressources, ses objectifs et son historique de résultats, et contrôle ses transitions d'état (planifiée → en cours → terminée).
- `AgenceSpatiale` vérifie les règles qui concernent **plusieurs objets** : disponibilités, compétences, atmosphère, danger, limite de missions simultanées, promotion. Une mission seule ne connaît pas les autres missions qui utilisent les mêmes ressources.

### Simulation et persistance
- Chaîne de responsabilités : le simulateur exécute, la mission conserve les résultats, l'agence clôture et libère les ressources, le repository archive le rapport.
- Seul `RapportMission` est une **entité JPA** : une photographie figée à la clôture (avec le nom du corps céleste, sans relation vers les objets en mémoire).

## 4. Pistes écartées

| Piste | Pourquoi nous l'avons écartée |
|---|---|
| `Personne` comme interface | N'aurait pas mutualisé les cinq attributs communs. |
| Dupliquer les champs communs dans les trois classes de personnes | Constructeurs, validations et accesseurs répétés, avec risque de divergence. |
| Toutes les opérations (`prelever`, `cartographier`) dans `Engin` | Imposerait à un futur engin des opérations qu'il ne sait pas faire. |
| `Engin` comme simple interface | Il y a un état commun à mutualiser : une classe abstraite convient mieux. |
| Une sous-classe par planète | Aucune différence de comportement dans le sujet. |
| Fusionner `Carte` et `CorpsCeleste` | Responsabilités différentes : le lieu d'un côté, l'organisation spatiale de l'autre. |
| `Map<Position, Zone>` pour la carte | Une matrice est plus naturelle pour une carte rectangulaire. |
| `Map<TypeEngin, ResultatExploration>` dans `Zone` | Une clé ne garde qu'une valeur : incompatible avec la réexploration confirmée. Remplacée par un compteur dans `Zone` et une liste de résultats dans `Mission`. |
| Stocker l'intérêt total d'une mission dans `Zone` | Ce total dépend d'une mission précise : il est calculé à la clôture et figé dans le rapport. |
| Toutes les validations dans `Mission` | Les disponibilités et la limite de missions concernent toute l'agence. |
| Persister toutes les classes avec JPA | Le sujet ne demande que les rapports. |
| Réserver les zones dès la planification | Impliquait annulations, libérations et conflits de réservation ; non implémenté dans cette version. |

## 5. Limites connues

- Le déplacement change directement la position, sans calcul de chemin.
- Une zone explorée reçoit une seule action par mission (prélèvement ou cartographie, selon l'engin tiré au sort).
- Après une promotion, une ancienne référence vers l'objet `Cadet` conservée hors de l'agence reste un cadet : l'agence est la source de vérité.
- Une application réelle devrait aussi gérer la reprise après un arrêt brutal et les transactions entre la clôture d'une mission et l'enregistrement du rapport.
