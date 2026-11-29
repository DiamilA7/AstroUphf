package fr.astrouphf.engins;

import fr.astrouphf.monde.NiveauDanger;
import fr.astrouphf.monde.Position;
import fr.astrouphf.monde.TypeTerrain;
import fr.astrouphf.monde.Zone;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import static org.junit.jupiter.api.Assertions.*;

class EnginTest {

    private Rover rover;

    /** Chaque test part d'un rover neuf, disponible, en (0,0). */
    @BeforeEach
    void creerRover() {
        rover = new Rover(1, "R1", new Position(0, 0), NiveauDanger.MODERE);
    }

    @Test
    void panneBloqueLeDeplacementJusquaLaRemiseEnService() {
        rover.mettreEnPanne();
        assertThrows(IllegalStateException.class,
                () -> rover.deplacer(new Position(1, 0)));
        rover.remettreEnService();
        rover.deplacer(new Position(1, 0));
        assertEquals(new Position(1, 0), rover.getPosition());
    }

    @Test
    void unEnginEnPanneNePeutPasEtreAffecte() {
        rover.mettreEnPanne();
        assertFalse(rover.estDisponible());
        assertEquals(EtatEngin.EN_PANNE, rover.getEtat());
    }

    /** Un engin n'accède à une zone que si sa résistance est au moins égale au danger. */
    @ParameterizedTest(name = "zone {0} avec résistance {1} : accès = {2}")
    @CsvSource({
            "FAIBLE,  FAIBLE,  true",
            "MODERE,  FAIBLE,  false",
            "MODERE,  MODERE,  true",
            "ELEVE,   MODERE,  false",
            "EXTREME, EXTREME, true",
            "EXTREME, ELEVE,   false"
    })
    void resistanceAuDangerEstVerifiee(NiveauDanger danger, NiveauDanger resistance, boolean accessible) {
        Rover engin = new Rover(2, "R2", new Position(0, 0), resistance);
        Zone zone = new Zone(new Position(0, 0), TypeTerrain.FALAISE, 8, danger);
        assertEquals(accessible, engin.peutAcceder(zone));
    }
}
