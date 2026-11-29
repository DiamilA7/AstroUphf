package fr.astrouphf;

import fr.astrouphf.engins.Drone;
import fr.astrouphf.engins.Engin;
import fr.astrouphf.engins.EtatEngin;
import fr.astrouphf.engins.Rover;
import fr.astrouphf.exploration.Echantillon;
import fr.astrouphf.exploration.ResultatExploration;
import fr.astrouphf.exploration.TypeActionExploration;
import fr.astrouphf.exploration.TypeEchantillon;
import fr.astrouphf.gestion.AgenceSpatiale;
import fr.astrouphf.missions.EtatMission;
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
import fr.astrouphf.personnes.Personne;
import fr.astrouphf.persistance.RapportMissionRepository;
import fr.astrouphf.simulation.ConfigurationSimulation;
import fr.astrouphf.simulation.SimulateurMission;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Scénarios complets, de la création des objets jusqu'au rapport de mission.
 * Chaque test raconte une histoire : on prépare le monde, on lance, puis on vérifie l'état final.
 */
@DisplayName("Scénarios complets AstroUPHF")
class ScenariosCompletsTest {

    /** Monde de test : Mars 4×4 (avec atmosphère), la Lune 3×3 (sans), quelques personnes et engins. */
    static class Univers {
        final AgenceSpatiale agence;
        final CorpsCeleste mars;
        final CorpsCeleste lune;
        final DirecteurMission directeur = new DirecteurMission(1, "Martin", "Alice", Genre.FEMININ, "0600000001");
        final Operateur opRover = new Operateur(10, "Petit", "Lina", Genre.FEMININ, "0600000010",
                Set.of(Competence.PILOTAGE_ROVER, Competence.GEOLOGIE));
        final Operateur opDrone = new Operateur(11, "Moreau", "Noah", Genre.MASCULIN, "0600000011",
                Set.of(Competence.PILOTAGE_DRONE));
        final Operateur opPolyvalent = new Operateur(12, "Durand", "Sam", Genre.AUTRE, "0600000012",
                Set.of(Competence.PILOTAGE_ROVER, Competence.PILOTAGE_DRONE));
        final Rover rover = new Rover(101, "Curiosity", new Position(0, 0), NiveauDanger.EXTREME);
        final Drone drone = new Drone(102, "Ingenuity", new Position(0, 0), NiveauDanger.ELEVE);
        final Rover petitRover = new Rover(103, "Sojourner", new Position(0, 0), NiveauDanger.MODERE);
        private int numeroMission = 0;

        Univers(AgenceSpatiale agence, String nomMars) {
            this.agence = agence;
            mars = new CorpsCeleste(nomMars, true, carte(4, 4));
            lune = new CorpsCeleste("Lune", false, carte(3, 3));
            agence.ajouterCorpsCeleste(mars);
            agence.ajouterCorpsCeleste(lune);
            for (Personne p : List.of(directeur, opRover, opDrone, opPolyvalent)) agence.ajouterPersonne(p);
            for (Engin e : List.of(rover, drone, petitRover)) agence.ajouterEngin(e);
        }

        Univers() {
            this(new AgenceSpatiale(), "Mars");
        }

        /** Intérêts variés pour tester les tris ; la zone (3,3) est extrêmement dangereuse. */
        private static Carte carte(int largeur, int hauteur) {
            Zone[][] grille = new Zone[hauteur][largeur];
            TypeTerrain[] terrains = TypeTerrain.values();
            for (int y = 0; y < hauteur; y++) {
                for (int x = 0; x < largeur; x++) {
                    NiveauDanger danger = (x == 3 && y == 3) ? NiveauDanger.EXTREME : NiveauDanger.FAIBLE;
                    grille[y][x] = new Zone(new Position(x, y), terrains[(x + y) % terrains.length],
                            (3 * x + 5 * y) % 11, danger);
                }
            }
            return new Carte(grille);
        }

        Set<Zone> zones(CorpsCeleste corps, int... coordonnees) {
            Set<Zone> resultat = new java.util.HashSet<>();
            for (int i = 0; i < coordonnees.length; i += 2) {
                resultat.add(corps.getCarte().getZone(new Position(coordonnees[i], coordonnees[i + 1])));
            }
            return resultat;
        }

        /** Crée ET planifie une mission ; chaque nouvelle mission est un peu plus tard que la précédente. */
        Mission planifier(String nom, double budget, CorpsCeleste corps,
                          Set<Operateur> operateurs, Set<Engin> engins, Set<Zone> zones) {
            Mission mission = new Mission(nom, LocalDateTime.now().plusHours(++numeroMission), budget,
                    corps, directeur, operateurs, engins, zones);
            agence.planifierMission(mission);
            return mission;
        }
    }

    private Univers u;
    private final List<SimulateurMission> simulateurs = new ArrayList<>();

    @BeforeEach
    void creerUnivers() {
        u = new Univers();
    }

    /** Aucun thread de simulation ne doit survivre à un test. */
    @AfterEach
    void fermerSimulateurs() {
        simulateurs.forEach(SimulateurMission::close);
    }

    /** Simulateur rapide et reproductible : probabilité d'exploration, probabilité de panne, temps par zone. */
    private SimulateurMission simulateur(double exploration, double panne, long tempsParZone) {
        SimulateurMission s = new SimulateurMission(
                new ConfigurationSimulation(tempsParZone, exploration, panne, 0.0, 42L, 3));
        simulateurs.add(s);
        return s;
    }

    private SimulateurMission simulateur(double exploration, double panne) {
        return simulateur(exploration, panne, 10);
    }

    /** Lance la prochaine mission et attend son rapport (5 s maximum). */
    private void lancerEtAttendre(SimulateurMission simulateur) throws Exception {
        u.agence.lancerMissionSuivante(simulateur).orElseThrow().get(5, TimeUnit.SECONDS);
    }

    // =====================================================================================
    @Nested
    @DisplayName("1. Personnes et carrières")
    class Personnes {

        @ParameterizedTest(name = "un opérateur avec {0} compétence(s) est refusé")
        @ValueSource(ints = {0, 4})
        void nombreDeCompetencesInvalide(int nombre) {
            Set<Competence> competences = EnumSet.noneOf(Competence.class);
            competences.addAll(Arrays.asList(Competence.values()).subList(0, nombre));
            assertThrows(IllegalArgumentException.class, () -> new Operateur(
                    50, "X", "Y", Genre.AUTRE, "0600000050", competences));
        }

        @Test
        @DisplayName("un cadet sans tuteur ne peut pas exister")
        void cadetSansTuteur() {
            assertThrows(NullPointerException.class,
                    () -> new Cadet(20, "Roux", "Emma", Genre.FEMININ, "0600000020", null));
        }

        @Test
        @DisplayName("un cadet ne peut pas être enregistré avant son tuteur")
        void cadetAvantTuteur() {
            Operateur inconnu = new Operateur(60, "Z", "Z", Genre.AUTRE, "0600000060", Set.of(Competence.ENERGIE));
            Cadet cadet = new Cadet(20, "Roux", "Emma", Genre.FEMININ, "0600000020", inconnu);
            assertThrows(IllegalArgumentException.class, () -> u.agence.ajouterPersonne(cadet));
        }

        @Test
        @DisplayName("deux personnes ne peuvent pas avoir le même identifiant")
        void identifiantEnDouble() {
            Operateur doublon = new Operateur(10, "Autre", "Op", Genre.AUTRE, "0600000099", Set.of(Competence.ENERGIE));
            assertThrows(IllegalArgumentException.class, () -> u.agence.ajouterPersonne(doublon));
        }

        @Test
        @DisplayName("le budget d'un directeur ne compte que ses missions réussies")
        void budgetDirecteur() throws Exception {
            u.planifier("Réussie", 1000, u.mars, Set.of(u.opRover), Set.of(u.rover), u.zones(u.mars, 0, 0, 1, 0));
            u.planifier("Ratée", 500, u.mars, Set.of(u.opRover), Set.of(u.rover), u.zones(u.mars, 2, 0, 3, 0));
            lancerEtAttendre(simulateur(1.0, 0.0));   // tout est exploré : réussite
            lancerEtAttendre(simulateur(0.0, 0.0));   // rien n'est exploré : échec
            assertEquals(1000, u.directeur.calculerBudgetMissionsReussies());
        }

        @Test
        @DisplayName("de A à Z : un cadet devient opérateur après 3 missions réussies avec son tuteur")
        void promotionCadet() throws Exception {
            Cadet emma = new Cadet(20, "Roux", "Emma", Genre.FEMININ, "0600000020", u.opRover);
            u.agence.ajouterPersonne(emma);
            assertTrue(u.opRover.getCadetsEncadres().contains(emma));

            SimulateurMission toujoursReussi = simulateur(1.0, 0.0);
            u.planifier("M1", 100, u.mars, Set.of(u.opRover), Set.of(u.rover), u.zones(u.mars, 0, 0, 1, 0));
            u.planifier("M2", 100, u.mars, Set.of(u.opRover), Set.of(u.rover), u.zones(u.mars, 2, 0, 3, 0));
            u.planifier("M3", 100, u.mars, Set.of(u.opRover), Set.of(u.rover), u.zones(u.mars, 0, 1, 1, 1));

            lancerEtAttendre(toujoursReussi);
            lancerEtAttendre(toujoursReussi);
            assertEquals(2, emma.getMissionsReussies());
            assertTrue(u.agence.getPersonnes().contains(emma), "encore cadet après 2 missions");

            lancerEtAttendre(toujoursReussi);
            Personne promue = u.agence.getPersonnes().stream().filter(p -> p.getId() == 20).findFirst().orElseThrow();
            Operateur nouvelOperateur = assertInstanceOf(Operateur.class, promue);
            assertEquals(u.opRover.getCompetences(), nouvelOperateur.getCompetences(), "compétences du tuteur");
            assertFalse(u.opRover.getCadetsEncadres().contains(emma), "le tuteur n'encadre plus Emma");
        }

        @Test
        @DisplayName("le cadet part avec son tuteur : il est enregistré comme participant de la mission")
        void cadetSuitSonTuteur() throws Exception {
            Cadet emma = new Cadet(20, "Roux", "Emma", Genre.FEMININ, "0600000020", u.opRover);
            u.agence.ajouterPersonne(emma);
            Mission mission = u.planifier("Avec cadet", 100, u.mars, Set.of(u.opRover), Set.of(u.rover), u.zones(u.mars, 0, 0));
            lancerEtAttendre(simulateur(1.0, 0.0));
            assertTrue(mission.getCadetsParticipants().contains(emma));
            assertEquals(1, emma.getMissionsReussies());
        }

        @Test
        @DisplayName("on ne peut pas confier un cadet à un tuteur déjà en mission")
        void changerPourTuteurOccupe() throws Exception {
            Cadet emma = new Cadet(20, "Roux", "Emma", Genre.FEMININ, "0600000020", u.opRover);
            u.agence.ajouterPersonne(emma);
            u.planifier("Occupe Noah", 100, u.mars, Set.of(u.opDrone), Set.of(u.drone), u.zones(u.mars, 0, 0, 1, 0));
            Future<?> enCours = u.agence.lancerMissionSuivante(simulateur(1.0, 0.0, 300)).orElseThrow();
            assertThrows(IllegalStateException.class, () -> u.agence.changerTuteur(emma, u.opDrone));
            assertEquals(u.opRover, emma.getTuteur(), "le tuteur n'a pas changé");
            enCours.get(5, TimeUnit.SECONDS);
            u.agence.changerTuteur(emma, u.opDrone);           // possible une fois Noah libéré
            assertEquals(u.opDrone, emma.getTuteur());
            assertTrue(u.opDrone.getCadetsEncadres().contains(emma));
            assertFalse(u.opRover.getCadetsEncadres().contains(emma));
        }

        @Test
        @DisplayName("une mission ratée ne compte pas pour le cadet")
        void missionRateeNeComptePas() throws Exception {
            Cadet emma = new Cadet(20, "Roux", "Emma", Genre.FEMININ, "0600000020", u.opRover);
            u.agence.ajouterPersonne(emma);
            u.planifier("Ratée", 100, u.mars, Set.of(u.opRover), Set.of(u.rover), u.zones(u.mars, 0, 0));
            lancerEtAttendre(simulateur(0.0, 0.0));
            assertEquals(0, emma.getMissionsReussies());
        }
    }

    // =====================================================================================
    @Nested
    @DisplayName("2. Engins et pannes")
    class EnginsEtPannes {

        @Test
        @DisplayName("de A à Z : un drone tombe en panne, la mission suivante attend sa remise en service")
        void droneEnPanne() throws Exception {
            // 1) Première mission : le drone part, et tombe en panne (probabilité de panne = 100 %).
            Mission premiere = u.planifier("Reconnaissance", 800, u.mars,
                    Set.of(u.opDrone), Set.of(u.drone), u.zones(u.mars, 0, 0, 1, 0));
            lancerEtAttendre(simulateur(1.0, 1.0));
            assertEquals(EtatMission.TERMINEE, premiere.getEtat());
            assertNotNull(premiere.getRapport(), "le rapport est produit malgré la panne");
            assertEquals(EtatEngin.EN_PANNE, u.drone.getEtat());
            assertTrue(u.agence.getEnginsParEtat().get(EtatEngin.EN_PANNE).contains(u.drone));
            assertTrue(u.opDrone.estDisponible(), "l'opérateur est libéré même si l'engin est en panne");

            // 2) Deuxième mission avec le même drone : refusée tant qu'il est en panne.
            Mission seconde = u.planifier("Retour sur zone", 600, u.mars,
                    Set.of(u.opDrone), Set.of(u.drone), u.zones(u.mars, 2, 0, 3, 0));
            SimulateurMission fiable = simulateur(1.0, 0.0);
            IllegalStateException refus = assertThrows(IllegalStateException.class,
                    () -> u.agence.lancerMissionSuivante(fiable));
            assertTrue(refus.getMessage().contains("Ingenuity"));
            assertEquals(EtatMission.PLANIFIEE, seconde.getEtat(), "rien n'a été modifié");
            assertTrue(u.opDrone.estDisponible());

            // 3) Remise en service, puis la mission repart et se termine.
            u.drone.remettreEnService();
            assertEquals(EtatEngin.DISPONIBLE, u.drone.getEtat());
            lancerEtAttendre(fiable);
            assertEquals(EtatMission.TERMINEE, seconde.getEtat());
            assertTrue(seconde.getRapport().isReussite());
        }

        @Test
        @DisplayName("on ne peut pas remettre en service un engin qui n'est pas en panne")
        void remiseEnServiceInutile() {
            assertThrows(IllegalStateException.class, u.rover::remettreEnService);
        }

        @Test
        @DisplayName("un engin en panne ne peut pas être affecté à une mission")
        void enPanneNonAffectable() {
            Mission mission = u.planifier("Test", 100, u.mars, Set.of(u.opRover), Set.of(u.rover), u.zones(u.mars, 0, 0));
            u.rover.mettreEnPanne();
            assertThrows(IllegalStateException.class, () -> u.rover.affecterMission(mission));
        }
    }

    // =====================================================================================
    @Nested
    @DisplayName("3. Règles de démarrage d'une mission")
    class ReglesDeDemarrage {

        @Test
        @DisplayName("un drone ne vole pas sur un corps sans atmosphère (la Lune)")
        void droneSurLaLune() {
            Mission survol = u.planifier("Survol lunaire", 100, u.lune,
                    Set.of(u.opDrone), Set.of(u.drone), u.zones(u.lune, 0, 0));
            IllegalStateException refus = assertThrows(IllegalStateException.class,
                    () -> u.agence.lancerMissionSuivante(simulateur(1.0, 0.0)));
            assertTrue(refus.getMessage().contains("atmosphère"));
            assertEquals(EtatMission.PLANIFIEE, survol.getEtat());
            assertTrue(u.drone.estDisponible(), "le drone n'a pas été réservé");
            assertTrue(u.opDrone.estDisponible(), "l'opérateur n'a pas été réservé");
        }

        @Test
        @DisplayName("un rover, lui, peut explorer la Lune")
        void roverSurLaLune() throws Exception {
            Mission mission = u.planifier("Rover lunaire", 100, u.lune, Set.of(u.opRover), Set.of(u.rover),
                    u.zones(u.lune, 0, 0, 1, 1));
            lancerEtAttendre(simulateur(1.0, 0.0));
            assertTrue(mission.getRapport().isReussite());
        }

        @Test
        @DisplayName("un directeur peut diriger plusieurs missions en même temps")
        void directeurSurPlusieursMissions() throws Exception {
            SimulateurMission lent = simulateur(1.0, 0.0, 200);
            Mission a = u.planifier("Mission A", 100, u.mars, Set.of(u.opRover), Set.of(u.rover), u.zones(u.mars, 0, 0, 1, 0));
            Mission b = u.planifier("Mission B", 100, u.mars, Set.of(u.opDrone), Set.of(u.drone), u.zones(u.mars, 2, 0, 3, 0));
            Future<?> fa = u.agence.lancerMissionSuivante(lent).orElseThrow();
            Future<?> fb = u.agence.lancerMissionSuivante(lent).orElseThrow();
            assertEquals(EtatMission.EN_COURS, a.getEtat());
            assertEquals(EtatMission.EN_COURS, b.getEtat());
            assertSame(a.getDirecteur(), b.getDirecteur());
            fa.get(5, TimeUnit.SECONDS);
            fb.get(5, TimeUnit.SECONDS);
        }

        @Test
        @DisplayName("il faut un opérateur compétent pour chaque engin")
        void operateurIncompetent() {
            u.planifier("Sans pilote de drone", 100, u.mars, Set.of(u.opRover), Set.of(u.drone), u.zones(u.mars, 0, 0));
            IllegalStateException refus = assertThrows(IllegalStateException.class,
                    () -> u.agence.lancerMissionSuivante(simulateur(1.0, 0.0)));
            assertTrue(refus.getMessage().contains("PILOTAGE_DRONE"));
        }

        @Test
        @DisplayName("un opérateur déjà en mission ne peut pas partir sur une deuxième")
        void operateurDejaEngage() throws Exception {
            SimulateurMission lent = simulateur(1.0, 0.0, 300);
            u.planifier("Longue", 100, u.mars, Set.of(u.opPolyvalent), Set.of(u.rover), u.zones(u.mars, 0, 0, 1, 0));
            u.planifier("Bloquée", 100, u.mars, Set.of(u.opPolyvalent), Set.of(u.drone), u.zones(u.mars, 2, 0));
            Future<?> enCours = u.agence.lancerMissionSuivante(lent).orElseThrow();
            IllegalStateException refus = assertThrows(IllegalStateException.class,
                    () -> u.agence.lancerMissionSuivante(lent));
            assertTrue(refus.getMessage().contains("Opérateur déjà engagé"));
            enCours.get(5, TimeUnit.SECONDS);
        }

        @Test
        @DisplayName("un engin déjà en mission ne peut pas partir sur une deuxième")
        void enginDejaEngage() throws Exception {
            SimulateurMission lent = simulateur(1.0, 0.0, 300);
            u.planifier("Longue", 100, u.mars, Set.of(u.opRover), Set.of(u.rover), u.zones(u.mars, 0, 0, 1, 0));
            u.planifier("Bloquée", 100, u.mars, Set.of(u.opPolyvalent), Set.of(u.rover), u.zones(u.mars, 2, 0));
            Future<?> enCours = u.agence.lancerMissionSuivante(lent).orElseThrow();
            IllegalStateException refus = assertThrows(IllegalStateException.class,
                    () -> u.agence.lancerMissionSuivante(lent));
            assertTrue(refus.getMessage().contains("Engin indisponible"));
            enCours.get(5, TimeUnit.SECONDS);
        }

        @Test
        @DisplayName("une zone trop dangereuse pour tous les engins bloque le départ")
        void zoneTropDangereuse() {
            // Sojourner résiste à un danger MODERE, la zone (3,3) est EXTREME.
            u.planifier("Trop risquée", 100, u.mars, Set.of(u.opRover), Set.of(u.petitRover), u.zones(u.mars, 3, 3));
            IllegalStateException refus = assertThrows(IllegalStateException.class,
                    () -> u.agence.lancerMissionSuivante(simulateur(1.0, 0.0)));
            assertTrue(refus.getMessage().contains("danger"));
        }

        @Test
        @DisplayName("une mission ne peut viser que des zones de son corps céleste")
        void zoneHorsCarte() {
            assertThrows(IllegalArgumentException.class, () -> new Mission("Erreur", LocalDateTime.now(), 100,
                    u.mars, u.directeur, Set.of(u.opRover), Set.of(u.rover), u.zones(u.lune, 0, 0)));
        }

        @Test
        @DisplayName("une mission sans opérateur, sans engin ou sans zone est refusée")
        void missionIncomplete() {
            Set<Zone> zone = u.zones(u.mars, 0, 0);
            assertThrows(IllegalArgumentException.class, () -> new Mission("A", LocalDateTime.now(), 1,
                    u.mars, u.directeur, Set.of(), Set.of(u.rover), zone));
            assertThrows(IllegalArgumentException.class, () -> new Mission("B", LocalDateTime.now(), 1,
                    u.mars, u.directeur, Set.of(u.opRover), Set.of(), zone));
            assertThrows(IllegalArgumentException.class, () -> new Mission("C", LocalDateTime.now(), 1,
                    u.mars, u.directeur, Set.of(u.opRover), Set.of(u.rover), Set.of()));
            assertThrows(NullPointerException.class, () -> new Mission("D", LocalDateTime.now(), 1,
                    u.mars, null, Set.of(u.opRover), Set.of(u.rover), zone));
        }

        @Test
        @DisplayName("on ne planifie pas une mission avec une personne inconnue de l'agence")
        void personneNonEnregistree() {
            Operateur inconnu = new Operateur(70, "X", "Y", Genre.AUTRE, "0600000070", Set.of(Competence.PILOTAGE_ROVER));
            Mission mission = new Mission("Intrus", LocalDateTime.now(), 100, u.mars, u.directeur,
                    Set.of(inconnu), Set.of(u.rover), u.zones(u.mars, 0, 0));
            assertThrows(IllegalArgumentException.class, () -> u.agence.planifierMission(mission));
        }
    }

    // =====================================================================================
    @Nested
    @DisplayName("4. Planification, lancement et attente du rapport")
    class Lancement {

        @Test
        @DisplayName("la mission lancée est toujours la plus proche dans le temps")
        void plusProcheDAbord() throws Exception {
            Mission dansTroisHeures = new Mission("Dans 3 h", LocalDateTime.now().plusHours(3), 100, u.mars,
                    u.directeur, Set.of(u.opRover), Set.of(u.rover), u.zones(u.mars, 0, 0));
            Mission dansUneHeure = new Mission("Dans 1 h", LocalDateTime.now().plusHours(1), 100, u.mars,
                    u.directeur, Set.of(u.opRover), Set.of(u.rover), u.zones(u.mars, 1, 0));
            Mission dansDeuxHeures = new Mission("Dans 2 h", LocalDateTime.now().plusHours(2), 100, u.mars,
                    u.directeur, Set.of(u.opRover), Set.of(u.rover), u.zones(u.mars, 2, 0));
            u.agence.planifierMission(dansTroisHeures);
            u.agence.planifierMission(dansUneHeure);
            u.agence.planifierMission(dansDeuxHeures);

            assertEquals(List.of(dansUneHeure, dansDeuxHeures, dansTroisHeures), u.agence.getMissionsPlanifiees());
            lancerEtAttendre(simulateur(1.0, 0.0));
            assertEquals(EtatMission.TERMINEE, dansUneHeure.getEtat());
            assertEquals(EtatMission.PLANIFIEE, dansDeuxHeures.getEtat());
            assertEquals(EtatMission.PLANIFIEE, dansTroisHeures.getEtat());
        }

        @Test
        @DisplayName("sans mission planifiée, rien n'est lancé")
        void rienALancer() {
            assertTrue(u.agence.lancerMissionSuivante(simulateur(1.0, 0.0)).isEmpty());
        }

        @Test
        @DisplayName("pendant la simulation, le programme principal consulte l'état et les opérateurs occupés")
        void etatPendantLaSimulation() throws Exception {
            Mission mission = u.planifier("Suivie", 100, u.mars, Set.of(u.opRover), Set.of(u.rover),
                    u.zones(u.mars, 0, 0, 1, 0, 2, 0));
            Future<?> futur = u.agence.lancerMissionSuivante(simulateur(1.0, 0.0, 200)).orElseThrow();

            assertEquals(EtatMission.EN_COURS, mission.getEtat());
            assertTrue(u.agence.getOperateursOccupes().contains(u.opRover));
            assertEquals(EtatEngin.EN_MISSION, u.rover.getEtat());

            futur.get(5, TimeUnit.SECONDS);
            assertEquals(EtatMission.TERMINEE, mission.getEtat());
            assertTrue(u.agence.getOperateursDisponibles().contains(u.opRover));
            assertEquals(EtatEngin.DISPONIBLE, u.rover.getEtat());
        }

        @Test
        @DisplayName("l'attente du rapport a un délai maximal")
        void delaiMaximal() throws Exception {
            u.planifier("Lente", 100, u.mars, Set.of(u.opRover), Set.of(u.rover), u.zones(u.mars, 0, 0, 1, 0, 2, 0, 3, 0));
            Future<?> futur = u.agence.lancerMissionSuivante(simulateur(1.0, 0.0, 300)).orElseThrow();
            assertThrows(TimeoutException.class, () -> futur.get(10, TimeUnit.MILLISECONDS));
            futur.get(5, TimeUnit.SECONDS);
        }

        @Test
        @DisplayName("la durée suit la formule : zones × temps par zone ÷ nombre d'engins")
        void dureeDeSimulation() throws Exception {
            // 4 zones × 100 ms ÷ 2 engins = 200 ms au minimum
            u.planifier("Chronométrée", 100, u.mars, Set.of(u.opPolyvalent), Set.of(u.rover, u.drone),
                    u.zones(u.mars, 0, 0, 1, 0, 2, 0, 3, 0));
            long debut = System.nanoTime();
            lancerEtAttendre(simulateur(1.0, 0.0, 100));
            long dureeMs = (System.nanoTime() - debut) / 1_000_000;
            assertTrue(dureeMs >= 190, "durée mesurée : " + dureeMs + " ms");
        }
    }

    // =====================================================================================
    @Nested
    @DisplayName("5. Simulation et exploration")
    class Exploration {

        @Test
        @DisplayName("un rover prélève un échantillon dans chaque zone explorée")
        void roverPreleve() throws Exception {
            Mission mission = u.planifier("Forage", 100, u.mars, Set.of(u.opRover), Set.of(u.rover),
                    u.zones(u.mars, 0, 0, 1, 0, 2, 0));
            lancerEtAttendre(simulateur(1.0, 0.0));
            RapportMission rapport = mission.getRapport();
            assertEquals(3, rapport.getNbZonesExplorees());
            assertEquals(3, rapport.getNbEchantillons());
            assertTrue(rapport.isReussite());
            for (ResultatExploration r : mission.getResultats()) {
                assertEquals(TypeActionExploration.PRELEVEMENT, r.action());
                assertNotNull(r.echantillon());
                assertTrue(r.echantillon().masse() > 0);
            }
        }

        @Test
        @DisplayName("un drone cartographie sans prélever")
        void droneCartographie() throws Exception {
            Mission mission = u.planifier("Cartes", 100, u.mars, Set.of(u.opDrone), Set.of(u.drone),
                    u.zones(u.mars, 0, 0, 1, 0));
            lancerEtAttendre(simulateur(1.0, 0.0));
            assertEquals(2, mission.getRapport().getNbZonesExplorees());
            assertEquals(0, mission.getRapport().getNbEchantillons());
            mission.getResultats().forEach(r -> {
                assertEquals(TypeActionExploration.CARTOGRAPHIE, r.action());
                assertNull(r.echantillon());
            });
        }

        @Test
        @DisplayName("si aucune zone n'est explorée, la mission échoue mais produit quand même son rapport")
        void missionRatee() throws Exception {
            Mission mission = u.planifier("Tempête", 100, u.mars, Set.of(u.opRover), Set.of(u.rover),
                    u.zones(u.mars, 0, 0, 1, 0));
            lancerEtAttendre(simulateur(0.0, 0.0));
            assertEquals(EtatMission.TERMINEE, mission.getEtat());
            assertFalse(mission.getRapport().isReussite());
            assertEquals(0, mission.getRapport().getNbZonesExplorees());
            assertEquals(0.0, u.mars.tauxExploration());
        }

        @Test
        @DisplayName("une zone déjà explorée par un rover ne l'est pas une 2e fois, sauf confirmation explicite")
        void reexploration() throws Exception {
            Set<Zone> memesZones = u.zones(u.mars, 0, 0, 1, 0);
            SimulateurMission fiable = simulateur(1.0, 0.0);

            u.planifier("Premier passage", 100, u.mars, Set.of(u.opRover), Set.of(u.rover), memesZones);
            lancerEtAttendre(fiable);

            Mission sansConfirmation = u.planifier("Sans confirmation", 100, u.mars,
                    Set.of(u.opRover), Set.of(u.rover), memesZones);
            lancerEtAttendre(fiable);
            assertEquals(0, sansConfirmation.getRapport().getNbZonesExplorees(), "zones ignorées");
            assertFalse(sansConfirmation.getRapport().isReussite());

            Mission avecConfirmation = u.planifier("Avec confirmation", 100, u.mars,
                    Set.of(u.opRover), Set.of(u.rover), memesZones);
            memesZones.forEach(z -> avecConfirmation.confirmerReexploration(z, Rover.class));
            lancerEtAttendre(fiable);
            assertEquals(2, avecConfirmation.getRapport().getNbZonesExplorees());
            memesZones.forEach(z -> assertEquals(2, z.getNombreExplorationsPar(Rover.class)));
        }

        @Test
        @DisplayName("même graine, même monde : exactement le même résultat")
        void reproductible() throws Exception {
            List<Position> premier = explorerAvecHasard(new Univers());
            List<Position> second = explorerAvecHasard(new Univers());
            assertFalse(premier.isEmpty(), "le test doit porter sur au moins une zone explorée");
            assertEquals(premier, second);
        }

        /** Mission identique dans un univers neuf, avec 50 % de chances d'explorer chaque zone. */
        private List<Position> explorerAvecHasard(Univers univers) throws Exception {
            Mission mission = univers.planifier("Hasard", 100, univers.mars, Set.of(univers.opPolyvalent),
                    Set.of(univers.rover, univers.drone),
                    univers.zones(univers.mars, 0, 0, 1, 0, 2, 0, 0, 1, 1, 1, 2, 1, 0, 2, 1, 2));
            univers.agence.lancerMissionSuivante(simulateur(0.5, 0.5)).orElseThrow().get(5, TimeUnit.SECONDS);
            return mission.getResultats().stream().map(r -> r.zone().getPosition())
                    .sorted((a, b) -> a.y() != b.y() ? a.y() - b.y() : a.x() - b.x()).toList();
        }
    }

    // =====================================================================================
    @Nested
    @DisplayName("6. Listes et statistiques")
    class Listes {

        @Test
        @DisplayName("missions terminées : de la plus chère à la moins chère")
        void termineesParBudget() throws Exception {
            u.planifier("Petite", 500, u.mars, Set.of(u.opRover), Set.of(u.rover), u.zones(u.mars, 0, 0));
            u.planifier("Grosse", 3000, u.mars, Set.of(u.opRover), Set.of(u.rover), u.zones(u.mars, 1, 0));
            u.planifier("Moyenne", 1500, u.mars, Set.of(u.opRover), Set.of(u.rover), u.zones(u.mars, 2, 0));
            SimulateurMission fiable = simulateur(1.0, 0.0);
            for (int i = 0; i < 3; i++) lancerEtAttendre(fiable);
            assertEquals(List.of("Grosse", "Moyenne", "Petite"),
                    u.agence.getMissionsTermineesParBudget().stream().map(Mission::getNom).toList());
        }

        @Test
        @DisplayName("zones explorées : intérêt décroissant, puis coordonnées")
        void zonesTriees() throws Exception {
            u.planifier("Balayage", 100, u.mars, Set.of(u.opRover), Set.of(u.rover),
                    u.zones(u.mars, 0, 0, 1, 0, 2, 0, 3, 0, 0, 1, 1, 1, 2, 1, 3, 1));
            lancerEtAttendre(simulateur(1.0, 0.0));
            List<Zone> triees = u.agence.getZonesExploreesParInteret(u.mars);
            assertEquals(8, triees.size());
            for (int i = 1; i < triees.size(); i++) {
                Zone avant = triees.get(i - 1), apres = triees.get(i);
                assertTrue(avant.getInteretScientifique() >= apres.getInteretScientifique());
                if (avant.getInteretScientifique() == apres.getInteretScientifique()) {
                    Position a = avant.getPosition(), b = apres.getPosition();
                    assertTrue(a.y() < b.y() || (a.y() == b.y() && a.x() < b.x()));
                }
            }
        }

        @Test
        @DisplayName("échantillons d'une mission regroupés par type")
        void echantillonsParType() throws Exception {
            Mission mission = u.planifier("Collecte", 100, u.mars, Set.of(u.opRover), Set.of(u.rover),
                    u.zones(u.mars, 0, 0, 1, 0, 2, 0, 3, 0, 0, 1, 1, 1));
            lancerEtAttendre(simulateur(1.0, 0.0));
            Map<TypeEchantillon, List<Echantillon>> parType = u.agence.getEchantillonsParType(mission);
            assertEquals(EnumSet.allOf(TypeEchantillon.class), parType.keySet(), "tous les types sont présents");
            parType.forEach((type, liste) -> liste.forEach(e -> assertEquals(type, e.type())));
            assertEquals(mission.getRapport().getNbEchantillons(),
                    parType.values().stream().mapToInt(List::size).sum());
        }

        @Test
        @DisplayName("taux d'exploration d'un corps céleste = zones explorées ÷ zones totales")
        void tauxExploration() throws Exception {
            u.planifier("Quart", 100, u.mars, Set.of(u.opRover), Set.of(u.rover), u.zones(u.mars, 0, 0, 1, 0, 2, 0, 3, 0));
            lancerEtAttendre(simulateur(1.0, 0.0));
            assertEquals(25.0, u.mars.tauxExploration(), 0.001); // 4 zones sur 16
        }
    }

    // =====================================================================================
    @Nested
    @DisplayName("7. Persistance des rapports (JPA / H2)")
    class Persistance {

        @Test
        @DisplayName("le rapport est archivé automatiquement et retrouvé par corps céleste")
        void rapportArchive() throws Exception {
            String nomUnique = "Titan-" + System.nanoTime();   // la base garde les exécutions précédentes
            try (RapportMissionRepository repository = new RapportMissionRepository()) {
                u = new Univers(new AgenceSpatiale(repository::enregistrer), nomUnique);
                Mission mission = u.planifier("Archivée", 4200, u.mars, Set.of(u.opRover), Set.of(u.rover),
                        u.zones(u.mars, 0, 0, 1, 0));
                lancerEtAttendre(simulateur(1.0, 0.0));

                List<RapportMission> trouves = repository.trouverParCorpsCeleste(nomUnique);
                assertEquals(1, trouves.size());
                RapportMission archive = trouves.get(0);
                assertNotNull(archive.getId(), "identifiant généré par JPA");
                assertEquals("Archivée", archive.getNomMission());
                assertEquals(mission.getRapport().getNbZonesExplorees(), archive.getNbZonesExplorees());
                assertEquals(mission.getRapport().getNbEchantillons(), archive.getNbEchantillons());
                assertEquals(4200, archive.getBudget());
                assertTrue(archive.isReussite());
                assertTrue(repository.trouverTous().size() >= 1);
            }
        }
    }

    // =====================================================================================
    /**
     * Section 8 : tous les cas limites, y compris les plus « bêtes ».
     * Chaque validation, chaque message d'erreur et chaque accesseur est appelé au moins une fois.
     */
    @Nested
    @DisplayName("8. Tous les cas limites (même les plus bêtes)")
    class CasLimites {

        private final LocalDateTime maintenant = LocalDateTime.now();

        // ------------------------------------------------------------------ personnes
        @Nested
        @DisplayName("8.1 Personnes")
        class LimitesPersonnes {

            @Test
            @DisplayName("chaque champ d'une personne est obligatoire")
            void champsObligatoires() {
                assertAll(
                        () -> assertThrows(IllegalArgumentException.class,
                                () -> new DirecteurMission(0, "N", "P", Genre.AUTRE, "06")),
                        () -> assertThrows(IllegalArgumentException.class,
                                () -> new DirecteurMission(-5, "N", "P", Genre.AUTRE, "06")),
                        () -> assertThrows(IllegalArgumentException.class,
                                () -> new DirecteurMission(1, "   ", "P", Genre.AUTRE, "06")),
                        () -> assertThrows(IllegalArgumentException.class,
                                () -> new DirecteurMission(1, "N", null, Genre.AUTRE, "06")),
                        () -> assertThrows(NullPointerException.class,
                                () -> new DirecteurMission(1, "N", "P", null, "06")),
                        () -> assertThrows(IllegalArgumentException.class,
                                () -> new DirecteurMission(1, "N", "P", Genre.AUTRE, "")));
            }

            @Test
            @DisplayName("les espaces autour du nom sont retirés, et les accesseurs renvoient les bonnes valeurs")
            void accesseursPersonne() {
                DirecteurMission d = new DirecteurMission(7, "  Martin ", " Alice", Genre.FEMININ, " 0611 ");
                assertAll(
                        () -> assertEquals(7, d.getId()),
                        () -> assertEquals("Martin", d.getNom()),
                        () -> assertEquals("Alice", d.getPrenom()),
                        () -> assertEquals(Genre.FEMININ, d.getGenre()),
                        () -> assertEquals("0611", d.getTelephone()));
            }

            @Test
            @DisplayName("le téléphone peut changer, mais pas devenir vide")
            void changerTelephone() {
                u.opRover.setTelephone("0799999999");
                assertEquals("0799999999", u.opRover.getTelephone());
                assertThrows(IllegalArgumentException.class, () -> u.opRover.setTelephone("  "));
                assertEquals("0799999999", u.opRover.getTelephone(), "l'ancienne valeur est conservée");
            }

            @Test
            @DisplayName("opérateur : compétences nulles refusées, liste de compétences non modifiable")
            void operateurCompetences() {
                assertThrows(IllegalArgumentException.class,
                        () -> new Operateur(80, "N", "P", Genre.AUTRE, "06", null));
                assertTrue(u.opRover.possedeCompetence(Competence.GEOLOGIE));
                assertFalse(u.opRover.possedeCompetence(Competence.ENERGIE));
                assertThrows(UnsupportedOperationException.class,
                        () -> u.opRover.getCompetences().add(Competence.ENERGIE));
            }

            @Test
            @DisplayName("opérateur : pas de mission nulle, pas deux missions, pas de cadet nul")
            void operateurAffectations() {
                Mission mission = new Mission("Directe", maintenant, 1, u.mars, u.directeur,
                        Set.of(u.opRover), Set.of(u.rover), u.zones(u.mars, 0, 0));
                assertNull(u.opRover.getMissionEnCours());
                assertThrows(IllegalArgumentException.class, () -> u.opRover.affecterMission(null));
                u.opRover.affecterMission(mission);
                assertSame(mission, u.opRover.getMissionEnCours());
                assertThrows(IllegalStateException.class, () -> u.opRover.affecterMission(mission));
                u.opRover.libererMission();
                assertTrue(u.opRover.estDisponible());
                assertThrows(IllegalArgumentException.class, () -> u.opRover.ajouterCadet(null));
            }

            @Test
            @DisplayName("cadet : redonner le même tuteur ne change rien, un tuteur nul est refusé")
            void cadetMemeTuteur() {
                Cadet emma = new Cadet(20, "Roux", "Emma", Genre.FEMININ, "06", u.opRover);
                u.agence.ajouterPersonne(emma);
                emma.changerTuteur(u.opRover);
                assertSame(u.opRover, emma.getTuteur());
                assertEquals(1, u.opRover.getCadetsEncadres().size());
                assertThrows(NullPointerException.class, () -> emma.changerTuteur(null));
                assertFalse(emma.peutEtrePromu());
            }

            @Test
            @DisplayName("directeur : pas de mission nulle, et la liste de ses missions est consultable")
            void directeurMissions() {
                assertThrows(IllegalArgumentException.class, () -> u.directeur.ajouterMission(null));
                assertTrue(u.directeur.getMissionsDirigees().isEmpty());
                Mission m = u.planifier("Dirigée", 10, u.mars, Set.of(u.opRover), Set.of(u.rover), u.zones(u.mars, 0, 0));
                assertEquals(Set.of(m), u.directeur.getMissionsDirigees());
                assertEquals(0, u.directeur.calculerBudgetMissionsReussies(), "pas encore réussie");
            }
        }

        // ------------------------------------------------------------------ engins
        @Nested
        @DisplayName("8.2 Engins")
        class LimitesEngins {

            @Test
            @DisplayName("un engin doit avoir un id positif, un nom, une position et une résistance")
            void champsEngin() {
                Position p = new Position(0, 0);
                assertAll(
                        () -> assertThrows(IllegalArgumentException.class, () -> new Rover(0, "R", p, NiveauDanger.FAIBLE)),
                        () -> assertThrows(IllegalArgumentException.class, () -> new Rover(1, " ", p, NiveauDanger.FAIBLE)),
                        () -> assertThrows(IllegalArgumentException.class, () -> new Drone(1, null, p, NiveauDanger.FAIBLE)),
                        () -> assertThrows(NullPointerException.class, () -> new Drone(1, "D", null, NiveauDanger.FAIBLE)),
                        () -> assertThrows(NullPointerException.class, () -> new Rover(1, "R", p, null)));
            }

            @Test
            @DisplayName("accesseurs d'un engin neuf")
            void accesseursEngin() {
                assertAll(
                        () -> assertEquals(101, u.rover.getId()),
                        () -> assertEquals("Curiosity", u.rover.getNom()),
                        () -> assertEquals(new Position(0, 0), u.rover.getPosition()),
                        () -> assertEquals(EtatEngin.DISPONIBLE, u.rover.getEtat()),
                        () -> assertEquals(NiveauDanger.EXTREME, u.rover.getResistanceDanger()),
                        () -> assertNull(u.rover.getMissionEnCours()),
                        () -> assertFalse(u.rover.necessiteAtmosphere()),
                        () -> assertTrue(u.drone.necessiteAtmosphere()),
                        () -> assertEquals(Competence.PILOTAGE_ROVER, u.rover.competenceRequise()),
                        () -> assertEquals(Competence.PILOTAGE_DRONE, u.drone.competenceRequise()));
            }

            @Test
            @DisplayName("on ne répare pas un engin encore affecté à une mission")
            void reparerEnginAffecte() {
                Mission m = new Mission("Panne en route", maintenant, 1, u.mars, u.directeur,
                        Set.of(u.opRover), Set.of(u.rover), u.zones(u.mars, 0, 0));
                u.rover.affecterMission(m);
                assertSame(m, u.rover.getMissionEnCours());
                u.rover.mettreEnPanne();
                assertThrows(IllegalStateException.class, u.rover::remettreEnService);
                u.rover.libererMission();
                assertEquals(EtatEngin.EN_PANNE, u.rover.getEtat(), "libérer ne répare pas");
                u.rover.remettreEnService();
                assertTrue(u.rover.estDisponible());
            }

            @Test
            @DisplayName("affecter une mission nulle est refusé ; une zone nulle n'est jamais accessible")
            void valeursNulles() {
                assertThrows(NullPointerException.class, () -> u.rover.affecterMission(null));
                assertFalse(u.rover.peutAcceder(null));
                assertFalse(NiveauDanger.FAIBLE.estAccessibleAvec(null));
            }

            @Test
            @DisplayName("se déplacer change la position mais n'explore rien")
            void deplacementSansExploration() {
                Zone cible = u.mars.getCarte().getZone(new Position(2, 2));
                u.drone.deplacer(cible.getPosition());
                assertEquals(cible.getPosition(), u.drone.getPosition());
                assertFalse(cible.estExploree());
                assertThrows(NullPointerException.class, () -> u.drone.deplacer(null));
            }
        }

        // ------------------------------------------------------------------ monde
        @Nested
        @DisplayName("8.3 Monde : positions, zones, cartes, corps célestes")
        class LimitesMonde {

            @Test
            @DisplayName("une position ne peut pas être négative")
            void positionNegative() {
                assertThrows(IllegalArgumentException.class, () -> new Position(-1, 0));
                assertThrows(IllegalArgumentException.class, () -> new Position(0, -1));
                assertEquals(new Position(2, 3), new Position(2, 3), "deux positions égales sont égales");
            }

            @ParameterizedTest(name = "un intérêt de {0} est refusé")
            @ValueSource(ints = {-1, 11, 100})
            void interetInvalide(int interet) {
                assertThrows(IllegalArgumentException.class,
                        () -> new Zone(new Position(0, 0), TypeTerrain.PLAINE, interet));
            }

            @Test
            @DisplayName("zone : valeurs obligatoires, danger FAIBLE par défaut, accesseurs")
            void zoneChamps() {
                Zone z = new Zone(new Position(1, 1), TypeTerrain.GLACE, 4);
                assertAll(
                        () -> assertEquals(NiveauDanger.FAIBLE, z.getNiveauDanger()),
                        () -> assertEquals(TypeTerrain.GLACE, z.getTypeTerrain()),
                        () -> assertEquals(4, z.getInteretScientifique()),
                        () -> assertTrue(z.getHistoriqueExplorations().isEmpty()),
                        () -> assertThrows(NullPointerException.class, () -> new Zone(null, TypeTerrain.GLACE, 4)),
                        () -> assertThrows(NullPointerException.class, () -> new Zone(new Position(0, 0), null, 4)),
                        () -> assertThrows(NullPointerException.class,
                                () -> new Zone(new Position(0, 0), TypeTerrain.GLACE, 4, null)));
            }

            @Test
            @DisplayName("l'intérêt monte avec les découvertes mais plafonne à 10, et ne baisse jamais")
            void interetPlafonne() {
                Zone z = new Zone(new Position(0, 0), TypeTerrain.CRATERE, 8);
                z.augmenterInteretScientifique(0);
                assertEquals(8, z.getInteretScientifique());
                z.augmenterInteretScientifique(5);
                assertEquals(10, z.getInteretScientifique());
                assertThrows(IllegalArgumentException.class, () -> z.augmenterInteretScientifique(-1));
            }

            @Test
            @DisplayName("l'historique d'une zone compte les explorations et n'est pas modifiable de l'extérieur")
            void historiqueZone() {
                Zone z = new Zone(new Position(0, 0), TypeTerrain.PLAINE, 1);
                z.enregistrerExploration(Rover.class);
                z.enregistrerExploration(Rover.class);
                assertEquals(2, z.getNombreExplorationsPar(Rover.class));
                assertEquals(0, z.getNombreExplorationsPar(Drone.class));
                assertEquals(Map.of(Rover.class, 2), z.getHistoriqueExplorations());
                assertThrows(UnsupportedOperationException.class,
                        () -> z.getHistoriqueExplorations().put(Drone.class, 1));
                assertThrows(NullPointerException.class, () -> z.enregistrerExploration(null));
            }

            @Test
            @DisplayName("une carte doit être non vide, rectangulaire, sans trou, et chaque zone à sa place")
            void carteInvalide() {
                Zone a = new Zone(new Position(0, 0), TypeTerrain.PLAINE, 1);
                Zone b = new Zone(new Position(1, 0), TypeTerrain.PLAINE, 1);
                Zone c = new Zone(new Position(0, 1), TypeTerrain.PLAINE, 1);
                assertAll(
                        () -> assertThrows(NullPointerException.class, () -> new Carte(null)),
                        () -> assertThrows(IllegalArgumentException.class, () -> new Carte(new Zone[0][0])),
                        () -> assertThrows(IllegalArgumentException.class, () -> new Carte(new Zone[][]{null})),
                        () -> assertThrows(IllegalArgumentException.class, () -> new Carte(new Zone[][]{{}})),
                        () -> assertThrows(IllegalArgumentException.class, () -> new Carte(new Zone[][]{{a, b}, {c}})),
                        () -> assertThrows(IllegalArgumentException.class, () -> new Carte(new Zone[][]{{a, b}, null})),
                        () -> assertThrows(NullPointerException.class, () -> new Carte(new Zone[][]{{a, null}})),
                        () -> assertThrows(IllegalArgumentException.class, () -> new Carte(new Zone[][]{{b}})));
            }

            @Test
            @DisplayName("carte : dimensions, accès hors limites, appartenance d'une zone")
            void carteAcces() {
                Carte carte = u.mars.getCarte();
                assertEquals(4, carte.getLargeur());
                assertEquals(4, carte.getHauteur());
                assertEquals(16, carte.getZones().size());
                assertThrows(IndexOutOfBoundsException.class, () -> carte.getZone(new Position(4, 0)));
                assertThrows(IndexOutOfBoundsException.class, () -> carte.getZone(new Position(0, 4)));
                assertThrows(NullPointerException.class, () -> carte.getZone(null));
                assertFalse(carte.contient(null));
                assertFalse(carte.contient(u.lune.getCarte().getZone(new Position(0, 0))), "zone de la Lune");
                assertFalse(carte.contient(new Zone(new Position(9, 9), TypeTerrain.PLAINE, 1)), "hors limites");
                assertThrows(UnsupportedOperationException.class, () -> carte.getZones().clear());
            }

            @Test
            @DisplayName("corps céleste : nom obligatoire, carte obligatoire, atmosphère")
            void corpsCeleste() {
                Carte carte = u.lune.getCarte();
                assertThrows(IllegalArgumentException.class, () -> new CorpsCeleste(" ", true, carte));
                assertThrows(IllegalArgumentException.class, () -> new CorpsCeleste(null, true, carte));
                assertThrows(NullPointerException.class, () -> new CorpsCeleste("Europe", true, null));
                assertTrue(u.mars.possedeAtmosphere());
                assertFalse(u.lune.possedeAtmosphere());
                assertEquals("Mars", u.mars.getNom());
            }
        }

        // ------------------------------------------------------------------ exploration
        @Nested
        @DisplayName("8.4 Résultats et échantillons")
        class LimitesExploration {

            @Test
            @DisplayName("un échantillon a un type et une masse strictement positive")
            void echantillon() {
                assertAll(
                        () -> assertThrows(IllegalArgumentException.class, () -> new Echantillon(TypeEchantillon.ROCHE, 0)),
                        () -> assertThrows(IllegalArgumentException.class, () -> new Echantillon(TypeEchantillon.ROCHE, -2)),
                        () -> assertThrows(IllegalArgumentException.class, () -> new Echantillon(TypeEchantillon.ROCHE, Double.NaN)),
                        () -> assertThrows(NullPointerException.class, () -> new Echantillon(null, 1)),
                        () -> assertEquals(3.5, new Echantillon(TypeEchantillon.GLACE, 3.5).masse()));
            }

            @Test
            @DisplayName("un prélèvement a forcément un échantillon, une cartographie jamais")
            void resultatCoherent() {
                Zone z = u.mars.getCarte().getZone(new Position(0, 0));
                Echantillon e = new Echantillon(TypeEchantillon.POUSSIERE, 2);
                assertAll(
                        () -> assertThrows(IllegalArgumentException.class, () -> new ResultatExploration(
                                z, u.rover, TypeActionExploration.PRELEVEMENT, null, maintenant)),
                        () -> assertThrows(IllegalArgumentException.class, () -> new ResultatExploration(
                                z, u.drone, TypeActionExploration.CARTOGRAPHIE, e, maintenant)),
                        () -> assertThrows(NullPointerException.class, () -> new ResultatExploration(
                                null, u.rover, TypeActionExploration.PRELEVEMENT, e, maintenant)),
                        () -> assertThrows(NullPointerException.class, () -> new ResultatExploration(
                                z, null, TypeActionExploration.PRELEVEMENT, e, maintenant)),
                        () -> assertThrows(NullPointerException.class, () -> new ResultatExploration(
                                z, u.rover, null, e, maintenant)),
                        () -> assertThrows(NullPointerException.class, () -> new ResultatExploration(
                                z, u.rover, TypeActionExploration.PRELEVEMENT, e, null)));
            }
        }

        // ------------------------------------------------------------------ missions
        @Nested
        @DisplayName("8.5 Missions")
        class LimitesMissions {

            private Mission nouvelle(Set<Zone> zones) {
                return new Mission("Test", maintenant, 100, u.mars, u.directeur,
                        Set.of(u.opPolyvalent), Set.of(u.rover, u.drone), zones);
            }

            @Test
            @DisplayName("nom, budget, corps céleste et ensembles sont vérifiés à la création")
            void creationMission() {
                Set<Zone> z = u.zones(u.mars, 0, 0);
                Set<Operateur> avecNull = new java.util.HashSet<>();
                avecNull.add(null);
                assertAll(
                        () -> assertThrows(IllegalArgumentException.class, () -> new Mission(" ", maintenant, 1,
                                u.mars, u.directeur, Set.of(u.opRover), Set.of(u.rover), z)),
                        () -> assertThrows(IllegalArgumentException.class, () -> new Mission(null, maintenant, 1,
                                u.mars, u.directeur, Set.of(u.opRover), Set.of(u.rover), z)),
                        () -> assertThrows(IllegalArgumentException.class, () -> new Mission("M", maintenant, -1,
                                u.mars, u.directeur, Set.of(u.opRover), Set.of(u.rover), z)),
                        () -> assertThrows(IllegalArgumentException.class, () -> new Mission("M", maintenant, Double.NaN,
                                u.mars, u.directeur, Set.of(u.opRover), Set.of(u.rover), z)),
                        () -> assertThrows(NullPointerException.class, () -> new Mission("M", null, 1,
                                u.mars, u.directeur, Set.of(u.opRover), Set.of(u.rover), z)),
                        () -> assertThrows(NullPointerException.class, () -> new Mission("M", maintenant, 1,
                                null, u.directeur, Set.of(u.opRover), Set.of(u.rover), z)),
                        () -> assertThrows(IllegalArgumentException.class, () -> new Mission("M", maintenant, 1,
                                u.mars, u.directeur, null, Set.of(u.rover), z)),
                        () -> assertThrows(IllegalArgumentException.class, () -> new Mission("M", maintenant, 1,
                                u.mars, u.directeur, avecNull, Set.of(u.rover), z)));
            }

            @Test
            @DisplayName("une mission neuve est planifiée, sans résultat, et ses listes ne se modifient pas de l'extérieur")
            void missionNeuve() {
                Mission m = nouvelle(u.zones(u.mars, 0, 0));
                assertAll(
                        () -> assertEquals(EtatMission.PLANIFIEE, m.getEtat()),
                        () -> assertEquals(" Test ".trim(), m.getNom()),
                        () -> assertEquals(100, m.getBudget()),
                        () -> assertSame(u.mars, m.getCorpsCeleste()),
                        () -> assertNull(m.getRapport()),
                        () -> assertFalse(m.estReussie()),
                        () -> assertTrue(m.getResultats().isEmpty()),
                        () -> assertEquals(0.0, m.calculerTauxReussite()),
                        () -> assertThrows(UnsupportedOperationException.class, () -> m.getOperateurs().clear()),
                        () -> assertThrows(UnsupportedOperationException.class, () -> m.getEngins().clear()),
                        () -> assertThrows(UnsupportedOperationException.class, () -> m.getZonesObjectifs().clear()),
                        () -> assertThrows(UnsupportedOperationException.class, () -> m.getCadetsParticipants().clear()));
            }

            @Test
            @DisplayName("on ne termine pas une mission planifiée, on ne démarre pas deux fois")
            void transitionsInterdites() {
                Mission m = nouvelle(u.zones(u.mars, 0, 0));
                assertThrows(IllegalStateException.class, m::terminer);
                m.demarrer(null);                       // sans cadet : accepté
                assertEquals(EtatMission.EN_COURS, m.getEtat());
                assertThrows(IllegalStateException.class, () -> m.demarrer(Set.of()));
                m.terminer();
                assertThrows(IllegalStateException.class, m::terminer);
                assertThrows(IllegalStateException.class, () -> u.agence.verifierConditionsDemarrage(m));
            }

            @Test
            @DisplayName("un résultat incohérent est refusé (mission pas en cours, mauvaise zone, mauvais engin, mauvaise action)")
            void resultatsRefuses() {
                Zone z0 = u.mars.getCarte().getZone(new Position(0, 0));
                Zone horsObjectif = u.mars.getCarte().getZone(new Position(3, 0));
                Mission m = nouvelle(Set.of(z0));
                Echantillon e = new Echantillon(TypeEchantillon.ROCHE, 5);
                ResultatExploration valide = new ResultatExploration(z0, u.rover, TypeActionExploration.PRELEVEMENT, e, maintenant);

                assertThrows(IllegalStateException.class, () -> m.enregistrerResultat(valide), "mission pas démarrée");
                m.demarrer(Set.of());
                assertAll(
                        () -> assertThrows(NullPointerException.class, () -> m.enregistrerResultat(null)),
                        () -> assertThrows(IllegalArgumentException.class, () -> m.enregistrerResultat(new ResultatExploration(
                                horsObjectif, u.rover, TypeActionExploration.PRELEVEMENT, e, maintenant))),
                        () -> assertThrows(IllegalArgumentException.class, () -> m.enregistrerResultat(new ResultatExploration(
                                z0, u.petitRover, TypeActionExploration.PRELEVEMENT, e, maintenant))),
                        () -> assertThrows(IllegalArgumentException.class, () -> m.enregistrerResultat(new ResultatExploration(
                                z0, u.drone, TypeActionExploration.PRELEVEMENT, e, maintenant))),
                        () -> assertThrows(IllegalArgumentException.class, () -> m.enregistrerResultat(new ResultatExploration(
                                z0, u.rover, TypeActionExploration.CARTOGRAPHIE, null, maintenant))));
                m.enregistrerResultat(valide);
                assertThrows(IllegalStateException.class, () -> m.enregistrerResultat(valide), "2e passage sans confirmation");
                assertEquals(100.0, m.calculerTauxReussite());
            }

            @Test
            @DisplayName("annuler un démarrage : seulement une mission en cours qui n'a encore rien exploré")
            void annulerDemarrage() {
                Zone z0 = u.mars.getCarte().getZone(new Position(0, 0));
                Mission m = nouvelle(Set.of(z0));
                assertThrows(IllegalStateException.class, m::annulerDemarrage, "pas encore démarrée");
                m.demarrer(Set.of());
                m.annulerDemarrage();
                assertEquals(EtatMission.PLANIFIEE, m.getEtat());
                m.demarrer(Set.of());
                m.enregistrerResultat(new ResultatExploration(z0, u.drone, TypeActionExploration.CARTOGRAPHIE, null, maintenant));
                assertThrows(IllegalStateException.class, m::annulerDemarrage, "elle a déjà exploré une zone");
            }

            @Test
            @DisplayName("confirmer une réexploration : seulement sur une zone objectif déjà explorée, mission non terminée")
            void confirmationsRefusees() {
                Zone z0 = u.mars.getCarte().getZone(new Position(0, 0));
                Zone autre = u.mars.getCarte().getZone(new Position(1, 0));
                Mission m = nouvelle(Set.of(z0));
                assertAll(
                        () -> assertThrows(NullPointerException.class, () -> m.confirmerReexploration(null, Rover.class)),
                        () -> assertThrows(NullPointerException.class, () -> m.confirmerReexploration(z0, null)),
                        () -> assertThrows(IllegalArgumentException.class, () -> m.confirmerReexploration(autre, Rover.class)),
                        () -> assertThrows(IllegalArgumentException.class, () -> m.confirmerReexploration(z0, Rover.class),
                                "zone jamais explorée"));
                z0.enregistrerExploration(Rover.class);
                m.confirmerReexploration(z0, Rover.class);
                assertTrue(m.reexplorationAutorisee(z0, Rover.class));
                assertFalse(m.reexplorationAutorisee(z0, Drone.class));
                m.demarrer(Set.of());
                m.terminer();
                assertThrows(IllegalStateException.class, () -> m.confirmerReexploration(z0, Rover.class));
            }
        }

        // ------------------------------------------------------------------ agence
        @Nested
        @DisplayName("8.6 Agence spatiale")
        class LimitesAgence {

            @Test
            @DisplayName("pas de doublon d'engin ni de corps céleste, pas de valeur nulle")
            void doublons() {
                assertAll(
                        () -> assertThrows(IllegalArgumentException.class,
                                () -> u.agence.ajouterEngin(new Rover(101, "Clone", new Position(0, 0), NiveauDanger.FAIBLE))),
                        () -> assertThrows(IllegalArgumentException.class,
                                () -> u.agence.ajouterCorpsCeleste(new CorpsCeleste("Mars", true, u.lune.getCarte()))),
                        () -> assertThrows(NullPointerException.class, () -> u.agence.ajouterPersonne(null)),
                        () -> assertThrows(NullPointerException.class, () -> u.agence.ajouterEngin(null)),
                        () -> assertThrows(NullPointerException.class, () -> u.agence.ajouterCorpsCeleste(null)),
                        () -> assertThrows(NullPointerException.class, () -> u.agence.planifierMission(null)),
                        () -> assertThrows(NullPointerException.class, () -> u.agence.lancerMissionSuivante(null)));
            }

            @Test
            @DisplayName("planifier : mission déjà démarrée, déjà planifiée, corps ou engin inconnu → refus")
            void planificationsRefusees() {
                Mission planifiee = u.planifier("Une fois", 1, u.mars, Set.of(u.opRover), Set.of(u.rover), u.zones(u.mars, 0, 0));
                Mission demarree = new Mission("Démarrée", maintenant, 1, u.mars, u.directeur,
                        Set.of(u.opRover), Set.of(u.rover), u.zones(u.mars, 0, 0));
                demarree.demarrer(Set.of());
                CorpsCeleste inconnu = new CorpsCeleste("Europe", false, u.lune.getCarte());
                Rover roverInconnu = new Rover(999, "Fantôme", new Position(0, 0), NiveauDanger.EXTREME);
                assertAll(
                        () -> assertThrows(IllegalArgumentException.class, () -> u.agence.planifierMission(planifiee)),
                        () -> assertThrows(IllegalArgumentException.class, () -> u.agence.planifierMission(demarree)),
                        () -> assertThrows(IllegalArgumentException.class, () -> u.agence.planifierMission(new Mission("Europe",
                                maintenant, 1, inconnu, u.directeur, Set.of(u.opRover), Set.of(u.rover), u.zones(u.lune, 0, 0)))),
                        () -> assertThrows(IllegalArgumentException.class, () -> u.agence.planifierMission(new Mission("Fantôme",
                                maintenant, 1, u.mars, u.directeur, Set.of(u.opRover), Set.of(roverInconnu), u.zones(u.mars, 0, 0)))));
            }

            @Test
            @DisplayName("promotion refusée : cadet pas prêt, cadet inconnu, tuteur en mission")
            void promotionsRefusees() throws Exception {
                Cadet pasPret = new Cadet(20, "Roux", "Emma", Genre.FEMININ, "06", u.opRover);
                u.agence.ajouterPersonne(pasPret);
                assertThrows(IllegalStateException.class, () -> u.agence.promouvoirCadet(pasPret));
                assertThrows(NullPointerException.class, () -> u.agence.promouvoirCadet(null));

                Cadet inconnu = new Cadet(21, "Blanc", "Hugo", Genre.MASCULIN, "06", u.opRover);
                for (int i = 0; i < 3; i++) inconnu.enregistrerMissionReussie();
                assertThrows(IllegalArgumentException.class, () -> u.agence.promouvoirCadet(inconnu));

                Cadet pret = new Cadet(22, "Noir", "Léa", Genre.FEMININ, "06", u.opDrone);
                u.agence.ajouterPersonne(pret);
                for (int i = 0; i < 3; i++) pret.enregistrerMissionReussie();
                u.planifier("Occupe le tuteur", 1, u.mars, Set.of(u.opDrone), Set.of(u.drone), u.zones(u.mars, 0, 0, 1, 0));
                Future<?> f = u.agence.lancerMissionSuivante(simulateur(1.0, 0.0, 300)).orElseThrow();
                assertThrows(IllegalStateException.class, () -> u.agence.promouvoirCadet(pret), "tuteur en mission");
                f.get(5, TimeUnit.SECONDS);
            }

            @Test
            @DisplayName("changer de tuteur : cadet et tuteur doivent être enregistrés")
            void changerTuteurInconnu() {
                Cadet emma = new Cadet(20, "Roux", "Emma", Genre.FEMININ, "06", u.opRover);
                u.agence.ajouterPersonne(emma);
                Operateur inconnu = new Operateur(90, "X", "Y", Genre.AUTRE, "06", Set.of(Competence.ENERGIE));
                assertThrows(IllegalArgumentException.class, () -> u.agence.changerTuteur(emma, inconnu));
                assertThrows(NullPointerException.class, () -> u.agence.changerTuteur(null, u.opDrone));
                assertThrows(NullPointerException.class, () -> u.agence.changerTuteur(emma, null));
            }

            @Test
            @DisplayName("listes de l'agence : triées, complètes, non modifiables ; corps inconnu refusé")
            void listesAgence() {
                assertEquals(List.of(101, 102, 103), u.agence.getEngins().stream().map(Engin::getId).toList());
                assertEquals(List.of("Lune", "Mars"), u.agence.getCorpsCelestes().stream().map(CorpsCeleste::getNom).toList());
                assertEquals(List.of(1, 10, 11, 12), u.agence.getPersonnes().stream().map(Personne::getId).toList());
                assertTrue(u.agence.getMissions().isEmpty());
                assertTrue(u.agence.getMissionsPlanifiees().isEmpty());
                assertTrue(u.agence.getMissionsTermineesParBudget().isEmpty());
                assertThrows(UnsupportedOperationException.class, () -> u.agence.getMissions().add(null));
                CorpsCeleste inconnu = new CorpsCeleste("Titan", true, u.lune.getCarte());
                assertThrows(IllegalArgumentException.class, () -> u.agence.getZonesExploreesParInteret(inconnu));
                assertEquals(3, u.agence.getEnginsParEtat().get(EtatEngin.DISPONIBLE).size());
                assertEquals(3, u.agence.getOperateursDisponibles().size());
                assertTrue(u.agence.getOperateursOccupes().isEmpty());
            }

            @Test
            @DisplayName("si le simulateur refuse la mission, tout est remis en état et la mission peut repartir")
            void simulateurFerme() throws Exception {
                Mission m = u.planifier("Refusée", 1, u.mars, Set.of(u.opRover), Set.of(u.rover), u.zones(u.mars, 0, 0));
                SimulateurMission ferme = simulateur(1.0, 0.0);
                ferme.close();
                assertThrows(java.util.concurrent.RejectedExecutionException.class,
                        () -> u.agence.lancerMissionSuivante(ferme));
                assertEquals(EtatMission.PLANIFIEE, m.getEtat(), "la mission n'est pas bloquée « en cours »");
                assertTrue(u.opRover.estDisponible());
                assertTrue(u.rover.estDisponible());
                lancerEtAttendre(simulateur(1.0, 0.0));
                assertEquals(EtatMission.TERMINEE, m.getEtat());
            }
        }

        // ------------------------------------------------------------------ simulation
        @Nested
        @DisplayName("8.7 Simulation : réglages et incidents")
        class LimitesSimulation {

            @Test
            @DisplayName("réglages invalides refusés ; réglages par défaut cohérents")
            void configuration() {
                assertAll(
                        () -> assertThrows(IllegalArgumentException.class, () -> new ConfigurationSimulation(-1, 0.5, 0.5, 0.5, 1, 1)),
                        () -> assertThrows(IllegalArgumentException.class, () -> new ConfigurationSimulation(1, 1.5, 0.5, 0.5, 1, 1)),
                        () -> assertThrows(IllegalArgumentException.class, () -> new ConfigurationSimulation(1, 0.5, -0.1, 0.5, 1, 1)),
                        () -> assertThrows(IllegalArgumentException.class, () -> new ConfigurationSimulation(1, 0.5, 0.5, Double.NaN, 1, 1)),
                        () -> assertThrows(IllegalArgumentException.class, () -> new ConfigurationSimulation(1, 0.5, 0.5, 0.5, 1, 0)),
                        () -> assertThrows(NullPointerException.class, () -> new SimulateurMission(null)));
                ConfigurationSimulation defaut = ConfigurationSimulation.parDefaut();
                assertEquals(AgenceSpatiale.MAX_MISSIONS_SIMULTANEES, defaut.nombreThreads());
                assertEquals(0.80, defaut.probabiliteExploration());
                assertEquals(0.10, defaut.probabilitePanne());
            }

            @Test
            @DisplayName("lancer une simulation sans mission ou sans fonction de fin est refusé")
            void lancementSansArgument() {
                SimulateurMission s = simulateur(1.0, 0.0);
                Mission m = new Mission("X", maintenant, 1, u.mars, u.directeur, Set.of(u.opRover), Set.of(u.rover), u.zones(u.mars, 0, 0));
                assertThrows(NullPointerException.class, () -> s.lancerSimulation(null, fin -> { }));
                assertThrows(NullPointerException.class, () -> s.lancerSimulation(m, null));
            }

            @Test
            @DisplayName("découverte de vie : l'intérêt de la zone explorée passe à 10")
            void decouverteDeVie() throws Exception {
                Zone z = u.mars.getCarte().getZone(new Position(1, 0));   // intérêt de départ : 3
                assertTrue(z.getInteretScientifique() < 10);
                u.planifier("Vie !", 1, u.mars, Set.of(u.opRover), Set.of(u.rover), Set.of(z));
                SimulateurMission avecVie = new SimulateurMission(new ConfigurationSimulation(10, 1.0, 0.0, 1.0, 42L, 3));
                simulateurs.add(avecVie);
                lancerEtAttendre(avecVie);
                assertEquals(10, z.getInteretScientifique());
            }

            @Test
            @DisplayName("mission annulée en plein vol : elle est clôturée et ses ressources libérées")
            void annulation() throws Exception {
                Mission m = u.planifier("Annulée", 1, u.mars, Set.of(u.opRover), Set.of(u.rover), u.zones(u.mars, 0, 0, 1, 0, 2, 0));
                Future<?> f = u.agence.lancerMissionSuivante(simulateur(1.0, 0.0, 500)).orElseThrow();
                assertTrue(f.cancel(true));                              // interrompt le thread de simulation
                assertThrows(java.util.concurrent.CancellationException.class, f::get);
                attendreFin(m);
                assertEquals(0, m.getRapport().getNbZonesExplorees(), "interrompue avant toute exploration");
                assertTrue(u.opRover.estDisponible());
                assertTrue(u.rover.estDisponible());
            }

            @Test
            @DisplayName("erreur pendant la simulation : la mission est quand même clôturée, l'erreur remonte au main")
            void erreurPendantLaSimulation() throws Exception {
                Mission m = u.planifier("Accident", 1, u.mars, Set.of(u.opRover), Set.of(u.rover), u.zones(u.mars, 0, 0));
                Future<?> f = u.agence.lancerMissionSuivante(simulateur(1.0, 0.0, 300)).orElseThrow();
                u.rover.mettreEnPanne();                 // panne soudaine : le rover ne peut plus se déplacer
                var erreur = assertThrows(java.util.concurrent.ExecutionException.class, () -> f.get(5, TimeUnit.SECONDS));
                assertInstanceOf(IllegalStateException.class, erreur.getCause());
                assertEquals(EtatMission.TERMINEE, m.getEtat());
                assertNotNull(m.getRapport());
                assertTrue(u.opRover.estDisponible());
                assertEquals(EtatEngin.EN_PANNE, u.rover.getEtat());
            }

            @Test
            @DisplayName("fermer le simulateur alors que le programme est interrompu : arrêt immédiat, rien ne reste bloqué")
            void fermetureInterrompue() throws Exception {
                Mission m = u.planifier("Coupée", 1, u.mars, Set.of(u.opRover), Set.of(u.rover), u.zones(u.mars, 0, 0, 1, 0));
                SimulateurMission s = simulateur(1.0, 0.0, 2000);
                u.agence.lancerMissionSuivante(s).orElseThrow();
                Thread.currentThread().interrupt();
                s.close();                                // ne doit pas attendre 30 s
                assertTrue(Thread.interrupted(), "le signal d'interruption est conservé (puis effacé ici)");
                attendreFin(m);
                assertTrue(u.rover.estDisponible());
            }

            private void attendreFin(Mission m) throws InterruptedException {
                for (int i = 0; i < 100 && m.getEtat() != EtatMission.TERMINEE; i++) Thread.sleep(50);
                assertEquals(EtatMission.TERMINEE, m.getEtat());
                for (int i = 0; i < 100 && !u.rover.estDisponible() && u.rover.getEtat() != EtatEngin.EN_PANNE; i++) Thread.sleep(50);
            }
        }

        // ------------------------------------------------------------------ rapport et persistance
        @Nested
        @DisplayName("8.8 Rapport de mission et base H2")
        class LimitesRapport {

            @Test
            @DisplayName("un rapport refuse les compteurs négatifs, un budget invalide et les valeurs nulles")
            void rapportInvalide() {
                assertAll(
                        () -> assertThrows(IllegalArgumentException.class, () -> new RapportMission("M", maintenant, "Mars", -1, 0, 0, true, 1)),
                        () -> assertThrows(IllegalArgumentException.class, () -> new RapportMission("M", maintenant, "Mars", 0, -1, 0, true, 1)),
                        () -> assertThrows(IllegalArgumentException.class, () -> new RapportMission("M", maintenant, "Mars", 0, 0, -1, true, 1)),
                        () -> assertThrows(IllegalArgumentException.class, () -> new RapportMission("M", maintenant, "Mars", 0, 0, 0, true, -1)),
                        () -> assertThrows(IllegalArgumentException.class, () -> new RapportMission("M", maintenant, "Mars", 0, 0, 0, true, Double.NaN)),
                        () -> assertThrows(NullPointerException.class, () -> new RapportMission(null, maintenant, "Mars", 0, 0, 0, true, 1)),
                        () -> assertThrows(NullPointerException.class, () -> new RapportMission("M", null, "Mars", 0, 0, 0, true, 1)),
                        () -> assertThrows(NullPointerException.class, () -> new RapportMission("M", maintenant, null, 0, 0, 0, true, 1)));
            }

            @Test
            @DisplayName("un rapport rend exactement ce qu'on lui a donné")
            void accesseursRapport() {
                RapportMission r = new RapportMission("Apollo", maintenant, "Lune", 3, 2, 17, false, 99);
                assertAll(
                        () -> assertNull(r.getId(), "pas encore enregistré"),
                        () -> assertEquals("Apollo", r.getNomMission()),
                        () -> assertEquals(maintenant, r.getDateCloture()),
                        () -> assertEquals("Lune", r.getNomCorpsCeleste()),
                        () -> assertEquals(3, r.getNbZonesExplorees()),
                        () -> assertEquals(2, r.getNbEchantillons()),
                        () -> assertEquals(17, r.getInteretScientifiqueTotal()),
                        () -> assertFalse(r.isReussite()),
                        () -> assertEquals(99, r.getBudget()));
            }

            @Test
            @DisplayName("base H2 : enregistrer deux fois met à jour, une erreur annule tout, le null est refusé")
            void repositoryCasLimites() {
                String corps = "Encelade-" + System.nanoTime();
                try (RapportMissionRepository repo = new RapportMissionRepository()) {
                    RapportMission r = new RapportMission("Double", maintenant, corps, 1, 1, 1, true, 10);
                    repo.enregistrer(r);
                    RapportMission relu = repo.trouverParCorpsCeleste(corps).get(0);
                    repo.enregistrer(relu);                                    // id déjà connu : mise à jour
                    assertEquals(1, repo.trouverParCorpsCeleste(corps).size(), "pas de doublon");

                    RapportMission tropLong = new RapportMission("x".repeat(300), maintenant, corps, 0, 0, 0, false, 0);
                    assertThrows(RuntimeException.class, () -> repo.enregistrer(tropLong));   // nom > 255 caractères
                    assertEquals(1, repo.trouverParCorpsCeleste(corps).size(), "la transaction a été annulée");

                    assertThrows(NullPointerException.class, () -> repo.enregistrer(null));
                    assertThrows(NullPointerException.class, () -> repo.trouverParCorpsCeleste(null));
                    assertTrue(repo.trouverParCorpsCeleste("Corps-qui-n-existe-pas-" + System.nanoTime()).isEmpty());
                    repo.close();
                    repo.close();                                              // fermer deux fois ne plante pas
                }
            }
        }
    }
}
