package org.Cry_Legende.sHWorldEditJoueur.utils;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CouleursTest {

    private static final char S = '\u00A7';

    @Test
    void sameTranslationAsTheLegacyAlgorithm() {
        // Mêmes règles que l'ancien ChatColor.translateAlternateColorCodes : 0-9 a-f k-o r x, majuscules comprises
        assertEquals(S + "a" + S + "lTexte" + S + "r", Couleurs.traduire("&a&lTexte&r"));
        assertEquals(S + "c" + S + "k" + S + "x", Couleurs.traduire("&C&K&X"));
        assertEquals("&g &", Couleurs.traduire("&g &"));
        assertEquals("a & b", Couleurs.traduire("a & b"));
    }

    @Test
    void realMessageWithPrefix() {
        String texte = Couleurs.traduire("&7&l« &e&lSH &8&l» &7Sélection: &e%amount% blocs &8| &7Coût: &e%price% SHCoins");
        assertTrue(texte.startsWith(S + "7" + S + "l« " + S + "e" + S + "lSH "));
        assertEquals(-1, texte.indexOf('&'));
    }

    @Test
    void noAmpersandIsReturnedAsIs() {
        String texte = "Rien à traduire";
        assertSame(texte, Couleurs.traduire(texte));
        assertNull(Couleurs.traduire(null));
    }

    @Test
    void componentKeepsColoursAndFormats() {
        Component composant = Couleurs.composant(Couleurs.traduire("&a&lSucces &7gris"));
        assertEquals("Succes gris", PlainTextComponentSerializer.plainText().serialize(composant));
        Component premier = composant.children().isEmpty() ? composant : composant.children().get(0);
        assertEquals(NamedTextColor.GREEN, premier.color());
        assertEquals(TextDecoration.State.TRUE, premier.decoration(TextDecoration.BOLD));
    }

    @Test
    void resetLineStaysAnEmptyLine() {
        assertEquals("", PlainTextComponentSerializer.plainText().serialize(Couleurs.composant(Couleurs.traduire("&r"))));
    }
}
