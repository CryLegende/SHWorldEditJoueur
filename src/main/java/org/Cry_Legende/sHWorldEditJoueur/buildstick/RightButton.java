package org.Cry_Legende.sHWorldEditJoueur.buildstick;

/**
 * Le bouton droit d'un joueur, d'après ce que dit son jeu.
 *
 * <p>Sur un bloc ordinaire ou dans le vide, son jeu se sert de l'objet qu'il tient, et dit quand il relâche le bouton. Sur un bloc qui répond au clic (une trappe, un tonneau, une
 * porte), il ne dit que le clic, et le redit tant que le bouton est tenu : tous les {@link #AGAIN} de ses ticks, jamais un de plus ni de moins. Une main, elle, clique à n'importe quel
 * tick : c'est tout ce qui distingue un bouton tenu de plusieurs clics. Des clics donnés exactement à ce rythme-là, plusieurs fois de suite, passent donc pour un bouton tenu.
 *
 * <p>Les instants sont les ticks du jeu de ce joueur : une ligne lente les retarde, sans rien changer entre eux. Fil principal.
 */
final class RightButton {

    /** Ce qu'est un clic qui arrive pendant que le bouton est enfoncé. */
    enum Heard {
        /** Rien de neuf : son jeu dira quand il relâche, ou il a déjà dit ce clic. */
        KNOWN,
        /** Le même appui, ou un autre clic donné à ce rythme-là : la suite le dira. */
        AGAIN,
        /** Un autre clic : il avait relâché. */
        OTHER
    }

    private static final int AGAIN = 4;
    /** Redit tant de fois de suite, il est tenu. Au milieu d'une rafale, dont le rythme tombe parfois juste, il en faut plus. */
    private static final int HELD = 2, HELD_FAST = 4;
    /** Deux clics plus rapprochés que cela sont une rafale. */
    private static final int FAST = 10;
    /** Il semblait tenu, et un autre clic vient si tôt qu'il ne l'était pas : personne ne relâche une zone, ne la regarde et ne clique dessus en si peu de temps. */
    private static final int SOON = 5;

    /** Il est enfoncé sur un bloc qui répond : son jeu ne dira pas quand il le relâche. */
    private boolean deaf;
    private boolean fast, broken;
    /** Le dernier clic, et combien de fois de suite il a été redit au bon rythme. */
    private int last = -1000, times;

    /** Il s'enfonce, sur un bloc qui répond ou non. */
    void press(int at, boolean deaf) {
        fast = at - last <= FAST;
        broken = false;
        last = at;
        times = 0;
        this.deaf = deaf;
    }

    /** Un clic de plus pendant qu'il est enfoncé. */
    Heard hears(int at, boolean deaf) {
        int gap = at - last;
        if (!this.deaf || gap <= 0) {
            return Heard.KNOWN;
        }
        if (gap != AGAIN) {
            broken = gap <= SOON;
            return Heard.OTHER;
        }
        last = at;
        times++;
        this.deaf = deaf;
        return Heard.AGAIN;
    }

    boolean deaf() {
        return deaf;
    }

    /** Il est tenu pour de bon : son regard peut dessiner. */
    boolean held(int now) {
        return times >= (fast ? HELD_FAST : HELD) || !deaf && (times == 0 || now - last >= AGAIN);
    }

    /** Il est relâché, et aucun clic ne peut plus dire le contraire. {@code coming} : le dernier clic de près, que le serveur annonce un peu plus tard. */
    boolean up(int now, int coming) {
        return deaf && now - Math.max(last, coming) > (held(now) ? SOON : AGAIN);
    }

    /** Il vient d'être relâché : son regard ne dessine plus, même si {@link #up} attend encore un tick. */
    boolean quiet(int now, int coming) {
        return deaf && now - Math.max(last, coming) > AGAIN;
    }

    /** Relâché à cet instant, ou suivi d'un autre clic : ce que son jeu a redit était autant de clics. */
    boolean clicks(int now) {
        return times > 0 && (broken || !held(now));
    }
}
