package org.Cry_Legende.sHWorldEditJoueur.buildstick;

import net.kyori.adventure.text.Component;
import org.Cry_Legende.sHWorldEditJoueur.buildstick.StickSession.Mode;
import org.Cry_Legende.sHWorldEditJoueur.config.ConfigManager;
import org.Cry_Legende.sHWorldEditJoueur.utils.Message;
import org.bukkit.Bukkit;
import org.bukkit.NamespacedKey;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.InventoryType;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataContainer;
import org.bukkit.persistence.PersistentDataType;

import java.util.Locale;
import java.util.function.Supplier;

/**
 * Les premiers pas avec un BuildStick : au viseur, une seule consigne à la fois, et la suivante quand elle est faite. Choisir son bloc, dessiner une zone, la
 * remplir, enlever, ouvrir la fenêtre. Un joueur ne les fait qu'une fois. Qui s'en servait déjà n'apprend que ce qui a changé ; ensuite, seul un BuildStick sans bloc lui dit
 * encore comment en choisir un.
 *
 * <p>Fil principal, comme {@link StickSession}.
 */
final class Lesson {

    private enum Step {
        /** Sans bloc choisi, rien d'autre ne marche : cette consigne reste tant qu'il le faut. */
        CHOOSE, DRAW, FILL,
        /** Son clic gauche enlève. */
        TAKE, MENU,
        /** Il a tout essayé. */
        END;

        final String key = "stick-lesson-" + name().toLowerCase(Locale.ROOT);
    }

    /** Ce qu'il apprend : tout, ce qui a changé depuis qu'il s'en sert, ou seulement qu'il lui faut un bloc. */
    private enum Course {
        WHOLE, NEW, BLOCK
    }

    /** Tous les combien de ticks elle repart, avant que le jeu ne l'efface ; au bout de combien elle se tait, s'il fait autre chose ; et la dernière. */
    private static final int AGAIN = 40, LONG = 600, LAST = 60;
    private static final byte STARTED = 1, DONE = 2;

    private final StickManager manager;
    private final ConfigManager config;
    private final Player player;
    private final StickSight sight;
    private final boolean canHold;
    /** Comment il ouvre la fenêtre. */
    private final Supplier<Component> opens;
    /** Où il en est ; et il connaît les gestes d'aujourd'hui, un bouton pour poser et l'autre pour enlever. */
    private final NamespacedKey progress, gestures;

    private Step step;
    private Course course = Course.BLOCK;
    /** D'où il en est venu à remplir une zone : il y revient s'il l'annule. */
    private Step before = Step.DRAW;
    /** Il a déjà enlevé quelque chose, et ouvert la fenêtre de lui-même. */
    private boolean took, looked;
    private int since;
    private boolean shown, silent;
    /** Ce que fait la zone qui l'attend. */
    private Mode mode = Mode.SET;

    Lesson(StickManager manager, Player player, StickSight sight, boolean canHold, Supplier<Component> opens) {
        this.manager = manager;
        this.config = manager.config();
        this.player = player;
        this.sight = sight;
        this.canHold = canHold;
        this.opens = opens;
        this.progress = new NamespacedKey(manager.plugin(), "buildstick_lesson");
        this.gestures = new NamespacedKey(manager.plugin(), "buildstick_gestures");
    }

    /**
     * Il prend un BuildStick en main, ou change de geste.
     *
     * @param empty il lui faut un bloc, et il n'en a pas choisi
     * @param zone  ce que fait la zone qui l'attend ici, null : aucune ne l'attend
     */
    void start(boolean empty, Mode zone) {
        PersistentDataContainer kept = player.getPersistentDataContainer();
        byte far = kept.getOrDefault(progress, PersistentDataType.BYTE, (byte) 0);
        // un bloc déjà choisi sans avoir rien appris : il s'en servait avant qu'il n'y ait de leçon
        course = far == STARTED || far == 0 && empty ? Course.WHOLE : kept.has(gestures) ? Course.BLOCK : Course.NEW;
        if (empty) {
            go(Step.CHOOSE);
        } else if (step == Step.CHOOSE) {
            chosen();
        } else if (step == null && course == Course.WHOLE) {
            before = Step.DRAW;
            mode = zone == null ? Mode.SET : zone;
            go(zone == null ? Step.DRAW : Step.FILL);
        } else if (step == null && course == Course.NEW) {
            next();
        }
    }

    void chosen() {
        if (step != Step.CHOOSE) {
            return;
        }
        switch (course) {
            case WHOLE -> {
                save(progress, STARTED);
                go(Step.DRAW);
            }
            case NEW -> next();
            case BLOCK -> stop();
        }
    }

    /** Une zone est dessinée : elle attend son clic. */
    void drawn(Mode m) {
        if (step == Step.DRAW || step == Step.TAKE && m == Mode.REMOVE) {
            before = step;
            sight.sound(Cue.DONE, 1, 1);
        } else if (step != Step.FILL || m == mode) {
            return;
        }
        mode = m;
        go(Step.FILL);
    }

    void erased() {
        if (step == Step.FILL) {
            go(before);
        }
    }

    /** Une zone est faite. */
    void filled(Mode m) {
        took |= m == Mode.REMOVE;
        if (step == Step.DRAW || step == Step.FILL || step == Step.TAKE && took) {
            next();
        }
    }

    /** D'un simple clic, un bloc est parti. */
    void removed() {
        took = true;
        if (step == Step.TAKE) {
            next();
        }
    }

    /** Il ouvre la fenêtre, son bloc déjà choisi. */
    void opened() {
        looked = true;
        if (step == Step.MENU) {
            next();
        }
    }

    /** Ce qu'il n'a pas encore fait. */
    private void next() {
        if (!took || !looked) {
            go(took ? Step.MENU : Step.TAKE);
            return;
        }
        learned();
        sight.sound(Cue.GIFT, 1, 1);
        step = Step.END;
        silent = false;
    }

    private void learned() {
        save(progress, DONE);
        save(gestures, DONE);
    }

    void stop() {
        step = null;
        hide();
    }

    /** Une consigne lui dit déjà quoi faire. {@code zone} : une zone attend son clic, et une seule consigne en parle. */
    boolean speaks(boolean zone) {
        return step != null && !silent && (!zone || step == Step.FILL);
    }

    /**
     * @param busy il est en plein geste, ou vise un chantier : autre chose lui dit déjà ce que font ses clics
     * @param zone une zone attend son clic
     */
    void tick(int tick, boolean busy, boolean zone) {
        if (!speaks(false)) {
            return;
        }
        if (busy || !speaks(zone) || player.getOpenInventory().getTopInventory().getType() != InventoryType.CRAFTING) {
            hide();
        } else if (!shown) {
            if (step == Step.END) {
                since = tick;
            }
            say();
        } else if (step != Step.CHOOSE && tick - since > (step == Step.END ? LAST : LONG)) {
            silent = true;
            hide();
            if (step == Step.MENU) {
                // il l'a eue longtemps sous les yeux : elle ne reviendra pas à chaque fois
                learned();
            } else if (step == Step.END) {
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
            case CHOOSE -> carries(manager, player) ? step.key : "stick-lesson-empty";
            case DRAW, END -> step.key + (canHold ? "-hold" : "-tap");
            case FILL -> step.key + '-' + mode.key;
            default -> step.key;
        });
        boolean fresh = course == Course.NEW && (step == Step.TAKE || step == Step.MENU);
        Message said = course == Course.WHOLE && step != Step.END ? Message.icon(config, "stick-lesson").with("step", step.ordinal() + 1).with("steps", Step.END.ordinal())
            : Message.icon(config, fresh ? "stick-lesson-new" : "stick-lesson-alone");
        sight.guide(said.with("text", text).with("button", config.getText(canHold && mode == Mode.REMOVE ? "stick-left" : "stick-right")).part("menu", opens.get()));
    }

    private void hide() {
        if (shown) {
            shown = false;
            sight.unguide();
        }
    }

    /** Il a sur lui un bloc à choisir. */
    static boolean carries(StickManager manager, Player player) {
        for (ItemStack item : player.getInventory().getStorageContents()) {
            if (item != null && !item.isEmpty() && manager.editor().placeable(item)) {
                return true;
            }
        }
        return false;
    }

    private void save(NamespacedKey key, byte far) {
        player.getPersistentDataContainer().set(key, PersistentDataType.BYTE, far);
    }
}
