package org.Cry_Legende.sHWorldEditJoueur.api;

import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.entity.Player;
import org.bukkit.event.HandlerList;
import org.bukkit.event.player.PlayerEvent;

import java.util.Collections;
import java.util.List;

/**
 * Blocs que le plugin vient de poser pour un joueur, sur le thread principal, dans le même tick : /place, ou nouveaux blocs d'un
 * remplacement ({@link PlayerCutBlocksEvent} a déjà annoncé les anciens). Seulement ceux qui sont vraiment en place. Aucun
 * BlockPlaceEvent n'est envoyé pour eux.
 * <p>
 * Un plugin qui distingue les blocs posés par un joueur des blocs naturels (métiers, quêtes) les note ici, et les oublie quand
 * {@link PlayerCutBlocksEvent} les annonce retirés. Les blocs sont déjà posés et payés : l'événement ne s'annule pas.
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

    public PlayerPlaceBlocksEvent(Player player, World world, List<PlacedBlock> blocks) {
        super(player);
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
