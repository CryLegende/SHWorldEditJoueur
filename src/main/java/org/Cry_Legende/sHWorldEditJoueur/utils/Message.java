package org.Cry_Legende.sHWorldEditJoueur.utils;

import org.Cry_Legende.socle.Couleurs;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.JoinConfiguration;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.event.HoverEvent;
import net.kyori.adventure.text.format.TextDecoration;
import org.Cry_Legende.sHWorldEditJoueur.config.ConfigManager;
import org.bukkit.Material;
import org.bukkit.command.CommandSender;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Un texte de messages.yml en cours de remplissage. Les nombres et les mots y sont écrits, les noms de blocs (traduits
 * par le client du joueur) et les boutons cliquables y sont posés comme composants. Chaque ligne du texte est une ligne
 * de chat ou de description.
 */
public final class Message {

    private final ConfigManager config;
    private final String text;
    private final Map<String, String> values = new LinkedHashMap<>();
    private final Map<String, Component> parts = new LinkedHashMap<>();

    private Message(ConfigManager config, String text) {
        this.config = config;
        this.text = text;
    }

    /** Message de chat, avec le préfixe commun de messages.yml. */
    public static Message chat(ConfigManager config, String key) {
        return new Message(config, config.getMessage(key));
    }

    /** Nom ou description d'une icône, sans préfixe. */
    public static Message icon(ConfigManager config, String key) {
        return new Message(config, config.getText(key));
    }

    /** Écrit une valeur à la place de {@code %name%}. Avec {@code amount}, {@code %s%} met les mots qui suivent au pluriel : « 1 bloc », « 2 blocs ». */
    public Message with(String name, Object value) {
        String written = String.valueOf(value);
        values.put('%' + name + '%', written);
        if (name.equals("amount")) {
            values.put("%s%", written.equals("0") || written.equals("1") ? "" : "s");
        }
        return this;
    }

    /** Met le nom du bloc, dans la langue du joueur, à la place de {@code %name%}. */
    public Message block(String name, Material material) {
        return part(name, Component.translatable(material.translationKey()));
    }

    /** Met ce texte, déjà en couleurs ou dans la langue du joueur, à la place de {@code %name%}. */
    public Message part(String name, Component value) {
        parts.put('%' + name + '%', value);
        return this;
    }

    /**
     * Met un bouton à la place de {@code %name%} (tirets de {@code key} devenus des _) : son texte est {@code key} dans
     * messages.yml, il lance {@code command} au clic et montre {@code key-hover} au survol (vide : rien). À appeler après
     * {@link #with} : les valeurs déjà données servent aussi dans ces deux textes.
     */
    public Message button(String key, String command) {
        Component label = Couleurs.composant(fill(config.getText(key))).clickEvent(ClickEvent.runCommand(command));
        String hover = fill(config.getText(key + "-hover"));
        if (!hover.isEmpty()) {
            label = label.hoverEvent(HoverEvent.showText(Couleurs.composant(hover)));
        }
        parts.put('%' + key.replace('-', '_') + '%', label);
        return this;
    }

    /** Envoie le message, une ligne de chat par ligne. Un message vide dans messages.yml n'est pas envoyé. */
    public void send(CommandSender target) {
        for (Component line : lines()) {
            target.sendMessage(line);
        }
    }

    /** Le message en un seul texte, pour un autre plugin qui l'écrira lui-même. Vide si messages.yml l'a vidé. */
    public Component text() {
        return Component.join(JoinConfiguration.newlines(), lines());
    }

    /** Lignes d'un nom ou d'une description d'icône, sans l'italique que le jeu leur met. */
    public List<Component> lore() {
        return lines().stream()
            .map(line -> line.decorationIfAbsent(TextDecoration.ITALIC, TextDecoration.State.FALSE))
            .toList();
    }

    private List<Component> lines() {
        List<Component> lines = new ArrayList<>();
        if (text.isEmpty()) {
            return lines;
        }
        for (String raw : text.split("\n", -1)) {
            String filled = fill(raw);
            // Ligne faite d'une valeur vide cette fois : pas de ligne blanche à la place
            if (filled.isEmpty() && !raw.isEmpty()) {
                continue;
            }
            for (String line : filled.split("\n", -1)) {
                lines.add(component(line));
            }
        }
        return lines;
    }

    private Component component(String line) {
        Component component = Couleurs.composant(line);
        for (Map.Entry<String, Component> part : parts.entrySet()) {
            if (line.contains(part.getKey())) {
                component = component.replaceText(b -> b.matchLiteral(part.getKey()).replacement(part.getValue()));
            }
        }
        return component;
    }

    private String fill(String raw) {
        String filled = raw;
        for (Map.Entry<String, String> value : values.entrySet()) {
            filled = filled.replace(value.getKey(), value.getValue());
        }
        return filled;
    }
}
