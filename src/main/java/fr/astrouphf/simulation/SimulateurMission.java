package fr.astrouphf.simulation;

import fr.astrouphf.engins.Cartographe;
import fr.astrouphf.engins.Deplacable;
import fr.astrouphf.engins.Engin;
import fr.astrouphf.engins.Preleveur;
import fr.astrouphf.exploration.ResultatExploration;
import fr.astrouphf.missions.EtatMission;
import fr.astrouphf.missions.Mission;
import fr.astrouphf.monde.Zone;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.Random;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;

/** Exécute les missions en parallèle sans bloquer le programme principal. */
public class SimulateurMission implements AutoCloseable {

    private final ConfigurationSimulation configuration;
    private final ExecutorService executor;

    public SimulateurMission(ConfigurationSimulation configuration) {
        this.configuration = Objects.requireNonNull(configuration);
        this.executor = Executors.newFixedThreadPool(configuration.nombreThreads());
    }

    public Future<?> lancerSimulation(Mission mission, Consumer<Mission> callbackFin) {
        Objects.requireNonNull(mission);
        Objects.requireNonNull(callbackFin);
        // La clôture (fin de mission + libération des ressources) doit avoir lieu une fois et une seule,
        // que la simulation se termine, échoue, ou soit annulée avant même d'avoir commencé.
        AtomicBoolean cloturee = new AtomicBoolean(false);
        Runnable cloturer = () -> {
            if (cloturee.compareAndSet(false, true)) {
                if (mission.getEtat() == EtatMission.EN_COURS) {
                    mission.terminer();
                }
                callbackFin.accept(mission);
            }
        };
        FutureTask<Void> tache = new FutureTask<>(() -> {
            RuntimeException erreur = null;
            try {
                simuler(mission);
            } catch (InterruptedException exception) {
                Thread.currentThread().interrupt();
                erreur = new IllegalStateException("Simulation interrompue.", exception);
            } catch (RuntimeException exception) {
                erreur = exception;
            } finally {
                cloturer.run();
            }
            if (erreur != null) throw erreur;
            return null;
        }) {
            @Override
            protected void done() {
                if (isCancelled()) cloturer.run();   // annulée avant d'avoir tourné : on clôture quand même
            }
        };
        executor.execute(tache);
        return tache;
    }

    private void simuler(Mission mission) throws InterruptedException {
        long nombreZones = mission.getZonesObjectifs().size();
        long nombreEngins = mission.getEngins().size();
        long duree = (nombreZones * configuration.tempsParZoneMillis()) / Math.max(1, nombreEngins);
        if (duree > 0) Thread.sleep(duree);

        long graineMission = configuration.graineAleatoire() + mission.getNom().hashCode();
        Random random = new Random(graineMission);

        // Ordre fixe (par coordonnées) : avec la même graine, la simulation donne le même résultat.
        List<Zone> zonesOrdonnees = mission.getZonesObjectifs().stream()
                .sorted(Comparator.comparingInt((Zone z) -> z.getPosition().y())
                        .thenComparingInt(z -> z.getPosition().x()))
                .toList();
        for (Zone zone : zonesOrdonnees) {
            if (random.nextDouble() > configuration.probabiliteExploration()) {
                continue; // Échec de tentative : aucun résultat ni état d'exploration enregistré.
            }

            List<Engin> candidats = trouverEnginsCompatibles(mission, zone);
            candidats.removeIf(engin -> zone.aDejaEteExploreePar(engin.getClass())
                    && !mission.reexplorationAutorisee(zone, engin.getClass()));
            if (candidats.isEmpty()) continue;
            Engin engin = candidats.get(random.nextInt(candidats.size()));

            if (zone.aDejaEteExploreePar(engin.getClass())
                    && !mission.reexplorationAutorisee(zone, engin.getClass())) {
                continue; // La réexploration nécessite une confirmation avant le lancement.
            }

            if (engin instanceof Deplacable deplacable) {
                deplacable.deplacer(zone.getPosition());
            }

            LocalDateTime maintenant = LocalDateTime.now();
            ResultatExploration resultat;
            if (engin instanceof Preleveur preleveur) {
                resultat = preleveur.prelever(zone, random, maintenant);
            } else if (engin instanceof Cartographe cartographe) {
                resultat = cartographe.cartographier(zone, maintenant);
            } else {
                continue;
            }

            mission.enregistrerResultat(resultat);

            if (random.nextDouble() < configuration.probabiliteDecouverteVie()) {
                zone.decouvrirVie();
            }
        }

        for (Engin engin : enginsOrdonnes(mission)) {
            if (random.nextDouble() < configuration.probabilitePanne()) {
                engin.mettreEnPanne();
            }
        }
    }

    private List<Engin> trouverEnginsCompatibles(Mission mission, Zone zone) {
        List<Engin> candidats = new ArrayList<>();
        for (Engin engin : enginsOrdonnes(mission)) {
            if (!engin.peutAcceder(zone)) continue;
            if (engin instanceof Preleveur) candidats.add(engin);
            else if (engin instanceof Cartographe
                    && (!engin.necessiteAtmosphere() || mission.getCorpsCeleste().possedeAtmosphere())) {
                candidats.add(engin);
            }
        }
        return candidats;
    }

    private static List<Engin> enginsOrdonnes(Mission mission) {
        return mission.getEngins().stream().sorted(Comparator.comparingInt(Engin::getId)).toList();
    }

    @Override
    public void close() {
        executor.shutdown();
        try {
            if (!executor.awaitTermination(30, TimeUnit.SECONDS)) {
                executor.shutdownNow();
                if (!executor.awaitTermination(5, TimeUnit.SECONDS)) {
                    throw new IllegalStateException("Le pool de simulation ne s'est pas arrêté correctement.");
                }
            }
        } catch (InterruptedException exception) {
            executor.shutdownNow();
            Thread.currentThread().interrupt();
        }
    }
}
