package org.Cry_Legende.sHWorldEditJoueur.hooks;

import com.bgsoftware.superiorskyblock.api.SuperiorSkyblockAPI;
import com.bgsoftware.superiorskyblock.api.island.Island;
import com.bgsoftware.superiorskyblock.api.island.IslandPrivilege;
import com.bgsoftware.superiorskyblock.api.world.Dimension;
import com.bgsoftware.superiorskyblock.api.wrappers.SuperiorPlayer;
import org.Cry_Legende.sHWorldEditJoueur.SHWorldEditJoueur;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.entity.Player;

public class SuperiorSkyblockHook {

    private final SHWorldEditJoueur plugin;

    public SuperiorSkyblockHook(SHWorldEditJoueur plugin) {
        this.plugin = plugin;
    }

    public boolean setup() {
        if (Bukkit.getServer().getPluginManager().getPlugin("SuperiorSkyblock2") != null) {
            return true;
        }
        plugin.getLogger().severe("SuperiorSkyblock2 n'a pas été trouvé.");
        return false;
    }

    public Island getIsland(Player player) {
        SuperiorPlayer superiorPlayer = SuperiorSkyblockAPI.getPlayer(player);
        return superiorPlayer != null ? superiorPlayer.getIsland() : null;
    }

    /** Ces deux joueurs bâtissent-ils sur la même île ? Le second en est membre, ou coop. */
    public boolean together(Player player, Player other) {
        Island island = getIsland(player);
        SuperiorPlayer o = island == null ? null : SuperiorSkyblockAPI.getPlayer(other);
        return o != null && (island.isMember(o) || island.isCoop(o));
    }

    /** Ce panneau est celui d'un warp de l'île ou de l'arrivée de ses visiteurs : SuperiorSkyblock2 le retrouve par sa place. */
    public boolean isMarker(Location sign) {
        Island island = SuperiorSkyblockAPI.getIslandAt(sign);
        if (island == null) return false;
        Location visitors = island.getVisitorsLocation((Dimension) null);
        return island.getWarp(sign) != null || visitors != null && visitors.getBlockX() == sign.getBlockX() && visitors.getBlockY() == sign.getBlockY() && visitors.getBlockZ() == sign.getBlockZ();
    }

    /** Ce monde est-il un de ceux des îles ? */
    public boolean isIslandsWorld(World world) {
        return SuperiorSkyblockAPI.getGrid().isIslandsWorld(world);
    }

    /**
     * Le rôle du joueur a-t-il le privilège d'île SHWORLDEDIT_USE ? Le propriétaire l'a toujours. Privilège
     * introuvable : refusé.
     */
    public boolean hasPermission(Player player, Island island) {
        if (island == null) return false;
        SuperiorPlayer sPlayer = SuperiorSkyblockAPI.getPlayer(player);
        if (sPlayer == null) return false;

        // Le propriétaire a toujours la permission.
        if (island.getOwner().equals(sPlayer)) {
            return true;
        }

        try {
            // Tente de récupérer la permission par son nom.
            IslandPrivilege useWorldEditPrivilege = IslandPrivilege.getByName(plugin.worldEditPrivilegeName);
            // La méthode de l'API s'occupe de la logique pour les membres.
            return island.hasPermission(sPlayer, useWorldEditPrivilege);
        } catch (NullPointerException e) {
            // Cette erreur est attrapée si IslandPrivilege.getByName() ne trouve pas la permission.
            // On log une alerte une seule fois pour ne pas spammer la console.
            plugin.getLogger().warning("La permission custom '" + plugin.worldEditPrivilegeName + "' n'a pas pu être vérifiée car elle semble ne pas exister. Accès refusé par défaut.");
            // Par sécurité, si la permission n'existe pas, on refuse l'action.
            return false;
        }
    }
}
