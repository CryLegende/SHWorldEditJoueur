package org.Cry_Legende.sHWorldEditJoueur.utils;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;

/**
 * Textes de messages.yml : codes &amp; classiques traduits une fois au chargement, puis texte envoyé en composant.
 */
public final class Couleurs {

    private static final LegacyComponentSerializer SECTION = LegacyComponentSerializer.legacySection();
    private static final String CODES = "0123456789AaBbCcDdEeFfKkLlMmNnOoRrXx";

    private Couleurs() {
    }

    /** Remplace chaque code &amp;x (couleur, format, reset) par son équivalent en section. Le reste est inchangé. */
    public static String traduire(String texte) {
        if (texte == null || texte.indexOf('&') < 0) {
            return texte;
        }
        char[] lettres = texte.toCharArray();
        for (int i = 0; i < lettres.length - 1; i++) {
            if (lettres[i] == '&' && CODES.indexOf(lettres[i + 1]) > -1) {
                lettres[i] = '\u00A7';
                lettres[i + 1] = Character.toLowerCase(lettres[i + 1]);
            }
        }
        return new String(lettres);
    }

    /** Une ligne en section (déjà traduite) devient un composant prêt à envoyer. */
    public static Component composant(String ligne) {
        return SECTION.deserialize(ligne);
    }
}
