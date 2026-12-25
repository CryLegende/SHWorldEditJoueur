package org.Cry_Legende.sHWorldEditJoueur.config;

import org.Cry_Legende.socle.FichierConfig;
import org.Cry_Legende.socle.NomsJeu;
import org.Cry_Legende.sHWorldEditJoueur.SHWorldEditJoueur;
import org.Cry_Legende.sHWorldEditJoueur.buildstick.StickSettings;
import org.Cry_Legende.socle.Couleurs;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Sound;
import org.bukkit.Tag;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.*;

/**
 * Gère le chargement, l'analyse et l'accès aux valeurs de config.yml et de buildsticks.yml, et aux textes de messages.yml.
 * Centralise la configuration pour faciliter la maintenance et l'accès aux données.
 */
public class ConfigManager {

    /** Préfixe du nœud de palier : shworldeditjoueur.group.<clé du groupe dans config.yml> (ex. shworldeditjoueur.group.vip). */
    public static final String GROUP_PERMISSION_PREFIX = "shworldeditjoueur.group.";

    private final SHWorldEditJoueur plugin;

    // Le reload construit de nouvelles valeurs puis les remplace d'un bloc : les champs sont volatiles et les
    // collections jamais modifiées sur place (elles sont lues pendant les actions, qui peuvent durer plusieurs ticks).

    // Settings
    private volatile Tone buildSound;
    private volatile Tone cutSound;
    private volatile Tone choiceSound;
    private volatile Tone pageSound;
    private volatile Tone refusalSound;
    private volatile String cancelWord = "cancel";
    private volatile String confirmWord = "confirm";
    private volatile long cancelTime = 20;
    private volatile int undoTime = 300;
    private volatile boolean placeMenu = true;
    private volatile boolean announcePlaced;
    // Icônes de la fenêtre de /place, par nom (settings.menu-icons)
    private volatile Map<String, Material> menuIcons = Map.of();
    private volatile Map<Material, ItemStack> replaceGiveMap = new HashMap<>();
    // Ensembles : isBlockBanned() est appelé pour chaque bloc d'une sélection
    private volatile Set<Material> bannedPlace = EnumSet.noneOf(Material.class);
    private volatile Set<Material> bannedCut = EnumSet.noneOf(Material.class);
    // Métadonnées Bukkit qui protègent un bloc posé par un autre plugin (générateurs...)
    private volatile List<String> protectedMetadata = List.of();

    // Messages
    private volatile String prefix = "";
    private volatile Map<String, String> messages = new HashMap<>();

    // Groups
    private volatile Map<String, Group> groups = new HashMap<>();

    // BuildSticks
    private volatile StickSettings sticks;

    public ConfigManager(SHWorldEditJoueur plugin) {
        this.plugin = plugin;
    }

    /**
     * Méthode principale pour charger (ou recharger) l'ensemble de la configuration.
     */
    public void loadConfig() {
        YamlConfiguration config = read("config.yml", "groups");
        loadSettings(config);
        loadMessages();
        loadGroups(config);
        sticks = StickSettings.read(read("buildsticks.yml", "sticks"), plugin.getLogger());
    }

    /**
     * Fichier du serveur, avec les options nouvelles du jar. Illisible au démarrage (un reload l'a déjà refusé), celui du jar sert
     * en attendant : jamais des listes de blocs interdits vides.
     *
     * @param contents sections dont le staff choisit les clés
     */
    private YamlConfiguration read(String name, String... contents) {
        try {
            return FichierConfig.charger(plugin, name, contents);
        } catch (IOException | InvalidConfigurationException e) {
            plugin.getLogger().severe(e.getMessage() + ". Celui livré avec le plugin sert en attendant : corrigez-le, puis /shworldeditjoueur reload.");
        }
        YamlConfiguration shipped = new YamlConfiguration();
        try (InputStream in = plugin.getResource(name)) {
            if (in != null) {
                shipped.loadFromString(new String(in.readAllBytes(), StandardCharsets.UTF_8));
            }
        } catch (IOException | InvalidConfigurationException e) {
            plugin.getLogger().severe("Fichier " + name + " du plugin illisible : " + e.getMessage());
        }
        return shipped;
    }

    /**
     * Charge la section 'settings' du config.yml.
     */
    private void loadSettings(YamlConfiguration config) {
        ConfigurationSection settings = config.getConfigurationSection("settings");
        if (settings == null) {
            settings = config.createSection("settings");
        }

        buildSound = tone(settings, "build-sound");
        cutSound = tone(settings, "cut-sound");
        choiceSound = tone(settings, "choice-sound");
        pageSound = tone(settings, "page-sound");
        refusalSound = tone(settings, "refusal-sound");

        cancelWord = settings.getString("cancel-word", "cancel");
        confirmWord = settings.getString("confirm-word", "confirm");
        cancelTime = Math.max(1, settings.getInt("cancel-time", 20));
        undoTime = Math.max(0, settings.getInt("undo-time", 300));
        placeMenu = settings.getBoolean("place-menu", true);
        announcePlaced = settings.getBoolean("annoncer-blocs-poses", false);
        menuIcons = icons(settings);

        bannedPlace = materials(settings.getStringList("banned-blocks.place"), "banned-blocks.place");
        bannedCut = materials(settings.getStringList("banned-blocks.cut"), "banned-blocks.cut");
        protectedMetadata = settings.getStringList("protected-metadata").stream()
            .map(String::trim)
            .filter(s -> !s.isEmpty())
            .toList();

        Map<Material, ItemStack> newReplaceGive = new HashMap<>();
        List<String> replaceGiveList = settings.getStringList("replace-give");
        for (String entry : replaceGiveList) {
            try {
                String[] parts = entry.split(":");
                if (parts.length != 2) {
                    plugin.getLogger().warning("Format invalide dans 'replace-give': " + entry + " (doit être 'BLOC_SOURCE:BLOC_CIBLE')");
                    continue;
                }

                Material fromMaterial = NomsJeu.materiau(parts[0].trim(), null, null);
                if (fromMaterial == null) {
                    plugin.getLogger().warning("Matériau source invalide dans 'replace-give': " + parts[0]);
                    continue;
                }

                ItemStack toItemStack = parseItemStack(parts[1].trim());
                if (toItemStack != null) {
                    newReplaceGive.put(fromMaterial, toItemStack);
                }
            } catch (Exception e) {
                plugin.getLogger().warning("Erreur de parsing pour l'entrée 'replace-give': " + entry);
            }
        }
        replaceGiveMap = newReplaceGive;
    }

    /**
     * Liste de matériaux de la config : des blocs, et des familles du jeu (« #minecraft:beds »), qui prennent d'elles-mêmes les
     * blocs des prochaines versions. Un nom inconnu est signalé (il ne bloquait rien sans le dire).
     */
    private Set<Material> materials(List<String> names, String path) {
        Set<Material> result = EnumSet.noneOf(Material.class);
        List<String> unknown = new ArrayList<>();
        for (String raw : names) {
            String name = raw.trim();
            Set<Material> found = name.startsWith("#") ? family(name.substring(1)) : single(name);
            if (found.isEmpty()) {
                unknown.add(name);
            }
            result.addAll(found);
        }
        if (!unknown.isEmpty()) {
            plugin.getLogger().warning("config.yml, " + path + " : nom(s) inconnu(s), sans effet : " + String.join(", ", unknown));
        }
        return result;
    }

    private static Set<Material> single(String name) {
        Material material = NomsJeu.materiau(name, null, null);
        return material == null ? Set.of() : Set.of(material);
    }

    /** Blocs d'une famille du jeu (un « tag » de blocs), vide si elle n'existe pas. */
    private static Set<Material> family(String name) {
        NamespacedKey key = NamespacedKey.fromString(name.toLowerCase(Locale.ROOT));
        Tag<Material> tag = key == null ? null : Bukkit.getTag(Tag.REGISTRY_BLOCKS, key, Material.class);
        return tag == null ? Set.of() : tag.getValues();
    }

    /**
     * Icônes de la fenêtre de /place : celles du jar, remplacées par celles du serveur. Une icône illisible (nom inconnu,
     * bloc sans objet) garde celle du jar et le dit dans la console.
     */
    private Map<String, Material> icons(ConfigurationSection settings) {
        Map<String, Material> icons = new HashMap<>();
        for (String key : List.of("info", "full", "walls", "floor", "outline", "replace", "cancel", "back")) {
            String path = "menu-icons." + key;
            Material icon = NomsJeu.materiau(settings.getString(path), plugin.getLogger(), "config.yml, settings." + path);
            if (icon == null || icon.isAir() || !icon.isItem()) {
                ConfigurationSection jar = settings.getDefaultSection();
                icon = NomsJeu.materiau(jar == null ? null : jar.getString(path), null, null);
            }
            icons.put(key, icon == null ? Material.PAPER : icon);
        }
        return icons;
    }

    /**
     * Son, volume et hauteur d'une clé de la section settings (« clé », « clé-volume », « clé-pitch »).
     * Vide ou none : pas de son. Son inconnu : signalé, le son de validation du serveur est joué à la place.
     */
    private Tone tone(ConfigurationSection settings, String key) {
        String raw = settings.getString(key, "ENTITY_EXPERIENCE_ORB_PICKUP");
        if (raw == null || raw.isBlank() || raw.trim().equalsIgnoreCase("none")) {
            return new Tone(null, 0f, 1f);
        }
        Sound sound = sound(raw);
        if (sound == null) {
            plugin.getLogger().warning("Son invalide dans config.yml (settings." + key + ") : " + raw + ". Son de validation utilisé.");
            return new Tone(Sound.ENTITY_EXPERIENCE_ORB_PICKUP, 0.35f, 1.2f);
        }
        return new Tone(sound, (float) settings.getDouble(key + "-volume", 1.0), (float) settings.getDouble(key + "-pitch", 1.0));
    }

    /** Un son de config.yml : le son (null = silence), son volume et sa hauteur. */
    private record Tone(Sound sound, float volume, float pitch) {
        void play(Player player) {
            if (sound != null) {
                player.playSound(player.getLocation(), sound, volume, pitch);
            }
        }
    }

    /**
     * Son lu en config : ancien nom (ENTITY_PLAYER_LEVELUP) ou clé (minecraft:entity.player.levelup).
     */
    private static Sound sound(String raw) {
        return NomsJeu.son(raw, null, null);
    }

    /**
     * Charge messages.yml. Une clé absente reprend le texte livré avec le plugin.
     */
    private void loadMessages() {
        YamlConfiguration yaml = read("messages.yml");
        Map<String, String> newMessages = new HashMap<>();
        Set<String> keys = new LinkedHashSet<>(yaml.getKeys(false));
        if (yaml.getDefaults() != null) {
            keys.addAll(yaml.getDefaults().getKeys(false));
        }
        for (String key : keys) {
            if (key.equals("prefix")) continue;

            String text = yaml.isList(key) ? String.join("\n", yaml.getStringList(key)) : yaml.getString(key);
            newMessages.put(key, Couleurs.codes(text));
        }
        prefix = Couleurs.codes(yaml.getString("prefix", ""));
        messages = newMessages;
    }

    /**
     * Charge la section 'groups' du config.yml et les transforme en objets Group.
     */
    private void loadGroups(YamlConfiguration config) {
        // Section retirée ou mal nommée : les groupes du jar plutôt qu'aucun
        ConfigurationSection shipped = config.getDefaults();
        ConfigurationSection groupSection = config.contains("groups", true) || shipped == null
            ? config.getConfigurationSection("groups") : shipped.getConfigurationSection("groups");
        if (groupSection == null) {
            plugin.getLogger().severe("La section 'groups' est manquante dans config.yml !");
            return;
        }

        Map<String, Group> newGroups = new HashMap<>();
        for (String groupName : groupSection.getKeys(false)) {
            ConfigurationSection current = groupSection.getConfigurationSection(groupName);
            if (current != null) {
                Group group = new Group(
                    groupName,
                    (int) number(current, "priority", 1),
                    (int) number(current, "max-blocks", 500),
                    number(current, "place-price", 30.0),
                    number(current, "cut-price", 30.0)
                );
                newGroups.put(groupName, group);
            }
        }
        groups = newGroups;
    }

    /** Nombre positif d'un groupe. Absent ou illisible (« 34,5 », texte, négatif) : la valeur de secours, et la console le dit. */
    private double number(ConfigurationSection group, String key, double fallback) {
        if (group.get(key) instanceof Number number && Double.isFinite(number.doubleValue()) && number.doubleValue() >= 0) {
            return number.doubleValue();
        }
        plugin.getLogger().warning("config.yml, groups." + group.getName() + "." + key + " : nombre attendu, « " + group.get(key)
            + " » lu. " + fallback + " s'applique en attendant.");
        return fallback;
    }

    /**
     * Analyse une chaîne de caractères pour la convertir en ItemStack.
     */
    private ItemStack parseItemStack(String data) {
        try {
            String[] parts = data.split(";");
            String materialName = parts[0].toUpperCase();

            if ("AIR".equalsIgnoreCase(materialName)) {
                return new ItemStack(Material.AIR);
            }

            Material material = NomsJeu.materiau(parts[0].trim(), null, null);
            if (material == null) {
                plugin.getLogger().warning("Matériau invalide dans 'replace-give' (partie drop): " + materialName);
                return null;
            }

            int amount = 1;
            if (parts.length > 1) {
                amount = Integer.parseInt(parts[1]);
            }
            return new ItemStack(material, amount);
        } catch (Exception e) {
            plugin.getLogger().warning("Erreur de format pour un item dans 'replace-give': " + data);
            return null;
        }
    }

    /**
     * Obtient le groupe le plus prioritaire pour un joueur en fonction de ses permissions.
     */
    public Group getPlayerGroup(Player player) {
        return groups.values().stream()
            .filter(group -> player.hasPermission(GROUP_PERMISSION_PREFIX + group.getName()))
            .max(Comparator.comparingInt(Group::getPriority))
            .orElse(groups.getOrDefault("default", new Group("default", 1, 500, 30, 30)));
    }

    /**
     * Récupère un message depuis la configuration : préfixe devant, codes couleur déjà traduits au chargement.
     */
    public String getMessage(String key) {
        return prefix + getText(key);
    }

    /**
     * Récupère un texte d'interface (icône, bouton) : comme {@link #getMessage}, sans le préfixe des messages de chat.
     */
    public String getText(String key) {
        String text = messages.get(key);
        return text != null ? text : Couleurs.codes("&cMessage manquant dans messages.yml: '" + key + "'");
    }

    /**
     * Vérifie si un matériau est banni pour une action spécifique.
     */
    public boolean isBlockBanned(String type, Material material) {
        if ("place".equalsIgnoreCase(type)) {
            return bannedPlace.contains(material);
        } else if ("cut".equalsIgnoreCase(type)) {
            return bannedCut.contains(material);
        }
        return false;
    }

    /**
     * Blocs que /cut ne coupe jamais (ensemble remplacé d'un bloc au rechargement : lisible hors du thread principal).
     */
    public Set<Material> getBannedCut() {
        return bannedCut;
    }

    /**
     * Vrai si le bloc porte une des métadonnées de {@code settings.protected-metadata} :
     * ni /cut ni /place n'y touchent. Appelable hors du thread principal : le magasin de métadonnées des blocs est
     * une ConcurrentHashMap et getBlockAt ne charge rien.
     */
    public boolean isProtected(World world, int x, int y, int z) {
        if (protectedMetadata.isEmpty()) return false;
        Block block = world.getBlockAt(x, y, z);
        for (String key : protectedMetadata) {
            if (block.hasMetadata(key)) return true;
        }
        return false;
    }

    /**
     * Récupère le drop personnalisé pour un matériau.
     */
    public ItemStack getCustomDrop(Material material) {
        return replaceGiveMap.get(material);
    }

    // --- GETTERS ---

    /** Les réglages des BuildSticks. */
    public StickSettings getSticks() {
        return sticks;
    }

    /** Joue au joueur le son de fin de /place. */
    public void playBuildSound(Player player) {
        buildSound.play(player);
    }

    /** Joue au joueur le son de fin de /cut (et de [Défaire]). */
    public void playCutSound(Player player) {
        cutSound.play(player);
    }

    /** Joue au joueur le son d'un choix dans la fenêtre de /place. */
    public void playChoiceSound(Player player) {
        choiceSound.play(player);
    }

    /** Joue au joueur le son d'un passage d'une page à l'autre de la fenêtre de /place. */
    public void playPageSound(Player player) {
        pageSound.play(player);
    }

    /** Joue au joueur le son d'un clic refusé dans la fenêtre de /place. */
    public void playRefusalSound(Player player) {
        refusalSound.play(player);
    }

    public String getCancelWord() {
        return cancelWord;
    }

    public String getConfirmWord() {
        return confirmWord;
    }

    public long getCancelTime() {
        return cancelTime;
    }

    /** Secondes pendant lesquelles le dernier /place peut être défait, 0 pour jamais. */
    public int getUndoTime() {
        return undoTime;
    }

    /** Vrai si /place ouvre sa fenêtre (forme de la pose, remplacement). */
    public boolean isPlaceMenu() {
        return placeMenu;
    }

    /** Vrai si les blocs posés par /place sont annoncés aux autres plugins. */
    public boolean isAnnouncePlaced() {
        return announcePlaced;
    }

    /** Icône de la fenêtre de /place : info, full, walls, floor, outline, replace, cancel ou back. */
    public Material getMenuIcon(String key) {
        return menuIcons.getOrDefault(key, Material.PAPER);
    }

}
