package fr.astrouphf.gestion;

import fr.astrouphf.engins.Rover;
import fr.astrouphf.missions.EtatMission;
import fr.astrouphf.missions.Mission;
import fr.astrouphf.monde.Carte;
import fr.astrouphf.monde.CorpsCeleste;
import fr.astrouphf.monde.NiveauDanger;
import fr.astrouphf.monde.Position;
import fr.astrouphf.monde.TypeTerrain;
import fr.astrouphf.monde.Zone;
import fr.astrouphf.personnes.Competence;
import fr.astrouphf.personnes.DirecteurMission;
import fr.astrouphf.personnes.Genre;
import fr.astrouphf.personnes.Operateur;
import fr.astrouphf.simulation.ConfigurationSimulation;
import fr.astrouphf.simulation.SimulateurMission;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;

/** Vérifie la limite de missions simultanées, y compris avec des demandes de lancement concurrentes. */
class LimiteMissionsTest {

    private static final int NOMBRE_MISSIONS = 5;

    private AgenceSpatiale agence;
    private SimulateurMission simulateur;
    private final List<Mission> missions = new ArrayList<>();

    /** Cinq missions indépendantes (ressources distinctes) : seule la limite empêche de toutes les lancer. */
    @BeforeEach
    void preparerAgence() {
        agence = new AgenceSpatiale();
        // Simulation volontairement lente (5 zones × 200 ms) pour qu'aucune mission ne finisse pendant le test.
        simulateur = new SimulateurMission(new ConfigurationSimulation(200, 1.0, 0.0, 0.0, 7L, NOMBRE_MISSIONS));

        Zone[][] grille = new Zone[1][NOMBRE_MISSIONS * 5];
        for (int x = 0; x < grille[0].length; x++) {
            grille[0][x] = new Zone(new Position(x, 0), TypeTerrain.PLAINE, 5);
        }
        CorpsCeleste mars = new CorpsCeleste("Mars", true, new Carte(grille));
        agence.ajouterCorpsCeleste(mars);
        DirecteurMission directeur = new DirecteurMission(1, "Dir", "Ecteur", Genre.AUTRE, "0600000000");
        agence.ajouterPersonne(directeur);

        for (int i = 0; i < NOMBRE_MISSIONS; i++) {
            Operateur operateur = new Operateur(100 + i, "Op" + i, "Erateur", Genre.AUTRE, "06000000" + i,
                    Set.of(Competence.PILOTAGE_ROVER));
            Rover rover = new Rover(200 + i, "Rover" + i, new Position(0, 0), NiveauDanger.EXTREME);
            agence.ajouterPersonne(operateur);
            agence.ajouterEngin(rover);
            Set<Zone> zones = Set.of(grille[0][5 * i], grille[0][5 * i + 1], grille[0][5 * i + 2],
                    grille[0][5 * i + 3], grille[0][5 * i + 4]);
            Mission mission = new Mission("Mission " + i, LocalDateTime.now().plusMinutes(i), 1000,
                    mars, directeur, Set.of(operateur), Set.of(rover), zones);
            agence.planifierMission(mission);
            missions.add(mission);
        }
    }

    /** Ferme le pool : aucun thread de simulation ne survit au test. */
    @AfterEach
    void fermerSimulateur() {
        simulateur.close();
    }

    @Test
    void auPlusTroisMissionsEnCoursMemeAvecDesDemandesSimultanees() throws Exception {
        ExecutorService demandeurs = Executors.newFixedThreadPool(NOMBRE_MISSIONS);
        CountDownLatch depart = new CountDownLatch(1);
        List<Future<Optional<Future<?>>>> reponses = new ArrayList<>();
        for (int i = 0; i < NOMBRE_MISSIONS; i++) {
            Callable<Optional<Future<?>>> demande = () -> {
                depart.await();               // toutes les demandes partent en même temps
                return agence.lancerMissionSuivante(simulateur);
            };
            reponses.add(demandeurs.submit(demande));
        }
        depart.countDown();

        int lancees = 0;
        for (Future<Optional<Future<?>>> reponse : reponses) {
            if (reponse.get(5, TimeUnit.SECONDS).isPresent()) lancees++;
        }
        demandeurs.shutdown();

        assertEquals(AgenceSpatiale.MAX_MISSIONS_SIMULTANEES, lancees);
        long enCours = missions.stream().filter(m -> m.getEtat() == EtatMission.EN_COURS).count();
        assertEquals(3, enCours);
        // Ce sont bien les trois plus proches dans le temps qui sont parties.
        assertEquals(EtatMission.PLANIFIEE, missions.get(3).getEtat());
        assertEquals(EtatMission.PLANIFIEE, missions.get(4).getEtat());
    }
}
