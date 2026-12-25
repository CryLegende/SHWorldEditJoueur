package org.Cry_Legende.sHWorldEditJoueur.api;

import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.event.HandlerList;
import org.bukkit.event.player.PlayerEvent;
import org.jetbrains.annotations.NotNull;

/** Ce qu'un joueur fait du BuildStick qu'il a en main, pour un plugin qui montre le geste. Ne s'annule pas : c'est déjà fait. */
public final class PlayerBuildStickEvent extends PlayerEvent {

    public enum Moment {
        /** Il le prend en main, vise un autre bloc, en choisit un ou passe de poser à enlever : voir {@link #work}. */
        READY,
        /** Le bouton s'enfonce, puis la zone qu'il dessine change de taille. {@link #amount} : son plus long côté, 0 au premier instant. */
        DRAW,
        /** Il relâche le bouton sans rien changer. */
        STOP,
        /** Un clic change des blocs. */
        DONE,
        /** Il vient de choisir un bloc, de passer de poser à enlever, ou de défaire. */
        CHOICE,
        /** Son clic ne peut rien faire. */
        REFUSED,
        /** Son dernier bloc : l'objet quitte sa main juste après. Voir {@link #showBreak}. */
        BROKEN
    }

    private static final HandlerList HANDLERS = new HandlerList();

    private final Moment moment;
    private final BuildSticks.Work work;
    private final int amount;
    private boolean breakShown;

    public PlayerBuildStickEvent(@NotNull Player player, @NotNull Moment moment, @NotNull BuildSticks.Work work, int amount) {
        super(player, !Bukkit.isPrimaryThread());
        this.moment = moment;
        this.work = work;
        this.amount = amount;
    }

    public @NotNull Moment moment() {
        return moment;
    }

    /** Ce que ferait son BuildStick maintenant. */
    public @NotNull BuildSticks.Work work() {
        return work;
    }

    public int amount() {
        return amount;
    }

    /** Un plugin montre lui-même l'objet qui casse : le jeu ne joue pas son éclat. */
    public void showBreak() {
        breakShown = true;
    }

    public boolean breakShown() {
        return breakShown;
    }

    /** Personne n'écoute : inutile de le construire. */
    public static boolean hasListeners() {
        return HANDLERS.getRegisteredListeners().length > 0;
    }

    @Override
    public @NotNull HandlerList getHandlers() {
        return HANDLERS;
    }

    public static @NotNull HandlerList getHandlerList() {
        return HANDLERS;
    }
}
