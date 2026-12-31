package org.Cry_Legende.sHWorldEditJoueur.buildstick;

import org.Cry_Legende.sHWorldEditJoueur.buildstick.RightButton.Heard;
import org.junit.jupiter.api.Test;

import java.util.Arrays;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Le bouton droit devant un bloc qui répond, tel que le jeu 26.4 en parle : un clic redit tous les 4 ticks tant qu'il est tenu, à n'importe quel tick à la main. */
class RightButtonTest {

    private static final int NEVER = -1000;
    private final RightButton button = new RightButton();
    private int placed, zones, said;

    /** Ce qu'il en était de cet appui : autant de clics, ou une zone. */
    private void end(int now) {
        if (button.clicks(now)) {
            placed += said;
        } else if (said > 1) {
            zones++;
        } else {
            placed++;
        }
        said = 0;
    }

    /** Des clics à ces instants, chacun sur un autre bloc qui répond, dans l'ordre où {@link StickSession} les reçoit. */
    private void hand(int... at) {
        placed = zones = said = 0;
        for (int now = at[0], i = 0; now < at[at.length - 1] + 20; now++) {
            if (i < at.length && at[i] == now) {
                i++;
                Heard heard = said == 0 ? Heard.OTHER : button.hears(now, true);
                if (heard == Heard.OTHER) {
                    if (said > 0) {
                        end(now);
                    }
                    button.press(now, true);
                }
                said++;
            }
            if (said > 0 && button.up(now + 1, NEVER)) {
                end(now + 1);
            }
        }
    }

    @Test
    void unClic() {
        button.press(100, true);
        assertFalse(button.held(104));
        assertFalse(button.up(104, NEVER), "son jeu le redirait peut-être à ce tick");
        assertTrue(button.up(105, NEVER));
        assertFalse(button.clicks(105), "un seul");
    }

    @Test
    void tenu() {
        button.press(100, true);
        assertEquals(Heard.AGAIN, button.hears(104, true));
        assertFalse(button.held(105), "deux clics le diraient aussi");
        assertEquals(Heard.AGAIN, button.hears(108, true));
        assertTrue(button.held(108));
        for (int t = 112; t <= 160; t += 4) {
            assertFalse(button.up(t, NEVER));
            assertEquals(Heard.AGAIN, button.hears(t, true));
        }
        assertTrue(button.quiet(165, NEVER), "il ne dessine plus");
        assertFalse(button.up(165, NEVER));
        assertTrue(button.up(166, NEVER));
        assertFalse(button.clicks(166));
    }

    @Test
    void uneRafaleALaMain() {
        // le rythme inégal d'une main, de 0,22 à 0,45 s entre deux clics
        hand(0, 6, 11, 19, 24, 31, 36, 45);
        assertEquals(8, placed);
        assertEquals(0, zones);
        // cinq par seconde, à peu près : le compte tombe souvent juste
        hand(200, 204, 209, 213, 217, 220, 225, 229, 234, 237);
        assertEquals(10, placed);
        assertEquals(0, zones);
        // plus vite que le jeu ne redit un clic
        hand(400, 403, 405, 408, 411, 413);
        assertEquals(6, placed);
        assertEquals(0, zones);
    }

    @Test
    void lesDeuxPremiersTombentJuste() {
        // une zone commence à se dessiner, et le clic d'après dit que ce n'en était pas une
        hand(0, 4, 8, 13, 17, 21, 26);
        assertEquals(7, placed);
        assertEquals(0, zones);
    }

    @Test
    void laFinDUneRafaleTombeJuste() {
        hand(0, 5, 9, 13, 17);
        assertEquals(5, placed);
        assertEquals(0, zones);
    }

    @Test
    void ilConfirmeSaZone() {
        hand(0, 4, 8, 12, 16, 24);
        assertEquals(1, zones);
        assertEquals(1, placed, "le clic d'après est pour elle");
    }

    @Test
    void toutTombeJuste() {
        // rien ne distingue ces clics-là d'un bouton tenu : une zone attend, un clic de plus la pose
        int[] exact = new int[8];
        Arrays.setAll(exact, i -> i * 4);
        hand(exact);
        assertEquals(1, zones);
        assertEquals(0, placed);
    }

    @Test
    void ilPasseSurUnBlocOrdinaire() {
        button.press(0, true);
        assertEquals(Heard.AGAIN, button.hears(4, false));
        assertFalse(button.deaf(), "son jeu dira maintenant quand il le relâche");
        assertFalse(button.held(6));
        assertTrue(button.clicks(6), "relâché aussitôt : c'était un second clic");
        assertTrue(button.held(8));
        assertFalse(button.clicks(9), "tenu : une zone part du premier");
        assertEquals(Heard.KNOWN, button.hears(11, false));
    }

    @Test
    void surUnBlocOrdinaire() {
        button.press(0, false);
        assertTrue(button.held(0));
        assertFalse(button.up(500, NEVER), "son jeu le dira");
        assertEquals(Heard.KNOWN, button.hears(3, true), "le serveur croit parfois à un second clic");
        assertFalse(button.clicks(3));
    }

    @Test
    void unClicDePresArrivePlusTard() {
        button.press(0, true);
        assertFalse(button.up(6, 4), "le serveur n'a pas encore annoncé celui du tick 4");
        assertTrue(button.up(9, 4));
        assertEquals(Heard.KNOWN, button.hears(0, true), "annoncé deux fois");
    }
}
