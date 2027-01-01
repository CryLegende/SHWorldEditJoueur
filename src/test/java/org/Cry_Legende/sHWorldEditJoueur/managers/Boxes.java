package org.Cry_Legende.sHWorldEditJoueur.managers;

/** Des modèles pour les essais qui n'en regardent que la taille. */
public final class Boxes {

    private Boxes() {
    }

    public static Model box(int sx, int sy, int sz) {
        return new Model(sx, sy, sz, new Positions(1));
    }

    /** Plein, sans dire de quoi. */
    public static Model full(int sx, int sy, int sz) {
        Positions all = new Positions(sx * sy * sz);
        for (int i = 0; i < sx * sy * sz; i++) all.add(i % sx, i / sx / sz, i / sx % sz, null);
        return new Model(sx, sy, sz, all);
    }
}
