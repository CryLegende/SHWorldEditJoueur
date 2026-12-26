package org.Cry_Legende.sHWorldEditJoueur.api;

import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.entity.Player;
import org.bukkit.event.HandlerList;
import org.bukkit.event.player.PlayerEvent;

import java.util.Collections;
import java.util.List;

/**
 * Blocs qu'un BuildStick vient de poser pour un joueur ({@link PlayerCutBlocksEvent} a déjà annoncé ceux qu'ils remplacent). Seulement
 * ceux qui sont vraiment en place. Aucun BlockPlaceEvent n'est envoyé pour eux.
 * <p>
 * Une zone de blocs ordinaires change d'un coup, et l'annonce est faite juste après par un autre thread que celui du serveur :
 * {@link #isAsynchronous()} est alors vrai. Les parcourir là ne ralentit pas le jeu ; ce qui touche au monde doit repasser par le
 * planificateur.
 * <p>
 * Un plugin qui distingue les blocs posés par un joueur des blocs naturels (métiers, quêtes) les note ici, et les oublie quand
 * {@link PlayerCutBlocksEvent} les annonce retirés. Les blocs sont déjà posés : l'événement ne s'annule pas.
 * <p>
 * Envoyé seulement si {@code settings.annoncer-blocs-poses} vaut true dans config.yml.
 */
public final class PlayerPlaceBlocksEvent extends PlayerEvent {

    private static final HandlerList HANDLERS = new HandlerList();

    /** Bloc posé : position et matériau. */
    public record PlacedBlock(int x, int y, int z, Material material) {
    }

    private final World world;
    private final List<PlacedBlock> blocks;

    /** @param async appelé hors du thread du serveur */
    public PlayerPlaceBlocksEvent(Player player, World world, List<PlacedBlock> blocks, boolean async) {
        super(player, async);
        this.world = world;
        this.blocks = Collections.unmodifiableList(blocks);
    }

    public World getWorld() {
        return world;
    }

    public List<PlacedBlock> getBlocks() {
        return blocks;
    }

    /** Vrai si un plugin écoute l'événement : sans écouteur, il n'est pas construit. */
    public static boolean hasListeners() {
        return HANDLERS.getRegisteredListeners().length > 0;
    }

    @Override
    public HandlerList getHandlers() {
        return HANDLERS;
    }

    public static HandlerList getHandlerList() {
        return HANDLERS;
    }
}
