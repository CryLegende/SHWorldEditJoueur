package org.Cry_Legende.sHWorldEditJoueur.managers;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Un modèle tourné ou retourné : chaque bloc a sa place, une seule fois, et le contraire le remet comme avant. */
class TurnTest {

    /** Sa largeur, d'ouest en est, et sa profondeur, du nord au sud. */
    private static final int SX = 5, SZ = 3;

    private static List<Turn> all() {
        List<Turn> all = new ArrayList<>();
        for (int quarters = 0; quarters < 4; quarters++) {
            all.add(new Turn(quarters, false));
            all.add(new Turn(quarters, true));
        }
        return all;
    }

    private static int[] at(Turn turn, int x, int z) {
        return new int[] {turn.x(x, z, SX, SZ), turn.z(x, z, SX, SZ)};
    }

    private static int wide(Turn turn) {
        return turn.across() ? SZ : SX;
    }

    private static int deep(Turn turn) {
        return turn.across() ? SX : SZ;
    }

    @Test
    void chaqueColonneAUnePlaceEtUneSeule() {
        for (Turn turn : all()) {
            Set<Long> seen = new HashSet<>();
            for (int x = 0; x < SX; x++) {
                for (int z = 0; z < SZ; z++) {
                    int[] at = at(turn, x, z);
                    assertTrue(at[0] >= 0 && at[0] < wide(turn) && at[1] >= 0 && at[1] < deep(turn), turn + " sort de sa boîte");
                    seen.add((long) at[0] << 32 | at[1]);
                }
            }
            assertEquals(SX * SZ, seen.size(), turn + " met deux colonnes au même endroit");
        }
    }

    @Test
    void leContraireRemetToutEnPlace() {
        for (Turn turn : all()) {
            for (int x = 0; x < SX; x++) {
                for (int z = 0; z < SZ; z++) {
                    int[] at = at(turn, x, z);
                    assertArrayEquals(new int[] {x, z}, new int[] {turn.back().x(at[0], at[1], wide(turn), deep(turn)), turn.back().z(at[0], at[1], wide(turn), deep(turn))}, turn.toString());
                }
            }
        }
    }

    @Test
    void unQuartDeTourVaVersLaDroite() {
        // vu du ciel, le coin nord-ouest passe au nord-est
        assertArrayEquals(new int[] {SZ - 1, 0}, at(Turn.NONE.right(), 0, 0));
        Turn turn = Turn.NONE;
        for (int i = 0; i < 4; i++) {
            turn = turn.right();
        }
        assertEquals(Turn.NONE, turn);
    }

    /** Quel que soit le sens où il le tient déjà, le miroir échange la gauche et la droite de ce qu'il voit, et rien d'autre. */
    @Test
    void leMiroirRetourneCeQuIlVoit() {
        for (Turn turn : all()) {
            for (boolean eastWest : new boolean[] {true, false}) {
                Turn flipped = turn.flip(eastWest);
                assertEquals(wide(turn), wide(flipped), turn + " change de largeur");
                assertEquals(turn, flipped.flip(eastWest), turn + " ne revient pas");
                for (int x = 0; x < SX; x++) {
                    for (int z = 0; z < SZ; z++) {
                        int[] before = at(turn, x, z), after = at(flipped, x, z);
                        assertArrayEquals(eastWest ? new int[] {wide(turn) - 1 - before[0], before[1]} : new int[] {before[0], deep(turn) - 1 - before[1]}, after, turn + " " + eastWest);
                    }
                }
            }
        }
    }
}
