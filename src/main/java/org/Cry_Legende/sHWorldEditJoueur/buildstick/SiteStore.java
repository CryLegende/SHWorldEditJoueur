package org.Cry_Legende.sHWorldEditJoueur.buildstick;

import org.Cry_Legende.sHWorldEditJoueur.buildstick.Site.Left;
import org.Cry_Legende.sHWorldEditJoueur.buildstick.Site.Order;
import org.Cry_Legende.sHWorldEditJoueur.buildstick.StickSession.Mode;
import org.Cry_Legende.sHWorldEditJoueur.managers.Copier;
import org.Cry_Legende.sHWorldEditJoueur.managers.Model;
import org.Cry_Legende.sHWorldEditJoueur.managers.ModelFile;
import org.Cry_Legende.sHWorldEditJoueur.managers.Turn;
import org.Cry_Legende.socle.Ecriture;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.block.data.BlockData;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;

/** Les chantiers des joueurs, un fichier par joueur dans sites/ : ils les retrouvent en se reconnectant, et après un redémarrage. */
final class SiteStore {

    private static final int MARK = 0x53485331;
    private static final String END = ".sites", WHAT = "Le fichier des chantiers";
    /** Plus de chantiers ou de sortes de blocs que cela, ou plus de cases : le fichier est faux. */
    private static final int MOST = 1000, CELLS = 10_000_000;

    /** Un chantier tel qu'il s'écrit : ce qu'il demande, et ce qu'il en restait. */
    record Entry(Site site, long touched, Left left) {
    }

    private final PlayerFiles files;
    private final Path folder;

    SiteStore(PlayerFiles files) {
        this.files = files;
        folder = files.folder("sites");
    }

    private Path file(UUID player) {
        return folder.resolve(player + END);
    }

    /**
     * Les siens, sans ceux qu'il n'a pas touchés depuis {@code kept} ms (0 : ils attendent sans fin).
     *
     * @param copier pour relire les copies ; elles se perdent sans lui
     */
    void load(UUID player, long kept, Copier copier, Consumer<List<Site>> then) {
        files.work(WHAT, () -> {
            Path file = file(player);
            if (!Files.exists(file)) {
                return () -> then.accept(List.of());
            }
            List<Site> all;
            try (DataInputStream in = PlayerFiles.open(file)) {
                all = read(in, copier);
            } catch (IOException | IllegalArgumentException e) {
                files.aside(WHAT, file, e);
                return () -> then.accept(List.of());
            }
            long since = kept == 0 ? 0 : System.currentTimeMillis() - kept;
            all.removeIf(site -> site.touched < since);
            return () -> then.accept(all);
        }, () -> then.accept(List.of()));
    }

    /** Garde ceux-là, à la place de ceux d'avant. */
    void save(UUID player, List<Site> sites) {
        List<Entry> all = sites.stream().map(site -> new Entry(site, site.touched, site.left())).toList();
        files.work(WHAT, () -> {
            if (all.isEmpty()) {
                Files.deleteIfExists(file(player));
            } else {
                Files.createDirectories(folder);
                Ecriture.ecrire(file(player), write(all));
            }
            return null;
        }, null);
    }

    /** Retire les fichiers que personne n'a touchés depuis {@code kept} ms. */
    void clean(long kept) {
        if (kept == 0) {
            return;
        }
        files.work(WHAT, () -> {
            long since = System.currentTimeMillis() - kept;
            if (Files.isDirectory(folder)) {
                try (DirectoryStream<Path> all = Files.newDirectoryStream(folder, "*" + END)) {
                    for (Path file : all) {
                        if (Files.getLastModifiedTime(file).toMillis() < since) {
                            Files.delete(file);
                        }
                    }
                }
            }
            return null;
        }, null);
    }

    static byte[] write(List<Entry> all) throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (DataOutputStream out = new DataOutputStream(bytes)) {
            out.writeInt(MARK);
            out.writeInt(all.size());
            for (Entry e : all) {
                Order o = e.site.order;
                out.writeLong(o.world().getMostSignificantBits());
                out.writeLong(o.world().getLeastSignificantBits());
                out.writeLong(e.touched);
                out.writeUTF(o.mode().key);
                point(out, o.first());
                point(out, o.last());
                out.writeUTF(o.block() == null ? "" : o.block().getAsString());
                out.writeByte(o.turn().quarters());
                out.writeBoolean(o.turn().flipped());
                if (o.copies() && e.site.written == null) {
                    e.site.written = ModelFile.write("", o.model());
                }
                byte[] model = o.copies() ? e.site.written : new byte[0];
                out.writeInt(model.length);
                out.write(model);
                out.writeInt(e.left == null ? -1 : e.left.total());
                Map<Material, Integer> needs = e.left == null ? Map.of() : e.left.needs();
                out.writeInt(needs.size());
                for (Map.Entry<Material, Integer> need : needs.entrySet()) {
                    out.writeUTF(need.getKey().getKey().toString());
                    out.writeInt(need.getValue());
                }
            }
        }
        return bytes.toByteArray();
    }

    private static void point(DataOutputStream out, int[] p) throws IOException {
        for (int i : p) {
            out.writeInt(i);
        }
    }

    private static int[] point(DataInputStream in) throws IOException {
        return new int[] {in.readInt(), in.readInt(), in.readInt()};
    }

    static List<Site> read(DataInputStream in, Copier copier) throws IOException {
        if (in.readInt() != MARK) {
            throw new IOException("ce ne sont pas des chantiers");
        }
        int n = in.readInt();
        if (n < 0 || n > MOST) {
            throw new IOException("nombre de chantiers impossible");
        }
        List<Site> all = new ArrayList<>();
        for (int i = 0; i < n; i++) {
            UUID world = new UUID(in.readLong(), in.readLong());
            long touched = in.readLong();
            Mode mode = mode(in.readUTF());
            int[] first = point(in), last = point(in);
            double cells = 1;
            for (int k = 0; k < 3; k++) {
                cells *= Math.abs((double) last[k] - first[k]) + 1;
            }
            if (cells > CELLS) {
                throw new IOException("chantier trop grand");
            }
            String block = in.readUTF();
            Turn turn = new Turn(in.readByte() & 3, in.readBoolean());
            int size = in.readInt();
            byte[] written = in.readNBytes(size);
            if (written.length != size) {
                throw new IOException("un modèle est coupé");
            }
            int total = in.readInt(), kinds = in.readInt();
            if (kinds < 0 || kinds > MOST) {
                throw new IOException("nombre d'objets impossible");
            }
            Map<Material, Integer> needs = new LinkedHashMap<>();
            for (int k = 0; k < kinds; k++) {
                Material item = Material.matchMaterial(in.readUTF());
                int amount = in.readInt();
                if (item != null) {
                    needs.put(item, amount);
                }
            }
            BlockData data = block.isEmpty() ? null : block(block);
            Model model = size == 0 || copier == null ? null : ModelFile.read(new DataInputStream(new ByteArrayInputStream(written)), copier);
            if (mode == Mode.COPY ? model == null || model.size() == 0 : mode.needsBlock() && data == null) {
                // ce bloc n'existe plus dans le jeu, ou ne se copie plus
                continue;
            }
            Site site = new Site(all.size() + 1, new Order(world, mode, first, last, data, mode == Mode.COPY ? model : null, turn), touched);
            if (total >= 0) {
                site.left(Left.remembered(total, needs));
            }
            all.add(site);
        }
        return all;
    }

    private static Mode mode(String key) throws IOException {
        for (Mode mode : Mode.values()) {
            if (mode.key.equals(key) && mode != Mode.MOVE) {
                return mode;
            }
        }
        throw new IOException("geste inconnu : " + key);
    }

    private static BlockData block(String state) {
        try {
            return Bukkit.createBlockData(state);
        } catch (IllegalArgumentException e) {
            return null;
        }
    }
}
