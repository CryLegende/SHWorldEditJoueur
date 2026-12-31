package org.Cry_Legende.sHWorldEditJoueur.buildstick;

import io.papermc.paper.connection.PlayerGameConnection;
import io.papermc.paper.dialog.Dialog;
import io.papermc.paper.dialog.DialogResponseView;
import io.papermc.paper.event.player.PlayerCustomClickEvent;
import io.papermc.paper.registry.data.dialog.ActionButton;
import io.papermc.paper.registry.data.dialog.DialogBase;
import io.papermc.paper.registry.data.dialog.action.DialogAction;
import io.papermc.paper.registry.data.dialog.body.DialogBody;
import io.papermc.paper.registry.data.dialog.input.DialogInput;
import io.papermc.paper.registry.data.dialog.type.DialogType;
import net.kyori.adventure.key.Key;
import net.kyori.adventure.text.Component;
import org.Cry_Legende.sHWorldEditJoueur.SHWorldEditJoueur;
import org.Cry_Legende.sHWorldEditJoueur.utils.Message;
import org.Cry_Legende.socle.DialogBlindness;
import org.Cry_Legende.socle.ViaSupport;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerQuitEvent;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;
import java.util.logging.Level;

/** Le nom qu'un joueur donne à un modèle, écrit dans une fenêtre du jeu. Chaque fenêtre a son jeton : seule la réponse de celle qu'on attend compte, une fois. */
final class NameDialog implements Listener {

    private static final String NAMESPACE = "shworldeditjoueur", FIELD = "nom", YES = "oui", NO = "non";
    private static final int WIDTH = 260, BUTTON = 125, LONGEST = 24;
    /** Le premier jeu qui connaît ces fenêtres, la 1.21.6. */
    private static final int FIRST_VERSION = 771;

    private final SHWorldEditJoueur plugin;
    private final DialogBlindness blindness;
    private final Map<UUID, Asked> asked = new ConcurrentHashMap<>();

    private record Asked(String token, Consumer<String> then) {
    }

    NameDialog(SHWorldEditJoueur plugin) {
        this.plugin = plugin;
        blindness = new DialogBlindness(plugin, true);
        plugin.getServer().getPluginManager().registerEvents(this, plugin);
    }

    void stop() {
        asked.clear();
        blindness.shutdown();
    }

    /** Faux si son jeu ne sait pas l'afficher. */
    boolean ask(Player player, String current, Consumer<String> then) {
        int version = ViaSupport.protocol(player);
        if (version > 0 && version < FIRST_VERSION) {
            return false;
        }
        String token = UUID.randomUUID().toString();
        try {
            List<DialogBody> body = Message.icon(plugin.getConfigManager(), "stick-name-body").with("amount", LONGEST).lore().stream().map(line -> (DialogBody) DialogBody.plainMessage(line, WIDTH)).toList();
            DialogInput field = DialogInput.text(FIELD, text("stick-name-field")).width(WIDTH).maxLength(LONGEST).initial(current.substring(0, Math.min(current.length(), LONGEST))).build();
            // titre vide : il est en tête du texte, comme dans toutes les fenêtres du serveur
            DialogBase base = DialogBlindness.stayOpen(DialogBase.builder(Component.empty())).canCloseWithEscape(true).body(body).inputs(List.of(field)).build();
            Dialog dialog = Dialog.create(factory -> factory.empty().base(base).type(DialogType.multiAction(List.of(button("stick-name-yes", token, YES))).columns(1).exitAction(button("stick-name-no", token, NO)).build()));
            asked.put(player.getUniqueId(), new Asked(token, then));
            player.closeInventory();
            blindness.show(player, dialog);
            return true;
        } catch (RuntimeException | LinkageError e) {
            asked.remove(player.getUniqueId());
            plugin.getLogger().log(Level.WARNING, "BuildStick : la fenêtre du nom n'a pas pu s'ouvrir pour " + player.getName(), e);
            return false;
        }
    }

    private Component text(String key) {
        return StickMenu.first(Message.icon(plugin.getConfigManager(), key));
    }

    private ActionButton button(String key, String token, String answer) {
        return ActionButton.builder(text(key)).width(BUTTON).action(DialogAction.customClick(Key.key(NAMESPACE, token + "/" + answer), null)).build();
    }

    @EventHandler
    public void onClick(PlayerCustomClickEvent event) {
        String[] words = event.getIdentifier().value().split("/", -1);
        if (!NAMESPACE.equals(event.getIdentifier().namespace()) || words.length != 2 || !(event.getCommonConnection() instanceof PlayerGameConnection game)) {
            return;
        }
        String typed;
        try {
            DialogResponseView view = event.getDialogResponseView();
            typed = clean(view == null ? null : view.getText(FIELD));
        } catch (RuntimeException e) {
            typed = "";
        }
        String name = typed;
        Player player = game.getPlayer();
        plugin.getServer().getScheduler().runTask(plugin, () -> {
            Asked question = asked.get(player.getUniqueId());
            if (!player.isOnline() || question == null || !question.token.equals(words[0])) {
                return;
            }
            asked.remove(player.getUniqueId());
            blindness.close(player);
            if (words[1].equals(YES) && !name.isEmpty()) {
                question.then.accept(name);
            }
        });
    }

    /** Ni couleur, ni variable : ce nom s'écrit ensuite dans d'autres textes. */
    private static String clean(String typed) {
        if (typed == null || typed.length() > 4 * LONGEST) {
            return "";
        }
        String kept = typed.replaceAll("[&§%<>{}\\p{Cntrl}]", "").replaceAll("\\s+", " ").strip();
        return kept.length() > LONGEST ? kept.substring(0, LONGEST).strip() : kept;
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onQuit(PlayerQuitEvent event) {
        asked.remove(event.getPlayer().getUniqueId());
    }
}
