package org.Cry_Legende.sHWorldEditJoueur.buildstick;

import org.Cry_Legende.sHWorldEditJoueur.SHWorldEditJoueur;
import org.Cry_Legende.sHWorldEditJoueur.managers.Model;
import org.Cry_Legende.sHWorldEditJoueur.managers.ModelFile;
import org.Cry_Legende.sHWorldEditJoueur.managers.Turn;
import org.Cry_Legende.socle.Ecriture;

import java.io.BufferedInputStream;
import java.io.DataInputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import java.util.logging.Level;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * Les modèles que les joueurs gardent : un fichier chacun, dans models/&lt;joueur&gt;/. Ils se lisent et s'écrivent sur un fil à part, dans l'ordre où on le demande ; les
 * réponses arrivent au tick suivant. Un fichier illisible est mis de côté sous un autre nom, jamais réécrit.
 */
final class Models {

    /** @param id le nom de son fichier : son âge, en ms, donc leur ordre */
    record Saved(String id, ModelFile.Head head) {
    }

    /** @param name sous quel nom il est gardé, null s'il ne l'est pas ; {@code full} : il en a déjà autant que permis */
    record Kept(String name, boolean full) {
    }

    private static final String END = ".model", UNREADABLE = ".illisible";

    private final SHWorldEditJoueur plugin;
    private final Path folder;
    private final ThreadPoolExecutor files = new ThreadPoolExecutor(1, 1, 30, TimeUnit.SECONDS, new LinkedBlockingQueue<>(), r -> new Thread(r, "SHWorldEditJoueur modèles"));

    private interface Work {
        /** Sur l'autre fil. Rend ce qu'il faut faire ensuite sur celui du serveur. */
        Runnable run() throws IOException;
    }

    Models(SHWorldEditJoueur plugin) {
        this.plugin = plugin;
        folder = plugin.getDataFolder().toPath().resolve("models");
        // le fil ne vit que le temps de servir
        files.allowCoreThreadTimeOut(true);
    }

    /** Ce qui restait à écrire s'écrit. */
    void stop() {
        files.shutdown();
        try {
            if (!files.awaitTermination(5, TimeUnit.SECONDS)) {
                plugin.getLogger().warning("Les derniers modèles gardés au BuildStick n'ont pas tous été écrits.");
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    /** {@code failed} : ce qu'il faut faire à la place si le fichier ne se lit ou ne s'écrit pas. */
    private void work(Work work, Runnable failed) {
        if (files.isShutdown()) {
            return;
        }
        files.execute(() -> {
            Runnable then = failed;
            try {
                then = work.run();
            } catch (IOException | RuntimeException e) {
                plugin.getLogger().log(Level.WARNING, "Un modèle de BuildStick n'a pas pu se lire ou s'écrire", e);
            }
            if (plugin.isEnabled()) {
                plugin.getServer().getScheduler().runTask(plugin, then);
            }
        });
    }

    private Path file(UUID player, String id) {
        return folder.resolve(player.toString()).resolve(id + END);
    }

    private static DataInputStream open(Path file) throws IOException {
        return new DataInputStream(new BufferedInputStream(Files.newInputStream(file)));
    }

    /** Les siens, du plus ancien au plus récent. */
    void list(UUID player, Consumer<List<Saved>> then) {
        work(() -> {
            List<Saved> all = all(player);
            return () -> then.accept(all);
        }, () -> then.accept(List.of()));
    }

    private List<Saved> all(UUID player) throws IOException {
        Path mine = folder.resolve(player.toString());
        if (!Files.isDirectory(mine)) {
            return List.of();
        }
        List<Path> found;
        try (Stream<Path> stream = Files.list(mine)) {
            found = stream.filter(f -> f.getFileName().toString().endsWith(END)).toList();
        }
        List<Saved> all = new ArrayList<>();
        for (Path file : found) {
            String name = file.getFileName().toString();
            try (DataInputStream in = open(file)) {
                all.add(new Saved(name.substring(0, name.length() - END.length()), ModelFile.head(in)));
            } catch (IOException e) {
                aside(file, e);
            }
        }
        all.sort(Comparator.comparing(Saved::id));
        return all;
    }

    private void aside(Path file, IOException why) throws IOException {
        Path kept = file.resolveSibling(file.getFileName() + UNREADABLE);
        Files.move(file, kept);
        plugin.getLogger().warning("Le modèle " + file + " est illisible (" + why.getMessage() + ") : il est gardé sous le nom " + kept.getFileName() + ".");
    }

    /** Null s'il n'est plus là ou ne se lit plus. */
    void read(UUID player, String id, Consumer<Model> then) {
        work(() -> {
            Path file = file(player, id);
            Model model = null;
            if (Files.exists(file)) {
                try (DataInputStream in = open(file)) {
                    model = ModelFile.read(in, plugin.getZoneManager().copier());
                } catch (IOException e) {
                    aside(file, e);
                }
            }
            Model read = model;
            return () -> then.accept(read);
        }, () -> then.accept(null));
    }

    /** Le garde sous le premier nom libre : « Modèle 1 », « Modèle 2 »… {@code title} : « Modèle %n% ». */
    void save(UUID player, Model model, Turn turn, String title, int most, Consumer<Kept> then) {
        String name = title.contains("%n%") ? title : title + " %n%";
        work(() -> {
            List<Saved> all = all(player);
            if (all.size() >= most) {
                return () -> then.accept(new Kept(null, true));
            }
            Set<String> names = all.stream().map(s -> s.head.name()).collect(Collectors.toSet());
            int n = 1;
            while (names.contains(name.replace("%n%", String.valueOf(n)))) {
                n++;
            }
            String free = name.replace("%n%", String.valueOf(n));
            Model kept = model.turned(turn).kept(plugin.getZoneManager().copier()::copies);
            if (kept.size() == 0) {
                return () -> then.accept(new Kept(null, false));
            }
            Ecriture.ecrire(file(player, String.valueOf(System.currentTimeMillis())), ModelFile.write(free, kept));
            return () -> then.accept(new Kept(free, false));
        }, () -> then.accept(new Kept(null, false)));
    }

    void rename(UUID player, String id, String name, Runnable then) {
        work(() -> {
            Path file = file(player, id);
            if (Files.exists(file)) {
                byte[] renamed;
                try (DataInputStream in = open(file)) {
                    renamed = ModelFile.renamed(in, name);
                }
                Ecriture.ecrire(file, renamed);
            }
            return then;
        }, then);
    }

    void delete(UUID player, String id, Runnable then) {
        work(() -> {
            Files.deleteIfExists(file(player, id));
            return then;
        }, then);
    }
}
