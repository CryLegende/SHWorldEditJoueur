package org.Cry_Legende.sHWorldEditJoueur.commands;

import com.bgsoftware.superiorskyblock.api.island.Island;
import com.sk89q.worldedit.regions.Region;
import org.Cry_Legende.sHWorldEditJoueur.SHWorldEditJoueur;
import org.Cry_Legende.sHWorldEditJoueur.config.Group;
import org.Cry_Legende.sHWorldEditJoueur.managers.ActionData;
import org.Cry_Legende.sHWorldEditJoueur.utils.Common;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;
import org.bukkit.entity.Player;
import org.bukkit.util.StringUtil;

import java.util.*;

/**
 * Gère la commande /place et ses arguments (cancel, continuer, defaire).
 */
public class PlaceCommand implements CommandExecutor, TabCompleter {

    /** Reprend une pose restée incomplète : /place continuer [numéro du bouton]. */
    public static final String RESUME = "continuer";
    /** Rend les blocs et l'argent du dernier /place : /place defaire [numéro du bouton]. */
    public static final String UNDO = "defaire";

    private final SHWorldEditJoueur plugin;

    public PlaceCommand(SHWorldEditJoueur plugin) {
        this.plugin = plugin;
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (!(sender instanceof Player)) {
            Common.sendMessage(sender, plugin.getConfigManager().getMessage("player-only"));
            return true;
        }

        Player player = (Player) sender;

        if (!player.hasPermission(SHWorldEditJoueur.PERMISSION_USE)) {
            Common.sendMessage(player, plugin.getConfigManager().getMessage("no-perm"));
            return true;
        }

        // Gestion de la sous-commande /place cancel
        if (args.length > 0 && args[0].equalsIgnoreCase(plugin.getConfigManager().getCancelWord())) {
            ActionData action = plugin.getActionManager().getPendingAction(player);
            if (action != null && action.getType() == ActionData.ActionType.PLACE) {
                plugin.getActionManager().cancelAction(player, true);
            } else {
                Common.sendMessage(player, plugin.getConfigManager().getMessage("no-action"));
            }
            return true;
        }

        // Boutons [Continuer] et [Défaire] des messages de fin de pose
        if (args.length > 0 && args[0].equalsIgnoreCase(RESUME)) {
            plugin.getWorldEditManager().resumePlace(player, number(args));
            return true;
        }
        if (args.length > 0 && (args[0].equalsIgnoreCase(UNDO) || args[0].equalsIgnoreCase("défaire"))) {
            plugin.getWorldEditManager().undoPlace(player, number(args));
            return true;
        }

        // --- LOGIQUE POUR LANCER UNE NOUVELLE ACTION DE PLACEMENT ---

        // 1. Vérifier la sélection WorldEdit
        Region selection = plugin.getFaweHook().getSelection(player);
        if (selection == null) {
            Common.sendMessage(player, plugin.getConfigManager().getMessage("make-selection"));
            return true;
        }

        // 2. Récupérer le groupe du joueur pour les infos de prix
        Group group = plugin.getConfigManager().getPlayerGroup(player);

        // La limite de blocs du groupe est appliquée par WorldEditManager.

        // 3. Vérifications liées à SuperiorSkyblock
        Island island = plugin.getSsbHook().getIsland(player);
        if (island == null) {
            Common.sendMessage(player, plugin.getConfigManager().getMessage("no-island"));
            return true;
        }

        if (!plugin.getSsbHook().isSelectionOnIsland(selection, island)) {
            Common.sendMessage(player, plugin.getConfigManager().getMessage("outside-island"));
            return true;
        }

        if (!plugin.getSsbHook().hasPermission(player, island)) {
            Common.sendMessage(player, plugin.getConfigManager().getMessage("no-island-perm"));
            return true;
        }

        // 4. Comptage hors du thread principal, puis message de confirmation et action en attente
        plugin.getWorldEditManager().requestPlace(player, island, selection, group);

        return true;
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        if (!(sender instanceof Player)) {
            return Collections.emptyList();
        }

        Player player = (Player) sender;

        // On ne suggère que pour le premier argument
        if (args.length == 1) {
            List<String> suggestions = new ArrayList<>();
            // On suggère "cancel" uniquement si le joueur a une action de placement en attente
            ActionData action = plugin.getActionManager().getPendingAction(player);
            if (action != null && action.getType() == ActionData.ActionType.PLACE) {
                suggestions.add(plugin.getConfigManager().getCancelWord());
            }
            if (plugin.getActionManager().getResume(player, 0) != null) {
                suggestions.add(RESUME);
            }
            if (plugin.getWorldEditManager().canUndo(player)) {
                suggestions.add(UNDO);
            }
            return StringUtil.copyPartialMatches(args[0], suggestions, new ArrayList<>());
        }

        // Ne retourne aucune suggestion dans les autres cas
        return Collections.emptyList();
    }

    /** Numéro porté par un bouton du chat ; 0 (la dernière pose) quand la commande est tapée sans numéro. */
    private static int number(String[] args) {
        try {
            return args.length > 1 ? Integer.parseInt(args[1]) : 0;
        } catch (NumberFormatException e) {
            return 0;
        }
    }
}
