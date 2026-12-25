package org.Cry_Legende.sHWorldEditJoueur.buildstick;

import org.Cry_Legende.sH3DItems.api.Objets3D;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.server.ServiceRegisterEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.Plugin;

import java.util.List;

/**
 * Le BuildStick en 3D, par SH3DItems : ce plugin dit quel modèle le montre et quand il fait un geste, tout le reste se passe ici comme sans lui.
 */
final class Look3D extends Look implements Listener {

    private final Plugin plugin;
    private final StickItems items;

    Look3D(Plugin plugin, StickItems items) {
        this.plugin = plugin;
        this.items = items;
        connect();
    }

    private static Objets3D api() {
        return Bukkit.getServicesManager().load(Objets3D.class);
    }

    private void connect() {
        Objets3D api = api();
        if (api != null) {
            api.brancher(plugin, List.of(StickItems.TYPE), item -> {
                StickItems.Stick s = items.read(item);
                return s == null || s.kind().model().isEmpty() ? null : new Objets3D.Vue(s.kind().model(), List.of(), s.left() / (double) s.most(), "");
            });
        }
    }

    /** SH3DItems a redémarré : il ne sait plus rien. */
    @EventHandler
    public void onService(ServiceRegisterEvent event) {
        if (event.getProvider().getService() == Objets3D.class) {
            connect();
        }
    }

    @Override
    void reload() {
        Objets3D api = api();
        if (api != null) {
            api.relire(plugin);
        }
    }

    @Override
    void ready(Player player, Boolean ready) {
        Objets3D api = api();
        if (api != null) {
            api.auClic(player, ready == null ? null : ready ? "penche" : "");
        }
    }

    @Override
    void gesture(Player player, String gesture, double force) {
        Objets3D api = api();
        if (api != null) {
            api.geste(player, gesture, force);
        }
    }

    @Override
    void carry(Player player, Material block, Material around) {
        Objets3D api = api();
        if (api != null) {
            api.porte(player, block == null ? null : ItemStack.of(block), around == null ? null : ItemStack.of(around));
        }
    }

    @Override
    void broken(Player player) {
        Objets3D api = api();
        if (api == null || !api.briser(player, "casse")) {
            super.broken(player);
        }
    }
}
