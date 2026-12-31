package org.Cry_Legende.sHWorldEditJoueur.buildstick;

import org.Cry_Legende.sHWorldEditJoueur.SHWorldEditJoueur;

import java.io.BufferedInputStream;
import java.io.DataInputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.logging.Level;

/**
 * Le fil des fichiers des joueurs, leurs modèles et leurs chantiers : tout s'y lit et s'y écrit dans l'ordre où on le demande, et les réponses arrivent au tick suivant.
 * Un fichier illisible est mis de côté sous un autre nom, jamais réécrit.
 */
final class PlayerFiles {

    private static final String UNREADABLE = ".illisible";

    interface Work {
        /** Sur l'autre fil. Rend ce qu'il faut faire ensuite sur celui du serveur, null : rien. */
        Runnable run() throws IOException;
    }

    private final SHWorldEditJoueur plugin;
    private final ThreadPoolExecutor files = new ThreadPoolExecutor(1, 1, 30, TimeUnit.SECONDS, new LinkedBlockingQueue<>(), r -> new Thread(r, "SHWorldEditJoueur fichiers"));

    PlayerFiles(SHWorldEditJoueur plugin) {
        this.plugin = plugin;
        // le fil ne vit que le temps de servir
        files.allowCoreThreadTimeOut(true);
    }

    SHWorldEditJoueur plugin() {
        return plugin;
    }

    Path folder(String name) {
        return plugin.getDataFolder().toPath().resolve(name);
    }

    /**
     * @param what   ce qui se lit ou s'écrit, pour la console
     * @param failed ce qu'il faut faire à la place si le fichier ne se lit ou ne s'écrit pas, null : rien
     */
    void work(String what, Work work, Runnable failed) {
        if (files.isShutdown()) {
            return;
        }
        files.execute(() -> {
            Runnable then = failed;
            try {
                then = work.run();
            } catch (IOException | RuntimeException | LinkageError e) {
                plugin.getLogger().log(Level.WARNING, what + " n'a pas pu se lire ou s'écrire", e);
            }
            if (then != null && plugin.isEnabled()) {
                plugin.getServer().getScheduler().runTask(plugin, then);
            }
        });
    }

    static DataInputStream open(Path file) throws IOException {
        return new DataInputStream(new BufferedInputStream(Files.newInputStream(file)));
    }

    /** Ce fichier ne se lit pas : il est gardé sous un autre nom, et la console le dit. */
    void aside(String what, Path file, Exception why) throws IOException {
        Path kept = file.resolveSibling(file.getFileName() + UNREADABLE);
        for (int n = 2; Files.exists(kept); n++) {
            kept = file.resolveSibling(file.getFileName() + UNREADABLE + n);
        }
        Files.move(file, kept);
        plugin.getLogger().warning(what + " " + file + " est illisible (" + why.getMessage() + ") : il est gardé sous le nom " + kept.getFileName() + ".");
    }

    /** Ce qui restait à écrire s'écrit. */
    void stop() {
        files.shutdown();
        try {
            if (!files.awaitTermination(5, TimeUnit.SECONDS)) {
                plugin.getLogger().warning("Les derniers modèles et chantiers des BuildSticks n'ont pas tous été écrits.");
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
