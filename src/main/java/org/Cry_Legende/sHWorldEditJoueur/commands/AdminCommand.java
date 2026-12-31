package org.Cry_Legende.sHWorldEditJoueur.commands;

import org.Cry_Legende.sHWorldEditJoueur.SHWorldEditJoueur;
import org.Cry_Legende.sHWorldEditJoueur.buildstick.StickManager;
import org.Cry_Legende.sHWorldEditJoueur.config.ConfigManager;
import org.Cry_Legende.sHWorldEditJoueur.config.ReloadException;
import org.Cry_Legende.sHWorldEditJoueur.utils.Common;
import org.bukkit.Bukkit;
import org.bukkit.OfflinePlayer;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabExecutor;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.stream.Stream;

/**
 * /shworldeditjoueur : administration du plugin (reload, info, sticks, give, gift, others), console comprise.
 */
public class AdminCommand implements TabExecutor {

    private static final String PERMISSION_PREFIX = "shworldeditjoueur.admin.";
    private static final List<String> SUBCOMMANDS = List.of("reload", "info", "sticks", "give", "gift", "others");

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
                case "gift" -> give(sender, args, true);
                case "others" -> others(sender, args);
                default -> give(sender, args, false);
            }
        }
        return true;
    }

    /** others &lt;on|off&gt; &lt;joueur&gt; : les zones que dessinent les autres se montrent à lui, ou non. Il n'en lit rien, c'est un réglage de ses effets visuels. */
    private void others(CommandSender sender, String[] args) {
        ConfigManager config = plugin.getConfigManager();
        boolean on = args.length > 1 && args[1].equalsIgnoreCase("on");
        Player target = args.length < 3 ? null : Bukkit.getPlayerExact(args[2]);
        if (plugin.getStickManager() == null) {
            Common.sendMessage(sender, config.getMessage("sticks-off"));
        } else if (args.length < 3 || !on && !args[1].equalsIgnoreCase("off")) {
            Common.sendMessage(sender, config.getMessage("usage-others"));
        } else if (target == null) {
            Common.sendMessage(sender, config.getMessage("player-not-found").replace("%player%", args[2]));
        } else {
            plugin.getStickManager().others(target, on);
            Common.sendMessage(sender, config.getMessage(on ? "others-on" : "others-off").replace("%player%", target.getName()));
        }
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

    /**
     * give &lt;joueur&gt; &lt;BuildStick&gt; [quantité] [blocs]. {@code told} : c'est un cadeau, le joueur le lit, et l'attend s'il est absent ; sinon la
     * commande ne lui dit rien (une box écrit elle-même son message).
     */
    private void give(CommandSender sender, String[] args, boolean told) {
        ConfigManager config = plugin.getConfigManager();
        StickManager sticks = plugin.getStickManager();
        if (sticks == null) {
            Common.sendMessage(sender, config.getMessage("sticks-off"));
            return;
        }
        OfflinePlayer target = args.length < 2 ? null : told ? known(args[1]) : Bukkit.getPlayerExact(args[1]);
        int blocks = args.length < 3 ? 0 : sticks.blocks(args[2]);
        int amount = args.length < 4 ? 1 : positive(args[3], 64);
        int left = args.length < 5 ? blocks : positive(args[4], Integer.MAX_VALUE);
        if (args.length < 3 || amount == 0 || blocks != 0 && left == 0) {
            Common.sendMessage(sender, config.getMessage(told ? "usage-gift" : "usage-give"));
        } else if (target == null) {
            Common.sendMessage(sender, config.getMessage(told ? "gift-unknown" : "player-not-found").replace("%player%", args[1]));
        } else if (blocks == 0) {
            Common.sendMessage(sender, config.getMessage("stick-unknown").replace("%stick%", args[2]).replace("%sticks%", String.join(", ", sticks.kinds())));
        } else {
            boolean here = true;
            if (told) {
                here = plugin.getGifts().give(target, target.getName() == null ? args[1] : target.getName(), args[2], amount, left);
            } else {
                sticks.give(target.getPlayer(), args[2], amount, left);
            }
            Common.sendMessage(sender, config.getMessage(here ? "stick-given" : "gift-waiting").replace("%player%", target.getName() == null ? args[1] : target.getName())
                .replace("%amount%", String.valueOf(amount)).replace("%stick%", args[2]).replace("%blocks%", Common.number(left)));
        }
    }

    /** Un joueur déjà venu, connecté ou non. Null : ce pseudo n'a jamais joué ici. */
    private static OfflinePlayer known(String name) {
        Player here = Bukkit.getPlayerExact(name);
        if (here != null) {
            return here;
        }
        OfflinePlayer player = Bukkit.getOfflinePlayer(name);
        return player.hasPlayedBefore() ? player : null;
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
     * problème) est donnée à l'expéditeur et à la console.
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
        plugin.getZoneManager().reload();
        if (plugin.getStickManager() != null) {
            plugin.getStickManager().reload();
        }
        Common.sendMessage(sender, plugin.getConfigManager().getMessage("reload"));
    }

    /** Ce que coûte la recharge à un joueur, selon son grade. */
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
        StickManager sticks = plugin.getStickManager();
        String price = sticks == null ? null : sticks.refillPrice(target);
        Common.sendMessage(sender, config.getMessage(price == null ? "info-closed" : "info").replace("%player%", target.getName()).replace("%price%", String.valueOf(price)));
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
        } else if (args.length == 3 && List.of("give", "gift").contains(args[0].toLowerCase(Locale.ROOT)) && allowed.contains(args[0].toLowerCase(Locale.ROOT)) && plugin.getStickManager() != null) {
            String typed = args[2].toLowerCase(Locale.ROOT);
            plugin.getStickManager().kinds().stream().filter(kind -> kind.toLowerCase(Locale.ROOT).startsWith(typed)).forEach(out::add);
        } else if (args.length == 2 && args[0].equalsIgnoreCase("others") && allowed.contains("others")) {
            Stream.of("on", "off").filter(s -> s.startsWith(args[1].toLowerCase(Locale.ROOT))).forEach(out::add);
        } else if (args.length == 2 && List.of("info", "give", "gift").contains(args[0].toLowerCase(Locale.ROOT)) && allowed.contains(args[0].toLowerCase(Locale.ROOT))
            || args.length == 3 && args[0].equalsIgnoreCase("others") && allowed.contains("others")) {
            String typed = args[args.length - 1].toLowerCase(Locale.ROOT);
            for (Player online : Bukkit.getOnlinePlayers()) {
                if (online.getName().toLowerCase(Locale.ROOT).startsWith(typed)) {
                    out.add(online.getName());
                }
            }
        }
        return out;
    }
}
