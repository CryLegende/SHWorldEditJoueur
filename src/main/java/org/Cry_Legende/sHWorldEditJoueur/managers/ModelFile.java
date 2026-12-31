package org.Cry_Legende.sHWorldEditJoueur.managers;

import org.Cry_Legende.sHWorldEditJoueur.utils.Kind;
import org.bukkit.Bukkit;
import org.bukkit.Material;

import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.GZIPInputStream;
import java.util.zip.GZIPOutputStream;

/** Un modèle écrit dans un fichier. Son nom et ses mesures sont en tête : une liste se lit sans ses blocs. Tout fil. */
public final class ModelFile {

    private static final int MARK = 0x53484D31;
    private static final int MOST_SIDE = 4096, MOST_BLOCKS = 1_000_000;

    /** @param icon l'objet qui le représente, null si le jeu ne le connaît plus */
    public record Head(String name, int sx, int sy, int sz, int size, Material icon) {

        /** Largeur, profondeur, hauteur, comme pour une zone. */
        public String sizes() {
            return sizes(sx, sy, sz);
        }

        public static String sizes(int sx, int sy, int sz) {
            StringBuilder s = new StringBuilder();
            for (int side : new int[] {sx, sz, sy}) {
                if (side > 1) {
                    s.append(s.isEmpty() ? "" : " × ").append(side);
                }
            }
            return s.isEmpty() ? "1" : s.toString();
        }
    }

    private ModelFile() {
    }

    public static byte[] write(String name, Model model) throws IOException {
        Positions blocks = model.blocks;
        Map<Material, Integer> needs = model.needs();
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        head(new DataOutputStream(bytes), new Head(name, model.sx, model.sy, model.sz, blocks.size, needs.isEmpty() ? Material.STONE : needs.keySet().iterator().next()));
        try (DataOutputStream out = new DataOutputStream(new GZIPOutputStream(bytes))) {
            Map<Kind, Integer> palette = new LinkedHashMap<>();
            blocks.kinds().keySet().forEach(kind -> palette.put(kind, palette.size()));
            out.writeInt(palette.size());
            for (Kind kind : palette.keySet()) {
                out.writeUTF(kind.data.getAsString());
            }
            for (int i = 0; i < blocks.size; i++) {
                out.writeShort(blocks.x[i]);
                out.writeShort(blocks.y[i]);
                out.writeShort(blocks.z[i]);
                out.writeShort(palette.get(blocks.kind[i]));
            }
        }
        return bytes.toByteArray();
    }

    private static void head(DataOutputStream out, Head head) throws IOException {
        out.writeInt(MARK);
        out.writeUTF(head.name);
        out.writeInt(head.sx);
        out.writeInt(head.sy);
        out.writeInt(head.sz);
        out.writeInt(head.size);
        out.writeUTF(head.icon == null ? "" : head.icon.name());
    }

    public static Head head(DataInputStream in) throws IOException {
        if (in.readInt() != MARK) {
            throw new IOException("ce n'est pas un modèle");
        }
        Head head = new Head(in.readUTF(), in.readInt(), in.readInt(), in.readInt(), in.readInt(), Material.getMaterial(in.readUTF()));
        if (!side(head.sx) || !side(head.sy) || !side(head.sz) || head.size < 1 || head.size > MOST_BLOCKS) {
            throw new IOException("mesures impossibles");
        }
        return head;
    }

    private static boolean side(int side) {
        return side >= 1 && side <= MOST_SIDE;
    }

    /** Le même fichier, sous un autre nom. */
    public static byte[] renamed(DataInputStream in, String name) throws IOException {
        Head head = head(in);
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        head(new DataOutputStream(bytes), new Head(name, head.sx, head.sy, head.sz, head.size, head.icon));
        in.transferTo(bytes);
        return bytes.toByteArray();
    }

    /** Ses blocs, sans ceux que les réglages ou le jeu ne laissent plus copier. */
    public static Model read(DataInputStream in, Copier copier) throws IOException {
        Head head = head(in);
        try (DataInputStream body = new DataInputStream(new GZIPInputStream(in))) {
            List<Kind> palette = new ArrayList<>();
            for (int n = body.readInt(); n > 0; n--) {
                palette.add(kind(body.readUTF(), copier));
            }
            Positions blocks = new Positions(head.size);
            for (int i = 0; i < head.size; i++) {
                int x = body.readShort(), y = body.readShort(), z = body.readShort(), kind = body.readShort();
                if (x < 0 || x >= head.sx || y < 0 || y >= head.sy || z < 0 || z >= head.sz || kind < 0 || kind >= palette.size()) {
                    throw new IOException("bloc hors du modèle");
                }
                if (palette.get(kind) != null) {
                    blocks.add(x, y, z, palette.get(kind));
                }
            }
            return new Model(head.sx, head.sy, head.sz, blocks);
        }
    }

    private static Kind kind(String state, Copier copier) {
        try {
            return copier.copies(Kind.of(Bukkit.createBlockData(state)));
        } catch (IllegalArgumentException e) {
            return null;
        }
    }
}
