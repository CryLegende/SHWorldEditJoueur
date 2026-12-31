package org.Cry_Legende.sHWorldEditJoueur.buildstick;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextDecoration;
import org.Cry_Legende.sHWorldEditJoueur.buildstick.Labels.Label;
import org.bukkit.Location;
import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.BitSet;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Deux étiquettes au même endroit de l'écran : laquelle reste. */
class LabelsTest {

    private static final Location EYES = new Location(null, 0, 65, 0);

    /** Large de tant de blocs, haute de 1, le milieu à {@code y} + 0,5. */
    private static Label at(double x, double y, double z, double wide) {
        return new Label(x, y, z, wide, 1);
    }

    private static BitSet hidden(BitSet before, Label... all) {
        return Labels.hidden(EYES, Arrays.asList(all), before);
    }

    private static BitSet set(int... bits) {
        BitSet set = new BitSet();
        for (int i : bits) {
            set.set(i);
        }
        return set;
    }

    @Test
    void lUneDerriereLAutreSEfface() {
        // deux zones alignées devant lui : la première de la liste reste
        assertEquals(set(1), hidden(set(), at(10, 65, 0, 6), at(20, 65, 1, 6)));
        // la troisième, à côté, ne gêne personne
        assertEquals(set(1), hidden(set(), at(10, 65, 0, 6), at(20, 65, 1, 6), at(0, 65, 15, 6)));
    }

    @Test
    void uneEffaceeNEnCachePasUneAutre() {
        // la deuxième touche la première et la troisième, qui ne se touchent pas
        assertEquals(set(1), hidden(set(), at(20, 65, -7, 8), at(20, 65, 0, 8), at(20, 65, 7, 8)));
    }

    @Test
    void lUneAuDessusDeLAutreSeLisentToutesDeux() {
        assertEquals(set(), hidden(set(), at(10, 65, 0, 6), at(10, 66.5, 0, 6)));
        assertEquals(set(), hidden(set(), at(-10, 65, 0.1, 4), at(10, 65, 0, 4)));
    }

    @Test
    void deDosLeTourCompleteNeTrompePas() {
        // de part et d'autre de l'angle où le compte repart de zéro
        assertEquals(set(1), hidden(set(), at(-10, 65, 0.2, 6), at(-10, 65, -0.2, 6)));
    }

    @Test
    void elleNeClignotePasAuBord() {
        // tout juste séparées : visible elle le reste, effacée elle attend de l'être nettement
        Label a = at(10, 65, 0, 4), b = at(10, 65, 3.9, 4);
        assertEquals(set(), hidden(set(), a, b));
        assertEquals(set(1), hidden(set(1), a, b));
        assertEquals(set(), hidden(set(1), a, at(10, 65, 6, 4)));
    }

    @Test
    void cellesQuiNeSeMontrentPasNeComptentPas() {
        assertEquals(set(), hidden(set(), null, at(10, 65, 0, 6), null));
        assertEquals(set(2), hidden(set(), null, at(10, 65, 0, 6), at(12, 65, 0, 6)));
    }

    @Test
    void laConsigneSEffaceQuandLEtiquetteDeSaZoneEstAuViseur() {
        Component text = Component.text("3/5 • Clic droit : la remplir");
        for (float pitch : new float[] {-60, -20, 0, 25, 60, 88}) {
            Location eyes = new Location(null, 0, 65, 0, 30, pitch);
            Label guide = Labels.guide(eyes, text);
            // une étiquette de trois lignes, à neuf blocs, à cette hauteur au-dessus du viseur (degrés)
            for (float above : new float[] {-6, -2, 0}) {
                assertEquals(set(1), Labels.hidden(eyes, List.of(label(eyes, above), guide), set()), pitch + " " + above);
            }
            assertEquals(set(), Labels.hidden(eyes, List.of(label(eyes, 9), guide), set()), "au-dessus, les deux se lisent : " + pitch);
            assertEquals(set(), Labels.hidden(eyes, List.of(label(eyes, -20), guide), set()), "en dessous aussi : " + pitch);
        }
    }

    private static Label label(Location eyes, float above) {
        Location look = eyes.clone();
        look.setPitch(eyes.getPitch() - above);
        Location at = eyes.clone().add(look.getDirection().multiply(9));
        return new Label(at.getX(), at.getY() - 0.7, at.getZ(), 5, 1.4);
    }

    @Test
    void saPlaceVientDeSaPlusLongueLigne() {
        assertArrayEquals(new int[] {12, 10}, Labels.points(Component.text("ab")));
        assertArrayEquals(new int[] {18, 20}, Labels.points(Component.text("ab\nabc")));
        assertArrayEquals(new int[] {18, 20}, Labels.points(Component.join(net.kyori.adventure.text.JoinConfiguration.newlines(), List.of(Component.text("abc"), Component.text("a")))));
        // en gras, une lettre prend un point de plus
        assertArrayEquals(new int[] {14, 10}, Labels.points(Component.text("ab").decorate(TextDecoration.BOLD)));
        assertTrue(Labels.points(Component.translatable("block.minecraft.stone"))[0] > 40);
    }
}
