package org.Cry_Legende.sHWorldEditJoueur.commands;

import org.Cry_Legende.sHWorldEditJoueur.SHWorldEditJoueur;
import org.Cry_Legende.sHWorldEditJoueur.buildstick.StickManager;
import org.Cry_Legende.sHWorldEditJoueur.config.ConfigManager;
import org.Cry_Legende.sHWorldEditJoueur.config.Group;
import org.Cry_Legende.sHWorldEditJoueur.config.ReloadException;
import org.Cry_Legende.sHWorldEditJoueur.managers.ActionData;
import org.Cry_Legende.sHWorldEditJoueur.utils.Common;
import org.bukkit.Bukkit;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabExecutor;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * /shworldeditjoueur : administration du plugin (reload, info, sticks, give), console comprise.
 */
public class AdminCommand implements TabExecutor {

    private static final String PERMISSION_PREFIX = "shworldeditjoueur.admin.";
    private static final List<String> SUBCOMMANDS = List.of("reload", "info", "sticks", "give");

    private final SHWorldEditJoueur plugin;

    public AdminCommand(SHWorldEditJoueur plugin) {
        this.plugin = plugin;
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        ConfigManager config = plugin.getConfigManager();
        List<String> allowed = allowed(sender);
        if (allowed.isEmpty()) {
            Common.sendMessage(sender, config.getMessage("no-perm"));
            return true;
        }
        String sub = args.length == 0 ? "" : args[0].toLowerCase(Locale.ROOT);
        if (!SUBCOMMANDS.contains(sub)) {
            Common.sendMessage(sender, config.getMessage("usage-line").replace("%commands%", String.join("|", allowed)));
        } else if (!allowed.contains(sub)) {
            Common.sendMessage(sender, config.getMessage("no-perm"));
        } else {
            switch (sub) {
                case "reload" -> reload(sender);
                case "info" -> info(sender, args.length > 1 ? args[1] : null);
                case "sticks" -> sticks(sender);
                default -> give(sender, args);
            }
        }
        return true;
    }

    /** Les BuildSticks de buildsticks.yml, et ce qu'ils coûtent au serveur. */
    private void sticks(CommandSender sender) {
        ConfigManager config = plugin.getConfigManager();
        StickManager sticks = plugin.getStickManager();
        if (sticks == null) {
            Common.sendMessage(sender, config.getMessage("sticks-off"));
            return;
        }
        Common.sendMessage(sender, config.getMessage("sticks").replace("%cost%", sticks.cost()));
        for (String kind : sticks.kinds()) {
            Common.sendMessage(sender, config.getText("sticks-line").replace("%stick%", kind)
                .replace("%blocks%", Common.number(sticks.blocks(kind))).replace("%name%", sticks.name(kind)));
        }
    }

    /** give &lt;joueur&gt; &lt;BuildStick&gt; [quantité] [blocs]. */
    private void give(CommandSender sender, String[] args) {
        ConfigManager config = plugin.getConfigManager();
        StickManager sticks = plugin.getStickManager();
        if (sticks == null) {
            Common.sendMessage(sender, config.getMessage("sticks-off"));
            return;
        }
        Player target = args.length < 2 ? null : Bukkit.getPlayerExact(args[1]);
        int blocks = args.length < 3 ? 0 : sticks.blocks(args[2]);
        int amount = args.length < 4 ? 1 : positive(args[3], 64);
        int left = args.length < 5 ? blocks : positive(args[4], Integer.MAX_VALUE);
        if (args.length < 3 || amount == 0 || blocks != 0 && left == 0) {
            Common.sendMessage(sender, config.getMessage("usage-give"));
        } else if (target == null) {
            Common.sendMessage(sender, config.getMessage("player-not-found").replace("%player%", args[1]));
        } else if (blocks == 0) {
            Common.sendMessage(sender, config.getMessage("stick-unknown").replace("%stick%", args[2]).replace("%sticks%", String.join(", ", sticks.kinds())));
        } else {
            sticks.give(target, args[2], amount, left);
            Common.sendMessage(sender, config.getMessage("stick-given").replace("%player%", target.getName())
                .replace("%amount%", String.valueOf(amount)).replace("%stick%", args[2]).replace("%blocks%", Common.number(left)));
        }
    }

    /** Un nombre entre 1 et {@code max}, 0 si ce n'en est pas un. */
    private static int positive(String text, int max) {
        try {
            return Math.clamp(Long.parseLong(text), 0, max);
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    /**
     * Relit config.yml, messages.yml et buildsticks.yml. Un fichier illisible laisse tout en l'état : l'erreur (fichier, ligne,
     * problème) est donnée à l'expéditeur et à la console. Les actions en attente ne sont pas touchées.
     */
    private void reload(CommandSender sender) {
        try {
            ReloadException.check(plugin.getDataPath().resolve("config.yml"));
            ReloadException.check(plugin.getDataPath().resolve("messages.yml"));
            ReloadException.check(plugin.getDataPath().resolve("buildsticks.yml"));
        } catch (ReloadException e) {
            plugin.getLogger().warning("Rechargement refusé, ancienne configuration conservée : " + e.getMessage());
            Common.sendMessage(sender, plugin.getConfigManager().getMessage("reload-failed")
                .replace("%file%", e.file()).replace("%line%", e.line()).replace("%error%", e.problem()));
            return;
        }
        plugin.getConfigManager().loadConfig();
        if (plugin.getStickManager() != null) {
            plugin.getStickManager().reload();
        }
        Common.sendMessage(sender, plugin.getConfigManager().getMessage("reload"));
    }

    /** Palier que le plugin applique à un joueur : groupe, limite de blocs, prix, action en attente. */
    private void info(CommandSender sender, String name) {
        ConfigManager config = plugin.getConfigManager();
        Player target;
        if (name != null) {
            target = Bukkit.getPlayerExact(name);
        } else if (sender instanceof Player self) {
            target = self;
        } else {
            Common.sendMessage(sender, config.getMessage("usage-info"));
            return;
        }
        if (target == null) {
            Common.sendMessage(sender, config.getMessage("player-not-found").replace("%player%", name));
            return;
        }
        Group group = config.getPlayerGroup(target);
        ActionData action = plugin.getActionManager().getPendingAction(target);
        String pending = config.getMessage(action == null ? "info-pending-none"
            : action.getType() == ActionData.ActionType.PLACE ? "info-pending-place" : "info-pending-cut");
        Common.sendMessage(sender, config.getMessage("info")
            .replace("%player%", target.getName())
            .replace("%group%", group.getName())
            .replace("%max%", group.limitText())
            .replace("%place_price%", plugin.getVaultHook().format(group.getPlacePrice()))
            .replace("%cut_price%", plugin.getVaultHook().format(group.getCutPrice()))
            .replace("%pending%", pending));
    }

    /** Sous-commandes que l'expéditeur a le droit d'utiliser. */
    private static List<String> allowed(CommandSender sender) {
        List<String> allowed = new ArrayList<>();
        for (String sub : SUBCOMMANDS) {
            if (sender.hasPermission(PERMISSION_PREFIX + sub)) {
                allowed.add(sub);
            }
        }
        return allowed;
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String label, String[] args) {
        List<String> out = new ArrayList<>();
        List<String> allowed = allowed(sender);
        if (args.length == 1) {
            String typed = args[0].toLowerCase(Locale.ROOT);
            allowed.stream().filter(sub -> sub.startsWith(typed)).forEach(out::add);
        } else if (args.length == 3 && args[0].equalsIgnoreCase("give") && allowed.contains("give") && plugin.getStickManager() != null) {
            String typed = args[2].toLowerCase(Locale.ROOT);
            plugin.getStickManager().kinds().stream().filter(kind -> kind.toLowerCase(Locale.ROOT).startsWith(typed)).forEach(out::add);
        } else if (args.length == 2 && List.of("info", "give").contains(args[0].toLowerCase(Locale.ROOT)) && allowed.contains(args[0].toLowerCase(Locale.ROOT))) {
            String typed = args[1].toLowerCase(Locale.ROOT);
            for (Player online : Bukkit.getOnlinePlayers()) {
                if (online.getName().toLowerCase(Locale.ROOT).startsWith(typed)) {
                    out.add(online.getName());
                }
            }
        }
        return out;
    }
}
