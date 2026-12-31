package org.Cry_Legende.sHWorldEditJoueur;

import com.bgsoftware.superiorskyblock.api.island.IslandPrivilege;
import org.Cry_Legende.sHWorldEditJoueur.api.BuildSticks;
import org.Cry_Legende.sHWorldEditJoueur.buildstick.Gifts;
import org.Cry_Legende.sHWorldEditJoueur.buildstick.StickManager;
import org.Cry_Legende.sHWorldEditJoueur.commands.AdminCommand;
import org.Cry_Legende.sHWorldEditJoueur.config.ConfigManager;
import org.Cry_Legende.sHWorldEditJoueur.hooks.SuperiorSkyblockHook;
import org.Cry_Legende.sHWorldEditJoueur.listeners.PlacedBlocksListener;
import org.Cry_Legende.sHWorldEditJoueur.managers.LogManager;
import org.Cry_Legende.sHWorldEditJoueur.managers.ZoneManager;
import org.Cry_Legende.socle.Rideau;
import org.Cry_Legende.socle.Socle;
import org.Cry_Legende.socle.VoileObjets;
import org.bukkit.plugin.ServicePriority;
import org.bukkit.plugin.java.JavaPlugin;

import java.util.logging.Level;

public final class SHWorldEditJoueur extends JavaPlugin {

    // Core Components
    private ConfigManager configManager;
    private ZoneManager zoneManager;
    private LogManager logManager;
    // Grise dans l'inventaire ce que la fenêtre ouverte ne prend pas
    private VoileObjets veil;
    // Null sans PacketEvents
    private StickManager stickManager;
    private Gifts gifts;

    // Hooks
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
        // rien ne se dessine derrière un mur
        Rideau.tirer(this);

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
        this.logManager = new LogManager(this);
        this.veil = new VoileObjets(this);
        this.zoneManager = new ZoneManager(this);
        getServer().getPluginManager().registerEvents(new PlacedBlocksListener(zoneManager), this);

        // 4. BuildSticks : ce qu'ils montrent d'avance passe par PacketEvents
        if (getServer().getPluginManager().isPluginEnabled("packetevents")) {
            this.stickManager = new StickManager(this, zoneManager);
            stickManager.start();
            this.gifts = new Gifts(this, stickManager);
            getServer().getPluginManager().registerEvents(gifts, this);
            getServer().getServicesManager().register(BuildSticks.class, stickManager, this, ServicePriority.Normal);
        } else {
            getLogger().severe("PacketEvents est absent : les BuildSticks ne marchent pas.");
        }

        // 5. Commandes
        AdminCommand adminCommand = new AdminCommand(this);
        getCommand("shworldeditjoueur").setExecutor(adminCommand);
        getCommand("shworldeditjoueur").setTabCompleter(adminCommand);
    }

    @Override
    public void onDisable() {
        getServer().getServicesManager().unregisterAll(this);
        if (stickManager != null) {
            stickManager.stop();
        }
        if (veil != null) {
            veil.arreter();
        }
        if (zoneManager != null) {
            zoneManager.shutdown();
        }
    }

    private boolean setupHooks() {
        this.ssbHook = new SuperiorSkyblockHook(this);
        return ssbHook.setup();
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

    public SuperiorSkyblockHook getSsbHook() {
        return ssbHook;
    }

    public ZoneManager getZoneManager() {
        return zoneManager;
    }

    public LogManager getLogManager() {
        return logManager;
    }

    public VoileObjets getVeil() {
        return veil;
    }

    /** Null avec {@link #getStickManager}. */
    public Gifts getGifts() {
        return gifts;
    }

    /** Null si les BuildSticks ne marchent pas ici (PacketEvents absent). */
    public StickManager getStickManager() {
        return stickManager;
    }
}
