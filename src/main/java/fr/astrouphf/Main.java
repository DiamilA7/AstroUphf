package fr.astrouphf;

import fr.astrouphf.engins.Drone;
import fr.astrouphf.engins.Engin;
import fr.astrouphf.engins.EtatEngin;
import fr.astrouphf.engins.Rover;
import fr.astrouphf.exploration.Echantillon;
import fr.astrouphf.exploration.TypeEchantillon;
import fr.astrouphf.gestion.AgenceSpatiale;
import fr.astrouphf.missions.Mission;
import fr.astrouphf.missions.RapportMission;
import fr.astrouphf.monde.Carte;
import fr.astrouphf.monde.CorpsCeleste;
import fr.astrouphf.monde.NiveauDanger;
import fr.astrouphf.monde.Position;
import fr.astrouphf.monde.TypeTerrain;
import fr.astrouphf.monde.Zone;
import fr.astrouphf.personnes.Cadet;
import fr.astrouphf.personnes.Competence;
import fr.astrouphf.personnes.DirecteurMission;
import fr.astrouphf.personnes.Genre;
import fr.astrouphf.personnes.Operateur;
import fr.astrouphf.persistance.RapportMissionRepository;
import fr.astrouphf.simulation.ConfigurationSimulation;
import fr.astrouphf.simulation.SimulateurMission;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Random;
import java.util.Set;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Jeu de démonstration : illustre toutes les fonctionnalités demandées.
 * Les affichages sont volontairement limités au main.
 */
public class Main {

    /** Délai maximal d'attente du rapport d'une mission. */
    private static final long DELAI_MAX_SECONDES = 10;

    /** Référence conservée pour que le réglage du niveau de log ne soit pas perdu. */
    private static final Logger LOG_HIBERNATE = Logger.getLogger("org.hibernate");

    public static void main(String[] args) throws Exception {
        LOG_HIBERNATE.setLevel(Level.WARNING); // limite le bruit de Hibernate dans la démonstration
        Random hasard = new Random(2026L); // graine fixe : la démonstration est reproductible

        // ---------- Le monde ----------
        CorpsCeleste mars = new CorpsCeleste("Mars", true, genererCarte(6, 6, hasard));
        CorpsCeleste lune = new CorpsCeleste("Lune", false, genererCarte(5, 5, hasard));

        // ---------- Les personnes ----------
        DirecteurMission alice = new DirecteurMission(1, "Martin", "Alice", Genre.FEMININ, "0601020304");
        DirecteurMission bruno = new DirecteurMission(2, "Leroy", "Bruno", Genre.MASCULIN, "0602030405");
        Operateur sam = new Operateur(10, "Durand", "Sam", Genre.AUTRE, "0610111213",
                Set.of(Competence.PILOTAGE_ROVER, Competence.PILOTAGE_DRONE, Competence.GEOLOGIE));
        Operateur lina = new Operateur(11, "Petit", "Lina", Genre.FEMININ, "0611121314",
                Set.of(Competence.PILOTAGE_ROVER, Competence.ENERGIE));
        Operateur noah = new Operateur(12, "Moreau", "Noah", Genre.MASCULIN, "0612131415",
                Set.of(Competence.PILOTAGE_DRONE, Competence.TELECOMMUNICATIONS));
        Cadet emma = new Cadet(20, "Roux", "Emma", Genre.FEMININ, "0620212223", sam);
        Cadet hugo = new Cadet(21, "Blanc", "Hugo", Genre.MASCULIN, "0621222324", lina);

        // ---------- Les engins ----------
        Rover curiosity = new Rover(101, "Curiosity", new Position(0, 0), NiveauDanger.EXTREME);
        Rover yutu = new Rover(102, "Yutu", new Position(0, 0), NiveauDanger.ELEVE);
        Drone ingenuity = new Drone(103, "Ingenuity", new Position(0, 0), NiveauDanger.ELEVE);
        Drone dragonfly = new Drone(104, "Dragonfly", new Position(0, 0), NiveauDanger.MODERE);

        ConfigurationSimulation configuration = new ConfigurationSimulation(
                150, 0.80, 0.10, 0.05, 2026L, AgenceSpatiale.MAX_MISSIONS_SIMULTANEES);

        try (RapportMissionRepository repository = new RapportMissionRepository();
             SimulateurMission simulateur = new SimulateurMission(configuration)) {

            AgenceSpatiale agence = new AgenceSpatiale(repository::enregistrer);
            for (var personne : List.of(alice, bruno, sam, lina, noah)) agence.ajouterPersonne(personne);
            agence.ajouterPersonne(emma);   // le tuteur doit être enregistré avant son cadet
            agence.ajouterPersonne(hugo);
            for (Engin engin : List.of(curiosity, yutu, ingenuity, dragonfly)) agence.ajouterEngin(engin);
            agence.ajouterCorpsCeleste(mars);
            agence.ajouterCorpsCeleste(lune);

            // ---------- Planification ----------
            LocalDateTime maintenant = LocalDateTime.now();
            Set<Zone> dejaVisees = new HashSet<>();
            Mission vallis = new Mission("Valles Marineris", maintenant.plusHours(1), 2_500_000, mars,
                    alice, Set.of(sam), Set.of(curiosity, ingenuity),
                    choisirZones(mars, 8, Set.of(curiosity, ingenuity), dejaVisees));
            Mission tranquillite = new Mission("Mer de la Tranquillité", maintenant.plusHours(2), 1_200_000, lune,
                    bruno, Set.of(lina), Set.of(yutu), choisirZones(lune, 6, Set.of(yutu), dejaVisees));
            Mission olympus = new Mission("Olympus Mons", maintenant.plusHours(3), 3_100_000, mars,
                    alice, Set.of(noah), Set.of(dragonfly), choisirZones(mars, 6, Set.of(dragonfly), dejaVisees));
            Mission shackleton = new Mission("Cratère Shackleton", maintenant.plusHours(4), 900_000, lune,
                    bruno, Set.of(lina), Set.of(yutu), choisirZones(lune, 5, Set.of(yutu), dejaVisees));
            Mission imbrium = new Mission("Mer des Pluies", maintenant.plusHours(5), 1_500_000, lune,
                    bruno, Set.of(lina), Set.of(yutu), choisirZones(lune, 5, Set.of(yutu), dejaVisees));
            // Planifiées volontairement dans le désordre : l'agence lance toujours la plus proche.
            for (Mission m : List.of(shackleton, imbrium, olympus, vallis, tranquillite)) agence.planifierMission(m);

            titre("Missions planifiées (la plus proche d'abord)");
            agence.getMissionsPlanifiees().forEach(m ->
                    System.out.printf("  %-24s %-5s lancement %s, budget %s%n",
                            m.getNom(), m.getCorpsCeleste().getNom(),
                            m.getDateLancement().toLocalTime().withNano(0), euros(m.getBudget())));

            // ---------- Règle de démarrage : un drone ne vole pas sans atmosphère ----------
            titre("Contrôle des règles de démarrage");
            Mission interdite = new Mission("Survol lunaire", maintenant.plusHours(6), 500_000, lune,
                    bruno, Set.of(noah), Set.of(dragonfly), Set.of(lune.getCarte().getZone(new Position(0, 0))));
            try {
                agence.verifierConditionsDemarrage(interdite);
            } catch (IllegalStateException refus) {
                System.out.println("  Mission « Survol lunaire » refusée : " + refus.getMessage());
            }

            // ---------- Lancement : au plus trois missions en cours ----------
            titre("Lancement des missions (limite : " + AgenceSpatiale.MAX_MISSIONS_SIMULTANEES + " en cours)");
            List<Future<?>> enCours = new ArrayList<>();
            Optional<Future<?>> lancee;
            while ((lancee = agence.lancerMissionSuivante(simulateur)).isPresent()) {
                enCours.add(lancee.get());
            }
            System.out.println("  " + enCours.size() + " missions lancées, les suivantes attendent une place libre.");

            // Le programme principal reste libre pendant la simulation.
            agence.getMissions().forEach(m -> System.out.printf("  %-24s %s%n", m.getNom(), m.getEtat()));
            System.out.println("  Opérateurs occupés : " + noms(agence.getOperateursOccupes()));
            System.out.println("  Opérateurs disponibles : " + noms(agence.getOperateursDisponibles()));

            for (Future<?> future : enCours) future.get(DELAI_MAX_SECONDES, TimeUnit.SECONDS);

            // ---------- Missions restantes : elles partagent Lina et Yutu, donc une à la fois ----------
            while (!agence.getMissionsPlanifiees().isEmpty()) {
                for (Engin enPanne : agence.getEnginsParEtat().get(EtatEngin.EN_PANNE)) {
                    System.out.println("  " + enPanne.getNom() + " est en panne : remise en service.");
                    enPanne.remettreEnService();
                }
                Optional<Future<?>> suivante = agence.lancerMissionSuivante(simulateur);
                if (suivante.isEmpty()) break;
                suivante.get().get(DELAI_MAX_SECONDES, TimeUnit.SECONDS);
            }

            // ---------- Rapports et listes ----------
            titre("Missions terminées (de la plus chère à la moins chère)");
            agence.getMissionsTermineesParBudget().forEach(m -> {
                RapportMission r = m.getRapport();
                System.out.printf("  %-24s %16s  zones %d/%d  échantillons %d  intérêt %d  %s%n",
                        m.getNom(), euros(m.getBudget()), r.getNbZonesExplorees(), m.getZonesObjectifs().size(),
                        r.getNbEchantillons(), r.getInteretScientifiqueTotal(),
                        r.isReussite() ? "RÉUSSIE" : "échouée");
            });

            titre("Engins par état");
            agence.getEnginsParEtat().forEach((etat, liste) ->
                    System.out.println("  " + etat + " : " + liste.stream().map(Engin::getNom).toList()));

            titre("Zones explorées de Mars (intérêt décroissant, puis coordonnées)");
            agence.getZonesExploreesParInteret(mars).forEach(z ->
                    System.out.printf("  (%d,%d) %-8s intérêt %d%n",
                            z.getPosition().x(), z.getPosition().y(), z.getTypeTerrain(), z.getInteretScientifique()));

            titre("Échantillons regroupés par type, mission par mission");
            for (Mission m : agence.getMissionsTermineesParBudget()) {
                Map<TypeEchantillon, List<Echantillon>> parType = agence.getEchantillonsParType(m);
                StringBuilder ligne = new StringBuilder();
                parType.forEach((type, liste) -> ligne.append(String.format("%s %d (%.1f kg)   ",
                        type, liste.size(), liste.stream().mapToDouble(Echantillon::masse).sum())));
                System.out.printf("  %-24s %s%n", m.getNom(), ligne.toString().trim());
            }

            titre("Taux d'exploration");
            for (CorpsCeleste corps : List.of(mars, lune)) {
                System.out.printf("  %-5s %.0f %%%n", corps.getNom(), corps.tauxExploration());
            }

            titre("Carrières");
            for (DirecteurMission d : List.of(alice, bruno)) {
                System.out.printf("  %s %s : budget des missions réussies %s%n",
                        d.getPrenom(), d.getNom(), euros(d.calculerBudgetMissionsReussies()));
            }
            for (Cadet c : List.of(emma, hugo)) {
                // Après une promotion, l'agence a remplacé le cadet par un opérateur de même id.
                var actuel = agence.getPersonnes().stream().filter(p -> p.getId() == c.getId()).findFirst().orElseThrow();
                if (actuel instanceof Operateur promu) {
                    System.out.printf("  %s : promu(e) opérateur après 3 missions réussies, compétences %s%n",
                            promu.getPrenom(), promu.getCompetences());
                } else {
                    System.out.printf("  Cadet %s : %d mission(s) réussie(s) sur 3 pour devenir opérateur%n",
                            c.getPrenom(), c.getMissionsReussies());
                }
            }

            titre("Rapports archivés en base H2 (./data)");
            System.out.println("  Total en base : " + repository.trouverTous().size()
                    + " (les rapports des exécutions précédentes sont conservés)");
            System.out.println("  Rapports sur la Lune : " + repository.trouverParCorpsCeleste("Lune").size());
        }
        // Fin du try-with-resources : le pool de threads est fermé, plus aucun thread ne tourne.
    }

    /** Carte rectangulaire aléatoire ; les zones très dangereuses restent rares. */
    private static Carte genererCarte(int largeur, int hauteur, Random hasard) {
        TypeTerrain[] terrains = TypeTerrain.values();
        NiveauDanger[] dangers = {NiveauDanger.FAIBLE, NiveauDanger.FAIBLE, NiveauDanger.MODERE,
                NiveauDanger.MODERE, NiveauDanger.ELEVE, NiveauDanger.EXTREME};
        Zone[][] grille = new Zone[hauteur][largeur];
        for (int y = 0; y < hauteur; y++) {
            for (int x = 0; x < largeur; x++) {
                grille[y][x] = new Zone(new Position(x, y), terrains[hasard.nextInt(terrains.length)],
                        hasard.nextInt(11), dangers[hasard.nextInt(dangers.length)]);
            }
        }
        return new Carte(grille);
    }

    /** Choisit des zones accessibles aux engins de la mission et pas encore visées par une autre mission. */
    private static Set<Zone> choisirZones(CorpsCeleste corps, int nombre, Set<Engin> engins, Set<Zone> dejaVisees) {
        Set<Zone> choix = new HashSet<>();
        for (Zone zone : corps.getCarte().getZones()) {
            if (choix.size() == nombre) break;
            if (!dejaVisees.contains(zone) && engins.stream().anyMatch(e -> e.peutAcceder(zone))) {
                choix.add(zone);
            }
        }
        dejaVisees.addAll(choix);
        return choix;
    }

    /**
     * Montant lisible dans toutes les consoles : « 2 500 000 euros ».
     * (Le format français utilise une espace insécable et le symbole €,
     * que la console Windows affiche souvent comme « ? ».)
     */
    private static String euros(double montant) {
        return String.format(Locale.ROOT, "%,.0f", montant).replace(',', ' ') + " euros";
    }

    private static List<String> noms(List<Operateur> operateurs) {
        return operateurs.stream().map(Operateur::getPrenom).toList();
    }

    private static void titre(String texte) {
        System.out.println();
        System.out.println("== " + texte + " ==");
    }
}
