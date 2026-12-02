package org.Cry_Legende.sHWorldEditJoueur;

import org.bukkit.Location;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.util.Vector;

import java.util.Collection;

/**
 * Objets donnés à un joueur, comme /give : dans son inventaire d'abord ; ce qui ne tient pas est posé sur lui, à lui
 * seul (propriétaire fixé) et ramassable tout de suite. Sur Opale, SHInventoryPages range ce reste dans ses autres
 * pages, sinon le met de côté jusqu'à ce qu'une place se libère : rien ne reste au sol. À appeler sur le fil du joueur.
 */
public final class Dons {

    private Dons() {
    }

    /** Donne les objets ; ce qui ne tient pas dans l'inventaire est posé sur le joueur (voir {@link #poser}). */
    public static void donner(Player joueur, ItemStack... objets) {
        for (ItemStack objet : objets) {
            if (objet == null || objet.isEmpty()) continue;
            // addItem change la quantité de la pile qu'on lui passe : il travaille sur une copie
            for (ItemStack reste : joueur.getInventory().addItem(objet.clone()).values()) {
                poser(joueur, reste);
            }
        }
    }

    /** Donne les objets ; ce qui ne tient pas dans l'inventaire est posé sur le joueur (voir {@link #poser}). */
    public static void donner(Player joueur, Collection<ItemStack> objets) {
        donner(joueur, objets.toArray(ItemStack[]::new));
    }

    /**
     * Pose sur le joueur un objet qui n'a pas tenu dans son inventaire, comme le reste d'un /give : à ses pieds, à lui
     * seul, ramassable tout de suite, en piles de taille normale.
     */
    public static void poser(Player joueur, ItemStack reste) {
        if (reste == null || reste.isEmpty()) return;
        Location pieds = joueur.getLocation();
        int taille = Math.max(1, reste.getMaxStackSize());
        int restant = reste.getAmount();
        while (restant > 0) {
            ItemStack pile = reste.clone();
            pile.setAmount(Math.min(taille, restant));
            restant -= pile.getAmount();
            joueur.getWorld().dropItem(pieds, pile, objet -> {
                objet.setOwner(joueur.getUniqueId());
                objet.setPickupDelay(0);
                objet.setVelocity(new Vector());
            });
        }
    }
}
