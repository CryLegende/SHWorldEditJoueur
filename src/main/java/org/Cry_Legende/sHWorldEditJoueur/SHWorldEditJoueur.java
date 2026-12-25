package org.Cry_Legende.sHWorldEditJoueur;

import com.bgsoftware.superiorskyblock.api.island.IslandPrivilege;
import org.Cry_Legende.sHWorldEditJoueur.api.ZoneEditor;
import org.Cry_Legende.sHWorldEditJoueur.buildstick.StickManager;
import org.Cry_Legende.sHWorldEditJoueur.commands.AdminCommand;
import org.Cry_Legende.sHWorldEditJoueur.commands.CutCommand;
import org.Cry_Legende.sHWorldEditJoueur.commands.PlaceCommand;
import org.Cry_Legende.sHWorldEditJoueur.config.ConfigManager;
import org.Cry_Legende.sHWorldEditJoueur.hooks.FAWEHook;
import org.Cry_Legende.sHWorldEditJoueur.hooks.SuperiorSkyblockHook;
import org.Cry_Legende.sHWorldEditJoueur.hooks.VaultHook;
import org.Cry_Legende.sHWorldEditJoueur.listeners.InventoryListener;
import org.Cry_Legende.sHWorldEditJoueur.listeners.PlacedBlocksListener;
import org.Cry_Legende.sHWorldEditJoueur.listeners.PlayerListener;
import org.Cry_Legende.sHWorldEditJoueur.managers.ActionManager;
import org.Cry_Legende.sHWorldEditJoueur.managers.LogManager;
import org.Cry_Legende.sHWorldEditJoueur.managers.WorldEditManager;
import org.Cry_Legende.sHWorldEditJoueur.managers.ZoneManager;
import org.Cry_Legende.sHWorldEditJoueur.menu.PlaceMenu;
import org.Cry_Legende.socle.Socle;
import org.Cry_Legende.socle.VoileObjets;
import org.bukkit.entity.Player;
import org.bukkit.plugin.ServicePriority;
import org.bukkit.plugin.java.JavaPlugin;

import java.util.logging.Level;

public final class SHWorldEditJoueur extends JavaPlugin {

    /** /place et /cut (tous les joueurs par défaut). */
    public static final String PERMISSION_USE = "shworldeditjoueur.use";

    // Core Components
    private ConfigManager configManager;
    private ActionManager actionManager;
    private WorldEditManager worldEditManager;
    private LogManager logManager;
    // Grise dans l'inventaire ce que la fenêtre ouverte ne prend pas
    private VoileObjets veil;
    // Null sans PacketEvents
    private StickManager stickManager;

    // Hooks
    private VaultHook vaultHook;
    private FAWEHook faweHook;
    private SuperiorSkyblockHook ssbHook;
    public final String worldEditPrivilegeName = "SHWORLDEDIT_USE";

    /**
     * Le privilège d'île est enregistré avant le onEnable de SuperiorSkyblock2 : il doit exister dans l'API avant que
     * SSB2 charge les données des joueurs et des îles. SuperiorSkyblock2 est en softdepend, donc ses classes sont
     * déjà visibles ici.
     */
    @Override
    public void onLoad() {
        registerIslandPermission();
    }

    @Override
    public void onEnable() {
        Socle.demarrer(this);

        // 1. Initialisation de la configuration
        this.configManager = new ConfigManager(this);
        configManager.loadConfig();

        // 2. Dépendances (le privilège d'île a déjà été enregistré dans le onLoad)
        if (!setupHooks()) {
            getLogger().severe("Une dépendance requise est manquante ! Le plugin va se désactiver.");
            getServer().getPluginManager().disablePlugin(this);
            return;
        }

        // 3. Initialisation des managers internes
        this.actionManager = new ActionManager(this);
        this.worldEditManager = new WorldEditManager(this);
        this.logManager = new LogManager(this);
        this.veil = new VoileObjets(this);

        // 4. Commandes
        setupCommands();

        // 5. Listeners
        getServer().getPluginManager().registerEvents(new PlayerListener(this), this);
        getServer().getPluginManager().registerEvents(new InventoryListener(this), this);
        getServer().getPluginManager().registerEvents(new PlacedBlocksListener(worldEditManager), this);

        // 6. API sans prix, pour un outil qui s'use
        ZoneManager zoneManager = new ZoneManager(this, worldEditManager);
        getServer().getServicesManager().register(ZoneEditor.class, zoneManager, this, ServicePriority.Normal);

        // 7. BuildSticks : ce qu'ils montrent d'avance passe par PacketEvents
        if (getServer().getPluginManager().isPluginEnabled("packetevents")) {
            this.stickManager = new StickManager(this, zoneManager);
            stickManager.start();
        } else {
            getLogger().warning("PacketEvents est absent : les BuildSticks ne marchent pas. /place et /cut n'en ont pas besoin.");
        }
    }

    @Override
    public void onDisable() {
        getServer().getServicesManager().unregisterAll(this);
        if (stickManager != null) {
            stickManager.stop();
        }
        // Une fenêtre de /place restée ouverte sans le plugin laisserait prendre ses icônes
        for (Player player : getServer().getOnlinePlayers()) {
            if (player.getOpenInventory().getTopInventory().getHolder(false) instanceof PlaceMenu) {
                actionManager.cancelAction(player, false);
                player.closeInventory();
            }
        }
        if (veil != null) {
            veil.arreter();
        }
        if (worldEditManager != null) {
            worldEditManager.shutdown();
        }
    }

    private void setupCommands() {
        PlaceCommand placeCommand = new PlaceCommand(this);
        getCommand("place").setExecutor(placeCommand);
        getCommand("place").setTabCompleter(placeCommand);

        CutCommand cutCommand = new CutCommand(this);
        getCommand("cut").setExecutor(cutCommand);
        getCommand("cut").setTabCompleter(cutCommand);

        AdminCommand adminCommand = new AdminCommand(this);
        getCommand("shworldeditjoueur").setExecutor(adminCommand);
        getCommand("shworldeditjoueur").setTabCompleter(adminCommand);
    }

    private boolean setupHooks() {
        this.faweHook = new FAWEHook(getLogger());
        if (!faweHook.setup()) return false;

        this.ssbHook = new SuperiorSkyblockHook(this);
        if (!ssbHook.setup()) return false;

        this.vaultHook = new VaultHook();
        if (!vaultHook.setupEconomy()) return false;

        return true;
    }

    /**
     * Enregistre la permission custom.
     * Appelé depuis onLoad pour précéder l'initialisation de SSB2.
     */
    private void registerIslandPermission() {
        try {
            // SSB2 absent : classe introuvable, signalé plus bas
            Class.forName("com.bgsoftware.superiorskyblock.api.island.IslandPrivilege");

            boolean alreadyExists = false;
            try {
                if (IslandPrivilege.getByName(worldEditPrivilegeName) != null) {
                    alreadyExists = true;
                }
            } catch (Exception ignored) {
                // Fallback ancienne méthode
                for (IslandPrivilege privilege : IslandPrivilege.values()) {
                    if (privilege.getName().equalsIgnoreCase(worldEditPrivilegeName)) {
                        alreadyExists = true;
                        break;
                    }
                }
            }

            if (!alreadyExists) {
                IslandPrivilege.register(worldEditPrivilegeName);
            }
        } catch (ClassNotFoundException e) {
            getLogger().warning("SuperiorSkyblock2 introuvable durant le onLoad. L'enregistrement de la permission est annulé.");
        } catch (Exception e) {
            getLogger().log(Level.WARNING, "Erreur lors de l'enregistrement de la permission dans onLoad.", e);
        }
    }

    // --- Accès aux composants ---
    public ConfigManager getConfigManager() {
        return configManager;
    }

    public VaultHook getVaultHook() {
        return vaultHook;
    }

    public FAWEHook getFaweHook() {
        return faweHook;
    }

    public SuperiorSkyblockHook getSsbHook() {
        return ssbHook;
    }

    public ActionManager getActionManager() {
        return actionManager;
    }

    public WorldEditManager getWorldEditManager() {
        return worldEditManager;
    }

    public LogManager getLogManager() {
        return logManager;
    }

    public VoileObjets getVeil() {
        return veil;
    }

    /** Null si les BuildSticks ne marchent pas ici (PacketEvents absent). */
    public StickManager getStickManager() {
        return stickManager;
    }
}
