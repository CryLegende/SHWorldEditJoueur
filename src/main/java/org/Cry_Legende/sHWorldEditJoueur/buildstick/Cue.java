package org.Cry_Legende.sHWorldEditJoueur.buildstick;

import java.util.Locale;

/** Ce qu'entend le joueur, lui seul. Chacun a sa ligne dans buildsticks.yml, section sounds. */
enum Cue {
    /** La zone suit son regard. */
    DRAW,
    /** Elle se dresse en mur, ou se couche. */
    FLIP,
    /** C'est fait. */
    DONE,
    /** Un chantier laissé là, remis, ou qui change de bloc. */
    SITE,
    /** Un bloc choisi. */
    BLOCK,
    /** Un modèle au bout du BuildStick. */
    HOLD,
    /** Un geste choisi, un modèle tourné. */
    CHOICE,
    /** Ce qu'il annule, efface ou lâche. */
    CANCEL,
    /** Une autre page de la fenêtre. */
    PAGE,
    /** Ce n'est pas possible. */
    REFUSE,
    /** Un BuildStick reçu, la leçon finie. */
    GIFT;

    final String key = name().toLowerCase(Locale.ROOT);
}
