package org.Cry_Legende.sHWorldEditJoueur.buildstick;

import org.Cry_Legende.sHWorldEditJoueur.config.ConfigManager;
import org.Cry_Legende.sHWorldEditJoueur.utils.Message;
import org.bukkit.Bukkit;
import org.bukkit.NamespacedKey;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.InventoryType;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataType;

import java.util.Locale;

/**
 * Les premiers pas avec un BuildStick : au viseur, une seule consigne à la fois, et la suivante quand elle est faite. Choisir son bloc, dessiner une zone, la
 * remplir, ouvrir la fenêtre. Un joueur ne les fait qu'une fois ; ensuite, seul un BuildStick sans bloc lui dit encore comment en choisir un.
 *
 * <p>Fil principal, comme {@link StickSession}.
 */
final class Lesson {

    private enum Step {
        /** Sans bloc choisi, rien d'autre ne marche : cette consigne reste tant qu'il le faut. */
        CHOOSE, DRAW, FILL, MENU,
        /** Il a tout essayé. */
        END;

        final String key = "stick-lesson-" + name().toLowerCase(Locale.ROOT);
    }

    /** Tous les combien de ticks elle repart, avant que le jeu ne l'efface ; au bout de combien elle se tait, s'il fait autre chose ; et la dernière. */
    private static final int AGAIN = 40, LONG = 600, LAST = 60;
    private static final byte STARTED = 1, DONE = 2;

    private final StickManager manager;
    private final ConfigManager config;
    private final Player player;
    private final StickSight sight;
    private final boolean canHold;
    private final NamespacedKey progress;

    private Step step;
    /** Il les fait toutes, pas seulement la première. */
    private boolean whole;
    private int since;
    private boolean shown, silent;
    private String mode = "";

    Lesson(StickManager manager, Player player, StickSight sight, boolean canHold) {
        this.manager = manager;
        this.config = manager.config();
        this.player = player;
        this.sight = sight;
        this.canHold = canHold;
        this.progress = new NamespacedKey(manager.plugin(), "buildstick_lesson");
    }

    /**
     * Il prend un BuildStick en main, ou change de mode.
     *
     * @param empty il lui faut un bloc, et il n'en a pas choisi
     * @param zone  une zone l'attend ici
     */
    void start(boolean empty, boolean zone, StickSession.Mode mode) {
        this.mode = mode.key;
        byte far = player.getPersistentDataContainer().getOrDefault(progress, PersistentDataType.BYTE, (byte) 0);
        whole = far != DONE;
        if (empty) {
            go(Step.CHOOSE);
        } else if (step == Step.CHOOSE) {
            chosen();
        } else if (step == null && far == STARTED) {
            go(zone ? Step.FILL : Step.DRAW);
        }
    }

    void chosen() {
        if (step == Step.CHOOSE) {
            if (whole) {
                save(STARTED);
                go(Step.DRAW);
            } else {
                stop();
            }
        }
    }

    void drawn() {
        if (step == Step.DRAW) {
            sight.sound("minecraft:entity.experience_orb.pickup", 0.35f, 1.2f);
            go(Step.FILL);
        }
    }

    void erased() {
        if (step == Step.FILL) {
            go(Step.DRAW);
        }
    }

    void filled() {
        if (step == Step.DRAW || step == Step.FILL) {
            go(Step.MENU);
        } else if (step == null && !player.getPersistentDataContainer().has(progress)) {
            // il s'en servait déjà avant : il n'a plus rien à apprendre
            save(DONE);
        }
    }

    void opened() {
        if (step == Step.MENU) {
            save(DONE);
            sight.sound("minecraft:entity.player.levelup", 0.5f, 1);
            step = Step.END;
            silent = false;
        }
    }

    void stop() {
        step = null;
        hide();
    }

    /** Une consigne lui dit déjà quoi faire. */
    boolean speaks() {
        return step != null && !silent;
    }

    /** @param busy il est en plein geste : c'est la barre d'action qui l'aide */
    void tick(int tick, boolean busy) {
        if (!speaks()) {
            return;
        }
        if (busy || player.getOpenInventory().getTopInventory().getType() != InventoryType.CRAFTING) {
            hide();
        } else if (!shown) {
            if (step == Step.END) {
                since = tick;
            }
            say();
        } else if (step != Step.CHOOSE && tick - since > (step == Step.END ? LAST : LONG)) {
            silent = true;
            hide();
            if (step == Step.END) {
                step = null;
            }
        } else if ((tick - since) % AGAIN == 0) {
            say();
        }
    }

    private void go(Step next) {
        step = next;
        since = Bukkit.getCurrentTick();
        silent = false;
        say();
    }

    private void say() {
        shown = true;
        String text = config.getText(switch (step) {
            case CHOOSE -> carries() ? step.key : "stick-lesson-empty";
            case DRAW -> step.key + (canHold ? "-hold" : "-tap");
            case FILL -> step.key + '-' + mode;
            default -> step.key;
        });
        sight.guide(whole && step != Step.END ? Message.icon(config, "stick-lesson").with("step", step.ordinal() + 1).with("text", text) : Message.icon(config, "stick-lesson-alone").with("text", text));
    }

    private void hide() {
        if (shown) {
            shown = false;
            sight.unguide();
        }
    }

    /** Il a sur lui un bloc à choisir. */
    private boolean carries() {
        for (ItemStack item : player.getInventory().getStorageContents()) {
            if (item != null && !item.isEmpty() && manager.editor().placeable(item)) {
                return true;
            }
        }
        return false;
    }

    private void save(byte far) {
        player.getPersistentDataContainer().set(progress, PersistentDataType.BYTE, far);
    }
}
